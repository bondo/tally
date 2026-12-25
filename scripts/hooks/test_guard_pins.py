"""The SHA-256 pins of the guarded calls are data, in scripts/hooks/guard.pins beside pretooluse_guard.py (M2-244, issue #1343): a merge conflict
on a pin line used to leave conflict markers in the guard's own code, which then blocked every Bash, Edit and Write call of the session,
`git merge --abort` too. A pin file that is conflicted, missing or unreadable refuses the calls it pins and nothing else. A conflict in the
guard's code itself still blocks, so RECOVERY is the one command that merges main and keeps the guard runnable (docs/ORCHESTRATION.md section
7.1 quotes it; scripts/test_process_docs.py holds that).
Run: python3 -I -m unittest discover -s scripts/hooks"""

# trace: M2-244

import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from typing import Any
from unittest import mock

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)
import pretooluse_guard
from test_guard_merge_ready import land
from test_pretooluse_guard import TOOLING, clean_env, repo, run, sh

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
PINS = "scripts/hooks/guard.pins"
GUARD_REL = "scripts/hooks/pretooluse_guard.py"
PINNED = ("scripts/mark-ready.sh", "scripts/update-branch.sh", "scripts/merge_ready.py", "scripts/repo_slug.py")
SHA = "0123456789abcdef0123456789abcdef01234567"
MARK = "scripts/mark-ready.sh 12"
UPDATE = f"scripts/update-branch.sh 12 {SHA}"
MERGE = f"python3 -I scripts/merge_ready.py 12 {SHA} general"
CALLS = (MARK, UPDATE, MERGE)
CONFLICT_COPY = "/tmp/pretooluse_guard.conflict"
MAIN_COPY = "/tmp/pretooluse_guard.main"
# The way out of a merge that may conflict in the guard's code: merge and, when that left conflict markers in the guard, keep a copy and put
# main's guard back, all in one command, because the guard is not read again before the next one.
RECOVERY = (f"git merge --no-edit origin/main || {{ grep -q '^<<<<<<< ' {GUARD_REL} && cp {GUARD_REL} {CONFLICT_COPY} "
            f"&& git show origin/main:{GUARD_REL} > {MAIN_COPY} && cp {MAIN_COPY} {GUARD_REL}; }}")


def read_bytes(path: str) -> bytes:
    with open(path, "rb") as f:
        return f.read()


def committed(rel: str) -> bytes:
    """A committed file under scripts/, named from the repository root (written so test_prepush_scope can follow the read)."""
    return read_bytes(os.path.join(ROOT, "scripts", rel.removeprefix("scripts/")))


def write(d: str, rel: str, data: bytes) -> None:
    with open(os.path.join(d, rel), "wb") as f:
        f.write(data)


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def pins_text(entries: dict[str, str]) -> bytes:
    return "".join(f"{pin}  {name}\n" for name, pin in entries.items()).encode()


def good_entries() -> dict[str, str]:
    return {name: sha256(committed(name)) for name in PINNED}


def install() -> str:
    """A clean checkout of origin/main that holds its own copy of the guard, its pin file and the pinned files."""
    d = repo()
    os.makedirs(os.path.join(d, "scripts", "hooks"))
    for rel in (*PINNED, GUARD_REL, PINS):
        shutil.copy(os.path.join(ROOT, "scripts", rel.removeprefix("scripts/")), os.path.join(d, rel))
    sh(d, "git", "config", "user.name", "t")
    sh(d, "git", "config", "user.email", "t@t")
    land(d)  # type: ignore[no-untyped-call]  # justified: test_guard_merge_ready is not typed until a later M6-05.1 step
    return d


def own_guard(d: str, tool: str, tool_input: dict[str, Any], env: dict[str, str] | None = None) -> "subprocess.CompletedProcess[str]":
    """The guard copy of d, which reads the pin file beside it."""
    return subprocess.run([sys.executable, "-I", os.path.join(d, GUARD_REL)], input=json.dumps({"tool_name": tool, "tool_input": tool_input, "cwd": d}),
                          capture_output=True, text=True, env=clean_env(env), timeout=60)  # a guard that hangs fails the test


def bash(d: str, command: str, env: dict[str, str] | None = None) -> int:
    return own_guard(d, "Bash", {"command": command}, env).returncode


