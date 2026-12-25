"""Release build inputs of the Play workflow (M6-01, owner decision 7436548042; docs/PLAN.md Distribution and M6).

Run: python3 -I scripts/test_release_build_gate.py   (a slow Gradle self-test, scripts/ci_scope.py SELFTESTS)
(a) :app's versionCode is -Ptally.versionCode when given: a whole number from 1 to 2100000000 (Play's maximum), written as plain
    digits; anything else fails the build with a message naming the property. Without the property it stays 1.
    The version name is "0.0.1 (<versionCode>)" so Android's app info shows the installed Play build ("0.0.1 (1)" locally).
(b) Release is signed with the upload key only when both TALLY_UPLOAD_KEYSTORE (an absolute path to a PKCS12 file outside the
    checkout) and TALLY_UPLOAD_KEYSTORE_PASSWORD are set (non-empty), with the alias tally-upload from the build file; one of the
    two alone fails the build without printing the password; :app:checkUploadKey opens the key before any release work (a wrong
    alias or password fails there, not after R8); neither keeps release unsigned (M1-33's release-smoke job checks the
    unsigned APK). :app:bundleRelease still refuses the demo-tally stand-in (M1-30). The key is a throwaway made here at run time.
"""

import os
import re
import shutil
import subprocess
import tempfile
import time
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
KEYSTORE = "TALLY_UPLOAD_KEYSTORE"
PASSWORD = "TALLY_UPLOAD_KEYSTORE_PASSWORD"
ALIAS = "tally-upload"
STAND_IN_FLAG = "-Ptally.allowStandInRelease=true"
REFUSE = ":app:refuseGoogleServicesStandInRelease"
CHECK_KEY = ":app:checkUploadKey"  # opens the key before any release work, where AGP's validateSigning only sees the file
MANIFESTS = ROOT / "app/build/intermediates/merged_manifests/release"  # AGP's path; a move fails the len == 1 check loudly
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
# PR 607 R1-01: one warm daemon for every build of this test; about 25 cold --no-daemon configurations took 8 minutes of CI's static
# job, which has no time left. --daemon wins over CI's GRADLE_OPTS=-Dorg.gradle.daemon=false; each build still gets its own -P values
# and environment (the configuration cache tracks both), and the daemon stops itself a minute after the last build.
DAEMON = ("--daemon", "-Dorg.gradle.daemon.idletimeout=60000")


def real_config() -> bool:
    return (ROOT / "app/google-services.json").is_file() or any((ROOT / "app/src").glob("*/google-services.json"))


def gradle(*args: str, env: dict[str, str] | None = None) -> tuple[int, str]:
    """Runs Gradle with neither upload variable from the caller's environment, plus `env`."""
    base = {k: v for k, v in os.environ.items() if k not in (KEYSTORE, PASSWORD)}
    cmd = [str(ROOT / "gradlew"), "-q", "--console=plain", *DAEMON, *args]
    for attempt in range(5):
        r = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, env={**base, **(env or {})})
        out = r.stdout + r.stderr
        # Retry only Maven/Gradle 429 (rate limit) so a throttled download is not read as a test failure.
        if "429" in out and "Too Many Requests" in out and attempt < 4:
            time.sleep(10 * (attempt + 1))
            continue
        return r.returncode, out
    raise AssertionError("unreachable")


def planned(*args: str, env: dict[str, str] | None = None) -> str:
    rc, out = gradle(*args, "--dry-run", env=env)
    assert rc == 0, f"dry run of {args} failed:\n{out}"
    return out


def keytool(*args: str) -> str:
    r = subprocess.run(["keytool", *args], capture_output=True, text=True)
    assert r.returncode == 0, r.stdout + r.stderr
    return r.stdout


def sha256(keytool_out: str) -> str:
    m = re.search(r"SHA256:\s*([0-9A-F:]{95})", keytool_out)
    assert m, keytool_out
    return m.group(1)


class VersionCode(unittest.TestCase):
    def manifest_attribute(self, attribute: str, *args: str) -> str | None:
        shutil.rmtree(MANIFESTS, ignore_errors=True)
        rc, out = gradle(":app:processReleaseManifest", *args)
        self.assertEqual(rc, 0, out)
        manifests = list(MANIFESTS.rglob("AndroidManifest.xml"))
        self.assertEqual(len(manifests), 1, manifests)
        return ET.parse(manifests[0]).getroot().get(ANDROID_NS + attribute)

    def manifest_version_code(self, *args: str) -> str | None:
        return self.manifest_attribute("versionCode", *args)

    def manifest_version_name(self, *args: str) -> str | None:
        return self.manifest_attribute("versionName", *args)

    def test_version_name_carries_the_version_code_so_app_info_shows_the_play_build(self) -> None:
        for value in ("68", "2100000000"):
            self.assertEqual(self.manifest_version_name(f"-Ptally.versionCode={value}"), f"0.0.1 ({value})")

    def test_version_name_without_the_property_shows_the_default_code_1(self) -> None:
        self.assertEqual(self.manifest_version_name(), "0.0.1 (1)")

    def test_version_name_is_not_the_bare_fixed_version(self) -> None:
        self.assertNotEqual(self.manifest_version_name("-Ptally.versionCode=5"), "0.0.1")

    def test_without_the_property_it_stays_1(self) -> None:
        self.assertEqual(self.manifest_version_code(), "1")

    def test_a_valid_value_is_the_version_code_up_to_plays_maximum(self) -> None:
        for value in ("7", "2100000000"):
            self.assertEqual(self.manifest_version_code(f"-Ptally.versionCode={value}"), value)

    def test_any_other_value_fails_the_build_with_a_clear_message(self) -> None:
        for value in ("", "0", "-5", "+5", " 5", "2100000001", "99999999999999999999", "abc", "1.5", "07"):
            with self.subTest(value=value):
                rc, out = gradle("help", f"-Ptally.versionCode={value}")
                self.assertNotEqual(rc, 0, out)
                self.assertIn("-Ptally.versionCode", out)
                self.assertIn(f'"{value}"', out)
                self.assertIn("2100000000", out)


