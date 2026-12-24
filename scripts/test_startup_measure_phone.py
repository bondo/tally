"""Tests for scripts/startup_measure.py, part 3c-4 (M2-43.6, #713): phone mode, the owner's phone over adb.

Run: python3 -I scripts/test_startup_measure_phone.py

Same fakes as test_startup_measure.py (fake adb, fake emulator suite on loopback); the phone is signed in by hand, so the fake device
starts signed in and any install, uninstall, tap or typed text is a failure of the mode. Known limit: no home-tag check (the phone may
run a build without test tags), so a run on the wrong screen still counts if the Fully drawn line shows.
"""

import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from types import SimpleNamespace
from typing import Any
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import startup_measure as sm  # noqa: E402  # justified: must follow the sys.path insert above
from test_startup_measure import PKG, Clock, FakeDevice  # noqa: E402  # justified: shared fakes, after the sys.path insert


class PhoneDevice(FakeDevice):
    def __init__(self, **kwargs: Any) -> None:
        super().__init__(None, **kwargs)  # type: ignore[no-untyped-call]  # justified: test_startup_measure is not strict yet
        self.signed_in = True  # signed in by hand
        self.airplane_calls: list[str] = []
        self.airplane_refused = False

    def __call__(self, args: list[str]) -> tuple[int, str]:
        if "airplane-mode" in " ".join(args):
            self.calls.append(list(args))
            self.airplane_calls.append(args[-1])
            return (1, "Error: unknown command") if self.airplane_refused and args[-1] == "enable" else (0, "")
        result: tuple[int, str] = super().__call__(args)  # type: ignore[no-untyped-call]  # justified: test_startup_measure is not strict yet
        return result


class Phone(unittest.TestCase):
    def measure(self, device: PhoneDevice, sets: tuple[str, ...] = ("P", "O"), runs: int = 3) -> dict[str, Any]:
        clock = Clock()  # type: ignore[no-untyped-call]  # justified: test_startup_measure is not strict yet
        result: dict[str, Any] = sm.measure_phone(sm.Adb(device), PKG, list(sets), runs, clock.sleep, clock.time)  # type: ignore[no-untyped-call]  # justified: startup_measure is not strict yet
        return result

    def test_p_and_o_are_labelled_phone(self) -> None:
        result = self.measure(PhoneDevice())
        self.assertEqual([s["set"] for s in result["sets"]], ["P", "O"])
        for entry in result["sets"]:
            self.assertEqual(list(entry["apks"]), ["phone"])
            self.assertEqual(len(entry["apks"]["phone"]["runs"]), 3)
            self.assertEqual(entry["apks"]["phone"]["summary"]["counted_runs"], 2)
        self.assertEqual(result["dropped"], [])
        json.dumps(result)

    def test_nothing_is_installed_seeded_or_signed_in(self) -> None:
        device = PhoneDevice()
        self.measure(device)
        for call in device.calls:
            self.assertNotIn(call[0], ("install", "uninstall"))
            self.assertNotEqual(call[:3], ["shell", "input", "tap"])
            self.assertNotEqual(call[:3], ["shell", "input", "text"])
        self.assertEqual(device.starts, 6)

    def test_every_run_is_a_cold_start_with_compiled_code_reset(self) -> None:
        device = PhoneDevice()
        self.measure(device, sets=("P",))
        stops = [c for c in device.calls if c[:3] == ["shell", "am", "force-stop"]]
        resets = [c for c in device.calls if c[:4] == ["shell", "cmd", "package", "compile"]]
        self.assertEqual((len(stops), len(resets)), (3, 3))

    def test_airplane_mode_is_on_for_o_only_and_off_after(self) -> None:
        device = PhoneDevice()
        self.measure(device)
        self.assertEqual(device.airplane_calls, ["enable", "disable"])

    def test_o_runs_last_whatever_the_order_given(self) -> None:
        device = PhoneDevice()
        result = self.measure(device, sets=("O", "P"))
        self.assertEqual([s["set"] for s in result["sets"]], ["P", "O"])
        back_online = next(i for i, c in enumerate(device.calls) if "airplane-mode" in c and c[-1] != "enable")
        starts_after = [c for c in device.calls[back_online:] if "-W" in c]
        self.assertEqual(starts_after, [])  # nothing starts after airplane mode goes off: P's runs are all before it

    def test_p_alone_never_touches_airplane_mode(self) -> None:
        device = PhoneDevice()
        self.measure(device, sets=("P",))
        self.assertEqual(device.airplane_calls, [])

    def test_a_refused_airplane_command_fails_o_and_is_put_back(self) -> None:
        device = PhoneDevice()
        device.airplane_refused = True
        with self.assertRaises(sm.SetFailed):
            self.measure(device)
        self.assertEqual(device.airplane_calls[-1], "disable")

    def test_airplane_mode_goes_back_after_an_o_set_with_failed_runs(self) -> None:
        device = PhoneDevice(fully_drawn_missing_at=(1, 2))
        result = self.measure(device, sets=("O",))
        self.assertEqual(device.airplane_calls, ["enable", "disable"])
        self.assertGreater(result["sets"][0]["apks"]["phone"]["summary"]["failed_runs"], 0)

    def test_a_failed_run_is_counted_never_dropped(self) -> None:
        device = PhoneDevice(fully_drawn_missing_at=(2,))
        result = self.measure(device, sets=("P",))
        self.assertEqual(result["sets"][0]["apks"]["phone"]["summary"]["failed_runs"], 1)

    def test_p_rtt_is_not_a_phone_set(self) -> None:
        with self.assertRaises(sm.MeasureError):
            self.measure(PhoneDevice(), sets=("P-RTT",))

    def test_a_refused_set_runs_nothing(self) -> None:
        device = PhoneDevice()
        with self.assertRaises(sm.MeasureError):
            self.measure(device, sets=("P", "P-RTT"))
        self.assertEqual(device.calls, [])

    def test_no_home_tag_check_a_phone_without_test_tags_still_measures(self) -> None:
        device = PhoneDevice(owner_path=False)  # the fake's dump would show no home tag
        result = self.measure(device, sets=("P",))
        self.assertEqual(result["sets"][0]["apks"]["phone"]["summary"]["failed_runs"], 0)
        self.assertFalse(any("uiautomator" in " ".join(c) for c in device.calls))

    def test_the_table_has_the_phone_label(self) -> None:
        text = sm.markdown_table(self.measure(PhoneDevice()))  # type: ignore[no-untyped-call]  # justified: startup_measure is not strict yet
        self.assertIn("| P | phone |", text)
        self.assertIn("| O | phone |", text)


