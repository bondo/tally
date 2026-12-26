"""Tests for the step runner of scripts/verify.sh (M1-167): independent slow steps run beside the foreground ones, their one-line results
print in a fixed order at the end, a failure in the background still fails the run and keeps its log, and a signal ends them too.
The runner tests source the block between the `step-runner:begin` and `step-runner:end` comments of the real verify.sh; the run tests
execute the real verify.sh in a scratch checkout whose slow steps are stubs that record when they start and end.
Run: python3 -I scripts/test_verify_steps.py"""

import os
import re
import shutil
import signal
import subprocess
import tempfile
import time
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VERIFY = ROOT / "scripts" / "verify.sh"
SLOW = ("hook-tests", "firebase-rules")  # in the order the summary prints them


def clean_env(extra: dict[str, str] | None = None) -> dict[str, str]:
    env = {k: v for k, v in os.environ.items() if not k.startswith(("GIT_", "CLAUDE_CODE", "SKIP_FIREBASE", "STUB_"))}
    env.update(extra or {})
    return env


def pid_alive(pid: int, proc: str = "/proc") -> bool:
    """True while `pid` is a live, non-zombie process (read from `proc`, /proc by default)."""
    try:
        stat = Path(f"{proc}/{pid}/stat").read_text()
    except (FileNotFoundError, ProcessLookupError):  # never started, or reaped between listing and reading
        return False
    return stat.rpartition(")")[2].split()[0] != "Z"  # the command name (field 2) may hold spaces and parentheses


def runner_block() -> str:
    text = VERIFY.read_text(encoding="utf-8")
    m = re.search(r"^# step-runner:begin\n(.*?)^# step-runner:end$", text, re.S | re.M)
    if not m:
        raise AssertionError("scripts/verify.sh has no `# step-runner:begin` ... `# step-runner:end` block")
    return m.group(1)


def verify_run_function() -> str:
    """verify.sh's `verify_run` (an external command in the background under `wait`, #489), which the step runner's failure path uses."""
    m = re.search(r"^verify_run\(\) \{\n.*?^\}$", VERIFY.read_text(encoding="utf-8"), re.S | re.M)
    if not m:
        raise AssertionError("scripts/verify.sh has no verify_run function")
    return m.group(0) + "\n"


class PidAlive(unittest.TestCase):
    """pid_alive reads /proc/<pid>/stat; a process can be reaped between the directory check and the read (M1-181)."""

    def setUp(self) -> None:
        self.proc = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.proc, True)

    def fake(self, pid: int, state: str | None = None, comm: str = "sleep") -> None:
        Path(self.proc, str(pid)).mkdir()
        if state is not None:
            Path(self.proc, str(pid), "stat").write_text(f"{pid} ({comm}) {state} 1 1 1 0 -1\n", encoding="utf-8")

    def test_a_running_process_is_alive(self) -> None:
        self.fake(41, "S")
        self.assertTrue(pid_alive(41, self.proc))

    def test_a_zombie_is_not_alive(self) -> None:
        self.fake(42, "Z")
        self.assertFalse(pid_alive(42, self.proc))

    def test_a_pid_with_no_proc_entry_is_not_alive(self) -> None:
        self.assertFalse(pid_alive(43, self.proc))

    def test_a_pid_reaped_between_the_exists_check_and_the_stat_read_is_not_alive(self) -> None:
        self.fake(44)  # the directory is still there, the stat file is gone
        self.assertFalse(pid_alive(44, self.proc))

    def test_a_command_name_with_spaces_does_not_hide_the_state(self) -> None:
        self.fake(45, "Z", comm="my step (x)")
        self.assertFalse(pid_alive(45, self.proc))
        self.fake(46, "S", comm="my step (x)")
        self.assertTrue(pid_alive(46, self.proc))

    def test_real_processes(self) -> None:
        self.assertTrue(pid_alive(os.getpid()))
        child = subprocess.Popen(["true"])
        child.wait()
        self.assertFalse(pid_alive(child.pid))


class RunnerCase(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.tmp, True)
        Path(self.tmp, "runner.sh").write_text(verify_run_function() + runner_block(), encoding="utf-8")

    def run_script(self, body: str, slow_skip: str = " ") -> tuple[str, float]:
        """Runs `body` after the runner is sourced; returns (stdout, seconds). `fail` is echoed last as `fail=N`."""
        script = (
            f'set -uo pipefail\nLOG_DIR={self.tmp}/logs\nmkdir -p "$LOG_DIR"\nslow_skip="{slow_skip}"\nfail=0\n. {self.tmp}/runner.sh\n'
            f"{body}\necho fail=$fail\n"
        )
        start = time.monotonic()
        p = subprocess.run(["bash", "-c", script], capture_output=True, text=True, env=clean_env(), timeout=120)
        self.assertEqual(p.returncode, 0, p.stderr)
        return p.stdout, time.monotonic() - start


