"""Tests for scripts/startup_measure.py, part 3c-2 (M2-43.4, #713): set P-RTT with the emulator delay, and the delay check.

Run: python3 -I scripts/test_startup_measure_prtt.py

Same fakes as test_startup_measure.py and test_startup_measure_sets.py (fake adb, fake emulator suite on loopback); the device here also
knows `adb emu network delay` and adds the delay to Fully drawn only when the delay would reach the traffic. The delaying proxy is
M2-43.5's and phone mode M2-43.6's.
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
from test_startup_measure import PKG, Clock, FakeSuite  # noqa: E402  # justified: shared fakes, after the sys.path insert
from test_startup_measure_sets import AltDevice, Env  # noqa: E402  # justified: shared fakes, after the sys.path insert

APKS = {"base": "base.apk", "head": "head.apk"}


class PrttDevice(AltDevice):
    """`emu`: works (the delay reaches the traffic), refused (non-zero exit), ko (exit 0, `KO:` text) or ignored (accepted, no effect)."""

    def __init__(self, suite=None, emu="works", reads=2, silent_when_delayed=False, broken_when_delayed=False, **kwargs):
        super().__init__(suite, **kwargs)
        self.silent_when_delayed = silent_when_delayed  # no Fully drawn line while delayed
        self.broken_when_delayed = broken_when_delayed  # the app loses its home screen while delayed
        self.emu = emu
        self.emu_ms = 0
        self.emu_calls = []
        self.reads = reads  # sequential round trips of the fake app

    def __call__(self, args):
        if args[:2] == ["emu", "network"]:
            self.calls.append(list(args))
            self.emu_calls.append(args[-1])
            if args[-1] == "none":
                self.emu_ms = 0
                return 0, "OK"
            if self.emu == "refused":
                return 1, "adb: no emulators found"
            if self.emu == "ko":
                return 0, "KO: unknown command"
            self.emu_ms = int(args[-1])
            return 0, "OK"
        delay = self.emu_ms if self.emu == "works" else 0
        self.extra_ms = delay * self.reads
        if delay and self.silent_when_delayed and "logcat -d" in " ".join(args):
            return 0, ""
        if delay and self.broken_when_delayed:
            self.owner_path = False
        return super().__call__(args)


class EmuDelay(unittest.TestCase):
    def test_the_delay_is_set_for_the_body_and_reset_to_none_after(self):
        device = PrttDevice()
        with sm.emu_delay(sm.Adb(device), 100):
            self.assertEqual(device.emu_ms, 100)
        self.assertEqual(device.emu_calls, ["100", "none"])
        self.assertEqual(device.calls[0], ["emu", "network", "delay", "100"])

    def test_the_delay_is_reset_when_the_body_fails(self):
        device = PrttDevice()
        with self.assertRaises(sm.SetFailed), sm.emu_delay(sm.Adb(device), 100):
            raise sm.SetFailed("owner path")
        self.assertEqual(device.emu_calls, ["100", "none"])
        self.assertEqual(device.emu_ms, 0)

    def test_a_refused_command_is_unavailable_and_the_body_never_runs(self):
        device = PrttDevice(emu="refused")
        ran = []
        with self.assertRaises(sm.DelayUnavailable) as ctx, sm.emu_delay(sm.Adb(device), 100):
            ran.append(1)
        self.assertEqual(ran, [])
        self.assertIn("no emulators", str(ctx.exception))
        self.assertEqual(device.emu_calls[-1], "none")  # still put back

    def test_a_ko_answer_with_exit_0_is_unavailable_too(self):
        with self.assertRaises(sm.DelayUnavailable) as ctx, sm.emu_delay(sm.Adb(PrttDevice(emu="ko")), 100):
            pass
        self.assertIn("KO", str(ctx.exception))


def figures(base, head):
    def entry(median):
        stats = None if median is None else {"median": median, "min": median, "max": median}
        return {"apk": "x", "runs": [], "summary": {"counted_runs": 9, "failed_runs": 0, "total_time_ms": stats, "fully_drawn_ms": stats}}

    return {"apks": {"base": entry(base), "head": entry(head)}}


class DelayCheck(unittest.TestCase):
    def test_growth_of_exactly_the_delay_times_the_reads_is_enough(self):
        ok, _ = sm.delay_took_effect(figures(800, 600), figures(1000, 800), 100, 2)
        self.assertTrue(ok)

    def test_one_millisecond_short_is_not_enough(self):
        ok, why = sm.delay_took_effect(figures(800, 600), figures(1000, 799), 100, 2)
        self.assertFalse(ok)
        self.assertIn("head", why)

    def test_every_apk_must_grow(self):
        ok, why = sm.delay_took_effect(figures(800, 600), figures(2000, 600), 100, 2)
        self.assertFalse(ok)
        self.assertIn("head", why)

    def test_no_growth_is_not_enough(self):
        self.assertFalse(sm.delay_took_effect(figures(800, 600), figures(800, 600), 100, 1)[0])

    def test_a_set_without_figures_is_no_proof(self):
        ok, why = sm.delay_took_effect(figures(800, 600), figures(None, None), 100, 1)
        self.assertFalse(ok)
        self.assertIn("no figures", why)
        self.assertFalse(sm.delay_took_effect(figures(None, 600), figures(2000, 2000), 100, 1)[0])

    def test_an_apk_missing_from_the_delayed_set_is_no_proof(self):
        delayed = figures(2000, 2000)
        del delayed["apks"]["head"]
        self.assertFalse(sm.delay_took_effect(figures(800, 600), delayed, 100, 1)[0])


class PRtt(Env):
    def delay(self, ms=100, reads=1):
        return sm.Delay(ms, reads)

    def run_sets(self, device, delay, sets=("P", "P-RTT")):
        return sm.run_sets(sm.Adb(device), self.emu, APKS, PKG, list(sets), 3, self.clock.sleep, self.clock.time, delay=delay)

    def entry(self, result, name):
        return next(s for s in result["sets"] if s["set"] == name)

    def test_the_emulator_delay_grows_fully_drawn_and_the_set_names_its_method(self):
        result = self.run_sets(PrttDevice(self.suite), self.delay())
        rtt = self.entry(result, "P-RTT")
        self.assertEqual(rtt["delay_method"], "emu")
        self.assertEqual(rtt["delay_ms"], 100)
        self.assertEqual(rtt["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 600 + 200)
        self.assertEqual(result["dropped"], [])
        json.dumps(result)

    def test_the_delay_is_reset_after_the_set(self):
        device = PrttDevice(self.suite)
        self.run_sets(device, self.delay())
        self.assertEqual(device.emu_calls, ["100", "none"])

    def test_the_delay_is_reset_when_the_set_fails(self):
        device = PrttDevice(self.suite, broken_when_delayed=True)
        with self.assertRaises(sm.SetFailed):
            self.run_sets(device, self.delay())
        self.assertEqual(device.emu_ms, 0)
        self.assertEqual(device.emu_calls[-1], "none")

    def test_p_is_measured_without_a_delay_and_p_rtt_comes_after_it(self):
        result = self.run_sets(PrttDevice(self.suite), self.delay(), sets=("P-RTT", "P"))
        self.assertEqual(self.entry(result, "P")["apks"]["head"]["summary"]["fully_drawn_ms"]["median"], 600)
        self.assertEqual([s["set"] for s in result["sets"]], ["P", "P-RTT"])

    def test_a_refused_command_drops_p_rtt_with_the_reason(self):
        result = self.run_sets(PrttDevice(self.suite, emu="refused"), self.delay())
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertEqual([d["set"] for d in result["dropped"]], ["P-RTT"])
        self.assertIn("no emulators", result["dropped"][0]["reason"])

    def test_a_delay_that_does_not_reach_the_traffic_drops_p_rtt_never_keeps_it(self):
        device = PrttDevice(self.suite, emu="ignored")
        result = self.run_sets(device, self.delay())
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("did not reach the traffic", result["dropped"][0]["reason"])
        self.assertEqual(device.emu_calls[-1], "none")

    def test_more_sequential_reads_need_more_growth(self):
        result = self.run_sets(PrttDevice(self.suite, reads=2), self.delay(ms=100, reads=3))  # grows by 200, 300 needed
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("base", result["dropped"][0]["reason"])
        self.assertIn("head", result["dropped"][0]["reason"])

    def test_a_set_without_figures_under_the_delay_is_dropped(self):
        result = self.run_sets(PrttDevice(self.suite, silent_when_delayed=True), self.delay())
        self.assertEqual([s["set"] for s in result["sets"]], ["P"])
        self.assertIn("no figures", result["dropped"][0]["reason"])

    def test_p_rtt_needs_p(self):
        with self.assertRaises(sm.MeasureError) as ctx:
            self.run_sets(PrttDevice(self.suite), self.delay(), sets=("P-RTT",))
        self.assertIn("P-RTT needs set P", str(ctx.exception))

    def test_no_delay_given_is_refused(self):
        with self.assertRaises(sm.MeasureError):
            self.run_sets(PrttDevice(self.suite), None)

    def test_other_sets_need_no_delay(self):
        result = self.run_sets(PrttDevice(self.suite), None, sets=("P", "O"))
        self.assertEqual(result["dropped"], [])


class Table(unittest.TestCase):
    def result(self, dropped=()):
        return {
            "sets": [
                dict(figures(1000, 800), set="P"),
                dict(figures(1200, 1000), set="P-RTT", delay_method="proxy", delay_ms=100),
                dict(figures(1200, 1000), set="P-RTT", delay_method="emu", delay_ms=250),
            ],
            "dropped": list(dropped),
        }

    def test_the_row_names_the_delay_method_and_the_delay(self):
        lines = sm.markdown_table(self.result()).splitlines()
        self.assertTrue(any(line.startswith("| P-RTT (proxy delay 100 ms) | base |") for line in lines))
        self.assertTrue(any(line.startswith("| P-RTT (emu delay 250 ms) | head |") for line in lines))
        self.assertTrue(any(line.startswith("| P | base |") for line in lines))

    def test_a_dropped_set_is_named_with_its_reason_under_the_table(self):
        text = sm.markdown_table(self.result([{"set": "P-RTT", "reason": "emu: refused; proxy: no proxy ports"}]))
        last = text.rstrip("\n").splitlines()[-1]
        self.assertEqual(last, "P-RTT dropped: emu: refused; proxy: no proxy ports")

    def test_nothing_dropped_adds_no_line(self):
        self.assertNotIn("dropped", sm.markdown_table(self.result()))


class Cli(unittest.TestCase):
    def refused(self, *argv):
        with self.assertRaises(SystemExit), redirect_stderr(io.StringIO()):
            sm.parse_args(list(argv))

    def test_p_rtt_defaults(self):
        args = sm.parse_args(["--apk", "h", "--sets", "P,P-RTT"])
        self.assertEqual(args.sets, ["P", "P-RTT"])
        self.assertGreater(args.delay_ms, 0)
        self.assertEqual(args.sequential_reads, 1)

    def test_p_rtt_needs_p(self):
        self.refused("--apk", "h", "--sets", "P-RTT")
        self.refused("--apk", "h", "--sets", "O,P-RTT")

    def test_the_delay_must_be_positive(self):
        self.refused("--apk", "h", "--delay-ms", "0")
        self.refused("--apk", "h", "--delay-ms", "-5")

    def test_the_sequential_reads_must_be_positive(self):
        self.refused("--apk", "h", "--sequential-reads", "0")

    def test_an_apk_is_required(self):
        self.refused("--sets", "P")


class Entry(unittest.TestCase):
    def setUp(self):
        self.suite = FakeSuite()
        self.addCleanup(self.suite.close)
        self.clock = Clock()
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def main(self, device, *argv):
        emu = sm.Emulators(self.suite.url, self.suite.url, "demo-tally")
        fake_time = SimpleNamespace(sleep=self.clock.sleep, monotonic=self.clock.time)
        err = io.StringIO()
        with (
            mock.patch.object(sm, "subprocess_runner", lambda adb, serial: device),
            redirect_stdout(io.StringIO()),
            mock.patch.object(sm, "Emulators", lambda *a, **k: emu),
            mock.patch.object(sm, "time", fake_time),
            redirect_stderr(err),
        ):
            code = sm.main(list(argv))
        return code, err.getvalue()

    def paths(self):
        return Path(self.tmp.name) / "figures.json", Path(self.tmp.name) / "table.md"

    def test_p_and_p_rtt_with_the_table_naming_the_method(self):
        out, table = self.paths()
        argv = ["--apk", "head.apk", "--base-apk", "base.apk", "--sets", "P,P-RTT", "--runs", "3", "--delay-ms", "100"]
        argv += ["--out", str(out), "--table", str(table)]
        code, _ = self.main(PrttDevice(self.suite), *argv)
        self.assertEqual(code, 0)
        data = json.loads(out.read_text())
        self.assertEqual([s["set"] for s in data["sets"]], ["P", "P-RTT"])
        self.assertEqual(data["sets"][1]["delay_method"], "emu")
        self.assertIn("| P-RTT (emu delay 100 ms) | base |", table.read_text())

    def test_a_dropped_p_rtt_still_exits_0_with_the_reason_in_both_outputs(self):
        out, table = self.paths()
        argv = ["--apk", "head.apk", "--sets", "P,P-RTT", "--runs", "3", "--out", str(out), "--table", str(table)]
        code, _ = self.main(PrttDevice(self.suite, emu="refused"), *argv)
        self.assertEqual(code, 0)
        data = json.loads(out.read_text())
        self.assertEqual([s["set"] for s in data["sets"]], ["P"])
        self.assertEqual(data["dropped"][0]["set"], "P-RTT")
        self.assertIn("P-RTT dropped: ", table.read_text())

    def test_a_failed_set_exits_1_and_writes_no_figures(self):
        out, table = self.paths()
        argv = ["--apk", "head.apk", "--sets", "P,P-RTT", "--runs", "3", "--out", str(out), "--table", str(table)]
        code, err = self.main(PrttDevice(self.suite, fast_apks=("head.apk",)), *argv)
        self.assertEqual(code, 1)
        self.assertIn("owner path", err)
        self.assertFalse(out.exists())
        self.assertFalse(table.exists())


if __name__ == "__main__":
    unittest.main()
