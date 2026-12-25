"""Tests for scripts/startup_upgrade.py (M2-61, #772 F14): install the head over the previous version and stay signed in.

Run: python3 -I scripts/test_startup_upgrade.py. Same fakes as test_startup_measure.py; the fake device keeps its session over `install -r`
unless a test says it does not.
"""

import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import startup_upgrade as su  # noqa: E402  # justified: must follow the sys.path insert above
from startup_measure import Adb, Emulators  # noqa: E402  # justified: shared with the measurement, after the sys.path insert
from test_startup_measure import PKG, Clock, FakeDevice, FakeSuite, node  # noqa: E402  # justified: shared fakes, after the sys.path insert

NAME = "Benchmark home"
FATAL = f"12-01 10:00:00.000 1 1 E AndroidRuntime: FATAL EXCEPTION: main\n12-01 10:00:00.000 1 1 E AndroidRuntime: Process: {PKG}, PID: 4242\n"


class UpgradeDevice(FakeDevice):
    """A device whose install replaces the app and keeps its session (unless told not to), with a household screen behind the icon."""

    def __init__(
        self,
        suite: FakeSuite,
        codes: dict[str, int] | None = None,
        keep_session: bool = True,
        install_refusal: str | None = None,
        crash_after_upgrade: str | None = None,
        name_shown: bool = True,
        never_draws: bool = False,
    ) -> None:
        super().__init__(suite)  # type: ignore[no-untyped-call]  # justified: the fakes of test_startup_measure are not strict yet (RA2)
        self.codes = codes or {"base.apk": 1, "head.apk": 2}
        self.keep_session = keep_session
        self.install_refusal = install_refusal
        self.crash_after_upgrade = crash_after_upgrade
        self.name_shown = name_shown
        self.never_draws = never_draws
        self.installed: str | None = None
        self.installs: list[str] = []
        self.upgraded = False

    def __call__(self, args: list[str]) -> tuple[int, str]:
        joined = " ".join(args)
        if args[:1] == ["uninstall"]:
            self.calls.append(list(args))
            self.installed, self.signed_in, self.screen = None, False, "welcome"
            return 0, "Success"
        if args[:1] == ["install"]:
            self.calls.append(list(args))
            apk = Path(args[-1]).name
            if self.installed is not None and self.install_refusal and apk == "head.apk":
                return 1, f"adb: failed to install {apk}: {self.install_refusal}"
            self.installs.append(apk)
            self.upgraded = self.installed is not None
            self.installed = apk
            if self.upgraded and not self.keep_session:
                self.signed_in = False
            return 0, "Success"
        if "dumpsys package" in joined:
            self.calls.append(list(args))
            return 0, f"    versionCode={self.codes.get(self.installed or '', 0)} minSdk=24 targetSdk=37\n"
        if "am start" in joined and "-W" not in args and self.upgraded:
            self.calls.append(list(args))
            self.screen = "home" if self.signed_in else "welcome"
            return 0, ""
        if "uiautomator dump" in joined and self.screen in ("home", "household") and self.upgraded:
            self.calls.append(list(args))
            if self.never_draws:
                return 0, "<?xml version='1.0'?><hierarchy></hierarchy>"
            body = node("home", 810) + '<node content-desc="Household" bounds="[900,0][950,50]" />'  # type: ignore[no-untyped-call]  # justified: the fakes of test_startup_measure are not strict yet (RA2)
            if self.screen == "household" and self.name_shown:
                body += f'<node text="{NAME}" bounds="[10,10][60,60]" />'
            return 0, f"<?xml version='1.0'?><hierarchy>{body}</hierarchy>"
        if "input tap" in joined and self.screen == "home" and int(args[-2]) >= 900:
            self.calls.append(list(args))
            self.screen = "household"
            return 0, ""
        if "logcat -d" in joined and self.upgraded and self.crash_after_upgrade:
            self.calls.append(list(args))
            return 0, self.crash_after_upgrade
        answer: tuple[int, str] = super().__call__(args)  # type: ignore[no-untyped-call]  # justified: the fakes of test_startup_measure are not strict yet (RA2)
        return answer


