"""Tests for scripts/startup_measure.py, part 3c (M2-43.1, #713): the offline set, base and head alternating, the table.

Run: python3 -I scripts/test_startup_measure_sets.py

Same fakes as test_startup_measure.py (fake adb, fake emulator suite on loopback); the device here also knows which APK is installed,
and airplane mode. P-RTT and phone mode are M2-43.4's.
"""

import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import startup_measure as sm  # noqa: E402  # justified: must follow the sys.path insert above
from test_startup_measure import PKG, Clock, FakeDevice, FakeSuite  # noqa: E402  # justified: shared fakes, after the sys.path insert

OFFSETS = {"base.apk": 0, "head.apk": -200}  # the head is 200 ms faster than the base in the fake


class AltDevice(FakeDevice):
    """Constant figures per installed APK."""

    def __init__(self, suite=None, fast_apks=(), keeps_marker_apks=(), airplane_refused=False, break_on_airplane=False, **kwargs):
        super().__init__(suite, **kwargs)
        self.installed = None
        self.installs = []
        self.starts_by_apk = []
        self.airplane = False
        self.airplane_calls = []
        self.fast_apks = set(fast_apks)
        self.failed_installs = set()
        self.break_on_airplane = break_on_airplane
        self.keeps_marker_apks = set(keeps_marker_apks)
        self.airplane_refused = airplane_refused
        self.extra_ms = 0  # added to every start's figures (a delayed network)
        self.fail_runs = {}  # apk -> set of per-apk run indexes without a Fully drawn line

    def __call__(self, args):
        joined = " ".join(args)
        if args[:1] == ["install"]:
            apk = args[-1]
            if apk in self.failed_installs:
                self.calls.append(list(args))
                return 1, "Failure"
            self.installed = apk
            self.installs.append(apk)
            self.owner_path = apk not in self.fast_apks
        if args[:1] == ["uninstall"]:  # the app's data goes with it
            self.screen, self.signed_in, self.fields = "welcome", False, {}
        if "airplane-mode" in joined:
            self.calls.append(list(args))
            self.airplane = args[-1] == "enable"
            self.airplane_calls.append(args[-1])
            if self.airplane_refused and args[-1] == "enable":
                self.airplane_calls[-1] = "enable"
                return 1, "Error: unknown command"
            if self.break_on_airplane and self.airplane:
                self.owner_path = False  # the fake app loses its home screen offline
            return 0, ""
        if "am start" in joined and "-W" in args:
            off = OFFSETS.get(self.installed, 0)
            self.drawn = [(500 + off + self.extra_ms, 800 + off + self.extra_ms)] * 50
            self.starts_by_apk.append(self.installed)
            index = self.starts_by_apk[:-1].count(self.installed)
            if index in self.fail_runs.get(self.installed, ()):
                self.missing.add(self.starts)
        if "am start" in joined and "-W" in args and self.installed in self.keeps_marker_apks:
            saved = {k: v for k, v in self.suite.docs.items() if "/removed/" in k}
            out = super().__call__(args)
            self.suite.docs.update(saved)  # shows home, but its marker work never ran
            return out
        return super().__call__(args)


class Env(unittest.TestCase):
    def setUp(self):
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        self.clock = Clock()

    def pair(self, device, apks=None, runs=4, name="P", **kwargs):
        apks = apks or {"base": "base.apk", "head": "head.apk"}
        return sm.measure_pair(sm.Adb(device), self.emu, apks, PKG, name, runs, self.clock.sleep, self.clock.time, **kwargs)