class UploadSigning(unittest.TestCase):
    tmp: Path
    password: str
    keystore: Path
    other_alias: Path
    garbage: Path

    @classmethod
    def setUpClass(cls) -> None:
        cls.tmp = Path(tempfile.mkdtemp(prefix="tally-upload-key-"))  # outside the checkout, like the CI runner's temp dir
        cls.password = "throwaway-test-password"
        cls.keystore = cls.make_key(ALIAS, "upload.p12")
        cls.other_alias = cls.make_key("not-tally-upload", "other-alias.p12")
        cls.garbage = cls.tmp / "garbage.p12"
        cls.garbage.write_bytes(b"not a PKCS12 file")

    @classmethod
    def tearDownClass(cls) -> None:
        shutil.rmtree(cls.tmp, ignore_errors=True)

    @classmethod
    def make_key(cls, alias: str, name: str) -> Path:
        path = cls.tmp / name
        keytool(
            "-genkeypair",
            "-storetype",
            "PKCS12",
            "-keystore",
            str(path),
            "-storepass",
            cls.password,
            "-alias",
            alias,
            "-keyalg",
            "RSA",
            "-keysize",
            "2048",
            "-validity",
            "2",
            "-dname",
            "CN=Tally throwaway test key",
        )
        return path

    def env(self, keystore: Path | str | None = None, password: str | None = None) -> dict[str, str]:
        return {KEYSTORE: str(keystore or self.keystore), PASSWORD: password or self.password}

    def assert_fails(self, env: dict[str, str], *needles: str) -> str:
        rc, out = gradle("help", env=env)
        self.assertNotEqual(rc, 0, out)
        for needle in needles:
            self.assertIn(needle, out)
        return out

    def test_only_one_of_the_two_fails_the_build_and_never_prints_the_password(self) -> None:
        # The exact "<name> is not set": the message names both variables, so a bare name would match either (PR 607 S3-01).
        out = self.assert_fails({KEYSTORE: str(self.keystore)}, f"{PASSWORD} is not set", "both")
        self.assertNotIn(self.password, out)
        out = self.assert_fails({PASSWORD: self.password}, f"{KEYSTORE} is not set", "both")
        self.assertNotIn(self.password, out)
        out = self.assert_fails({KEYSTORE: str(self.keystore), PASSWORD: ""}, f"{PASSWORD} is not set", "both")
        self.assertNotIn(self.password, out)
        out = self.assert_fails({KEYSTORE: "", PASSWORD: self.password}, f"{KEYSTORE} is not set", "both")
        self.assertNotIn(self.password, out)

    def test_a_keystore_inside_the_checkout_a_relative_path_or_a_missing_file_fails(self) -> None:
        self.assert_fails(self.env(keystore=ROOT / "build/upload.p12"), "outside the checkout")
        self.assert_fails(self.env(keystore="upload.p12"), "absolute path")
        self.assert_fails(self.env(keystore=self.tmp / "missing.p12"), "missing.p12")

    def test_neither_or_both_empty_keeps_release_unsigned(self) -> None:
        for env in (None, {KEYSTORE: "", PASSWORD: ""}):
            self.assertNotIn(CHECK_KEY, planned(":app:bundleRelease", ":app:assembleRelease", env=env), env)

    def test_with_both_set_release_is_signed_and_the_stand_in_is_still_refused(self) -> None:
        out = planned(":app:bundleRelease", ":app:assembleRelease", env=self.env())
        self.assertIn(CHECK_KEY, out)
        if not real_config():
            self.assertIn(REFUSE, out)

    def test_the_alias_is_tally_upload_and_the_password_must_open_the_key(self) -> None:
        rc, out = gradle(CHECK_KEY, env=self.env())
        self.assertEqual(rc, 0, out)
        rc, out = gradle(CHECK_KEY, env=self.env(keystore=self.other_alias))
        self.assertNotEqual(rc, 0, out)
        self.assertIn(f"no key with the alias {ALIAS}", out)
        rc, out = gradle(CHECK_KEY, env=self.env(password="not-the-password"))
        self.assertNotEqual(rc, 0, out)
        self.assertIn("cannot open", out)
        self.assertNotIn("not-the-password", out)
        rc, out = gradle(CHECK_KEY, env=self.env(keystore=self.garbage))
        self.assertNotEqual(rc, 0, out)
        self.assertIn("cannot open", out)
        self.assertNotIn(self.password, out)

    def test_the_bundle_is_signed_with_the_upload_key(self) -> None:
        bundle = ROOT / "app/build/outputs/bundle/release/app-release.aab"
        bundle.unlink(missing_ok=True)
        # Never leave a bundle signed with a key that is deleted next: MO-O11 uploads the first AAB by hand.
        self.addCleanup(bundle.unlink, missing_ok=True)
        flags = () if real_config() else (STAND_IN_FLAG,)
        rc, out = gradle(":app:bundleRelease", *flags, env=self.env())
        self.assertEqual(rc, 0, out)
        expected = sha256(keytool("-list", "-v", "-storetype", "PKCS12", "-keystore", str(self.keystore), "-storepass", self.password))
        self.assertEqual(sha256(keytool("-printcert", "-jarfile", str(bundle))), expected)


if __name__ == "__main__":
    unittest.main()