class StepRunner(RunnerCase):
    def test_a_step_prints_one_ok_line_and_keeps_its_log(self) -> None:
        out, _ = self.run_script("step a bash -c 'echo hello'")
        self.assertRegex(out, r"^ok    a +\d+s\n")
        self.assertTrue(out.endswith("fail=0\n"))
        self.assertEqual(Path(self.tmp, "logs", "a.log").read_text(encoding="utf-8"), "hello\n")

    def test_a_failing_step_prints_its_details_sets_fail_and_the_next_step_still_runs(self) -> None:
        out, _ = self.run_script("step a bash -c 'echo \"Error: boom\"; exit 3'\nstep b true")
        lines = out.splitlines()
        self.assertRegex(lines[0], r"^FAIL  a +\d+s$")
        self.assertIn("Error: boom", lines[1])
        self.assertIn("full log: " + str(Path(self.tmp, "logs", "a.log")), out)
        self.assertRegex(out, r"\nok    b +\d+s\n")
        self.assertTrue(out.endswith("fail=1\n"))

    def test_a_skipped_step_prints_nothing_and_does_not_run(self) -> None:
        out, _ = self.run_script("step a touch " + self.tmp + "/ran\nstep_launch a touch " + self.tmp + "/ran2\nstep_join a", slow_skip=" a ")
        self.assertEqual(out, "fail=0\n")
        self.assertFalse(Path(self.tmp, "ran").exists() or Path(self.tmp, "ran2").exists())

    def test_joining_a_step_that_was_never_launched_prints_nothing(self) -> None:
        out, _ = self.run_script("step_join nothing")
        self.assertEqual(out, "fail=0\n")

    def test_launched_steps_overlap_and_sequential_ones_do_not(self) -> None:
        _, together = self.run_script("step_launch a sleep 1\nstep_launch b sleep 1\nstep_join a\nstep_join b")
        _, one_by_one = self.run_script("step a sleep 1\nstep b sleep 1")
        self.assertLess(together, 1.8)
        self.assertGreaterEqual(one_by_one, 2.0)

    def test_lines_print_in_join_order_whatever_finishes_first(self) -> None:
        out, _ = self.run_script("step_launch slow sleep 1\nstep_launch quick true\nstep_join slow\nstep_join quick")
        self.assertEqual([line.split()[1] for line in out.splitlines()[:2]], ["slow", "quick"])

    def test_a_launched_step_reports_its_own_duration_not_the_time_to_the_join(self) -> None:
        out, _ = self.run_script("step_launch a true\nstep wait sleep 2.2\nstep_join a")
        self.assertRegex(out, r"ok    wait +[23]s\nok    a +[01]s\n")

    def test_a_failing_launched_step_fails_the_run_at_its_join_and_keeps_its_log(self) -> None:
        out, _ = self.run_script("step_launch bad bash -c 'echo \"FAILED: nope\"; exit 1'\nstep_launch good true\nstep fg true\nstep_join bad\nstep_join good")
        self.assertRegex(out, r"^ok    fg +\d+s\nFAIL  bad +\d+s\n")  # the foreground step is not held up; the failure prints at the join
        self.assertIn("FAILED: nope", out)
        self.assertRegex(out, r"\nok    good +\d+s\nfail=1\n$")
        self.assertIn("FAILED: nope", Path(self.tmp, "logs", "bad.log").read_text(encoding="utf-8"))

    def test_the_verdict_is_the_steps_own_status_not_whatever_wait_returns_for_its_pid(self) -> None:
        """R1-01: a pid that bash has handed to a later child makes `wait <pid>` return that child's status; here the pid of a step that
        passed stands in for it, and the failing step must still print FAIL (from its own recorded status), the passing one ok."""
        out, _ = self.run_script(
            "step_launch bad bash -c 'echo \"Error: nope\"; exit 3'\nstep_launch good true\nsleep 0.5\n"
            "step_pid_bad=$step_pid_good\nstep_join bad\nstep_join good"
        )
        self.assertRegex(out, r"^FAIL  bad +\d+s\n(?s:.*)\nok    good +\d+s\nfail=1\n$")
        self.assertIn("Error: nope", out)

    def test_a_step_with_no_recorded_status_fails(self) -> None:
        """The status file is how the verdict is read, so a step that left none (killed before it wrote it) is a failure, not a pass."""
        out, _ = self.run_script('step_launch gone true\nsleep 0.5\nrm -f "$LOG_DIR/gone.log.time"\nstep_join gone')
        self.assertRegex(out, r"^FAIL  gone +\d+s\n")
        self.assertTrue(out.endswith("fail=1\n"))

    def test_a_step_that_fails_before_its_join_does_not_fail_the_run_early(self) -> None:
        """`fail` changes where the result prints, so a reader of the output sees the failure and the verdict together."""
        out, _ = self.run_script('step_launch bad false\nsleep 0.3\necho "before: $fail"\nstep_join bad\necho "after: $fail"')
        self.assertRegex(out, r"^before: 0\nFAIL  bad +\d+s\n +full log: .*\nafter: 1\n")


