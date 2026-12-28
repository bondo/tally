"""M1-162: scripts/verify.sh leaves a marker while it runs, and the Stop hook refuses to end the turn while that run lives.
Run: python3 -I -m unittest discover -s scripts/hooks"""

import contextlib
import functools
import json
import os
import random
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from collections.abc import Callable

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
HOOK = os.path.join(HERE, "stop_verify_guard.py")
VERIFY = os.path.join(ROOT, "scripts", "verify.sh")
STRESS_RUNS = 30  # random-instant interrupts in test_random_instant_interrupts_are_never_dropped
SID = "11111111-2222-3333-4444-555555555555"
ENV_NAMES = ("CLAUDE_PROJECT_DIR", "CLAUDE_CODE_SESSION_ID")


def clean_env(env: dict[str, str] | None = None) -> dict[str, str]:
    e = {k: v for k, v in os.environ.items() if k not in ENV_NAMES}
    e.update(env or {})
    return e


def git_repo() -> str:
    d = os.path.realpath(tempfile.mkdtemp())
    subprocess.run(["git", "init", "-q", d], check=True)
    return d


def git_dir(repo: str) -> str:
    return subprocess.run(["git", "-C", repo, "rev-parse", "--absolute-git-dir"], capture_output=True, text=True, check=True).stdout.strip()


def markers(repo: str) -> list[str]:
    return sorted(n for n in os.listdir(git_dir(repo)) if n.startswith("tally-verify-"))


def write_marker(repo: str, pid: int, session: str = SID, started: int | None = None, root: str | None = None, text: str | None = None) -> str:
    path = os.path.join(git_dir(repo), f"tally-verify-{pid}.running")
    if text is None:
        text = f"pid={pid}\nsession={session}\nroot={root or repo}\nstarted={int(time.time()) if started is None else started}\n"
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)
    return path


def wait_for(cond: Callable[[], object], seconds: float = 20) -> bool:
    end = time.time() + seconds
    while time.time() < end:
        if cond():
            return True
        time.sleep(0.05)
    return False


def dead(pid: int | None) -> bool:
    """True once pid is gone or a zombie (an orphan's parent may never reap it)."""
    state = subprocess.run(["ps", "-o", "stat=", "-p", str(pid)], capture_output=True, text=True).stdout.strip()
    return state == "" or state.startswith("Z")


def read_pid(path: str) -> int | None:
    """The pid a test process wrote to path, or None while the file is missing or not yet written."""
    try:
        with open(path, encoding="utf-8") as f:
            return int(f.read())
    except (FileNotFoundError, ValueError):
        return None


def comsubs_after_signal_traps(script: str) -> list[int] | None:
    """Line numbers of code that runs a `$(...)` or backquote command substitution once the script has trapped HUP, INT or TERM
    (R2-01: bash 5.2 can fail a trap that lands while it expands one, with "unexpected EOF while looking for matching `)'", and
    the run then ignores the signal). Comment lines and arithmetic `$((...))` do not count. None (R3-01: fail closed) when no
    line sets a HUP, INT or TERM trap in any form (a `trap -` reset does not set one)."""
    lines = script.splitlines()
    first = next(
        (
            i
            for i, ln in enumerate(lines)
            if not ln.lstrip().startswith("#") and re.search(r"\btrap\s+(?!-\s)", ln) and re.search(r"\b(SIG)?(HUP|INT|TERM)\b", ln)
        ),
        None,
    )
    if first is None:
        return None
    return [i + 1 for i, ln in enumerate(lines[first:], first) if not ln.lstrip().startswith("#") and (re.search(r"\$\((?!\()", ln) or "`" in ln)]


SIGNAL_TRAP = re.compile(r"\s*trap '.*' (HUP|INT|TERM)$")


def code_lines(script: str) -> list[str]:
    return [ln for ln in script.splitlines() if ln.strip() and not ln.lstrip().startswith("#")]


def pre_trap_violations(script: str) -> list[str] | None:
    """R1-01: the code lines above the first HUP, INT or TERM trap, which run untrapped, other than `set`, a constant assignment, the EXIT
    trap and function definitions (a body runs later, when called, so it is skipped). None (fail closed) when there is no such trap."""
    lines = code_lines(script)
    first = next((i for i, ln in enumerate(lines) if SIGNAL_TRAP.match(ln)), None)
    if first is None:
        return None
    bad, body = [], False
    for ln in lines[:first]:
        if body:
            body = ln != "}"
        elif re.fullmatch(r"\w+\(\) \{", ln):
            body = True
        elif not (re.match(r"set\b", ln) or re.fullmatch(r"\w+=(?:[\w./:-]*|'[^']*')", ln) or re.fullmatch(r"trap '[^']*' EXIT", ln)):
            bad.append(ln.strip())
    return bad