class Upgrade(unittest.TestCase):
    # trace: M2-61
    def setUp(self) -> None:
        self.suite = FakeSuite()  # type: ignore[no-untyped-call]  # justified: the fakes of test_startup_measure are not strict yet (RA2)
        self.addCleanup(self.suite.close)
        self.emulators = Emulators(self.suite.url, self.suite.url, "demo-tally")  # type: ignore[no-untyped-call]  # justified: startup_measure is not strict yet (RA2)
        self.clock = Clock()  # type: ignore[no-untyped-call]  # justified: the fakes of test_startup_measure are not strict yet (RA2)

    def upgrade(self, device: UpgradeDevice, base_rev: str = "aaa", head_rev: str = "bbb") -> dict[str, Any]:
        return su.run_upgrade(Adb(device), self.emulators, "/x/base.apk", "/x/head.apk", PKG, base_rev, head_rev, self.clock.sleep, self.clock.time)  # type: ignore[no-untyped-call]  # justified: startup_measure and its test are not strict yet (RA2)

    def test_the_head_installed_over_the_base_stays_signed_in_on_the_home_with_the_household_name(self) -> None:
        device = UpgradeDevice(self.suite)
        result = self.upgrade(device)
        self.assertEqual(result["status"], "pass")
        self.assertFalse(result["same_commit"])
        self.assertEqual(device.installs, ["base.apk", "head.apk"])
        self.assertIn(["install", "-r", "-g", "/x/head.apk"], device.calls)  # over the base, never an uninstall in between
        self.assertEqual([c for c in device.calls if c[:1] == ["uninstall"]], [["uninstall", PKG]])  # once, before the base
        self.assertEqual(len(self.suite.users), 1)  # one seeded user, signed in once, on the base
        text = su.markdown(result)
        self.assertTrue(all(part in text for part in ("aaa", "bbb", "pass")) and "same commit" not in text)

    def test_the_head_on_the_sign_in_screen_fails(self) -> None:
        with self.assertRaisesRegex(su.UpgradeFailed, "sign-in"):
            self.upgrade(UpgradeDevice(self.suite, keep_session=False))

    def test_a_crash_after_the_upgrade_fails(self) -> None:
        with self.assertRaisesRegex(su.UpgradeFailed, "FATAL EXCEPTION"):
            self.upgrade(UpgradeDevice(self.suite, crash_after_upgrade=FATAL))

    def test_a_crash_of_another_package_is_not_ours(self) -> None:
        for other in ("com.other.app", PKG + ".sync"):  # a process of ours only by its exact name
            log = FATAL.replace(PKG, other)
            self.assertEqual(self.upgrade(UpgradeDevice(self.suite, crash_after_upgrade=log))["status"], "pass")

    def test_a_household_name_that_is_not_shown_fails(self) -> None:
        with self.assertRaisesRegex(su.UpgradeFailed, "household name"):
            self.upgrade(UpgradeDevice(self.suite, name_shown=False))

    def test_no_home_and_no_sign_in_within_30_s_fails(self) -> None:
        with self.assertRaisesRegex(su.UpgradeFailed, "within 30 s"):
            self.upgrade(UpgradeDevice(self.suite, never_draws=True))
        self.assertGreaterEqual(self.clock.now, 30)

    def test_a_refused_install_of_the_head_is_a_setup_error_never_a_pass(self) -> None:
        device = UpgradeDevice(self.suite, install_refusal="INSTALL_FAILED_VERSION_DOWNGRADE")
        with self.assertRaises(su.SetupError) as raised:
            self.upgrade(device)
        self.assertNotIsInstance(raised.exception, su.UpgradeFailed)
        self.assertIn("VERSION_DOWNGRADE", str(raised.exception))

    def test_a_version_code_not_above_the_base_is_a_setup_error(self) -> None:
        with self.assertRaisesRegex(su.SetupError, "version code"):
            self.upgrade(UpgradeDevice(self.suite, codes={"base.apk": 2, "head.apk": 2}))
        with self.assertRaisesRegex(su.SetupError, "version code"):
            self.upgrade(UpgradeDevice(self.suite, codes={"base.apk": 3, "head.apk": 2}))

    def test_a_base_that_never_reaches_the_home_is_a_setup_error(self) -> None:
        device = UpgradeDevice(self.suite)
        device.typed_ok = False  # the sign-in is rejected on the base
        with self.assertRaises(su.SetupError):
            self.upgrade(device)
        self.assertEqual(device.installs, ["base.apk"])  # the head is never installed on a base that was not signed in

    def test_base_and_head_the_same_commit_runs_and_says_so(self) -> None:
        result = self.upgrade(UpgradeDevice(self.suite), base_rev="abc", head_rev="abc")
        self.assertEqual(result["status"], "pass")
        self.assertTrue(result["same_commit"])
        self.assertIn("same commit", su.markdown(result))

    def test_the_same_commit_may_keep_its_version_code_but_a_different_one_may_not(self) -> None:
        same = UpgradeDevice(self.suite, codes={"base.apk": 2, "head.apk": 2})
        self.assertEqual(self.upgrade(same, base_rev="abc", head_rev="abc")["status"], "pass")


