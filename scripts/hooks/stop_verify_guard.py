#!/usr/bin/env python3
"""Stop hook (M1-162): refuse to end the turn while this session's scripts/verify.sh run is alive.

scripts/verify.sh writes <git dir>/tally-verify-<pid>.running (lines pid=, session=, root=, started=) and removes it on every
exit, failures and interrupts included. Hook input (stdin JSON): session_id, cwd, stop_hook_active. The project is
CLAUDE_PROJECT_DIR, else the cwd; only markers in its own git dir count. A marker blocks only when all of these hold:
its session is this session (CLAUDE_CODE_SESSION_ID of the run; a run outside a session never blocks), its root is this
checkout, it started at most MAX_AGE_SECONDS ago, and its pid is alive with scripts/verify.sh on its command line (a dead or
reused pid does not block). A repeated stop (stop_hook_active) is blocked too, so a block ends only when the run ends or
the age cap passes. The cap (3 h) is about three times the slowest full local run seen (about an hour, Gradle gate self-tests
included), so a hung run (a stuck Gradle daemon) holds the turn open for at most that long. Never fails the session: bad
input or any error allows the stop (exit 0, no output).
"""

import glob
import json
import os
import subprocess
import sys
import time

MAX_AGE_SECONDS = 3 * 3600
FUTURE_SLACK_SECONDS = 60
PATTERN = "tally-verify-*.running"


def git_paths(path: str) -> tuple[str, str] | None:
    """(top level, absolute git dir) of the checkout at path, or None."""
    try:
        r = subprocess.run(["git", "-C", path, "rev-parse", "--show-toplevel", "--absolute-git-dir"], capture_output=True, text=True, timeout=10)
    except (OSError, subprocess.SubprocessError):
        return None
    lines = r.stdout.splitlines()
    return (lines[0], lines[1]) if r.returncode == 0 and len(lines) == 2 else None


def fields_of(path: str) -> dict[str, str]:
    try:
        with open(path, encoding="utf-8") as f:
            text = f.read(4096)
    except (OSError, ValueError):
        return {}
    pairs = (line.partition("=") for line in text.splitlines())
    return {k.strip(): v.strip() for k, sep, v in pairs if sep}


def is_live_verify(pid: int) -> bool:
    """True when pid is a live process whose command line runs a verify.sh (a dead or reused pid is not)."""
    try:
        os.kill(pid, 0)
    except OSError:
        return False
    try:
        r = subprocess.run(["ps", "-o", "args=", "-p", str(pid)], capture_output=True, text=True, timeout=10)
    except (OSError, subprocess.SubprocessError):
        return False
    return r.returncode == 0 and any(os.path.basename(t) == "verify.sh" for t in r.stdout.split())


def blocking_run(fields: dict[str, str], session: str, top: str, now: int) -> tuple[int, int] | None:
    """The (pid, started) of a marker that blocks this stop, else None."""
    try:
        pid, started = int(fields["pid"]), int(fields["started"])
    except (KeyError, ValueError):
        return None
    if pid <= 1 or fields.get("session") != session or not fields.get("root"):
        return None
    if os.path.realpath(fields["root"]) != os.path.realpath(top):
        return None
    if not now - MAX_AGE_SECONDS <= started <= now + FUTURE_SLACK_SECONDS:
        return None
    return (pid, started) if is_live_verify(pid) else None


def reason(pid: int, started: int, now: int) -> str:
    minutes = max(0, now - started) // 60
    return (
        f"scripts/verify.sh is still running (pid {pid}, started {minutes} min ago). Do not end your turn: wait for it in "
        "the foreground (a Monitor or until-loop on its output) until it prints its last line, then act on the result."
    )


def main() -> None:
    data = json.load(sys.stdin)
    session = data.get("session_id") if isinstance(data, dict) else None
    if not isinstance(session, str) or not session:
        return
    project = os.environ.get("CLAUDE_PROJECT_DIR")
    if not project or not os.path.isdir(project):
        project = data.get("cwd") if isinstance(data.get("cwd"), str) else os.getcwd()
    paths = git_paths(project)
    if not paths:
        return
    top, git_dir = paths
    now = int(time.time())
    for marker in sorted(glob.glob(os.path.join(glob.escape(git_dir), PATTERN))):
        run = blocking_run(fields_of(marker), session, top, now)
        if run:
            print(json.dumps({"decision": "block", "reason": reason(*run, now)}))
            return


if __name__ == "__main__":
    try:
        main()
    except Exception as e:  # never fail the session: any error allows the stop
        print(f"stop_verify_guard: {e}", file=sys.stderr)
    sys.exit(0)
