"""M2-224: scripts/hooks/run_parallel.py runs a list of commands side by side and fails when any of them did not pass.
Run: python3 -I -m unittest discover -s scripts/hooks

trace: M2-224.1
"""

import contextlib
import io
import os
import shlex
import signal
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from collections.abc import Callable, Sequence
from typing import Any, NoReturn
from unittest import mock

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)
import run_parallel

HERE = os.path.dirname(os.path.abspath(__file__))
RUNNER = os.path.join(HERE, "run_parallel.py")

# A helper each fixture command may use: `mark NAME` creates a file, `wait NAME` waits (at most 10 s) until it exists.
PRELUDE = """import os, sys, time
D = os.path.dirname(os.path.abspath(__file__))
def mark(name):
    open(os.path.join(D, name), "w").close()
def wait(name):
    end = time.time() + 10
    while not os.path.exists(os.path.join(D, name)):
        if time.time() > end:
            sys.exit("never saw " + name)
        time.sleep(0.01)
def say(text, stream=None):
    print(text, file=stream or sys.stdout, flush=True)
"""

# Runs the runner and raises a signal on a thread other than the main one, once the main thread waits for a command: the signal's
# flag is set and the main thread's wait is not interrupted, as when the signal lands just before that wait begins.
SIGNAL_BESIDE_THE_WAIT = """import os, signal, sys, threading, time
runner, first, number, sent = sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4]
sys.path.insert(0, os.path.dirname(runner))
import run_parallel

def main_waits_for_a_command():
    frame = sys._current_frames()[threading.main_thread().ident]
    if (frame.f_code.co_filename, frame.f_code.co_name) != (threading.__file__, "wait"):
        return False
    while frame and not frame.f_code.co_filename.endswith(os.path.join("concurrent", "futures", "_base.py")):
        frame = frame.f_back
    return frame is not None

def signal_beside_the_wait():
    end = time.time() + 10
    while not (os.path.exists(first) and main_waits_for_a_command()):
        if time.time() > end:
            print("the main thread never waited", flush=True)
            os._exit(3)
        time.sleep(0.01)
    time.sleep(0.3)  # the frame is seen just before the wait blocks
    with open(sent, "w", encoding="utf-8") as f:
        f.write(str(time.time()))
    signal.pthread_kill(threading.get_ident(), number)

threading.Thread(target=signal_beside_the_wait, daemon=True).start()
sys.exit(run_parallel.main(["run_parallel.py", "--jobs", "1"]))
"""


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory(prefix="run-parallel-test-")
        self.addCleanup(tmp.cleanup)
        self.dir = tmp.name

    def command(self, name: str, body: str) -> str:
        path = os.path.join(self.dir, name + ".py")
        with open(path, "w", encoding="utf-8") as f:
            f.write(PRELUDE + body)
        return shlex.join([sys.executable, "-I", path])

    def has(self, name: str) -> bool:
        return os.path.exists(os.path.join(self.dir, name))

    def run_list(self, lines: Sequence[str], *options: str) -> tuple[int, str]:
        r = subprocess.run(
            [sys.executable, "-I", RUNNER, *options], input="".join(f"{ln}\n" for ln in lines), capture_output=True, text=True, cwd=self.dir, timeout=60
        )
        return r.returncode, r.stdout + r.stderr

    def block(self, out: str, command: str) -> list[str]:
        """The lines between the head line of `command` and its end line."""
        lines = out.splitlines()
        head = next(i for i, ln in enumerate(lines) if command in ln and ("::group::" in ln or ln.startswith("FAIL")))
        end = next(i for i in range(head + 1, len(lines)) if lines[i] in ("::endgroup::", run_parallel.END + command))
        return lines[head + 1 : end]

    def alive(self, pid: int) -> bool:
        try:
            with open(f"/proc/{pid}/stat", encoding="utf-8") as f:
                return f.read().rsplit(")", 1)[1].split()[0] != "Z"
        except FileNotFoundError:
            return False

    def assert_dies(self, pid: int) -> None:
        end = time.time() + 5
        while self.alive(pid) and time.time() < end:
            time.sleep(0.02)
        self.assertFalse(self.alive(pid), f"process {pid} is still alive")


