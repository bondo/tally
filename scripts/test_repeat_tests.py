"""Tests of scripts/repeat_tests.py (M2-307), with a fake adb: no emulator, no SDK.

Run: python3 -I scripts/test_repeat_tests.py
"""

import subprocess
import sys
import tempfile
import unittest
from collections.abc import Callable
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import repeat_tests as r  # noqa: E402  # justified: must follow the sys.path insert above

PKG = "dk.bjarkebjarke.tally.processdeath"
FIRST = f"{PKG}.CreateListSurvivalTest#theNameAndTypeSurviveProcessDeath"
SECOND = f"{PKG}.CreateAccountSurvivalTest#theNameAndEmailSurviveProcessDeath"
ENV = {"MODULE": "processdeath", "FIRST": FIRST, "SECOND": SECOND, "REPEATS": "3"}


def status(test: str, code: int) -> str:
    cls, method = test.split("#")
    return f"INSTRUMENTATION_STATUS: class={cls}\nINSTRUMENTATION_STATUS: test={method}\nINSTRUMENTATION_STATUS_CODE: {code}\n"


def output(*results: tuple[str, int], end: str = "INSTRUMENTATION_CODE: -1\n") -> str:
    return "".join(status(test, 1) + status(test, code) for test, code in results) + end


PASSED = output((FIRST, 0), (SECOND, 0))
FAILED = output((FIRST, 0), (SECOND, -2))
EVIDENCE = ["activities.txt", "instrument.txt", "logcat.txt", "screen.png", "window.txt"]


class FakeAdb:
    """Records every call; `am instrument` answers the next of `runs` (the last one again when they are used up)."""

    def __init__(self, *runs: str | BaseException, install: int = 0, state: int = 0, on_run: Callable[[], None] | None = None) -> None:
        self.runs = list(runs) or [PASSED]
        self.install = install
        self.state = state
        self.on_run = on_run
        self.calls: list[list[str]] = []

    def __call__(self, args: list[str], timeout: int) -> tuple[int, bytes]:
        self.calls.append(args)
        if args[0] == "install":
            return self.install, b"Success\n" if self.install == 0 else b"Failure [INSTALL_FAILED]\n"
        if args[:3] == ["shell", "am", "instrument"]:
            if self.on_run:
                self.on_run()
            next_run = self.runs.pop(0) if len(self.runs) > 1 else self.runs[0]
            if isinstance(next_run, BaseException):
                raise next_run
            return 0, next_run.encode()
        if args == ["get-state"]:
            return self.state, b"device\n" if self.state == 0 else b"error: no devices/emulators found\n"
        return 0, f"output of {' '.join(args)}".encode()

    def instrumented(self) -> list[list[str]]:
        return [c for c in self.calls if c[:3] == ["shell", "am", "instrument"]]


class Inputs(unittest.TestCase):
    def test_good_inputs(self) -> None:
        config, problems = r.inputs(ENV)
        self.assertEqual(problems, [])
        assert config is not None
        self.assertEqual((config.first, config.second, config.repeats), (FIRST, SECOND, 3))

    def test_the_repeats_have_a_hard_upper_limit(self) -> None:
        self.assertLessEqual(r.MAX_REPEATS, 500)
        self.assertEqual(r.inputs({**ENV, "REPEATS": str(r.MAX_REPEATS)})[1], [])
        for bad in (str(r.MAX_REPEATS + 1), "0", "-1", "", "3.5", "1e3", " 3", "many"):
            config, problems = r.inputs({**ENV, "REPEATS": bad})
            self.assertIsNone(config, bad)
            self.assertIn("REPEATS", problems[0], bad)

    def test_an_unknown_module_is_refused(self) -> None:
        self.assertIn("MODULE", r.inputs({**ENV, "MODULE": "rules"})[1][0])

    def test_a_test_is_one_method_of_this_app_and_nothing_a_shell_reads(self) -> None:
        for bad in ("", "CreateList", f"{PKG}.CreateListSurvivalTest", "com.other.Test#m", f"{FIRST};reboot", f"{FIRST} -e x y", f"{FIRST},{SECOND}", "$(id)"):
            for name in ("FIRST", "SECOND"):
                config, problems = r.inputs({**ENV, name: bad})
                self.assertIsNone(config, bad)
                self.assertIn(name, problems[0], bad)

    def test_the_pair_is_two_different_tests(self) -> None:
        self.assertIn("different", r.inputs({**ENV, "SECOND": FIRST})[1][0])

    def test_a_missing_input_is_reported(self) -> None:
        self.assertEqual(len(r.inputs({})[1]), 4)