RUNNERS = ("verify_run", "step", "step_launch", "step_join")  # verify.sh's own: each runs its command in the background under `wait`
SHELL_WORDS = frozenset(
    (
        ":",
        "[",
        "[[",
        "echo",
        "printf",
        "read",
        "local",
        "return",
        "exit",
        "kill",
        "wait",
        "trap",
        "cd",
        "set",
        "shift",
        "case",
        "esac",
        "for",
        "in",
        "if",
        "then",
        "else",
        "elif",
        "fi",
        "while",
        "until",
        "do",
        "done",
        "break",
        "continue",
        "export",
        "unset",
        "true",
        "false",
        "test",
    )
)


def foreground_violations(script: str) -> list[str] | None:
    """R1-02: the code lines under the signal traps (#489 (b): bash 5.2 jobs.c acts on a SIGINT that landed during a foreground child only
    when it reaps the child, so one landing after the child's cleanup is lost) with a simple command whose first word is not a shell
    builtin or keyword, an assignment, `command -v`, the step runner's own `"$@"` or one of verify.sh's runners. A variable, a quoted
    word or a redirect in command position, and a process substitution, are flagged. A command that
    is not on that list is flagged, whatever it is called. It is a tripwire for the common shapes, not a parser (a one-line `case x in a) git ..;; esac`
    or `trap 'git ..' DEBUG` pass, R3-01); the safety net for #489 is the runtime behaviour: `verify_run` puts every external command in the
    background under `wait`. A `( .. ) &` line is a background job, and `gradle() { ./gradlew ..; }` is a
    function that only runs as a step. None (fail closed) when there is no signal trap."""
    lines = code_lines(script)
    first = next((i for i, ln in enumerate(lines) if SIGNAL_TRAP.match(ln)), None)
    if first is None:
        return None
    bad = []
    for ln in lines[first:]:
        text = ln.replace('"$@"', "RUNNER_ARGS")  # the step runner's own command word: the one quoted expansion allowed in command position
        text = re.sub(r"'[^']*'|\"(?:[^\"\\]|\\.)*\"", "''", text)
        text = re.sub(r"\s#.*$", "", text)
        text = re.sub(r"\$\(\(.*?\)\)|\$\{[^}]*\}|(\w+=)\([^)]*\)", lambda m: (m.group(1) or "") + "X", text)  # arithmetic, ${..}, arrays
        if re.match(r"\s*\(.*\)\s*(?:[<>0-9].*)?&\s*$", text) or re.match(r"gradle\(\) \{", text):
            continue
        if re.search(r"[<>]\(", text):  # a process substitution runs its command in the foreground
            bad.append(ln.strip())
            continue
        text = re.sub(r"\d*[<>]&\d+|\d*[<>]{1,3}\s*[^\s;&|]+", "", text)  # redirections (`2>&1`, `>f`, `<<<x`): not a command
        text = re.sub(r"\bcommand -v\b", "command_v", text)  # the only use of `command`: a lookup, not a run
        for seg in re.split(r"&&|\|\||;;|;|\||&|[{}]|\bthen\b|\bdo\b|\belse\b", text):
            seg = re.sub(r"^\s*[^\s()]*\)\s*", "", seg)  # a case label
            seg = re.sub(r"^\s*\w+\(\)\s*", "", seg)  # a function definition
            words = [w for w in seg.replace("(", " ").replace(")", " ").split() if w != "!"]
            while words and (words[0] in ("if", "while", "until", "elif") or re.match(r"\w+(\[[^]]*\])?\+?=", words[0])):
                words.pop(0)
            if words and words[0] not in SHELL_WORDS and words[0] not in RUNNERS and words[0] not in ("command_v", "RUNNER_ARGS"):
                bad.append(ln.strip())
                break
    return bad


def marker_pid(repo: str) -> int:
    (name,) = markers(repo)
    return int(name.split("-")[2].split(".")[0])


def exec_done(pid: int) -> bool:
    """True once `pid` runs bash on verify.sh (its command line names it), i.e. the fork's exec is through."""
    try:
        with open(f"/proc/{pid}/cmdline", "rb") as f:
            return b"verify.sh" in f.read()
    except OSError:
        return False


def ended(p: subprocess.Popen[bytes]) -> bool:
    return p.poll() is not None


def run_hook(
    repo: str,
    session: str = SID,
    stdin: str | None = None,
    env: dict[str, str] | None = None,
    cwd: str | None = None,
    project_dir: bool = True,
    active: bool = False,
) -> subprocess.CompletedProcess[str]:
    e = clean_env(env)
    if project_dir:
        e["CLAUDE_PROJECT_DIR"] = repo
    if stdin is None:
        stdin = json.dumps(
            {"session_id": session, "transcript_path": "/nonexistent.jsonl", "cwd": cwd or repo, "hook_event_name": "Stop", "stop_hook_active": active}
        )
    return subprocess.run([sys.executable, "-I", HOOK], input=stdin, env=e, cwd=cwd or tempfile.gettempdir(), capture_output=True, text=True, timeout=60)