class PinFile(unittest.TestCase):
    def test_it_names_exactly_the_guarded_files_with_their_committed_hashes(self) -> None:
        """A legitimate edit of a pinned file updates its line in the same reviewed tooling PR."""
        lines = [line for line in committed(PINS).decode().split("\n") if line and not line.startswith("#")]
        self.assertEqual(sorted(lines), sorted(f"{pin}  {name}" for name, pin in good_entries().items()))

    def test_the_guard_reads_it(self) -> None:
        self.assertEqual(pretooluse_guard.read_pins(), good_entries())

    def test_the_guard_code_holds_no_hash(self) -> None:
        self.assertEqual(re.findall(r"[0-9a-f]{64}", committed(GUARD_REL).decode()), [], "a pin in the code conflicts in the code")

    def test_a_pin_file_that_cannot_be_opened_or_read_gives_no_pins(self) -> None:
        for error in (PermissionError("denied"), OSError("io")):
            with mock.patch("builtins.open", side_effect=error):
                self.assertIsNone(pretooluse_guard.read_pins(), repr(error))

    def test_the_pinned_calls_are_allowed_with_the_committed_pin_file(self) -> None:
        d = install()
        for c in CALLS:
            r = own_guard(d, "Bash", {"command": c})
            self.assertEqual(r.returncode, 0, (c, r.stderr))

    def test_the_file_is_what_counts(self) -> None:
        """A wrong hash in one line refuses the call that line pins and no other (merge_ready.py imports repo_slug.py: both lines pin it)."""
        for name, refused in zip(PINNED, (MARK, UPDATE, MERGE, MERGE), strict=True):
            d = install()
            write(d, PINS, pins_text({**good_entries(), name: "0" * 64}))
            land(d)  # type: ignore[no-untyped-call]  # justified: test_guard_merge_ready is not typed until a later M6-05.1 step
            for c in CALLS:
                self.assertEqual(bash(d, c), 2 if c == refused else 0, (name, c))

    def test_the_pins_come_from_beside_the_guard_not_from_the_repository_of_the_call(self) -> None:
        d = install()
        other = install()  # a second checkout with its own, forged pin file for a forged wrapper
        forged = b"#!/bin/sh\ngh pr merge 5\n"
        write(other, "scripts/mark-ready.sh", forged)
        write(other, PINS, pins_text({**good_entries(), "scripts/mark-ready.sh": sha256(forged)}))
        r = subprocess.run([sys.executable, "-I", os.path.join(d, GUARD_REL)],
                           input=json.dumps({"tool_name": "Bash", "tool_input": {"command": MARK}, "cwd": other}),
                           capture_output=True, text=True, env=clean_env())
        self.assertEqual(r.returncode, 2, r.stderr)
        self.assertEqual(run("Bash", {"command": MARK}, other), 2, "the repository's own guard reads its own pins, not these")


def conflicted(data: bytes) -> bytes:
    """data with its mark-ready.sh line inside conflict markers, as git leaves it when both sides changed the line."""
    line = next(x for x in data.split(b"\n") if x.endswith(b"  scripts/mark-ready.sh"))
    return data.replace(line, b"<<<<<<< HEAD\n" + line + b"\n=======\n" + b"0" * 64 + b"  scripts/mark-ready.sh\n>>>>>>> origin/main")


def broken_states() -> dict[str, bytes]:
    real, good = committed(PINS), good_entries()
    first = f"{good['scripts/mark-ready.sh']}  scripts/mark-ready.sh\n".encode()
    return {
        "conflict markers": conflicted(real),
        "diff3 markers": conflicted(real).replace(b"\n=======", b"\n||||||| base\n=======", 1),
        "one stray marker": real + b"=======\n",
        "both sides kept without markers": real + b"0" * 64 + b"  scripts/mark-ready.sh\n",
        "a line twice": real + first,
        "a line missing": pins_text({k: v for k, v in good.items() if k != "scripts/repo_slug.py"}),
        "an unknown name": real + b"0" * 64 + b"  scripts/other.sh\n",
        "a garbage line": real + b"not a pin\n",
        "one space": real.replace(b"  scripts/", b" scripts/"),
        "upper-case hash": pins_text({k: v.upper() for k, v in good.items()}),
        "short hash": pins_text({k: v[:63] for k, v in good.items()}),
        "crlf": real.replace(b"\n", b"\r\n"),
        "not text": real + b"# \xff\n",
        "empty": b"",
        "comments only": b"# nothing\n",
    }


