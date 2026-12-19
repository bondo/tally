"""A release build refuses the google-services.json stand-in (M1-30, PR 304 R1-02; docs/milestones/M1.md section 1).

Run: python3 -I scripts/test_google_services_release_gate.py   (a slow Gradle self-test, scripts/ci_scope.py SELFTESTS)
Without a real config, packaging release fails unless -Ptally.allowStandInRelease=true (M1-33); debug is unaffected.
With one, nothing is refused and no stand-in is made (the owner's file is used as is, else a temporary one).
M2-42: the benchmark build type always takes the stand-in and is never refused (BenchmarkBuildType below).
"""

import contextlib
import json
import re
import shutil
import subprocess
import time
import unittest
import xml.etree.ElementTree as ET
import zipfile
from collections.abc import Iterator
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
# M1-213.1 (check-speed item 1): one warm daemon for every build of this test; a cold --no-daemon build is 11 to 22 s, a warm one 1.4 s.
# --daemon wins over CI's GRADLE_OPTS=-Dorg.gradle.daemon=false and the daemon stops itself a minute after the last build, as in
# scripts/test_release_build_gate.py; scripts/test_ci_scope.py WarmDaemonWiring holds every gate script to this definition.
DAEMON = ("--daemon", "-Dorg.gradle.daemon.idletimeout=60000")
REFUSE = ":app:refuseGoogleServicesStandInRelease"
TEMP_CONFIG = ROOT / "app/src/release/google-services.json"  # git-ignored; written only when no real config exists
STAND_IN_FLAG = "-Ptally.allowStandInRelease=true"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
# The host loopback as an Android emulator sees it: where the benchmark build finds the Firebase emulator suite (M2-42).
EMULATOR_HOST = b"10.0.2.2"
PLAY_WORKFLOW = ROOT / ".github" / "workflows" / "play-internal.yml"


def real_configs() -> list[Path]:
    return [p for p in [ROOT / "app/google-services.json", *(ROOT / "app/src").glob("*/google-services.json")] if p.is_file()]


def gradle(*args: str) -> tuple[int, str]:
    cmd = [str(ROOT / "gradlew"), "-q", "--console=plain", *DAEMON, *args]
    for attempt in range(5):
        r = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True)
        out = r.stdout + r.stderr
        # Retry only Maven/Gradle 429 (rate limit) so a throttled download is not read as a test failure.
        if "429" in out and "Too Many Requests" in out and attempt < 4:
            time.sleep(10 * (attempt + 1))
            continue
        return r.returncode, out
    raise AssertionError("unreachable")


def planned(*args: str) -> str:
    rc, out = gradle(*args, "--dry-run")
    assert rc == 0, f"dry run of {args} failed:\n{out}"
    return out


@contextlib.contextmanager
def a_real_config() -> Iterator[bool]:
    """The owner's real config if there is one, else a temporary release config with dummy values, removed afterwards."""
    if real_configs():
        yield False
        return
    made_dir = not TEMP_CONFIG.parent.is_dir()
    TEMP_CONFIG.parent.mkdir(exist_ok=True)
    TEMP_CONFIG.write_text('{"project_info": {"project_number": "1", "project_id": "release-test"}, "client": []}')
    try:
        yield True
    finally:
        TEMP_CONFIG.unlink()
        if made_dir:
            TEMP_CONFIG.parent.rmdir()


class ReleaseGate(unittest.TestCase):
    def assert_real_config_is_used(self) -> None:
        out = planned(":app:assembleRelease", ":app:bundleRelease", ":app:assembleDebug")
        self.assertNotIn("refuseGoogleServicesStandIn", out)
        self.assertNotIn("googleServicesStandIn", out)
        self.assertIn(":app:processReleaseGoogleServices", out)

    def test_with_a_real_config_nothing_is_refused_and_no_stand_in_is_made(self) -> None:
        with a_real_config() as temporary:
            self.assert_real_config_is_used()
        if temporary:
            self.assertFalse(TEMP_CONFIG.is_file(), "the temporary config was not removed")

    def test_without_one_release_packaging_is_refused_unless_opted_in_and_debug_is_unaffected(self) -> None:
        if real_configs():
            self.assert_real_config_is_used()
            return
        for args in [(":app:assembleRelease",), (":app:bundleRelease",), (":app:assembleRelease", "-Ptally.allowStandInRelease=yes")]:
            self.assertIn(REFUSE, planned(*args), args)
        for args, stand_in in [(("-Ptally.allowStandInRelease=true", ":app:bundleRelease"), "Release"), ((":app:bundleDebug",), "Debug")]:
            out = planned(":app:assemble" + stand_in, *args)
            self.assertNotIn("refuseGoogleServicesStandIn", out)
            self.assertIn(":app:googleServicesStandIn" + stand_in, out)
        rc, out = gradle(REFUSE)
        self.assertNotEqual(rc, 0, out)
        self.assertIn("app/google-services.json", out)
        self.assertIn("-Ptally.allowStandInRelease=true", out)


