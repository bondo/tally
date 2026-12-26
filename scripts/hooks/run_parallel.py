"""Runs a list of commands side by side and fails when any of them did not pass (M2-224: the CI `tasks` job uses it).

Usage: python3 -I scripts/hooks/run_parallel.py [--jobs N] [--timeout SECONDS]   (one command a line on stdin; blank and # lines are ignored)

A command is split like a shell's words and started without a shell (a shell operator is refused), with no stdin, in its own process group. Its stdout and
stderr go to its own file and are printed in one block when it ends, so no two outputs mix. The run fails when a command exits
non-zero, is killed, cannot start, runs longer than --timeout (its process group is then killed) or was never started, when the run
itself is cancelled, and when the list is empty. What a command leaves running is not stopped. Tests: test_run_parallel.py.
"""

import argparse
import concurrent.futures
import contextlib
import dataclasses
import os
import shlex
import signal
import subprocess
import sys
import tempfile
import threading
import time
from collections.abc import Sequence

END = "---- end of: "  # ends the block of a command that did not pass; a passing one is folded in a GitHub log group
PRINTING = threading.Lock()  # one print at a time, so a start line never lands inside a block
# The longest the main thread waits for a command before it wakes: Python runs a signal handler on the main thread only, and a signal
# that lands just before that wait, or on another thread, does not interrupt it (M2-224.4).
WAKE_SECONDS = 0.2


@dataclasses.dataclass
class Result:
    problem: str | None  # None when the command passed
    seconds: float
    output: bytes


class Running:
    """The process groups that are alive, so a cancelled run can kill them and start no more."""

    def __init__(self) -> None:
        self.lock = threading.RLock()
        self.processes: set[subprocess.Popen[bytes]] = set()
        self.cancelled: str | None = None

    def start(self, argv: list[str], out: int) -> subprocess.Popen[bytes] | None:
        with self.lock:
            if self.cancelled:
                return None
            p = subprocess.Popen(argv, stdin=subprocess.DEVNULL, stdout=out, stderr=subprocess.STDOUT, start_new_session=True)
            self.processes.add(p)
            return p

    def done(self, p: subprocess.Popen[bytes]) -> None:
        with self.lock:
            self.processes.discard(p)

    def cancel(self, name: str) -> None:
        # Runs in the signal handler, on the main thread, which starts no process itself. The lock waits out a start in progress, so
        # that command is killed too; it is re-entrant for a second signal that lands while the handler holds it.
        with self.lock:
            self.cancelled = name
            for p in self.processes:
                kill_group(p)


def kill_group(p: subprocess.Popen[bytes]) -> None:
    with contextlib.suppress(ProcessLookupError):
        os.killpg(p.pid, signal.SIGKILL)


def signal_name(number: int) -> str:
    try:
        return signal.Signals(number).name
    except ValueError:  # a real-time signal between SIGRTMIN and SIGRTMAX has no name
        return f"signal {number}"


def say(text: str) -> None:
    with PRINTING:
        print(text, flush=True)


def run_one(command: str, timeout: int, running: Running) -> Result | None:
    """The result of one command; None when the run was cancelled before it started."""
    start = time.monotonic()
    with tempfile.TemporaryFile() as out:
        try:
            lex = shlex.shlex(command, posix=True, punctuation_chars=True)
            lex.whitespace_split, lex.commenters = True, ""
            argv = list(lex)
            if any(w and set(w) <= set(lex.punctuation_chars) for w in argv):  # without a shell, && would be one more argument: a pass
                raise ValueError("needs a shell")
            p = running.start(argv, out.fileno())
        except (OSError, ValueError) as e:
            return Result("cannot start", time.monotonic() - start, f"{e}\n".encode())
        if p is None:
            return None
        say(f"start {command}")  # a job stopped at its time limit kills the runner: the log still names what was running
        problem = None
        try:
            code = p.wait(timeout=timeout)
        except subprocess.TimeoutExpired:
            kill_group(p)
            p.wait()
            problem = f"timed out after {timeout} s"
        else:
            if running.cancelled and code != 0:
                problem = f"stopped by {running.cancelled}"
            elif code < 0:
                problem = f"killed by {signal_name(-code)}"
            elif code > 0:
                problem = f"exit {code}"
        finally:
            running.done(p)
        out.seek(0)
        return Result(problem, time.monotonic() - start, out.read())


def report(command: str, result: Result) -> None:
    text = result.output.decode("utf-8", "replace")
    if text and not text.endswith("\n"):
        text += "\n"
    if result.problem is None:
        say(f"::group::ok   {result.seconds:6.1f}s  {command}\n{text}::endgroup::")
    else:
        say(f"FAIL {result.seconds:6.1f}s  {command} ({result.problem})\n{text}{END}{command}")


def problems(commands: Sequence[str], results: Sequence[Result | None]) -> list[str]:
    """One line per command that did not pass; a command without a result was never started."""
    found = []
    for i, command in enumerate(commands):
        result = results[i] if i < len(results) else None
        if result is None:
            found.append(f"never started: {command}")
        elif result.problem is not None:
            found.append(f"{result.problem}: {command}")
    return found


def positive(text: str) -> int:
    value = int(text)
    if value < 1:
        raise argparse.ArgumentTypeError("needs a whole number of at least 1")
    return value


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(prog="run_parallel.py")
    ap.add_argument("--jobs", type=positive, default=4)
    ap.add_argument("--timeout", type=positive, default=600, help="seconds one command may run")
    args = ap.parse_args(argv[1:])
    commands = [ln.strip() for ln in sys.stdin.read().splitlines() if ln.strip() and not ln.strip().startswith("#")]
    if not commands:
        print("run_parallel: no commands on stdin", file=sys.stderr)
        return 1
    running = Running()
    for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
        signal.signal(sig, lambda number, _frame: running.cancel(signal.Signals(number).name))
    results: list[Result | None] = [None] * len(commands)
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.jobs) as pool:
        futures = {pool.submit(run_one, command, args.timeout, running): i for i, command in enumerate(commands)}
        pending = set(futures)
        while pending:
            done, pending = concurrent.futures.wait(pending, timeout=WAKE_SECONDS, return_when=concurrent.futures.FIRST_COMPLETED)
            for future in done:
                i = futures[future]
                try:
                    results[i] = future.result()
                except Exception as e:  # justified: any fault of the runner fails that command, loudly
                    results[i] = Result("runner error", 0.0, f"{e!r}\n".encode())
                result = results[i]
                if result is not None:
                    report(commands[i], result)
    failed = problems(commands, results)
    if running.cancelled:
        failed = failed or [f"cancelled by {running.cancelled}"]
    for line in failed:
        print(line)
    print(f"{len(commands)} commands, " + (f"{len(failed)} failed" if failed else "all passed"), flush=True)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