def replace_with(kind: str, d: str) -> None:
    """The pin file of d as something that is not a readable regular file."""
    path = os.path.join(d, PINS)
    copy = os.path.join(d, "good.pins")
    shutil.copy(path, copy)
    os.remove(path)
    if kind == "directory":
        os.mkdir(path)
    elif kind == "symlink":
        os.symlink(copy, path)
    elif kind == "fifo":  # opening it would block until the hook times out
        os.mkfifo(path)


class BrokenPinFile(unittest.TestCase):
    def check(self, d: str, state: str) -> None:
        for env in (None, TOOLING):
            for c in CALLS:
                r = own_guard(d, "Bash", {"command": c}, env)
                self.assertEqual(r.returncode, 2, (state, c, env))
                self.assertIn("guard.pins", r.stderr, (state, c, env))
        # only the pinned calls: the session can still look, resolve and abort
        for c in ("git status", "git merge --abort", "git add -A", "echo ok > notes.txt", "python3 -I scripts/test_merge_ready.py"):
            r = own_guard(d, "Bash", {"command": c})
            self.assertEqual(r.returncode, 0, (state, c, r.stderr))
        for tool in ("Edit", "Write"):
            self.assertEqual(own_guard(d, tool, {"file_path": "notes.txt"}).returncode, 0, (state, tool))
            self.assertEqual(own_guard(d, tool, {"file_path": PINS}, TOOLING).returncode, 0, (state, tool, "resolve the pin file"))
        # and every other check still holds
        self.assertEqual(bash(d, "git push --force origin work"), 2, state)
        self.assertEqual(own_guard(d, "Write", {"file_path": "CLAUDE.md"}).returncode, 2, state)

    def test_bad_content_refuses_the_pinned_calls_only(self) -> None:
        for state, content in broken_states().items():
            with self.subTest(state):
                d = install()
                write(d, PINS, content)
                land(d)  # type: ignore[no-untyped-call]  # justified: test_guard_merge_ready is not typed until a later M6-05.1 step
                self.check(d, state)

    def test_a_missing_or_irregular_file_refuses_the_pinned_calls_only(self) -> None:
        for kind in ("missing", "directory", "symlink", "fifo"):
            with self.subTest(kind):
                d = install()
                replace_with(kind, d)
                if kind != "fifo":  # git cannot add one; the pin check comes before the checkout check anyway
                    land(d)  # type: ignore[no-untyped-call]  # justified: test_guard_merge_ready is not typed until a later M6-05.1 step
                self.check(d, kind)


class PinFileProtected(unittest.TestCase):
    """As protected as the guard: only a tooling session writes it."""

    def test_writes_need_a_tooling_session(self) -> None:
        d = install()
        forms = [f"echo x > {PINS}", f"echo x >> {PINS}", f"sed -i s/a/b/ {PINS}", f"rm {PINS}", f"mv {PINS} x", f"cp x {PINS}",
                 f"tee {PINS}", f"git checkout HEAD -- {PINS}", "cd scripts/hooks && rm guard.pins", "rm scripts/hooks/guard.pin?",
                 f"python3 -c \"open('{PINS}','w').write('')\""]
        for c in forms:
            self.assertEqual(bash(d, c), 2, c)
            self.assertEqual(bash(d, c, TOOLING), 0, c + " (tooling)")
        for tool in ("Edit", "Write", "MultiEdit"):
            self.assertEqual(own_guard(d, tool, {"file_path": PINS}).returncode, 2, tool)
        for c in (f"cat {PINS}", f"git add {PINS}", f"git diff {PINS}"):
            self.assertEqual(bash(d, c), 0, c)