CHECK = ":app:checkNoDebugAppCheckInRelease"


class DebugAppCheckNeverInRelease(unittest.TestCase):
    """M1-26 (PR 317 R1-03): firebase-appcheck-debug must not be on the release runtime classpath.

    The check runs before every release build (M1-33's release-smoke job builds assembleRelease). The negative case adds
    the debug provider to the release classpath with -Ptally.selfTestDebugAppCheckInRelease=true and must fail the check.
    """

    def test_every_release_build_runs_the_check(self) -> None:
        self.assertIn(CHECK, planned(":app:assembleRelease"))
        self.assertIn(CHECK, planned(":app:bundleRelease"))

    def test_it_passes_on_the_real_release_classpath(self) -> None:
        rc, out = gradle(CHECK)
        self.assertEqual(rc, 0, out)

    def test_it_fails_when_the_debug_provider_is_on_the_release_classpath(self) -> None:
        rc, out = gradle(CHECK, "-Ptally.selfTestDebugAppCheckInRelease=true")
        self.assertNotEqual(rc, 0, out)
        self.assertIn("com.google.firebase:firebase-appcheck-debug", out)

    def test_the_debug_build_still_has_the_debug_provider(self) -> None:
        rc, out = gradle(":app:dependencies", "--configuration", "debugRuntimeClasspath")
        self.assertEqual(rc, 0, out)
        self.assertIn("firebase-appcheck-debug", out)


def merged_manifest(variant: str) -> ET.Element:
    found = list((ROOT / "app/build/intermediates/merged_manifests" / variant).rglob("AndroidManifest.xml"))
    assert len(found) == 1, f"AGP's merged {variant} manifest moved: {found}"
    application = ET.parse(found[0]).getroot().find("application")
    assert application is not None, f"AGP's merged {variant} manifest has no application element"
    return application


def dex(apk: Path) -> bytes:
    with zipfile.ZipFile(apk) as z:
        return b"".join(z.read(n) for n in z.namelist() if re.fullmatch(r"classes[0-9]*\.dex", n))


def signing_config(report: str, variant: str) -> str:
    """The `Config:` line of `variant` in :app:signingReport's output ("debug", "none", ...)."""
    m = re.search(rf"^Variant: {variant}\n(?:(?!Variant: ).*\n)*?Config: (\S+)", report, re.M)
    assert m, f"no Config line for {variant} in the signing report:\n{report}"
    return m.group(1)