class HookCase(unittest.TestCase):
    def setUp(self) -> None:
        self.repo = git_repo()
        self.addCleanup(shutil.rmtree, self.repo, True)

    def fake_verify(self) -> subprocess.Popen[bytes]:
        """A live process whose command line names scripts/verify.sh, as a real run's does."""
        d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, d, True)
        os.makedirs(os.path.join(d, "scripts"))
        path = os.path.join(d, "scripts", "verify.sh")
        with open(path, "w") as f:
            f.write("sleep 60\n")
        p = subprocess.Popen(["bash", path], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
        self.addCleanup(self.stop, p)
        return p

    def stop(self, p: subprocess.Popen[bytes]) -> None:
        """Kills the process and its children (an orphaned sleep would outlive the test)."""
        if p.poll() is None:
            os.killpg(p.pid, signal.SIGKILL)
        p.wait()

    def blocked(self, r: subprocess.CompletedProcess[str]) -> str:
        self.assertEqual(r.returncode, 0, r.stderr)
        out: dict[str, str] = json.loads(r.stdout)
        self.assertEqual(out["decision"], "block")
        return out["reason"]

    def allowed(self, r: subprocess.CompletedProcess[str]) -> None:
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(r.stdout.strip(), "", "the hook must not block")


class Running(HookCase):
    def test_a_live_verify_run_of_this_session_blocks(self) -> None:
        p = self.fake_verify()
        write_marker(self.repo, p.pid)
        reason = self.blocked(run_hook(self.repo))
        for word in ("scripts/verify.sh", "still running", str(p.pid), "foreground", "Monitor"):
            self.assertIn(word, reason)

    def test_it_keeps_blocking_on_the_repeated_stop(self) -> None:
        """stop_hook_active does not let the turn end while the run lives (the pid and age checks end the block)."""
        p = self.fake_verify()
        write_marker(self.repo, p.pid)
        self.blocked(run_hook(self.repo, active=True))

    def test_without_project_dir_the_git_root_of_cwd_is_used(self) -> None:
        p = self.fake_verify()
        write_marker(self.repo, p.pid)
        sub = os.path.join(self.repo, "app", "src")
        os.makedirs(sub)
        self.blocked(run_hook(self.repo, cwd=sub, project_dir=False))


class Allowed(HookCase):
    def test_no_marker(self) -> None:
        self.allowed(run_hook(self.repo))

    def test_not_a_git_checkout(self) -> None:
        plain = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, plain, True)
        self.allowed(run_hook(plain))

    def test_stale_marker_with_a_dead_pid(self) -> None:
        p = self.fake_verify()
        write_marker(self.repo, p.pid)
        self.stop(p)
        self.allowed(run_hook(self.repo))

    def test_reused_pid_of_a_process_that_is_not_verify(self) -> None:
        p = subprocess.Popen(["sleep", "60"], start_new_session=True)
        self.addCleanup(self.stop, p)
        write_marker(self.repo, p.pid)
        self.allowed(run_hook(self.repo))

    def test_another_sessions_run(self) -> None:
        p = self.fake_verify()
        write_marker(self.repo, p.pid)
        self.allowed(run_hook(self.repo, session="99999999-0000-0000-0000-000000000000"))

    def test_a_run_outside_any_session(self) -> None:
        p = self.fake_verify()
        write_marker(self.repo, p.pid, session="")
        self.allowed(run_hook(self.repo))
        self.allowed(run_hook(self.repo, session=""))

    def test_a_marker_older_than_the_cap_or_from_the_future(self) -> None:
        p = self.fake_verify()
        path = write_marker(self.repo, p.pid, started=int(time.time()) - 3 * 3600 - 60)
        self.allowed(run_hook(self.repo))
        os.remove(path)
        write_marker(self.repo, p.pid, started=int(time.time()) + 3600)
        self.allowed(run_hook(self.repo))

    def test_a_marker_from_another_checkout(self) -> None:
        """Another checkout's run, same session and live pid, does not block this one: neither its git dir nor its root."""
        p = self.fake_verify()
        other = git_repo()
        self.addCleanup(shutil.rmtree, other, True)
        write_marker(other, p.pid)
        self.allowed(run_hook(self.repo))
        write_marker(self.repo, p.pid, root=other)
        self.allowed(run_hook(self.repo))

    def test_malformed_markers(self) -> None:
        p = self.fake_verify()
        now = int(time.time())
        for text in (
            "",
            "garbage",
            f"pid=abc\nsession={SID}\nroot={self.repo}\nstarted={now}\n",
            f"pid=0\nsession={SID}\nroot={self.repo}\nstarted={now}\n",
            f"pid=-1\nsession={SID}\nroot={self.repo}\nstarted={now}\n",
            f"pid=1\nsession={SID}\nroot={self.repo}\nstarted={now}\n",
            f"pid={p.pid}\nsession={SID}\nroot={self.repo}\nstarted=x\n",
            f"pid={p.pid}\nsession={SID}\nroot={self.repo}\n",
            f"session={SID}\nroot={self.repo}\nstarted={now}\n",
            "\xff\xfe binary",
        ):
            with self.subTest(text=text):
                path = write_marker(self.repo, p.pid, text=text)
                self.allowed(run_hook(self.repo))
                os.remove(path)

    def test_a_temp_file_is_not_a_marker(self) -> None:
        p = self.fake_verify()
        path = write_marker(self.repo, p.pid)
        os.rename(path, path + ".tmp")
        self.allowed(run_hook(self.repo))

    def test_bad_hook_input_never_fails(self) -> None:
        for stdin in ("", "x", "[]", "{}", json.dumps({"session_id": 5})):
            with self.subTest(stdin=stdin):
                self.allowed(run_hook(self.repo, stdin=stdin))