class WayOut(unittest.TestCase):
    """A conflict in the guard's code still blocks a session, so RECOVERY merges and keeps the guard runnable in one command."""

    def diverge(self, rel: str, old: bytes, ours: bytes, theirs: bytes) -> str:
        """A clean checkout of branch `work`, where `work` and origin/main changed the same text of rel in two ways."""
        d = install()
        base = read_bytes(os.path.join(d, rel))
        self.assertEqual(base.count(old), 1, old)
        sh(d, "git", "checkout", "-q", "-b", "other")
        write(d, rel, base.replace(old, theirs))
        sh(d, "git", "commit", "-q", "-am", "theirs")
        sh(d, "git", "update-ref", "refs/remotes/origin/main", "HEAD")
        sh(d, "git", "checkout", "-q", "work")
        write(d, rel, base.replace(old, ours))
        sh(d, "git", "commit", "-q", "-am", "ours")
        return d

    def shell(self, d: str, command: str) -> str:
        """Runs command in d, with the copy of a conflicted guard kept in a directory of this test; returns that path."""
        keep = tempfile.mkdtemp()
        copy = os.path.join(keep, "pretooluse_guard.conflict")
        command = command.replace(CONFLICT_COPY, copy).replace(MAIN_COPY, os.path.join(keep, "pretooluse_guard.main"))
        subprocess.run(["bash", "-c", command], cwd=d, capture_output=True, env=clean_env(), timeout=60)
        return copy

    def code_conflict(self) -> str:
        return self.diverge(GUARD_REL, b'SHARED = {"main", "master"}\n', b'SHARED = {"main", "master", "ours"}\n',
                            b'SHARED = {"main", "master", "theirs"}\n')

    def test_a_bare_merge_that_conflicts_in_the_guard_code_blocks_the_session(self) -> None:
        d = self.code_conflict()
        self.assertEqual(bash(d, "git status"), 0)
        self.shell(d, "git merge --no-edit origin/main")
        for c in ("git status", "git merge --abort"):
            self.assertNotEqual(bash(d, c, TOOLING), 0, c)

    def test_the_recovery_command_keeps_the_guard_running_and_both_sides(self) -> None:
        d = self.code_conflict()
        self.assertEqual(bash(d, RECOVERY, TOOLING), 0, "a tooling session may run it")
        self.assertEqual(bash(d, RECOVERY), 2, "it writes the guard, so only a tooling session")
        copy = self.shell(d, RECOVERY)
        for c in ("git status", "git merge --abort"):
            self.assertEqual(bash(d, c), 0, c)
        self.assertEqual(read_bytes(os.path.join(d, GUARD_REL)), subprocess.run(["git", "show", f"origin/main:{GUARD_REL}"], cwd=d, check=True,
                                                                  capture_output=True).stdout)
        kept = read_bytes(copy)
        for needle in (b"<<<<<<< ", b'"ours"', b'"theirs"', b">>>>>>> "):
            self.assertIn(needle, kept, needle)

    def test_the_recovery_command_never_empties_the_guard_when_main_cannot_be_read(self) -> None:
        d = self.code_conflict()  # an empty guard would exit 0 and allow everything
        self.shell(d, RECOVERY.replace("git show origin/main:", "git show no-such-ref:"))
        self.assertIn(b"<<<<<<< ", read_bytes(os.path.join(d, GUARD_REL)))

    def test_the_recovery_command_leaves_a_guard_that_merged_cleanly(self) -> None:
        d = self.diverge("scripts/mark-ready.sh", b"#!/bin/bash -p\n", b"#!/bin/bash -p\n# ours\n", b"#!/bin/bash -p\n# theirs\n")
        write(d, GUARD_REL, read_bytes(os.path.join(d, GUARD_REL)) + b"# the branch's own guard change\n")
        sh(d, "git", "commit", "-q", "-am", "guard")
        copy = self.shell(d, RECOVERY)  # the conflict is in another file
        self.assertIn(b"# the branch's own guard change\n", read_bytes(os.path.join(d, GUARD_REL)))
        self.assertFalse(os.path.exists(copy))

    def test_a_conflict_in_the_pin_file_blocks_the_pinned_calls_only(self) -> None:  # the case #1343 reports
        line = f"{good_entries()['scripts/mark-ready.sh']}  scripts/mark-ready.sh\n".encode()
        d = self.diverge(PINS, line, b"1" * 64 + b"  scripts/mark-ready.sh\n", b"2" * 64 + b"  scripts/mark-ready.sh\n")
        self.shell(d, "git merge --no-edit origin/main")
        self.assertIn(b"<<<<<<< ", read_bytes(os.path.join(d, PINS)))
        for c in ("git status", "git merge --abort"):
            self.assertEqual(bash(d, c), 0, c)
        self.assertEqual(bash(d, MARK), 2)


if __name__ == "__main__":
    unittest.main()