def order_problems(text: str) -> list[str]:
    """What is wrong with where verify.sh launches and joins the background steps (empty when right). firebase-rules (jest over every file
    in firebase/, with the emulator) must start after the steps that run `npm ci` there (firebase-install, nix-shell-live: its shell hook)
    or write fixture files there (firebase-ts-tests); both launch after guards and join after the last Gradle step, in launch order."""
    lines = [ln.strip() for ln in text.splitlines()]

    def at(prefix: str) -> int | None:
        hits = [i for i, ln in enumerate(lines) if ln.startswith(prefix)]
        return hits[0] if len(hits) == 1 else None

    found = {
        k: at(v)
        for k, v in {
            "guards": "step guards ",
            "hook": "step_launch hook-tests ",
            "rules": "step_launch firebase-rules ",
            "install": "step firebase-install ",
            "fbts": "step firebase-ts-tests ",
            "nix": "step nix-shell-live ",
            "build": "step build ",
            "join-hook": "step_join hook-tests",
            "join-rules": "step_join firebase-rules",
            "summary": 'summary="verify',
        }.items()
    }
    missing = [k for k, v in found.items() if v is None]
    if missing:
        return [f"not exactly one line for: {', '.join(missing)}"]
    marks = {k: v for k, v in found.items() if v is not None}
    problems = []
    for first, then in (
        ("guards", "hook"),
        ("install", "rules"),
        ("fbts", "rules"),
        ("nix", "rules"),
        ("build", "join-hook"),
        ("join-hook", "join-rules"),
        ("join-rules", "summary"),
    ):
        if not marks[first] < marks[then]:
            problems.append(f"{first} must come before {then}")
    return problems


class StepOrder(unittest.TestCase):
    def test_the_real_verify_sh_orders_its_background_steps_right(self) -> None:
        self.assertEqual(order_problems(VERIFY.read_text(encoding="utf-8")), [])

    def test_a_launch_or_join_in_the_wrong_place_is_flagged(self) -> None:
        text = VERIFY.read_text(encoding="utf-8")
        launch = "step_launch firebase-rules bash -c 'cd firebase && npm test --silent'\n"
        hook = "step_launch hook-tests python3 -I scripts/hooks/run_hook_tests.py --jobs 4\n"
        self.assertIn(launch, text)
        self.assertIn(hook, text)
        for what, mutated in {
            "rules before the firebase steps": text.replace("  " + launch, "").replace("step firebase-install ", "  " + launch + "step firebase-install ", 1),
            "hook-tests launched before guards": text.replace(hook, "", 1).replace("step guards ", hook + "step guards ", 1),
            "a join before the last Gradle step": text.replace("step_join hook-tests\n", "", 1).replace("step build ", "step_join hook-tests\nstep build ", 1),
            "joins out of launch order": text.replace(
                "step_join hook-tests\nstep_join firebase-rules\n", "step_join firebase-rules\nstep_join hook-tests\n", 1
            ),
            "a join missing": text.replace("step_join firebase-rules\n", "", 1),
        }.items():
            with self.subTest(what):
                self.assertNotEqual(mutated, text)
                self.assertNotEqual(order_problems(mutated), [], what)