class Cli(unittest.TestCase):
    def refused(self, *argv: str) -> None:
        with self.assertRaises(SystemExit), redirect_stderr(io.StringIO()):
            sm.parse_args(list(argv))  # type: ignore[no-untyped-call]  # justified: startup_measure is not strict yet

    def test_phone_mode_takes_no_apk(self) -> None:
        args = sm.parse_args(["--phone"])  # type: ignore[no-untyped-call]  # justified: startup_measure is not strict yet
        self.assertTrue(args.phone)
        self.assertEqual(args.sets, ["P"])
        self.refused("--phone", "--apk", "h")
        self.refused("--phone", "--base-apk", "b")

    def test_phone_mode_takes_p_and_o(self) -> None:
        self.assertEqual(sm.parse_args(["--phone", "--sets", "P,O"]).sets, ["P", "O"])  # type: ignore[no-untyped-call]  # justified: startup_measure is not strict yet

    def test_p_rtt_is_refused_with_phone(self) -> None:
        self.refused("--phone", "--sets", "P,P-RTT")
        self.refused("--phone", "--sets", "P-RTT")

    def test_the_proxy_ports_are_refused_with_phone(self) -> None:
        self.refused("--phone", "--proxy-auth-port", "9199", "--proxy-firestore-port", "9180")

    def test_an_apk_is_required_without_phone(self) -> None:
        self.refused("--sets", "P")

    def test_phone_is_off_by_default(self) -> None:
        self.assertFalse(sm.parse_args(["--apk", "h"]).phone)  # type: ignore[no-untyped-call]  # justified: startup_measure is not strict yet


class Entry(unittest.TestCase):
    def setUp(self) -> None:
        self.clock = Clock()  # type: ignore[no-untyped-call]  # justified: test_startup_measure is not strict yet
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def main(self, device: PhoneDevice, *argv: str) -> tuple[int, str]:
        fake_time = SimpleNamespace(sleep=self.clock.sleep, monotonic=self.clock.time)
        err = io.StringIO()
        no_suite = mock.Mock(side_effect=AssertionError("phone mode builds no emulator client"))
        with (
            mock.patch.object(sm, "subprocess_runner", lambda adb, serial: device),
            redirect_stdout(io.StringIO()),
            mock.patch.object(sm, "Emulators", no_suite),
            mock.patch.object(sm, "time", fake_time),
            redirect_stderr(err),
        ):
            code = sm.main(list(argv))  # type: ignore[no-untyped-call]  # justified: startup_measure is not strict yet
        return code, err.getvalue()

    def paths(self) -> tuple[Path, Path]:
        return Path(self.tmp.name) / "figures.json", Path(self.tmp.name) / "table.md"

    def test_phone_mode_measures_without_an_emulator_suite_or_an_apk(self) -> None:
        out, table = self.paths()
        device = PhoneDevice()
        code, _ = self.main(device, "--phone", "--sets", "P,O", "--runs", "3", "--out", str(out), "--table", str(table))
        self.assertEqual(code, 0)
        data = json.loads(out.read_text())
        self.assertEqual([list(s["apks"]) for s in data["sets"]], [["phone"], ["phone"]])
        self.assertIn("| P | phone |", table.read_text())
        self.assertFalse(any(c[0] in ("install", "uninstall") for c in device.calls))

    def test_a_refused_airplane_command_exits_1_and_writes_no_figures(self) -> None:
        out, table = self.paths()
        device = PhoneDevice()
        device.airplane_refused = True
        code, err = self.main(device, "--phone", "--sets", "P,O", "--runs", "3", "--out", str(out), "--table", str(table))
        self.assertEqual(code, 1)
        self.assertIn("airplane", err)
        self.assertEqual(device.airplane_calls[-1], "disable")
        self.assertFalse(out.exists())
        self.assertFalse(table.exists())


if __name__ == "__main__":
    unittest.main()