class Cli(unittest.TestCase):
    # trace: M2-61
    def run_main(self, argv: list[str], device: UpgradeDevice) -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = su.main(argv, adb=Adb(device), clock=Clock())  # type: ignore[no-untyped-call]  # justified: startup_measure and its test are not strict yet (RA2)
        return code, out.getvalue(), err.getvalue()

    def argv(self, suite: FakeSuite, tmp: str, *extra: str) -> list[str]:
        return [
            "--apk",
            "/x/head.apk",
            "--base-apk",
            "/x/base.apk",
            "--base-rev",
            "aaa",
            "--head-rev",
            "bbb",
            "--auth-url",
            suite.url,
            "--firestore-url",
            suite.url,
            "--out",
            f"{tmp}/up.json",
            "--table",
            f"{tmp}/up.md",
            *extra,
        ]

    def test_exit_codes_and_files(self) -> None:
        suite = FakeSuite()  # type: ignore[no-untyped-call]  # justified: the fakes of test_startup_measure are not strict yet (RA2)
        self.addCleanup(suite.close)
        with tempfile.TemporaryDirectory() as tmp:
            code, _, _ = self.run_main(self.argv(suite, tmp), UpgradeDevice(suite))
            self.assertEqual(code, 0)
            self.assertEqual(json.loads(Path(tmp, "up.json").read_text())["status"], "pass")
            self.assertIn("pass", Path(tmp, "up.md").read_text())
            code, _, err = self.run_main(self.argv(suite, tmp), UpgradeDevice(suite, keep_session=False))
            self.assertEqual((code, "sign-in" in err), (1, True))
            self.assertEqual(json.loads(Path(tmp, "up.json").read_text())["status"], "fail")  # a failure is recorded, not only printed
            code, _, err = self.run_main(self.argv(suite, tmp), UpgradeDevice(suite, install_refusal="INSTALL_FAILED_VERSION_DOWNGRADE"))
            self.assertEqual(code, 2)
            self.assertNotIn("pass", Path(tmp, "up.md").read_text().lower().replace("pass-through", ""))  # a setup error leaves no pass behind

    # trace: M2-126
    def test_a_pass_prints_the_result_between_the_log_markers_and_a_failure_prints_none(self) -> None:
        suite = FakeSuite()  # type: ignore[no-untyped-call]  # justified: the fakes of test_startup_measure are not strict yet (RA2)
        self.addCleanup(suite.close)
        with tempfile.TemporaryDirectory() as tmp:
            code, out, _ = self.run_main(self.argv(suite, tmp), UpgradeDevice(suite))
            self.assertEqual(code, 0)
            self.assertEqual(out, f"===== upgrade result begin =====\n{Path(tmp, 'up.md').read_text()}===== upgrade result end =====\n")
            for expected, device in ((1, UpgradeDevice(suite, keep_session=False)), (2, UpgradeDevice(suite, install_refusal="NO"))):
                code, out, _ = self.run_main(self.argv(suite, tmp), device)
                self.assertEqual((code, out), (expected, ""))

    # trace: M2-126
    def test_without_out_stdout_is_the_json_alone_and_without_table_the_result_is_still_printed(self) -> None:
        suite = FakeSuite()  # type: ignore[no-untyped-call]  # justified: the fakes of test_startup_measure are not strict yet (RA2)
        self.addCleanup(suite.close)
        with tempfile.TemporaryDirectory() as tmp:
            argv = self.argv(suite, tmp)
            without_out, without_table = argv[: argv.index("--out")], argv[: argv.index("--table")]
            code, out, _ = self.run_main([*without_out, "--table", f"{tmp}/up.md"], UpgradeDevice(suite))
            self.assertEqual((code, json.loads(out)["status"]), (0, "pass"))
            code, out, _ = self.run_main(without_table, UpgradeDevice(suite))
            self.assertEqual(code, 0)
            self.assertRegex(out, r"\A===== upgrade result begin =====\nUpgrade over .*: pass .*\n===== upgrade result end =====\n\Z")

    def test_arguments(self) -> None:
        suite = FakeSuite()  # type: ignore[no-untyped-call]  # justified: the fakes of test_startup_measure are not strict yet (RA2)
        self.addCleanup(suite.close)
        base = ["--apk", "/x/head.apk", "--base-apk", "/x/base.apk", "--base-rev", "a", "--head-rev", "b"]
        for bad in (
            base[2:],
            base[:2] + base[4:],
            base[:-2],
            [*base, "--proxy-auth-port", "19099"],
            [*base, "--proxy-auth-port", "9099", "--proxy-firestore-port", "18080", "--auth-url", "http://127.0.0.1:9099"],
        ):
            with self.subTest(bad=bad), redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                su.parse_args(bad)


if __name__ == "__main__":
    unittest.main()