class VerifyCheckout(unittest.TestCase):
    """The real scripts/verify.sh in a scratch git checkout: guards is a stub, every Gradle step fails fast (no ./gradlew), and the two slow
    steps are stubs that log `<name> start|end <pid> <time>` to $STUB_LOG, sleep `STUB_SLEEP` seconds, and exit 1 when STUB_FAIL names them."""

    def setUp(self) -> None:
        self.repo = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.repo, True)
        self.bin = os.path.join(self.repo, "bin")
        self.log = os.path.join(self.repo, "stub.log")
        for d in ("scripts/hooks", "firebase", "bin"):
            os.makedirs(os.path.join(self.repo, d))
        shutil.copy(VERIFY, os.path.join(self.repo, "scripts", "verify.sh"))
        self.write("scripts/guards.sh", "#!/usr/bin/env bash\nexit 0\n", 0o755)
        stub = (
            "import os, sys, time\nlog = os.environ['STUB_LOG']\n"
            "def note(what):\n    with open(log, 'a') as f:\n        f.write(f'{NAME} {what} {os.getpid()} {time.time()}\\n')\n"
            "note('start')\ntime.sleep(float(os.environ.get('STUB_SLEEP', '1.5')))\nnote('end')\n"
            "if NAME == 'firebase-rules':\n    sys.stderr.write(os.environ.get('STUB_REPORT', ''))\n"
            "if os.environ.get('STUB_FAIL') == NAME:\n    print('Error: stub failed')\n    sys.exit(1)\n"
        )
        self.write("scripts/hooks/run_hook_tests.py", "NAME = 'hook-tests'\n" + stub)
        # `npm test` is the firebase-rules step; every other npm call (ci, run typecheck, ...) succeeds at once.
        self.write("bin/npm", f'#!/usr/bin/env bash\n[ "$1" = test ] || exit 0\nexec python3 -I {self.repo}/scripts/npm_test_stub.py\n', 0o755)
        self.write("scripts/npm_test_stub.py", "NAME = 'firebase-rules'\n" + stub)
        subprocess.run(["git", "init", "-q"], cwd=self.repo, check=True, env=clean_env())

    def write(self, rel: str, text: str, mode: int = 0o644) -> None:
        path = os.path.join(self.repo, rel)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
        os.chmod(path, mode)

    def start(self, **extra: str) -> subprocess.Popen[str]:
        env = clean_env({"PATH": f"{self.bin}:{os.environ['PATH']}", "TMPDIR": self.repo, "STUB_LOG": self.log, **extra})
        return subprocess.Popen(
            ["bash", os.path.join(self.repo, "scripts", "verify.sh"), "--fast"],
            cwd=self.repo,
            env=env,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
        )

    def stub_events(self) -> dict[str, dict[str, tuple[int, float]]]:
        if not os.path.exists(self.log):
            return {}
        events: dict[str, dict[str, tuple[int, float]]] = {}
        with open(self.log, encoding="utf-8") as f:
            for line in f:
                name, what, pid, when = line.split()
                events.setdefault(name, {})[what] = (int(pid), float(when))
        return events


class RealVerify(VerifyCheckout):
    def test_the_slow_independent_steps_run_at_the_same_time(self) -> None:
        out, _ = self.start().communicate(timeout=300)
        events = self.stub_events()
        self.assertEqual(sorted(events), sorted(SLOW), out)
        starts = [events[n]["start"][1] for n in SLOW]
        ends = [events[n]["end"][1] for n in SLOW]
        self.assertLess(max(starts), min(ends), "each slow step started only after another had ended: they ran one after the other")

    def test_their_results_print_once_each_in_a_fixed_order_after_the_foreground_steps(self) -> None:
        out, _ = self.start().communicate(timeout=300)
        lines = out.splitlines()
        at = {n: [i for i, line in enumerate(lines) if re.match(rf"^(ok|FAIL) +{n} ", line)] for n in (*SLOW, "build")}
        for name, found in at.items():
            self.assertEqual(len(found), 1, f"{name}: {out}")
        self.assertLess(at["build"][0], at[SLOW[0]][0])
        self.assertEqual(sorted(at[n][0] for n in SLOW), [at[n][0] for n in SLOW])
        self.assertTrue(all(re.match(rf"^ok +{n} ", lines[at[n][0]]) for n in SLOW), out)

    def test_a_failing_slow_step_fails_the_run_keeps_its_log_and_does_not_hide_the_others(self) -> None:
        p = self.start(STUB_FAIL="hook-tests")
        out, _ = p.communicate(timeout=300)
        self.assertEqual(p.returncode, 1)
        self.assertRegex(out, r"FAIL  hook-tests +\d+s\n")
        self.assertIn("Error: stub failed", out)
        self.assertRegex(out, r"ok    firebase-rules ")
        self.assertTrue(out.rstrip().endswith("verify: FAILED"))
        with open(os.path.join(self.repo, "tally-verify", "hook-tests.log"), encoding="utf-8") as f:
            self.assertIn("Error: stub failed", f.read())

    def test_a_signal_ends_the_running_slow_steps_too(self) -> None:
        p = self.start(STUB_SLEEP="60")
        deadline = time.time() + 120
        while time.time() < deadline and len(self.stub_events()) < len(SLOW):
            time.sleep(0.1)
        events = self.stub_events()
        self.assertEqual(sorted(events), sorted(SLOW), "the slow steps never started")
        pids = [events[n]["start"][0] for n in SLOW]
        os.kill(p.pid, signal.SIGTERM)
        p.communicate(timeout=60)
        self.assertEqual(p.returncode, -signal.SIGTERM)
        deadline = time.time() + 10
        alive = pids
        while alive and time.time() < deadline:
            alive = [pid for pid in alive if pid_alive(pid)]
            time.sleep(0.1)
        self.assertEqual(alive, [], "a slow step outlived the signal that ended the run")