class Alternating(Env):
    def test_installs_alternate_base_head_after_the_first_run(self):
        device = AltDevice(self.suite)
        self.pair(device)
        self.assertEqual(device.installs[:1], ["base.apk"])  # the clean install of the set
        self.assertEqual(device.starts_by_apk, ["base.apk", "head.apk"] * 4)

    def test_every_apk_gets_its_own_figures(self):
        result = self.pair(AltDevice(self.suite))
        base, head = result["apks"]["base"], result["apks"]["head"]
        self.assertEqual(base["apk"], "base.apk")
        self.assertEqual(base["summary"]["fully_drawn_ms"], {"median": 800, "min": 800, "max": 800})
        self.assertEqual(head["summary"]["fully_drawn_ms"], {"median": 600, "min": 600, "max": 600})
        self.assertEqual(len(base["runs"]), 4)
        self.assertEqual(len(head["runs"]), 4)
        json.dumps(result)

    def test_the_owner_path_is_checked_for_the_head_as_well(self):
        with self.assertRaises(sm.SetFailed) as ctx:
            self.pair(AltDevice(self.suite, fast_apks=("head.apk",)))
        self.assertIn("head", str(ctx.exception))
        self.assertIn("owner path", str(ctx.exception))

    def test_a_head_that_shows_home_but_skips_the_marker_work_fails_the_set(self):
        device = AltDevice(self.suite, keeps_marker_apks=("head.apk",))
        with self.assertRaises(sm.SetFailed) as ctx:
            self.pair(device)
        self.assertIn("head", str(ctx.exception))
        self.assertIn("marker", str(ctx.exception))

    def test_a_base_that_skips_the_marker_work_fails_the_set_too(self):
        with self.assertRaises(sm.SetFailed) as ctx:
            self.pair(AltDevice(self.suite, keeps_marker_apks=("base.apk",)))
        self.assertIn("base", str(ctx.exception))

    def test_a_marker_reseeded_before_each_warm_up(self):
        self.pair(AltDevice(self.suite))
        puts = [p for method, p, _, _ in self.suite.requests if method == "PATCH" and "/removed/" in p]
        self.assertGreaterEqual(len(puts), 3)  # the set's own, then one per apk warm-up

    def test_a_failed_run_is_counted_for_its_apk_only(self):
        device = AltDevice(self.suite)
        device.fail_runs = {"head.apk": {2}}
        result = self.pair(device)
        self.assertEqual(result["apks"]["head"]["summary"]["failed_runs"], 1)
        self.assertEqual(result["apks"]["base"]["summary"]["failed_runs"], 0)

    def test_a_failed_install_of_the_second_apk_fails_the_set(self):
        device = AltDevice(self.suite)
        device.failed_installs = {"head.apk"}
        with self.assertRaises(sm.MeasureError) as ctx:
            self.pair(device)
        self.assertIn("install", str(ctx.exception))

    def test_one_apk_only_is_a_set_of_one(self):
        result = self.pair(AltDevice(self.suite), apks={"head": "head.apk"})
        self.assertEqual(list(result["apks"]), ["head"])


class UninstallRefused(AltDevice):
    """The app's data survives the uninstall, so the set starts on the home instead of the sign-in screen."""

    def __call__(self, args):
        if args[:1] == ["uninstall"]:
            self.screen = "home"
            return 1, "Failure [DELETE_FAILED_INTERNAL_ERROR]"
        return super().__call__(args)


# trace: M2-124
class FailureNames(Env):
    """A failed set names the set and the APK (#1204)."""

    def message(self, device, kind=sm.MeasureError, **kwargs):
        with self.assertRaises(kind) as ctx:
            self.pair(device, **kwargs)
        self.assertIs(type(ctx.exception), kind)  # the type decides what a caller does with it, so it is kept
        return str(ctx.exception)

    def test_a_sign_in_failure_names_the_set_the_apk_and_the_tags(self):
        message = self.message(UninstallRefused(self.suite))
        self.assertTrue(message.startswith("set P, base APK (base.apk): no node tagged 'signin_email_button'"), message)
        self.assertIn("tags on screen: home", message)

    def test_the_offline_set_is_named_o(self):
        message = self.message(UninstallRefused(self.suite), name="O", offline=True)
        self.assertTrue(message.startswith("set O, base APK (base.apk): "), message)
        self.assertEqual(message.count("set O"), 1)

    def test_a_refused_airplane_command_names_the_set_and_no_apk(self):
        device = AltDevice(self.suite, airplane_refused=True, cold_start_deletes=False)
        message = self.message(device, kind=sm.SetFailed, name="O", offline=True)
        self.assertTrue(message.startswith("set O: the airplane-mode command was refused"), message)
        self.assertNotIn("APK", message)

    def test_a_failed_install_of_the_second_apk_names_it(self):
        device = AltDevice(self.suite)
        device.failed_installs = {"head.apk"}
        message = self.message(device)
        self.assertTrue(message.startswith("set P, head APK (head.apk): adb install failed"), message)

    def test_a_failed_owner_path_keeps_its_type_and_shows_the_tags(self):
        message = self.message(AltDevice(self.suite, fast_apks=("head.apk",)), kind=sm.SetFailed)
        self.assertTrue(message.startswith("set P, head APK (head.apk): the run did not take the owner path"), message)
        self.assertIn("tags on screen: ", message)