class Verdict(unittest.TestCase):
    def test_both_passed_in_order(self) -> None:
        self.assertIsNone(r.verdict(PASSED, FIRST, SECOND))

    def test_everything_else_is_a_failure(self) -> None:
        cases = {
            "a failure": output((FIRST, 0), (SECOND, -2)),
            "an error": output((FIRST, -1), (SECOND, 0)),
            "an assumption": output((FIRST, 0), (SECOND, -4)),
            "an ignored test": output((FIRST, 0), (SECOND, -3)),
            "one test only": output((FIRST, 0)),
            "no test": output(),
            "a crash": status(FIRST, 1) + "INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n",
            "a cut output": output((FIRST, 0), (SECOND, 0), end=""),
            "a second test that never ended": output((FIRST, 0), end=status(SECOND, 1) + "INSTRUMENTATION_CODE: -1\n"),
            "a third test": output((FIRST, 0), (SECOND, 0), (f"{PKG}.Other#m", 0)),
            "empty": "",
        }
        for name, text in cases.items():
            self.assertIsNotNone(r.verdict(text, FIRST, SECOND), name)

    def test_the_other_order_is_named(self) -> None:
        problem = r.verdict(output((SECOND, 0), (FIRST, 0)), FIRST, SECOND)
        self.assertIn("order", str(problem))