STALE_HEAD = "These mutants' numbers in firebase/test/fuzz-cases.json are out of date, so each was searched in full:"
STALE_RENEW = "Renew them with: cd firebase && npm run renew-fuzz-cases"


def report(*numbers: tuple[str, int | str, int]) -> str:
    """A report as staleReport in firebase/test/fuzz-known.ts writes it, one line per (mutant, old, new)."""
    lines = [STALE_HEAD, *(f"  {what}: {old}, now {now}" for what, old, now in numbers), STALE_RENEW]
    return "\n".join(lines) + "\n"


class StaleFuzzCases(VerifyCheckout):
    """M2-183.1: the firebase-rules step shows the fuzz mutants' case numbers that are out of date (fuzz-known.ts), else nothing."""

    def output(self, **extra: str) -> str:
        out, _ = self.start(**extra).communicate(timeout=300)
        return out

    def after_rules(self, out: str) -> list[str]:
        """The indented lines under the firebase-rules result line, without that indent."""
        lines = out.splitlines()
        at = [i for i, line in enumerate(lines) if re.match(r"^(ok|FAIL) +firebase-rules ", line)]
        self.assertEqual(len(at), 1, out)
        below = []
        for line in lines[at[0] + 1 :]:
            if not line.startswith("      "):
                break
            below.append(line[6:])
        return below

    def test_the_report_lines_in_the_source_are_the_ones_these_tests_write(self) -> None:
        # trace: M2-183.1
        source = (ROOT / "firebase" / "test" / "fuzz-known.ts").read_text(encoding="utf-8")
        self.assertIn(f'"{STALE_HEAD}"', source)
        self.assertIn("`Renew them with: ${RENEW}`", source)
        self.assertIn(f'RENEW = "{STALE_RENEW.partition(": ")[2]}"', source)

    def test_a_passing_step_shows_the_report_and_no_other_line_of_the_log(self) -> None:
        # trace: M2-183.1
        stale = report(("Create list: unknown key", 12, 15), ("Join: single use", "none", 700))
        out = self.output(STUB_REPORT=f"PASS test/fuzz.test.ts\n  a line before\n{stale}  a line after\nTests: 1 passed\n")
        self.assertRegex(out, r"\nok    firebase-rules ")
        self.assertEqual(self.after_rules(out), stale.splitlines(), out)

    def test_a_log_with_no_report_shows_nothing(self) -> None:
        # trace: M2-183.1
        out = self.output(STUB_REPORT="PASS test/fuzz.test.ts\n  Create list: 12, now 15\nRenew them with care\n")
        self.assertRegex(out, r"\nok    firebase-rules ")
        self.assertEqual(self.after_rules(out), [], out)
        self.assertNotIn("Renew them", out)

    def test_the_reports_of_several_mutant_files_print_as_one(self) -> None:
        # trace: M2-183.1
        two = report(("a", 1, 2)) + "  a line between\nPASS test/fuzz-mutants-1.test.ts\n" + report(("b", 3, 4))
        out = self.output(STUB_REPORT=two)
        self.assertEqual(self.after_rules(out), [STALE_HEAD, "  a: 1, now 2", "  b: 3, now 4", STALE_RENEW], out)

    def test_an_unindented_line_ends_a_report_that_lost_its_renew_line(self) -> None:
        # trace: M2-183.1
        cut_off = f"{STALE_HEAD}\n  a: 1, now 2\nPASS test/fuzz.test.ts\n  not a number of the report\n"
        out = self.output(STUB_REPORT=cut_off)
        self.assertEqual(self.after_rules(out), [STALE_HEAD, "  a: 1, now 2"], out)

    def test_a_long_report_is_cut_at_twelve_numbers_and_still_names_the_command(self) -> None:
        # trace: M2-183.1
        for count, cut in ((12, 0), (13, 1), (40, 28)):
            with self.subTest(count):
                stale = report(*((f"mutant {i}", i, i + 1) for i in range(count)))
                out = self.output(STUB_REPORT=stale)
                expected = stale.splitlines()[: 1 + min(count, 12)]
                if cut:
                    expected.append(f"  ... {cut} more in {self.repo}/tally-verify/firebase-rules.log")
                self.assertEqual(self.after_rules(out), [*expected, STALE_RENEW], out)

    def test_a_failing_step_shows_the_report_too_and_stays_failed(self) -> None:
        # trace: M2-183.1
        p = self.start(STUB_REPORT=report(("a", 1, 2)), STUB_FAIL="firebase-rules")
        out, _ = p.communicate(timeout=300)
        self.assertEqual(p.returncode, 1, out)
        self.assertRegex(out, r"\nFAIL  firebase-rules ")
        self.assertIn(f"      {STALE_HEAD}\n        a: 1, now 2\n      {STALE_RENEW}\n", out)
        self.assertTrue(out.rstrip().endswith("verify: FAILED"))

    def test_a_skipped_step_does_not_show_the_report_an_earlier_run_left(self) -> None:
        # trace: M2-183.1
        os.makedirs(os.path.join(self.repo, "tally-verify"))
        self.write("tally-verify/firebase-rules.log", report(("a", 1, 2)))
        for what, scope, extra in (("scoped out", "skip firebase-rules", {}), ("SKIP_FIREBASE", "run", {"SKIP_FIREBASE": "1"})):
            with self.subTest(what):
                self.write("scripts/ci_scope.py", f"import sys\nif sys.argv[1] == 'local-steps':\n    print('{scope}')\n")
                out = self.output(**extra)
                self.assertRegex(out, r"\nskip  firebase-rules |^skip  firebase-rules ")
                self.assertNotIn("firebase-rules", self.stub_events(), out)
                self.assertNotIn(STALE_HEAD, out)
                self.assertNotIn("Renew them", out)