class BenchmarkBuildType(unittest.TestCase):
    """M2-42 (M2.md section 6): release-like (R8), debug-signed and profileable, on the emulator suite (demo-tally): always the stand-in,
    never refused. Release still is, and neither bundleRelease nor the Play workflow builds anything of benchmark."""

    def test_benchmark_takes_the_stand_in_without_the_flag_and_beside_a_real_config_too(self) -> None:
        for config in (contextlib.nullcontext, a_real_config):
            with config():
                out = planned(":app:assembleBenchmark")
            self.assertIn(":app:googleServicesStandInBenchmark", out, config)
            self.assertNotIn("refuseGoogleServicesStandIn", out, config)

    def test_release_is_still_refused_and_builds_nothing_of_benchmark(self) -> None:
        if not real_configs():
            self.assertIn(REFUSE, planned(":app:assembleRelease"))
            self.assertIn(REFUSE, planned(":app:bundleRelease"))
        for task in (":app:assembleRelease", ":app:bundleRelease"):
            self.assertNotIn("Benchmark", planned(task, STAND_IN_FLAG), task)
        workflow = PLAY_WORKFLOW.read_text()
        self.assertIn(":app:bundleRelease", workflow)
        self.assertNotIn("benchmark", workflow.lower())

    def test_benchmark_is_debug_signed_and_release_stays_unsigned(self) -> None:
        rc, report = gradle(":app:signingReport")
        self.assertEqual(rc, 0, report)
        self.assertEqual(signing_config(report, "benchmark"), "debug")
        self.assertEqual(signing_config(report, "release"), "none")

    def test_benchmark_has_neither_app_check_provider_of_debug_or_release(self) -> None:
        rc, out = gradle(":app:dependencies", "--configuration", "benchmarkRuntimeClasspath")
        self.assertEqual(rc, 0, out)
        self.assertIn("firebase-appcheck", out)
        self.assertNotIn("firebase-appcheck-debug", out)
        self.assertNotIn("firebase-appcheck-playintegrity", out)

    def test_the_emulator_ports_default_to_firebase_json_and_follow_the_properties(self) -> None:
        """M2-43.1 may put a delaying proxy in front of the suite: the ports are Gradle properties, by default the suite's own."""
        suite = json.loads((ROOT / "firebase/firebase.json").read_text())["emulators"]
        build_config = ROOT / "app/build/generated/source/buildConfig/benchmark/dk/bjarkebjarke/tally/BuildConfig.java"
        moved = ("-Ptally.benchmark.authPort=19099", "-Ptally.benchmark.firestorePort=65535")
        for flags, auth, firestore in (((), suite["auth"]["port"], suite["firestore"]["port"]), (moved, 19099, 65535)):
            rc, out = gradle(":app:generateBenchmarkBuildConfig", *flags)
            self.assertEqual(rc, 0, out)
            text = build_config.read_text()
            self.assertIn(f"int AUTH_EMULATOR_PORT = {auth};", text, flags)
            self.assertIn(f"int FIRESTORE_EMULATOR_PORT = {firestore};", text, flags)

    def test_a_port_property_that_is_not_a_port_fails_the_build(self) -> None:
        for flag in ("authPort=0", "authPort=65536", "authPort=09099", "authPort=", "firestorePort=80a", "firestorePort=-1"):
            with self.subTest(flag=flag):
                rc, out = gradle(":app:help", f"-Ptally.benchmark.{flag}")
                self.assertNotEqual(rc, 0, out)
                self.assertIn(f"-Ptally.benchmark.{flag.split('=')[0]}", out)
                self.assertIn("1 to 65535", out)

    def test_the_benchmark_apk_reaches_the_emulators_and_the_release_apk_does_not(self) -> None:
        """Both with R8. The release build passes the stand-in flag as M1-33's smoke job does (the flag is not for scripts/*.sh)."""
        outputs = {v: ROOT / "app/build/outputs/apk" / v for v in ("benchmark", "release")}
        for variant, apks in outputs.items():
            shutil.rmtree(apks, ignore_errors=True)
            shutil.rmtree(ROOT / "app/build/intermediates/merged_manifests" / variant, ignore_errors=True)
        rc, out = gradle(":app:assembleBenchmark", ":app:assembleRelease", STAND_IN_FLAG)
        self.assertEqual(rc, 0, out)
        found = {v: next(iter(sorted(d.glob("*.apk"))), None) for v, d in outputs.items()}
        self.assertTrue(all(found.values()), found)
        apk = {v: p for v, p in found.items() if p is not None}
        for variant in outputs:
            self.assertTrue((ROOT / f"app/build/outputs/mapping/{variant}/mapping.txt").stat().st_size > 0, f"R8 did not run on {variant}")
        # M2-50.3: the flow tests' harness (androidTest: runner, test application, emulator module) and Hilt's test library never ship.
        # R8 renames what it keeps, so the dex proves nothing: its mapping lists the original name of every class it kept (R1-01).
        mapping = (ROOT / "app/build/outputs/mapping/release/mapping.txt").read_text()
        for harness in ("HiltTestRunner", "TallyTestApplication", "EmulatorSuiteTestModule", "NoNetworkAppCheckModule"):
            self.assertNotIn(f"dk.bjarkebjarke.tally.{harness}", mapping)
        self.assertNotIn("dagger.hilt.android.testing.", mapping)
        for benchmark_only in (EMULATOR_HOST, b"benchmark-placeholder"):  # the emulator suite and the no-network App Check token
            self.assertIn(benchmark_only, dex(apk["benchmark"]))
            self.assertNotIn(benchmark_only, dex(apk["release"]))
        # S2-01 of PR 757: the benchmark graph gives the Firestore session its emulator (and Auth its own); release's, none.
        dagger = "dk/bjarkebjarke/tally/DaggerTallyApplication_HiltComponents_SingletonC.java"
        graph = {v: (ROOT / "app/build/generated/hilt/component_sources" / v / dagger).read_text() for v in outputs}
        self.assertIn(
            "firestoreSession(Optional.of(EmulatorSuiteModule_FirestoreEmulatorFactory.firestoreEmulator()), "
            "singletonCImpl.applicationScopeProvider.get())",
            graph["benchmark"],
        )
        self.assertIn("ImmutableSet.<FirebaseEndpoints>of(EmulatorSuiteModule_AuthEmulatorFactory.authEmulator())", graph["benchmark"])
        self.assertIn("firestoreSession(Optional.empty(), singletonCImpl.applicationScopeProvider.get())", graph["release"])
        self.assertNotIn("EmulatorSuiteModule", graph["release"])
        for harness in ("EmulatorSuiteTestModule", "NoNetworkAppCheckModule", "ListTestModule"):
            self.assertNotIn(harness, graph["release"])

        benchmark = merged_manifest("benchmark")
        self.assertEqual([p.get(ANDROID_NS + "shell") for p in benchmark.iter("profileable")], ["true"])
        self.assertEqual(benchmark.get(ANDROID_NS + "networkSecurityConfig"), "@xml/benchmark_network_security_config")
        self.assertIsNone(benchmark.get(ANDROID_NS + "debuggable"))
        self.assertIsNone(benchmark.get(ANDROID_NS + "usesCleartextTraffic"))

        release = merged_manifest("release")
        self.assertEqual(list(release.iter("profileable")), [])
        for attribute in ("networkSecurityConfig", "usesCleartextTraffic", "debuggable"):
            self.assertIsNone(release.get(ANDROID_NS + attribute), attribute)
        with zipfile.ZipFile(apk["release"]) as z:
            for config in ("benchmark_network_security_config", "debug_network_security_config"):
                self.assertEqual([n for n in z.namelist() if config in n], [], config)

    def test_the_debug_app_reaches_the_emulator_host_by_its_network_security_config_and_release_does_not(self) -> None:
        """M2-50.2 (owner decision 7576210653 item 1, F2): the app process of a flow test uses the app APK's network security config,
        not the test APK's, and the Auth emulator speaks plain HTTP. Debug names it in the manifest, with no blanket cleartext flag;
        the file allows 10.0.2.2 alone; release's merged manifest has no config and no cleartext allowance, whatever debug adds."""
        rc, out = gradle(":app:processDebugManifest", ":app:processReleaseManifest", STAND_IN_FLAG)
        self.assertEqual(rc, 0, out)
        debug, release = merged_manifest("debug"), merged_manifest("release")
        self.assertEqual(debug.get(ANDROID_NS + "networkSecurityConfig"), "@xml/debug_network_security_config")
        self.assertIsNone(debug.get(ANDROID_NS + "usesCleartextTraffic"))
        for attribute in ("networkSecurityConfig", "usesCleartextTraffic"):
            self.assertIsNone(release.get(ANDROID_NS + attribute), attribute)
        config = ET.parse(ROOT / "app/src/debug/res/xml/debug_network_security_config.xml").getroot()
        self.assertEqual([c.tag for c in config], ["domain-config"])
        domain_config = config.find("domain-config")
        assert domain_config is not None
        self.assertEqual(domain_config.get("cleartextTrafficPermitted"), "true")
        self.assertEqual([((d.text or "").strip(), d.get("includeSubdomains")) for d in config.iter("domain")], [("10.0.2.2", "false")])


if __name__ == "__main__":
    unittest.main()