class Loop(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.out = Path(self.tmp.name) / "out"
        config, _ = r.inputs(ENV)
        assert config is not None
        self.config = config

    def test_every_repeat_runs_the_pair_in_one_instrumentation_with_a_clean_log(self) -> None:
        adb = FakeAdb()
        outcome = r.loop(self.config, adb, self.out, clock=lambda: 0.0)
        self.assertEqual((outcome.passed, outcome.problem), (3, None))
        want = ["shell", "am", "instrument", "-w", "-r", "-e", "class", f"{FIRST},{SECOND}", f"{PKG}/androidx.test.runner.AndroidJUnitRunner"]
        self.assertEqual(adb.instrumented(), [want] * 4)  # the warm-up and 3 repeats
        self.assertEqual([c for c in adb.calls if c in (want, ["logcat", "-b", "all", "-c"])], [["logcat", "-b", "all", "-c"], want] * 4)
        self.assertIsNone(outcome.warmup)
        self.assertFalse(self.out.exists())

    def test_it_stops_at_the_first_failure_and_keeps_the_evidence(self) -> None:
        adb = FakeAdb(PASSED, PASSED, FAILED, PASSED)
        outcome = r.loop(self.config, adb, self.out, clock=lambda: 0.0)
        self.assertEqual(outcome.passed, 1)
        self.assertIsNotNone(outcome.problem)
        self.assertEqual(len(adb.instrumented()), 3)
        self.assertEqual(sorted(p.name for p in self.out.iterdir()), EVIDENCE)
        self.assertIn(b"logcat -b all -d", (self.out / "logcat.txt").read_bytes())
        self.assertIn("INSTRUMENTATION_STATUS_CODE: -2", (self.out / "instrument.txt").read_text())

    def test_a_hung_run_is_a_failure(self) -> None:
        adb = FakeAdb(PASSED, subprocess.TimeoutExpired("adb", 1))
        outcome = r.loop(self.config, adb, self.out, clock=lambda: 0.0)
        self.assertEqual(outcome.passed, 0)
        self.assertIn("did not end", str(outcome.problem))
        self.assertTrue((self.out / "logcat.txt").is_file())

    def test_a_hung_run_keeps_what_it_had_printed(self) -> None:
        adb = FakeAdb(PASSED, subprocess.TimeoutExpired("adb", 1, output=status(FIRST, 1).encode()))
        r.loop(self.config, adb, self.out, clock=lambda: 0.0)
        self.assertIn("class=", (self.out / "instrument.txt").read_text())

    def test_output_without_any_instrumentation_line_is_a_broken_run_not_a_flake(self) -> None:
        outcome = r.loop(self.config, FakeAdb(PASSED, "adb: no devices/emulators found\n"), self.out, clock=lambda: 0.0)
        self.assertTrue(outcome.broken)
        self.assertNotIn("Caught", r.summary(self.config, outcome))
        self.assertIn("No verdict", r.summary(self.config, outcome))
        self.assertTrue((self.out / "logcat.txt").is_file())

    def test_a_run_that_never_ran_the_pair_is_broken_not_a_flake(self) -> None:  # R1-01
        missing = "INSTRUMENTATION_STATUS: Error=Unable to find instrumentation info\nINSTRUMENTATION_STATUS_CODE: -1\nINSTRUMENTATION_FAILED: x/y\n"
        cases = {
            "no such instrumentation": missing,
            "no test": output(),
            "the other order": output((SECOND, 0), (FIRST, 0)),
            "an ignored test": output((FIRST, 0), (SECOND, -3)),
            "a class that is not in the APK": output((f"{PKG}.NoSuchTest#initializationError", -2), (SECOND, 0)),  # R4-01
        }
        for name, text in cases.items():
            self.assertTrue(r.loop(self.config, FakeAdb(PASSED, text), self.out, clock=lambda: 0.0).broken, name)
        gone = FakeAdb(PASSED, status(FIRST, 1), state=1)
        self.assertTrue(r.loop(self.config, gone, self.out, clock=lambda: 0.0).broken)

    def test_a_crash_or_a_failed_test_stays_a_caught_failure(self) -> None:  # R1-01
        crash = "INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n"
        named = output((f"{PKG}.Other#initializationErrorIsShown", -2))  # R4-01: only the runner's own name is no verdict
        for text in (crash, status(FIRST, 1) + crash, output((FIRST, -2)), output((SECOND, 0), (FIRST, -1)), named):
            outcome = r.loop(self.config, FakeAdb(PASSED, text), self.out, clock=lambda: 0.0)
            self.assertEqual((outcome.broken, outcome.problem is None), (False, False), text)

    def test_an_adb_that_hangs_during_the_evidence_costs_minutes_and_keeps_the_failure(self) -> None:  # R1-02
        waits: list[int] = []
        fake = FakeAdb(PASSED, output((FIRST, -2)))

        def silent_after_the_run(args: list[str], timeout: int) -> tuple[int, bytes]:
            if args[0] in ("exec-out", "shell", "logcat") and args[-1] != "-c" and args[:3] != ["shell", "am", "instrument"]:
                waits.append(timeout)
                raise subprocess.TimeoutExpired(args, timeout)
            return fake(args, timeout)

        outcome = r.loop(self.config, silent_after_the_run, self.out, clock=lambda: 0.0)
        self.assertEqual((outcome.broken, outcome.problem is None), (False, False))
        self.assertIn("STATUS_CODE: -2", (self.out / "instrument.txt").read_text())
        self.assertEqual(waits, [60] * 4)

    def test_a_hung_log_clear_keeps_the_count_of_passed_repeats(self) -> None:  # R1-03
        fake = FakeAdb()

        def hangs_on_the_third_clear(args: list[str], timeout: int) -> tuple[int, bytes]:
            if args[-1] == "-c" and len(fake.instrumented()) == 2:
                raise subprocess.TimeoutExpired(args, timeout)
            return fake(args, timeout)

        outcome = r.loop(self.config, hangs_on_the_third_clear, self.out, clock=lambda: 0.0)
        self.assertEqual((outcome.passed, outcome.broken), (1, True))

    def test_a_hung_run_whose_state_check_hangs_too_is_broken_and_keeps_the_count_and_the_evidence(self) -> None:  # R2-02
        fake = FakeAdb(PASSED, PASSED, subprocess.TimeoutExpired("adb", 1))

        def silent_state(args: list[str], timeout: int) -> tuple[int, bytes]:
            if args == ["get-state"]:
                raise subprocess.TimeoutExpired(args, timeout)
            return fake(args, timeout)

        outcome = r.loop(self.config, silent_state, self.out, clock=lambda: 0.0)
        self.assertEqual((outcome.passed, outcome.broken), (1, True))
        self.assertTrue((self.out / "instrument.txt").is_file())

    def test_it_stops_cleanly_before_the_job_times_out(self) -> None:
        now = [0.0]

        def takes_an_hour() -> None:
            now[0] += 3600

        outcome = r.loop(self.config, FakeAdb(on_run=takes_an_hour), self.out, clock=lambda: now[0])
        self.assertEqual((outcome.passed, outcome.problem), (1, None))  # the warm-up takes its share of the 90 minutes

    def test_a_failed_warm_up_does_not_stop_the_loop_and_is_never_hidden(self) -> None:  # M2-380
        crash = status(FIRST, 1) + "INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n"
        for name, text, problem in (("a failed test", FAILED, "(status -2)"), ("a crash", crash, "did not finish")):
            out = self.out / name
            adb = FakeAdb(text, PASSED)
            outcome = r.loop(self.config, adb, out, clock=lambda: 0.0)
            self.assertEqual((outcome.passed, outcome.problem, outcome.broken), (3, None, False), name)
            self.assertEqual(len(adb.instrumented()), 4, name)
            self.assertEqual([p.name for p in out.iterdir()], ["warm-up"], name)
            self.assertEqual(sorted(p.name for p in (out / "warm-up").iterdir()), EVIDENCE, name)
            self.assertEqual((out / "warm-up" / "instrument.txt").read_text(), text, name)
            summary = r.summary(self.config, outcome)
            for want in ("warm-up failed", problem, "`warm-up`", "3 of 3"):
                self.assertIn(want, summary, name)

    def test_a_failure_in_repeat_1_is_still_repeat_1_with_its_own_evidence(self) -> None:  # M2-380
        for name, first in (("after a good warm-up", PASSED), ("after a failed warm-up", output((FIRST, -1), (SECOND, 0)))):
            out = self.out / name
            outcome = r.loop(self.config, FakeAdb(first, FAILED), out, clock=lambda: 0.0)
            self.assertEqual((outcome.passed, outcome.broken, outcome.stopped_in_warmup), (0, False, False), name)
            summary = r.summary(self.config, outcome)
            self.assertIn("Caught a failure in repeat 1", summary, name)
            self.assertEqual("warm-up failed" in summary, first != PASSED, name)
            self.assertEqual((out / "instrument.txt").read_text(), FAILED, name)
            self.assertEqual((out / "warm-up").is_dir(), first != PASSED, name)

    def test_a_warm_up_that_never_ran_the_pair_or_lost_the_device_is_no_verdict(self) -> None:  # M2-380
        cases = {
            "no am instrument": FakeAdb("error: closed\n", PASSED),
            "no test": FakeAdb(output(), PASSED),
            "the other order": FakeAdb(output((SECOND, 0), (FIRST, 0)), PASSED),
            "a failed test and no device after it": FakeAdb(FAILED, PASSED, state=1),
            "a hang and no device after it": FakeAdb(subprocess.TimeoutExpired("adb", 1), PASSED, state=1),
        }
        for name, adb in cases.items():
            outcome = r.loop(self.config, adb, self.out, clock=lambda: 0.0)
            self.assertEqual((outcome.passed, outcome.broken, len(adb.instrumented())), (0, True, 1), name)
            self.assertIn("No verdict, the warm-up could not run", r.summary(self.config, outcome), name)

    def test_a_warm_up_that_hangs_ends_the_run(self) -> None:  # M2-380
        adb = FakeAdb(subprocess.TimeoutExpired("adb", 1), PASSED)
        outcome = r.loop(self.config, adb, self.out, clock=lambda: 0.0)
        self.assertEqual((outcome.passed, outcome.broken, len(adb.instrumented())), (0, False, 1))
        self.assertIn("did not end", str(outcome.problem))
        summary = r.summary(self.config, outcome)
        self.assertIn("Caught a failure in the warm-up", summary)
        self.assertIn("folder `warm-up`", summary)
        self.assertTrue((self.out / "warm-up" / "logcat.txt").is_file())

    def test_a_log_that_cannot_be_cleared_before_the_warm_up_is_no_verdict(self) -> None:  # M2-380
        fake = FakeAdb()

        def hangs_on_the_clear(args: list[str], timeout: int) -> tuple[int, bytes]:
            if args[-1] == "-c":
                raise subprocess.TimeoutExpired(args, timeout)
            return fake(args, timeout)

        outcome = r.loop(self.config, hangs_on_the_clear, self.out, clock=lambda: 0.0)
        self.assertEqual((outcome.passed, outcome.broken, fake.instrumented()), (0, True, []))
        self.assertIn("the warm-up could not run", r.summary(self.config, outcome))

    def test_a_failed_warm_up_is_named_when_repeat_1_cannot_start(self) -> None:  # M2-380
        fake = FakeAdb(FAILED, PASSED)

        def hangs_on_the_second_clear(args: list[str], timeout: int) -> tuple[int, bytes]:
            if args[-1] == "-c" and fake.instrumented():
                raise subprocess.TimeoutExpired(args, timeout)
            return fake(args, timeout)

        outcome = r.loop(self.config, hangs_on_the_second_clear, self.out, clock=lambda: 0.0)
        summary = r.summary(self.config, outcome)
        self.assertIn("warm-up failed", summary)
        self.assertIn("No verdict, repeat 1 could not run", summary)

    def test_the_summary_says_how_far_it_got(self) -> None:
        self.assertIn("2 of 3", r.summary(self.config, r.Outcome(2, None)))
        self.assertIn("time budget", r.summary(self.config, r.Outcome(2, None)))
        self.assertNotIn("time budget", r.summary(self.config, r.Outcome(3, None)))
        failed = r.summary(self.config, r.Outcome(1, "a failure"))
        self.assertIn("repeat 2", failed)
        self.assertIn("a failure", failed)


class Main(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.summary = Path(self.tmp.name) / "summary.md"
        self.args = ["run", "--out", str(Path(self.tmp.name) / "out"), "--summary", str(self.summary)]

    def test_run_installs_once_then_loops(self) -> None:
        adb = FakeAdb()
        self.assertEqual(r.main(self.args, ENV, adb=adb), 0)
        installs = [c for c in adb.calls if c[0] == "install"]
        self.assertEqual([c[:3] for c in installs], [["install", "-r", "-t"]] * 2)
        self.assertEqual([c[3] for c in installs], list(r.MODULES["processdeath"].apks))
        self.assertLess(adb.calls.index(installs[-1]), adb.calls.index(adb.instrumented()[0]))
        self.assertIn("3 of 3", self.summary.read_text())

    def test_a_caught_failure_fails_the_job(self) -> None:
        self.assertEqual(r.main(self.args, ENV, adb=FakeAdb(PASSED, output((FIRST, -2), (SECOND, 0)))), 1)
        self.assertIn("repeat 1", self.summary.read_text())

    def test_a_broken_run_or_an_adb_that_does_not_answer_exits_2(self) -> None:
        self.assertEqual(r.main(self.args, ENV, adb=FakeAdb("error: closed\n")), 2)

        def silent(args: list[str], timeout: int) -> tuple[int, bytes]:
            raise subprocess.TimeoutExpired("adb", timeout)

        self.assertEqual(r.main(self.args, ENV, adb=silent), 2)
        self.assertIn("No verdict", self.summary.read_text())

    def test_a_failed_warm_up_does_not_change_the_exit_code(self) -> None:  # M2-380
        self.assertEqual(r.main(self.args, ENV, adb=FakeAdb(FAILED, PASSED)), 0)
        self.assertIn("warm-up failed", self.summary.read_text())

    def test_the_log_buffers_that_name_a_launch_are_enlarged(self) -> None:
        adb = FakeAdb()
        r.main(self.args, ENV, adb=adb)
        self.assertIn(["logcat", "-b", "main,system,crash,events", "-G", "16M"], adb.calls)

    def test_a_failed_install_runs_no_test(self) -> None:
        adb = FakeAdb(install=1)
        self.assertEqual(r.main(self.args, ENV, adb=adb), 2)
        self.assertEqual(adb.instrumented(), [])

    def test_bad_inputs_touch_nothing(self) -> None:
        adb = FakeAdb()
        for command in (["check"], ["build"], self.args):
            self.assertEqual(r.main(command, {**ENV, "REPEATS": "100000"}, adb=adb, gradle=self.fail), 2)
        self.assertEqual(adb.calls, [])

    def test_build_runs_the_modules_gradle_tasks(self) -> None:
        seen: list[list[str]] = []

        def gradle(argv: list[str]) -> int:
            seen.append(argv)
            return 0

        for module in r.MODULES:
            self.assertEqual(r.main(["build"], {**ENV, "MODULE": module}, gradle=gradle), 0)
        self.assertEqual(seen, [["./gradlew", "--console=plain", *suite.tasks] for suite in r.MODULES.values()])


if __name__ == "__main__":
    unittest.main()