class Offline(Env):
    def test_the_marker_is_not_checked_offline_so_the_same_device_passes_set_o(self):
        device = AltDevice(self.suite, keeps_marker_apks=("head.apk",), cold_start_deletes=False)
        result = self.pair(device, apks={"head": "head.apk"}, name="O", offline=True)
        self.assertEqual(result["apks"]["head"]["summary"]["counted_runs"], 3)

    def test_a_refused_airplane_command_fails_the_set_instead_of_measuring_online(self):
        device = AltDevice(self.suite, airplane_refused=True, cold_start_deletes=False)
        with self.assertRaises(sm.SetFailed) as ctx:
            self.pair(device, apks={"head": "head.apk"}, name="O", offline=True)
        self.assertIn("airplane", str(ctx.exception))
        self.assertIn("disable", device.airplane_calls)  # still put back
        self.assertEqual(device.starts_by_apk, [])  # no run was measured

    def test_airplane_mode_is_on_for_the_runs_and_off_after(self):
        device = AltDevice(self.suite, cold_start_deletes=False)  # offline, no cold start can delete the marker
        result = self.pair(device, apks={"head": "head.apk"}, name="O", offline=True)
        self.assertEqual(device.airplane_calls, ["enable", "disable"])
        self.assertFalse(device.airplane)
        self.assertEqual(result["set"], "O")
        self.assertEqual(result["apks"]["head"]["summary"]["counted_runs"], 3)

    def test_airplane_mode_is_off_again_when_the_set_fails(self):
        device = AltDevice(self.suite, break_on_airplane=True, cold_start_deletes=False)
        with self.assertRaises(sm.SetFailed):
            self.pair(device, apks={"head": "head.apk"}, name="O", offline=True)
        self.assertEqual(device.airplane_calls, ["enable", "disable"])
        self.assertFalse(device.airplane)

    def test_the_home_tag_is_still_required_offline(self):
        device = AltDevice(self.suite, fast_apks=("head.apk",), cold_start_deletes=False)
        with self.assertRaises(sm.SetFailed):
            self.pair(device, apks={"head": "head.apk"}, name="O", offline=True)

    def test_it_goes_offline_only_after_the_sign_in(self):
        device = AltDevice(self.suite, cold_start_deletes=False)
        self.pair(device, apks={"head": "head.apk"}, name="O", offline=True)
        first_enable = next(i for i, c in enumerate(device.calls) if "airplane-mode" in " ".join(c))
        sign_in_tap = max(i for i, c in enumerate(device.calls) if c[:3] == ["shell", "input", "tap"])
        self.assertGreater(first_enable, sign_in_tap - 1)
        self.assertTrue(any("input text" in " ".join(c) for c in device.calls[:first_enable]))


class Sets(Env):
    def run_sets(self, device, sets=("P", "O")):
        return sm.run_sets(sm.Adb(device), self.emu, {"base": "base.apk", "head": "head.apk"}, PKG, list(sets), 3, self.clock.sleep, self.clock.time)

    def names(self, result):
        return [s["set"] for s in result["sets"]]

    def test_the_offline_set_runs_and_airplane_mode_ends_off(self):
        device = AltDevice(self.suite)
        result = self.run_sets(device)
        self.assertEqual(self.names(result), ["P", "O"])
        self.assertFalse(device.airplane)

    def test_sets_run_in_the_order_given(self):
        result = self.run_sets(AltDevice(self.suite), sets=("O", "P"))
        self.assertEqual(self.names(result), ["O", "P"])


class Table(unittest.TestCase):
    def result(self):
        good = {
            "counted_runs": 9,
            "failed_runs": 0,
            "total_time_ms": {"median": 500, "min": 480, "max": 520},
            "fully_drawn_ms": {"median": 800, "min": 700, "max": 900},
        }
        none = {"counted_runs": 0, "failed_runs": 9, "total_time_ms": None, "fully_drawn_ms": None}
        bad = dict(good, failed_runs=2)
        return {
            "sets": [
                {"set": "P", "apks": {"base": {"apk": "b", "runs": [], "summary": good}, "head": {"apk": "h", "runs": [], "summary": bad}}},
                {"set": "O", "apks": {"head": {"apk": "h", "runs": [], "summary": none}}},
            ],
        }

    def test_one_row_per_set_and_apk_with_median_min_max_and_failures(self):
        lines = sm.markdown_table(self.result()).splitlines()
        self.assertTrue(lines[0].startswith("| Set | APK |"))
        self.assertTrue(lines[1].startswith("|---"))
        self.assertIn("| P | base | 800 | 700 | 900 | 500 | 480 | 520 | 0 |", lines)
        self.assertIn("| P | head | 800 | 700 | 900 | 500 | 480 | 520 | 2 |", lines)

    def test_a_set_without_figures_shows_n_a_and_its_failures(self):
        lines = sm.markdown_table(self.result()).splitlines()
        self.assertIn("| O | head | n/a | n/a | n/a | n/a | n/a | n/a | 9 |", lines)