class Passing(Fixture):
    def test_every_command_runs_and_a_clean_list_passes(self) -> None:
        commands = [self.command(f"c{i}", f"mark('ran{i}')\nsay('out{i}')\n") for i in range(6)]
        rc, out = self.run_list(commands, "--jobs", "4")
        self.assertEqual(rc, 0, out)
        for i, command in enumerate(commands):
            self.assertTrue(self.has(f"ran{i}"), out)
            self.assertEqual(self.block(out, command), [f"out{i}"])
        self.assertIn("6 commands, all passed", out)

    def test_comments_and_blank_lines_are_not_commands(self) -> None:
        rc, out = self.run_list(["# a comment", "", "   ", "  " + self.command("a", "mark('a')\n")])
        self.assertEqual(rc, 0, out)
        self.assertIn("1 commands, all passed", out)

    def test_no_more_than_the_given_number_run_at_once_and_that_many_do(self) -> None:
        body = (
            "d = os.path.join(D, 'running'); os.makedirs(d, exist_ok=True)\n"
            "me = os.path.join(d, str(os.getpid())); open(me, 'w').close()\n"
            "end = time.time() + 5\n"
            "while len(os.listdir(d)) < 3 and time.time() < end: time.sleep(0.01)\n"
            "time.sleep(0.2); say('saw %d' % len(os.listdir(d))); time.sleep(0.2); os.remove(me)\n"
        )
        rc, out = self.run_list([self.command(f"c{i}", body) for i in range(6)], "--jobs", "3")
        self.assertEqual(rc, 0, out)
        seen = [int(ln.split()[1]) for ln in out.splitlines() if ln.startswith("saw ")]
        self.assertEqual((len(seen), max(seen)), (6, 3), out)

    def test_a_command_reads_nothing_from_the_list(self) -> None:
        rc, out = self.run_list([self.command("a", "say(repr(sys.stdin.read()))\n"), self.command("b", "mark('b')\n")], "--jobs", "1")
        self.assertEqual(rc, 0, out)
        self.assertIn("''", out.splitlines())
        self.assertTrue(self.has("b"), out)

    def test_a_child_that_keeps_the_output_open_does_not_hold_up_the_run(self) -> None:
        body = "import subprocess\np = subprocess.Popen(['sleep', '30']); say(str(p.pid))\n"
        command = self.command("a", body)
        start = time.time()
        rc, out = self.run_list([command])
        self.assertEqual(rc, 0, out)
        self.assertLess(time.time() - start, 20)
        os.kill(int(self.block(out, command)[0]), signal.SIGKILL)