class VerifyMarker(HookCase):
    """The real scripts/verify.sh, copied into a scratch checkout whose guards step is a stub; every later step fails fast."""

    def checkout(self, guards: str, verify_text: str | None = None) -> None:
        os.makedirs(os.path.join(self.repo, "scripts"))
        if verify_text is None:
            shutil.copy(VERIFY, os.path.join(self.repo, "scripts", "verify.sh"))
        else:
            with open(os.path.join(self.repo, "scripts", "verify.sh"), "w", encoding="utf-8") as f:
                f.write(verify_text)
        with open(os.path.join(self.repo, "scripts", "guards.sh"), "w") as f:
            f.write("#!/usr/bin/env bash\n" + guards + "\n")
        os.chmod(os.path.join(self.repo, "scripts", "guards.sh"), 0o755)
        self.tmp = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.tmp, True)

    def start(self, session: str | None = SID, path_prefix: str | None = None, wrap: str | None = None) -> subprocess.Popen[bytes]:
        """Runs verify.sh as its own process group's leader, or under `bash -c wrap` (which names verify.sh as $0) leading it."""
        path = os.environ.get("PATH", "")
        env = clean_env({"TMPDIR": self.tmp, "SKIP_FIREBASE": "1", "PATH": f"{path_prefix}:{path}" if path_prefix else path})
        if session is not None:
            env["CLAUDE_CODE_SESSION_ID"] = session
        verify = os.path.join(self.repo, "scripts", "verify.sh")
        argv = ["bash", "-c", wrap, verify] if wrap else ["bash", verify, "--fast"]
        p = subprocess.Popen(argv, env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
        self.addCleanup(self.stop, p)
        return p

    def test_running_blocks_and_the_marker_names_the_run(self) -> None:
        self.checkout("sleep 60")
        p = self.start()
        # Wait for the renamed marker: `markers` also lists the .tmp it is written to first (issue 486, CI job 142440138960).
        self.assertTrue(wait_for(lambda: f"tally-verify-{p.pid}.running" in markers(self.repo)), "verify.sh wrote no marker")
        self.assertEqual(markers(self.repo), [f"tally-verify-{p.pid}.running"])
        with open(os.path.join(git_dir(self.repo), markers(self.repo)[0]), encoding="utf-8") as f:
            fields = dict(line.split("=", 1) for line in f.read().splitlines())
        self.assertEqual((fields["pid"], fields["session"], fields["root"]), (str(p.pid), SID, self.repo))
        self.assertLessEqual(abs(int(fields["started"]) - time.time()), 30)
        self.blocked(run_hook(self.repo))
        self.allowed(run_hook(self.repo, session="99999999-0000-0000-0000-000000000000"))

    def test_finished_run_removes_its_marker_even_when_it_fails(self) -> None:
        self.checkout("exit 0")
        p = self.start()
        self.assertEqual(p.wait(timeout=300), 1, "the later steps fail in the scratch checkout")
        self.assertEqual(markers(self.repo), [])
        self.allowed(run_hook(self.repo))

    def test_interrupted_run_removes_its_marker(self) -> None:
        for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
            with self.subTest(sig=sig):
                if not os.path.exists(os.path.join(self.repo, "scripts")):
                    self.checkout("sleep 60")
                p = self.start()
                self.assertTrue(wait_for(lambda: markers(self.repo)), "verify.sh wrote no marker")
                os.killpg(p.pid, sig)
                p.wait(timeout=60)
                self.assertEqual(p.returncode, -sig)
                self.assertEqual(markers(self.repo), [])
                self.allowed(run_hook(self.repo))

    def held_mv(self) -> str:
        return self.held("mv")

    def held(self, name: str) -> str:
        """A directory with a `name` command that ignores HUP, INT and TERM, writes `started`, runs the real command only once the test
        writes `go`, then writes `done`. A signal sent between `started` and `go` lands while verify.sh waits for that command, and the
        child then exits normally: as the real mv does when the signal arrives as it exits or between fork and exec (issue 486; #489)."""
        d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, d, True)
        with open(os.path.join(d, name), "w") as f:
            f.write(
                f"#!/bin/sh\ntrap '' HUP INT TERM\n: >'{d}/started'\nwhile [ ! -e '{d}/go' ]; do sleep 0.05; done\n"
                f"'{shutil.which(name)}' \"$@\"\nst=$?\n: >'{d}/done'\nexit $st\n"
            )
        os.chmod(os.path.join(d, name), 0o755)
        return d

    def assert_stopped_cleanly(self, p: subprocess.Popen[bytes], sig: signal.Signals) -> None:
        """The run ends soon after the signal, dies from it, never starts the step after guards, and leaves no marker."""
        self.assertTrue(wait_for(lambda: p.poll() is not None), f"verify.sh kept running after {sig.name}")
        self.assertEqual(p.returncode, -sig, f"verify.sh must die from {sig.name}, so its caller stops too")
        self.assertFalse(os.path.exists(os.path.join(self.tmp, "tally-verify", "hook-tests.log")), "verify.sh ran the next step")
        self.assertEqual(markers(self.repo), [])
        self.allowed(run_hook(self.repo))

    def reset(self, p: subprocess.Popen[bytes]) -> None:
        """Ends a subTest's run and its group and clears what it left (step logs, a killed run's marker), so the next signal is
        judged alone."""
        with contextlib.suppress(ProcessLookupError):
            os.killpg(p.pid, signal.SIGKILL)
        p.wait()
        shutil.rmtree(os.path.join(self.tmp, "tally-verify"), True)
        for name in markers(self.repo):
            os.remove(os.path.join(git_dir(self.repo), name))

    def test_a_signal_during_the_marker_rename_stops_the_run_and_removes_the_marker(self) -> None:
        """Issue 486: SIGINT while the rename's child exits normally let bash carry on into the guards step, marker in place."""
        self.checkout("sleep 60")
        for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
            with self.subTest(sig=sig):
                held = self.held_mv()
                started, go, done = (os.path.join(held, name) for name in ("started", "go", "done"))
                p = self.start(path_prefix=held)
                try:
                    self.assertTrue(wait_for(functools.partial(os.path.exists, started)), "verify.sh never ran mv")
                    os.killpg(p.pid, sig)
                    open(go, "w").close()
                    self.assertTrue(wait_for(functools.partial(os.path.exists, done)), "mv never finished")
                    self.assert_stopped_cleanly(p, sig)
                finally:
                    self.reset(p)

    def test_a_signal_stops_the_run_even_when_the_step_exits_normally(self) -> None:
        """A step whose command handles the signal and exits 0 (as a tool catching Ctrl-C may) must not let the run go on (in a
        git checkout, where the traps are set with the marker)."""
        self.checkout("trap 'exit 0' HUP INT TERM\nsh -c ': >\"$TMPDIR/guards-started\"; exec sleep 60'")
        started = os.path.join(self.tmp, "guards-started")
        for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
            with self.subTest(sig=sig):
                p = self.start()
                try:
                    self.assertTrue(wait_for(functools.partial(os.path.exists, started)), "the guards step never started")
                    os.killpg(p.pid, sig)
                    self.assert_stopped_cleanly(p, sig)
                finally:
                    self.reset(p)
                    with contextlib.suppress(FileNotFoundError):
                        os.remove(started)

    def test_a_signal_the_step_never_gets_does_not_wait_for_the_step(self) -> None:
        """R1-01: a signal that reaches verify.sh but not its step (sent to its pid alone, or by killpg just before the step is
        forked) ends the run at once and stops the step's whole tree (a script and the child it waits for), whether verify.sh
        leads its process group or runs under a shell."""
        self.checkout('echo $$ >"$TMPDIR/guards-pid"\nsh -c \'echo $$ >"$TMPDIR/guards-child"; : >"$TMPDIR/guards-started"; exec sleep 60\'\n:')
        started, *pids = (os.path.join(self.tmp, f"guards-{n}") for n in ("started", "pid", "child"))
        for under_shell in (False, True):
            for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
                with self.subTest(sig=sig, under_shell=under_shell):
                    p = self.start(wrap='bash "$0" --fast; exit 0' if under_shell else None)
                    try:
                        self.assertTrue(wait_for(functools.partial(os.path.exists, started)), "the guards step never started")
                        os.kill(marker_pid(self.repo), sig)
                        if under_shell:
                            self.assertTrue(wait_for(functools.partial(ended, p)), f"verify.sh kept running after {sig.name}")
                            self.assertEqual(markers(self.repo), [])
                        else:
                            self.assert_stopped_cleanly(p, sig)
                        for path in pids:
                            with open(path, encoding="utf-8") as f:
                                self.assertTrue(wait_for(functools.partial(dead, int(f.read()))), f"{path} outlived the run")
                    finally:
                        self.reset(p)
                        for path in (started, *pids):
                            with contextlib.suppress(FileNotFoundError):
                                os.remove(path)

    def test_a_signal_to_the_run_spares_its_pipeline_peer(self) -> None:
        """R1-01 self-review: verify.sh leading a job-control pipeline (`scripts/verify.sh | tee log`) stops itself and its steps
        on a signal, but not the peer that reads its output (it is in the run's process group, not below the run)."""
        self.checkout("sleep 60")
        peer = os.path.join(self.tmp, "peer-pid")
        for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
            with self.subTest(sig=sig):
                p = self.start(wrap='set -m; bash "$0" --fast | sh -c \'echo $$ >"$TMPDIR/peer-pid"; exec sleep 60\'')
                try:
                    # R2-02: the pid, not the file (`echo $$ >file` creates the file before it writes).
                    self.assertTrue(wait_for(lambda: markers(self.repo) and read_pid(peer)), "the pipeline never started")
                    pid = marker_pid(self.repo)
                    os.kill(pid, sig)
                    self.assertTrue(wait_for(functools.partial(dead, pid)), f"verify.sh kept running after {sig.name}")
                    self.assertEqual(markers(self.repo), [])
                    self.assertFalse(dead(read_pid(peer)), f"{sig.name} to verify.sh also stopped its pipeline peer")
                finally:
                    peer_pid = read_pid(peer)
                    if peer_pid:
                        with contextlib.suppress(ProcessLookupError):
                            os.kill(peer_pid, signal.SIGKILL)
                    self.reset(p)
                    with contextlib.suppress(FileNotFoundError):
                        os.remove(peer)

    def held_startup_run(self, name: str, sig: signal.Signals, wait_seconds: float = 10) -> bool:
        """Holds the startup command `name`, signals the run's group, and returns whether the run ended while the command was still held;
        then lets the command finish and checks the run stopped cleanly."""
        held = self.held(name)
        started, go, done = (os.path.join(held, n) for n in ("started", "go", "done"))
        p = self.start(path_prefix=held)
        try:
            self.assertTrue(wait_for(functools.partial(os.path.exists, started)), f"verify.sh never ran {name}")
            os.killpg(p.pid, sig)
            ended_early = wait_for(functools.partial(ended, p), wait_seconds)
            open(go, "w").close()
            self.assertTrue(wait_for(functools.partial(os.path.exists, done)), f"{name} never finished")
            self.assert_stopped_cleanly(p, sig)
            return ended_early
        finally:
            self.reset(p)

    def test_a_signal_during_any_command_verify_sh_starts_before_its_first_step_stops_the_run(self) -> None:
        """#489: the commands the run starts before its first step (`git rev-parse`, `mkdir`, `rm`, the `ci_scope.py` scope queries) run
        in the background under `wait`: a signal that lands while one runs, and that the command ignores, ends the run at once, while
        the command is still held (R1-05). The startup `rm` is also the handler's, which waits for it, so only the end state counts."""
        self.checkout("sleep 60")
        for name in ("git", "mkdir", "rm", "python3"):
            for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
                with self.subTest(command=name, sig=sig):
                    ended_early = self.held_startup_run(name, sig)
                    if name != "rm":
                        self.assertTrue(ended_early, f"verify.sh waited for {name} to finish before it stopped")

    def test_the_held_command_test_notices_a_startup_command_in_the_foreground(self) -> None:
        """R1-05: with `verify_run` taken off a startup command, the run lives until the held command finishes: the test above would fail."""
        with open(VERIFY, encoding="utf-8") as f:
            text = f.read()
        for name, call in (("git", "verify_run git rev-parse"), ("mkdir", "verify_run mkdir -p"), ("python3", "verify_run python3 -I scripts/ci_scope")):
            with self.subTest(command=name):
                self.assertIn(call, text)
                self.setUp()
                self.checkout("sleep 60", verify_text=text.replace(call, call.removeprefix("verify_run "), 1))
                self.assertFalse(self.held_startup_run(name, signal.SIGINT, wait_seconds=3), f"the run ended before the foreground {name} did")

    def test_random_instant_interrupts_are_never_dropped(self) -> None:
        """#489: SIGINT to the whole group at a random instant of the startup (12 of 4000 runs dropped one before the fix): a small sample."""
        self.checkout("sleep 60")
        rng = random.Random(489)
        for i in range(STRESS_RUNS):
            with self.subTest(run=i):
                p = self.start()
                try:
                    # only once bash has exec'd: a signal sent to the forked child before its exec is lost to the harness
                    self.assertTrue(wait_for(functools.partial(exec_done, p.pid)), "verify.sh never started")
                    time.sleep(rng.uniform(0, 0.15))
                    os.killpg(p.pid, signal.SIGINT)
                    self.assertTrue(wait_for(functools.partial(ended, p), 15), f"run {i}: verify.sh kept running after SIGINT")
                    self.assertEqual(p.returncode, -signal.SIGINT)
                    self.assertEqual(markers(self.repo), [])
                finally:
                    self.reset(p)

    def test_a_run_without_a_session_id_does_not_block(self) -> None:
        self.checkout("sleep 60")
        self.start(session=None)
        self.assertTrue(wait_for(lambda: markers(self.repo)), "verify.sh wrote no marker")
        self.allowed(run_hook(self.repo))