class Cli(unittest.TestCase):
    def test_new_defaults(self):
        args = sm.parse_args(["--apk", "h.apk"])
        self.assertEqual(args.sets, ["P"])
        self.assertIsNone(args.base_apk)

    def test_sets_are_a_comma_list(self):
        self.assertEqual(sm.parse_args(["--apk", "h", "--sets", "O,P"]).sets, ["O", "P"])

    def test_a_repeated_set_is_refused(self):
        with self.assertRaises(SystemExit):
            sm.parse_args(["--apk", "h", "--sets", "P,P"])

    def test_an_unknown_set_is_refused(self):
        with self.assertRaises(SystemExit):
            sm.parse_args(["--apk", "h", "--sets", "P,X"])


class Entry(unittest.TestCase):
    def setUp(self):
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.clock = Clock()
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def main(self, device, *argv, printed=None):
        emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        fake_time = SimpleNamespace(sleep=self.clock.sleep, monotonic=self.clock.time)
        err = io.StringIO()
        with (
            mock.patch.object(sm, "subprocess_runner", lambda adb, serial: device),
            redirect_stdout(printed if printed is not None else io.StringIO()),
            mock.patch.object(sm, "Emulators", lambda *a, **k: emu),
            mock.patch.object(sm, "time", fake_time),
            redirect_stderr(err),
        ):
            code = sm.main(list(argv))
        return code, err.getvalue()

    def paths(self):
        return Path(self.tmp.name) / "figures.json", Path(self.tmp.name) / "table.md"

    def test_base_and_head_with_the_table_written(self):
        out, table = self.paths()
        argv = ["--apk", "head.apk", "--base-apk", "base.apk", "--sets", "P,O", "--runs", "3", "--out", str(out), "--table", str(table)]
        code, _ = self.main(AltDevice(self.suite), *argv)
        self.assertEqual(code, 0)
        data = json.loads(out.read_text())
        self.assertEqual([s["set"] for s in data["sets"]], ["P", "O"])
        self.assertEqual(list(data["sets"][0]["apks"]), ["base", "head"])
        text = table.read_text()
        self.assertIn("| P | base |", text)
        self.assertIn("| O | head |", text)

    def test_head_only_is_a_set_of_one_apk(self):
        out, _ = self.paths()
        code, _ = self.main(AltDevice(self.suite), "--apk", "head.apk", "--runs", "3", "--out", str(out))
        self.assertEqual(code, 0)
        self.assertEqual(list(json.loads(out.read_text())["sets"][0]["apks"]), ["head"])

    def test_a_failed_set_exits_1_and_writes_no_figures(self):
        out, table = self.paths()
        argv = ["--apk", "head.apk", "--base-apk", "base.apk", "--out", str(out), "--table", str(table)]
        code, err = self.main(AltDevice(self.suite, fast_apks=("head.apk",)), *argv)
        self.assertEqual(code, 1)
        self.assertIn("owner path", err)
        self.assertFalse(out.exists())
        self.assertFalse(table.exists())

    # trace: M2-126
    def test_a_good_run_prints_the_table_between_the_log_markers(self):
        out, table = self.paths()
        printed = io.StringIO()
        argv = ["--apk", "head.apk", "--runs", "3", "--out", str(out), "--table", str(table)]
        code, _ = self.main(AltDevice(self.suite), *argv, printed=printed)
        self.assertEqual(code, 0)
        self.assertEqual(printed.getvalue(), f"===== startup table begin =====\n{table.read_text()}===== startup table end =====\n")

    # trace: M2-126
    def test_the_table_is_printed_without_a_table_file(self):
        out, _ = self.paths()
        printed = io.StringIO()
        code, _ = self.main(AltDevice(self.suite), "--apk", "head.apk", "--runs", "3", "--out", str(out), printed=printed)
        self.assertEqual(code, 0)
        self.assertIn("===== startup table begin =====\n| Set | APK |", printed.getvalue())

    # trace: M2-126
    def test_a_failed_run_prints_no_table(self):
        out, table = self.paths()
        printed = io.StringIO()
        argv = ["--apk", "head.apk", "--base-apk", "base.apk", "--out", str(out), "--table", str(table)]
        code, _ = self.main(AltDevice(self.suite, fast_apks=("head.apk",)), *argv, printed=printed)
        self.assertEqual(code, 1)
        self.assertEqual(printed.getvalue(), "")


if __name__ == "__main__":
    unittest.main()