class Failing(Fixture):
    def test_a_failing_command_fails_the_run_is_named_and_the_others_still_run(self) -> None:
        bad = self.command("bad", "say('why it failed', sys.stderr)\nsys.exit(3)\n")
        rc, out = self.run_list([self.command("a", "mark('a')\n"), bad, self.command("b", "mark('b')\n")], "--jobs", "1")
        self.assertEqual(rc, 1, out)
        self.assertTrue(self.has("a") and self.has("b"), out)
        self.assertEqual(self.block(out, bad), ["why it failed"])
        self.assertIn(f"exit 3: {bad}", out)
        self.assertIn("3 commands, 1 failed", out)

    def test_a_failed_command_is_not_folded_away(self) -> None:
        bad = self.command("bad", "sys.exit(1)\n")
        rc, out = self.run_list([bad])
        self.assertEqual(rc, 1, out)
        self.assertNotIn("::group::", out)

    def test_outputs_of_commands_side_by_side_are_not_mixed(self) -> None:
        a = self.command("a", "say('a1'); mark('A1'); wait('B1'); say('a2', sys.stderr); mark('A2'); wait('B2'); say('a3')\n")
        b = self.command("b", "wait('A1'); say('b1'); mark('B1'); wait('A2'); say('b2', sys.stderr); mark('B2'); sys.stdout.write('b3')\nsys.exit(1)\n")
        rc, out = self.run_list([a, b], "--jobs", "2")
        self.assertEqual(rc, 1, out)
        self.assertEqual(self.block(out, a), ["a1", "a2", "a3"], out)
        self.assertEqual(self.block(out, b), ["b1", "b2", "b3"], out)

    def test_output_that_is_not_utf_8_is_shown(self) -> None:
        rc, out = self.run_list([self.command("a", "sys.stdout.buffer.write(b'x\\xff\\n')\nsys.exit(1)\n")])
        self.assertEqual(rc, 1, out)
        self.assertIn("x�", out)

    def test_a_killed_command_fails(self) -> None:
        killed = self.command("killed", "say('before'); os.kill(os.getpid(), 9)\n")
        rc, out = self.run_list([killed])
        self.assertEqual(rc, 1, out)
        self.assertIn(f"killed by SIGKILL: {killed}", out)
        self.assertEqual(self.block(out, killed), ["before"])

    def test_a_command_is_named_as_it_starts(self) -> None:
        # A job that hits its own time limit kills the runner: the log must still say which commands had started.
        command = self.command("a", "say('x')\n")
        out = self.run_list([command])[1]
        self.assertLess(out.index(f"start {command}"), out.index("::group::"), out)

    def test_a_signal_without_a_name_is_reported_with_its_number_and_the_output(self) -> None:
        number = signal.SIGRTMIN + 1
        killed = self.command("killed", f"say('before'); os.kill(os.getpid(), {number})\n")
        rc, out = self.run_list([killed])
        self.assertEqual(rc, 1, out)
        self.assertIn(f"killed by signal {number}: {killed}", out)
        self.assertEqual(self.block(out, killed), ["before"])

    def test_a_hung_command_fails_and_its_whole_process_group_is_killed(self) -> None:
        body = "import subprocess\np = subprocess.Popen(['sleep', '60']); say(str(p.pid)); time.sleep(60)\n"
        hung = self.command("hung", body)
        rc, out = self.run_list([hung, self.command("after", "mark('after')\n")], "--jobs", "1", "--timeout", "5")
        self.assertEqual(rc, 1, out)
        self.assertIn(f"timed out after 5 s: {hung}", out)
        self.assertTrue(self.has("after"), out)
        self.assert_dies(int(self.block(out, hung)[0]))

    def test_a_command_that_cannot_start_fails_and_the_others_still_run(self) -> None:
        for line in ("./no-such-program --flag", "python3 'unbalanced", "true && false", "true | false", "true; false"):
            with self.subTest(line=line):
                rc, out = self.run_list([line, self.command("a", "mark('a')\n")], "--jobs", "1")
                self.assertEqual(rc, 1, out)
                self.assertIn(f"cannot start: {line}", out)
                self.assertTrue(self.has("a"), out)

    def test_an_empty_list_fails(self) -> None:
        for lines in ([], ["", "# only a comment"]):
            with self.subTest(lines=lines):
                rc, out = self.run_list(lines)
                self.assertEqual(rc, 1, out)
                self.assertIn("no commands", out)

    def test_bad_options_are_refused(self) -> None:
        for options in (("--jobs", "0"), ("--timeout", "0"), ("--jobs", "x")):
            with self.subTest(options=options):
                rc, out = self.run_list([self.command("a", "mark('a')\n")], *options)
                self.assertEqual(rc, 2, out)
                self.assertFalse(self.has("a"), out)


class InProcess(unittest.TestCase):
    """What only a fault or an unlucky moment reaches: run_one is replaced and main runs in this process."""

    def run_main(self, run_one: Callable[[str, int, run_parallel.Running], run_parallel.Result | None]) -> tuple[int, str]:
        handlers = {s: signal.getsignal(s) for s in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP)}
        out = io.StringIO()
        try:
            stdin = mock.patch.object(sys, "stdin", io.StringIO("one\n"))
            with mock.patch.object(run_parallel, "run_one", run_one), stdin, contextlib.redirect_stdout(out):
                rc = run_parallel.main(["run_parallel.py"])
        finally:
            for sig, handler in handlers.items():
                signal.signal(sig, handler)
        return rc, out.getvalue()

    def test_a_fault_of_the_runner_fails_the_command(self) -> None:
        def broken(command: str, timeout: int, running: run_parallel.Running) -> NoReturn:
            raise RuntimeError("boom")

        rc, out = self.run_main(broken)
        self.assertEqual(rc, 1, out)
        self.assertIn("runner error: one", out)
        self.assertIn("boom", out)

    def test_a_cancel_after_every_command_passed_still_fails_the_run(self) -> None:
        def cancelled_late(command: str, timeout: int, running: run_parallel.Running) -> run_parallel.Result:
            running.cancel("SIGTERM")
            return run_parallel.Result(None, 0.0, b"")

        rc, out = self.run_main(cancelled_late)
        self.assertEqual(rc, 1, out)
        self.assertIn("cancelled by SIGTERM", out)