class NoCommandSubstitutionUnderTraps(unittest.TestCase):
    """R2-01: a trap that lands while bash 5.2 expands a command substitution can fail, and the signal is lost (reproduced at
    random in about 1 of 25 runs signalled at startup; the window is inside bash's parser, so no test can time it). verify.sh
    must run none once it has trapped HUP, INT and TERM (verify_on_signal's own `ps` runs after it resets them)."""

    TRAPS = "trap 'f HUP' HUP\ntrap 'f INT' INT\ntrap 'f TERM' TERM\n"

    def test_verify_sh_runs_none_under_its_traps(self) -> None:
        with open(VERIFY, encoding="utf-8") as f:
            self.assertEqual(comsubs_after_signal_traps(f.read()), [], "None: verify.sh has no signal trap line to scan from")

    @staticmethod
    def code(script: str) -> list[str]:
        return [ln for ln in script.splitlines() if ln.strip() and not ln.lstrip().startswith("#")]

    def test_the_signal_traps_are_set_before_anything_else_runs(self) -> None:
        """#489 (a): the `cd`, the git directory and the clock read ran before the traps (an untrapped startup window). Now the traps come
        before the first `cd`, so the substitution scan above covers the whole script."""
        with open(VERIFY, encoding="utf-8") as f:
            lines = self.code(f.read())
        trapped = [i for i, ln in enumerate(lines) if re.match(r"\s*trap '.*' (HUP|INT|TERM)$", ln)]
        first_cd = next(i for i, ln in enumerate(lines) if re.match(r"\s*(if \[\[.*\]\]; then )?cd\b", ln))
        self.assertEqual(len(trapped), 3, "the HUP, INT and TERM traps")
        self.assertLess(max(trapped), first_cd)

    def foreground_commands(self, script: str) -> list[str] | None:
        return foreground_violations(script)

    def test_verify_sh_runs_no_bare_external_command_under_its_traps(self) -> None:
        with open(VERIFY, encoding="utf-8") as f:
            self.assertEqual(self.foreground_commands(f.read()), [])

    def test_the_foreground_check_flags_a_bare_command_and_allows_the_runners(self) -> None:
        traps = "trap 'f HUP' HUP\ntrap 'f INT' INT\ntrap 'f TERM' TERM\n"
        for line in (
            "mkdir -p x",
            "x=1 && rm -f y",
            "if python3 -I a.py; then",
            "[ -z a ] || mv a b",
            "ps -A >o",
            "grep -v a f >g",
            "{ grep a f || tail -25 f; } | head -25",
            "x=1 && { sed -n 1p f | sed s/a/b/; }",
        ):
            with self.subTest(line=line):
                self.assertEqual(self.foreground_commands(traps + line + "\n"), [line])
        for line in ("verify_run mkdir -p x", "step a python3 -I a.py", 'printf "%s" "rm -f x"', "echo 'a && mv b c'", ': >"$log.time"'):
            with self.subTest(line=line):
                self.assertEqual(self.foreground_commands(traps + line + "\n"), [])

    def test_the_foreground_check_fails_closed_on_any_command_it_does_not_know(self) -> None:
        """R1-02: not a denylist. Anything that is not a shell builtin, keyword, assignment or one of verify.sh's runners is flagged."""
        traps = "trap 'f HUP' HUP\ntrap 'f INT' INT\ntrap 'f TERM' TERM\n"
        for line in (
            "gradle assemble",
            "./gradlew -q build",
            "./scripts/screenshots.sh verify",
            "bash -c 'x'",
            "npm test",
            "java -version",
            "cp a b",
            "ls x",
            "touch f",
            "x=1; env FOO=1 true",
            "if gradle x; then",
            "[ -n a ] && ./scripts/x.sh",
        ):
            with self.subTest(line=line):
                self.assertEqual(self.foreground_commands(traps + line + "\n"), [line])
        # R2-02: a builtin or a word that runs another command, a variable or redirect in command position, a process substitution
        for line in (
            "command git status",
            "command mkdir x",
            "$GIT status",
            '"$GIT" status',
            ">f git status",
            "2>f git status",
            "mapfile -t a < <(git ls-files)",
            "read -r x < <(git rev-parse HEAD)",
            "exec git status",
            "eval git status",
            "source x.sh",
            ". x.sh",
        ):
            with self.subTest(line=line):
                self.assertEqual(self.foreground_commands(traps + line + "\n"), [line])
        self.assertEqual(self.foreground_commands(traps + "if command -v nix >/dev/null 2>&1; then\n"), [])
        for line in (
            'gradle() { ./gradlew -q --console=plain "$@"; }',
            "local a=1",
            "x=$((y + 1))",
            'case "$x" in',
            "  *) y=1 ;;",
            "while IFS= read -r l; do",
            "done <f",
            "wait $!",
            "( trap - INT QUIT; exec mv a b ) &",
            "kill -s INT $$",
            "fi",
        ):
            with self.subTest(line=line):
                self.assertEqual(self.foreground_commands(traps + line + "\n"), [])

    def test_nothing_runs_above_the_traps_but_assignments_functions_and_the_exit_trap(self) -> None:
        """R1-01: the region above the first HUP, INT or TERM trap is untrapped. Every line there must be `set`, a constant assignment, a
        function definition (its body runs later) or the EXIT trap, so a `$(git ..)` or a bare `mkdir` above the traps is flagged."""
        good = "set -uo pipefail\nVERIFY_MARKER=\nverify_on_signal() {\n  table=$(ps -A)\n  rm -f x\n}\ntrap 'rm -f m' EXIT\ntrap 'f HUP' HUP\n"
        self.assertEqual(pre_trap_violations(good), [])
        for line in (
            "verify_git_dir=$(git rev-parse --absolute-git-dir)",
            'mkdir -p "${TMPDIR:-/tmp}/tally-verify"',
            "x=`date`",
            "cd ..",
            "printf -v t '%(%s)T' -1",
            "x=$y",
            "[ -z a ] || exit 1",
            "git status",
            "echo hi",
            # R2-01: more than an assignment on the line
            "x=1 git rev-parse --absolute-git-dir",
            "x=1; git rev-parse --absolute-git-dir",
            "x=a && mkdir b",
            "x=a | git status",
            "x=a & git status",
            "x='a' git status",
        ):
            with self.subTest(line=line):
                self.assertEqual(pre_trap_violations(good.replace("VERIFY_MARKER=\n", "VERIFY_MARKER=\n" + line + "\n")), [line])
        self.assertIsNone(pre_trap_violations("set -u\n"), "None: no signal trap to end the region (fails closed)")

    def test_verify_sh_runs_nothing_above_its_traps(self) -> None:
        with open(VERIFY, encoding="utf-8") as f:
            self.assertEqual(pre_trap_violations(f.read()), [])

    BASH_4 = re.compile(r"%\([^)]*\)T|\$\{[^}]*(?:,,|\^\^)|\bdeclare\s+-A|\bmapfile\b|\breadarray\b|&>>|\|&|\bcoproc\b|\bwait\s+-n\b|;;&|;&")

    def bash_4_constructs(self, script: str) -> list[str]:
        return [ln.strip() for ln in code_lines(script) if self.BASH_4.search(ln)]

    def test_verify_sh_uses_nothing_newer_than_bash_3_2(self) -> None:
        """R1-06: macOS's /bin/bash is 3.2; `printf '%(%s)T'` (bash 4.2) left the marker's `started=` empty, so the Stop hook ignored the run."""
        with open(VERIFY, encoding="utf-8") as f:
            self.assertEqual(self.bash_4_constructs(f.read()), [])

    def test_the_bash_3_2_check_flags_what_bash_3_2_lacks(self) -> None:
        flagged = ("printf -v t '%(%s)T' -1", "declare -A m", "mapfile -t a < f", "x=${y,,}", "x=${y^^}", "a |& b", "a &>> f", "wait -n", "coproc x { y; }")
        self.assertEqual([ln for ln in flagged if not self.bash_4_constructs(ln + "\n")], [], "not flagged")
        fine = ("date +%s", "printf '%s' 1", "x=${y%$'\\n'}", "read -r -d '' x", "wait $!", 'echo "$((SECONDS - 1))"')
        self.assertEqual([ln for ln in fine if self.bash_4_constructs(ln + "\n")], [], "flagged")

    def test_the_check_finds_the_traps_in_any_form(self) -> None:
        """R3-01: fail closed. Traps in another form still start the scan; a script without one is None, not a pass."""
        for traps in (
            'trap "f HUP" HUP\ntrap "f INT" INT\ntrap "f TERM" TERM\n',
            'for s in HUP INT TERM; do trap "f $s" "$s"; done\n',
            "trap 'f INT' SIGINT\n",
        ):
            with self.subTest(traps=traps):
                self.assertEqual(comsubs_after_signal_traps(traps + 'x="$(pwd -P)"\n'), [traps.count("\n") + 1])
        for script in ('x=$(pwd -P)\ntrap "rm -f m" EXIT\n', "f() { trap - EXIT HUP INT TERM; x=$(ps); }\n", ""):
            with self.subTest(script=script):
                self.assertIsNone(comsubs_after_signal_traps(script))

    def test_the_check_flags_a_substitution_after_the_traps(self) -> None:
        for line in ('x="$(date +%s)"', "x=$(pwd -P)", 'echo "a$([ 1 = 1 ] && echo b)"', "x=`date`", '  [ "$(wc -l <f)" -le 12 ]'):
            with self.subTest(line=line):
                self.assertEqual(comsubs_after_signal_traps("x=1\n" + self.TRAPS + "y=2\n" + line + "\n"), [6])

    def test_the_check_allows_what_does_not_substitute(self) -> None:
        for script in (
            "x=$(pwd -P)\n" + self.TRAPS + "y=2\n",  # before the traps
            self.TRAPS + 'printf "%s" "$((SECONDS - 1))"\n',  # arithmetic
            self.TRAPS + "  # a comment with `code` and $(this)\n",
        ):
            with self.subTest(script=script):
                self.assertEqual(comsubs_after_signal_traps(script), [])


class Wiring(unittest.TestCase):
    def test_settings_wire_the_stop_hook(self) -> None:
        with open(os.path.join(ROOT, ".claude", "settings.json"), encoding="utf-8") as f:
            stop = json.load(f)["hooks"]["Stop"]
        self.assertEqual(
            stop, [{"hooks": [{"type": "command", "command": 'python3 -I "$CLAUDE_PROJECT_DIR/scripts/hooks/stop_verify_guard.py"', "timeout": 30}]}]
        )


if __name__ == "__main__":
    unittest.main()