class TaskFileSizeWarning(VerifyCheckout):
    """M2-303.1: the tasks-validate step shows the warnings of tasks.py (the task file is near the size guard) also when it passes."""

    WARNINGS = ["warning: docs/tasks.toml is 950001 bytes", "warning: longest notes of done rows: M0-01 (100 bytes)"]

    def output(self, lines: list[str], status: int = 0) -> str:
        stub = f"import sys\nprint('ok: 2 tasks')\nfor line in {lines!r}:\n    print(line, file=sys.stderr)\nsys.exit({status})\n"
        self.write("scripts/tasks.py", stub)
        out, _ = self.start(STUB_SLEEP="0").communicate(timeout=300)
        return out

    def after_validate(self, out: str) -> tuple[str, list[str]]:
        """The result word of the tasks-validate step and the indented lines under its line, without that indent."""
        lines = out.splitlines()
        at = [i for i, line in enumerate(lines) if re.match(r"^(ok|FAIL) +tasks-validate ", line)]
        self.assertEqual(len(at), 1, out)
        below = []
        for line in lines[at[0] + 1 :]:
            if not line.startswith("      "):
                break
            below.append(line[6:])
        return lines[at[0]].split()[0], below

    def test_a_passing_step_shows_the_warning_lines_and_no_other(self) -> None:
        # trace: M2-303.1
        out = self.output(["a note: warning: not a warning line", *self.WARNINGS])
        self.assertEqual(self.after_validate(out), ("ok", self.WARNINGS), out)

    def test_a_passing_step_without_a_warning_shows_nothing(self) -> None:
        # trace: M2-303.1
        out = self.output(["something else"])
        self.assertEqual(self.after_validate(out), ("ok", []), out)

    def test_a_failing_step_shows_its_details_once(self) -> None:
        # trace: M2-303.1
        out = self.output(["error: broken", self.WARNINGS[0]], status=1)
        self.assertEqual(self.after_validate(out)[0], "FAIL", out)
        self.assertEqual(out.count(self.WARNINGS[0]), 1, out)


if __name__ == "__main__":
    unittest.main()