class NeverStarted(Fixture):
    def test_a_command_without_a_result_fails_the_run(self) -> None:
        results = [run_parallel.Result(None, 0.1, b""), None]
        self.assertEqual(run_parallel.problems(["one", "two"], results), ["never started: two"])
        self.assertEqual(run_parallel.problems(["one"], [results[0]]), [])

    def test_a_command_started_while_the_run_is_cancelled_is_killed_too(self) -> None:
        real, entered, running = subprocess.Popen, threading.Event(), run_parallel.Running()

        def cancel_once_started() -> None:
            entered.wait(10)
            running.cancel("SIGTERM")

        canceller = threading.Thread(target=cancel_once_started)

        def popen(*args: Any, **kwargs: Any) -> subprocess.Popen[bytes]:
            p = real(*args, **kwargs)
            entered.set()
            canceller.join(0.5)  # the cancel arrives between the start and the runner noting the process
            return p

        canceller.start()
        with tempfile.TemporaryFile() as out, mock.patch.object(subprocess, "Popen", popen):
            p = running.start(["sleep", "30"], out.fileno())
        canceller.join(10)
        assert p is not None
        self.addCleanup(p.kill)
        self.assertEqual(p.wait(timeout=5), -signal.SIGKILL)

    def test_a_cancelled_run_stops_its_commands_and_names_those_never_started(self) -> None:
        for sig in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
            with self.subTest(sig=sig.name):
                pid_file = os.path.join(self.dir, "pid")
                first = self.command("first", "open(os.path.join(D, 'pid'), 'w').write(str(os.getpid())); mark('first'); time.sleep(60)\n")
                second = self.command("second", "mark('second')\n")
                for name in ("first", "pid"):
                    if self.has(name):
                        os.remove(os.path.join(self.dir, name))
                p = subprocess.Popen(
                    [sys.executable, "-I", RUNNER, "--jobs", "1"],
                    stdin=subprocess.PIPE,
                    stdout=subprocess.PIPE,
                    stderr=subprocess.STDOUT,
                    text=True,
                    cwd=self.dir,
                )
                assert p.stdin is not None and p.stdout is not None
                p.stdin.write(f"{first}\n{second}\n")
                p.stdin.close()
                end = time.time() + 10
                while not self.has("first") and time.time() < end:
                    time.sleep(0.01)
                p.send_signal(sig)
                out = p.stdout.read()
                p.stdout.close()
                self.assertEqual(p.wait(timeout=20), 1, out)
                self.assertIn(f"never started: {second}", out)
                self.assertIn(f"stopped by {sig.name}: {first}", out)
                self.assertFalse(self.has("second"), out)
                with open(pid_file, encoding="utf-8") as f:
                    self.assert_dies(int(f.read()))


class SignalTheWaitMisses(Fixture):
    """trace: M2-224.4"""

    def test_a_cancel_that_does_not_interrupt_the_wait_stops_the_run_before_the_command_ends(self) -> None:
        for sig in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
            with self.subTest(sig=sig.name):
                for name in ("first", "pid"):
                    if self.has(name):
                        os.remove(os.path.join(self.dir, name))
                first = self.command("first", "open(os.path.join(D, 'pid'), 'w').write(str(os.getpid())); mark('first'); time.sleep(20)\n")
                second = self.command("second", "mark('second')\n")
                sent = os.path.join(self.dir, "sent")
                argv = [sys.executable, "-I", "-c", SIGNAL_BESIDE_THE_WAIT, RUNNER, os.path.join(self.dir, "first"), str(int(sig)), sent]
                r = subprocess.run(argv, input=f"{first}\n{second}\n", capture_output=True, text=True, cwd=self.dir, timeout=60)
                ended = time.time()
                out = r.stdout + r.stderr
                self.assertEqual(r.returncode, 1, out)
                self.assertIn(f"stopped by {sig.name}: {first}", out)
                self.assertIn(f"never started: {second}", out)
                self.assertFalse(self.has("second"), out)
                with open(sent, encoding="utf-8") as f:
                    self.assertLess(ended - float(f.read()), 5, out)  # at once, with room for a loaded machine
                with open(os.path.join(self.dir, "pid"), encoding="utf-8") as f:
                    self.assert_dies(int(f.read()))

    def test_waking_while_no_command_has_ended_neither_cancels_nor_repeats_a_report(self) -> None:
        commands = [self.command(f"c{i}", "time.sleep(1)\n") for i in range(3)]
        rc, out = self.run_list(commands, "--jobs", "2")
        self.assertEqual(rc, 0, out)
        for command in commands:
            self.assertEqual(sum(ln.startswith("::group::") and ln.endswith(command) for ln in out.splitlines()), 1, out)
        self.assertIn("3 commands, all passed", out)


if __name__ == "__main__":
    unittest.main()
