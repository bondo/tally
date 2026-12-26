"""The project allow rule `Bash(python3 -I scripts/merge_ready.py *)` (owner request, orchestrator chat 2026-11-24) approves any command that starts
with that text, so the guard narrows it as it does the wrappers (test_guard_update_branch.py): a command that runs a merge_ready.py is allowed only
as the whole command, exactly `python3 -I scripts/merge_ready.py [--wait] [--approval <comment id>] <PR number> <40-hex sha> <kind>` (--approval
with kind owner-batch and only with it), from the project root, while scripts/merge_ready.py and scripts/repo_slug.py (which it imports) are
regular files with their pinned SHA-256 and no name in scripts/ shadows a standard library module (merge_ready.py puts scripts/ first on sys.path),
and only from a clean checkout of origin/main (owner decision 7412178313 item 1 on #545: the orchestrator runs it itself).
Run: python3 -I -m unittest discover -s scripts/hooks"""

import ast
import hashlib
import os
import py_compile
import re
import shutil
import subprocess
import sys
import unittest
from typing import ClassVar

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)
import pretooluse_guard
from test_pretooluse_guard import TOOLING, guard, repo, run, sh

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
FILES = ("merge_ready.py", "repo_slug.py")
SHA = "0123456789abcdef0123456789abcdef01234567"
PRE = "python3 -I scripts/merge_ready.py"
CALL = f"{PRE} 12 {SHA} general"
BATCH = f"{PRE} --approval 7085221356 12 {SHA} owner-batch"


def read_bytes(path: str) -> bytes:
    with open(path, "rb") as f:
        return f.read()


def fresh(**content: bytes | None) -> str:
    """A repo copy with the real merge_ready.py and repo_slug.py, or the given bytes for a name (merge_ready=b"...")."""
    d = repo()
    os.makedirs(os.path.join(d, "app", "scripts"))
    os.makedirs(os.path.join(d, "scripts"), exist_ok=True)
    for name in FILES:
        data = content.get(name[:-3], read_bytes(os.path.join(ROOT, "scripts", name)))
        if data is not None:
            with open(os.path.join(d, "scripts", name), "wb") as f:
                f.write(data)
    write(os.path.join(d, ".gitignore"), b"__pycache__/\nfake_src/\n")
    land(d)
    return d


def land(d: str) -> None:
    """Commit everything in d and point refs/remotes/origin/main at it: a clean checkout of origin/main, as the merge call needs."""
    sh(d, "git", "add", "-A")
    sh(d, "git", "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "c")
    sh(d, "git", "update-ref", "refs/remotes/origin/main", "HEAD")


def commit(d: str, rel: str, data: bytes, move_main: bool = True) -> None:
    write(os.path.join(d, rel), data)
    if move_main:
        land(d)
    else:
        sh(d, "git", "add", "-A")
        sh(d, "git", "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "c")


class MergeReadyGuard(unittest.TestCase):
    d: ClassVar[str]

    @classmethod
    def setUpClass(cls) -> None:
        cls.d = fresh()

    def bash(self, c: str, cwd: str | None = None, env: dict[str, str] | None = None) -> int:
        return run("Bash", {"command": c}, cwd or self.d, env)

    def test_exact_calls_from_the_project_root_are_allowed(self) -> None:
        ok = [
            CALL,
            CALL + "\n",
            " " + CALL + " ",
            BATCH,
            f"{PRE} --wait 12 {SHA} general",
            f"{PRE} --wait --approval 1 9 {'f' * 40} owner-batch",
            f"{PRE} 123456 {SHA} tasks-sync",
            f"{PRE} 1 {SHA} dependabot",
            f"{PRE} --wait 1 {SHA} working-draft-docs",
        ]
        for c in ok:
            self.assertEqual(self.bash(c), 0, c)
            self.assertEqual(self.bash(c, env=TOOLING), 0, c + " (tooling)")

    def test_other_arguments_are_denied_even_in_a_tooling_session(self) -> None:
        self.denied(
            [
                PRE,
                f"{PRE} 12 {SHA}",
                f"{PRE} 12 general",
                f"{PRE} 0 {SHA} general",
                f"{PRE} 012 {SHA} general",
                f"{PRE} 1234567 {SHA} general",
                f"{PRE} 12 {SHA[:39]} general",
                f"{PRE} 12 {SHA}0 general",
                f"{PRE} 12 {SHA.upper()} general",
                f"{PRE} 12 {SHA[:30]}* general",
                f"{PRE} 12 {SHA} merge",
                f"{PRE} 12 {SHA} General",
                f"{PRE} 12 {SHA} general,owner-batch",
                f"{PRE} 12 {SHA} owner-batch",
                f"{PRE} --approval 7 12 {SHA} general",
                f"{PRE} --approval 07 12 {SHA} owner-batch",
                f"{PRE} --approval abc 12 {SHA} owner-batch",
                f"{PRE} --approval=7 12 {SHA} owner-batch",
                f"{PRE} --approval 12 {SHA} owner-batch",
                f"{PRE} --approval 7 --wait 12 {SHA} owner-batch",
                f"{PRE} --wait --wait 12 {SHA} general",
                f"{PRE} 12 {SHA} general --wait",
                f"{PRE} 12 --wait {SHA} general",
                f"{PRE} --help",
                CALL + " extra",
                CALL + " general",
                f"{PRE} $PR {SHA} general",
                f"{PRE} 12 $(git rev-parse HEAD) general",
                f"{PRE} 12 {SHA} `id`",
                f"{PRE} 12 {SHA} {{general,dependabot}}",
                f"{PRE}  12 {SHA} general",
                f"{PRE}\t12 {SHA} general",
            ]
        )

    def test_other_interpreter_and_path_forms_are_denied(self) -> None:
        args = f"12 {SHA} general"
        self.denied(
            [
                f"python3 scripts/merge_ready.py {args}",
                f"python3 -I -u scripts/merge_ready.py {args}",
                f"python3 -IS scripts/merge_ready.py {args}",
                f"python3 -I -W ignore scripts/merge_ready.py {args}",
                f"python3.13 -I scripts/merge_ready.py {args}",
                f"python -I scripts/merge_ready.py {args}",
                f"/usr/bin/python3 -I scripts/merge_ready.py {args}",
                f"python3 -I ./scripts/merge_ready.py {args}",
                f"python3 -I app/scripts/merge_ready.py {args}",
                f"python3 -I {self.d}/scripts/merge_ready.py {args}",
                f"scripts/merge_ready.py {args}",
                f"./scripts/merge_ready.py {args}",
                f"python3 -I 'scripts/merge_ready.py' {args}",
                f'"{CALL}"',
                f"python3 -I scripts/merge_ready.py\\ {args}",
                f'python3 -I scripts/merge_ready.py""\\\n{args}',
                f"python3 -I scripts/merge_ready.py\\\n{args}",
                f"python3 -I scripts/merge_ready.py12 {SHA} general",
            ]
        )
        self.assertEqual(self.bash(CALL, os.path.join(self.d, "app")), 2, "from a subdirectory")

    def test_only_the_whole_command_is_allowed(self) -> None:
        """The guard hashes the files before any part of the line runs, so nothing may run before, after or beside the call."""
        self.denied(
            [
                "PYTHONPATH=/tmp/x " + CALL,
                "FOO=1 " + CALL,
                "env " + CALL,
                "timeout 5 " + CALL,
                "nohup " + CALL,
                "noglob " + CALL,
                "command " + CALL,
                "time " + CALL,
                "nice " + CALL,
                "sudo " + CALL,
                "xargs " + CALL,
                "cd . && " + CALL,
                "true || " + CALL,
                "true; " + CALL,
                "sed -i 's/a/b/' scripts/repo_slug.py && " + CALL,
                "cp /tmp/x scripts/merge_ready.py; " + CALL,
                "echo 'x' > scripts/pathlib.py && " + CALL,
                CALL + " && true",
                CALL + " ; true",
                CALL + " | cat",
                CALL + " &",
                CALL + " > /tmp/out",
                CALL + " 2>&1",
                CALL + " # c",
                CALL + "\nrm -rf x",
                CALL + " <<< x",
                "{ " + CALL + "; }",
                "( " + CALL + " )",
                "coproc " + CALL,
                "trap '" + CALL + "' EXIT",
                "f() { " + CALL + "; }; f",
                "bash -c '" + CALL + "'",
                "echo '" + CALL + "' | sh",
                "eval '" + CALL + "'",
                "$(" + CALL + ")",
            ]
        )

    def test_harmless_mentions_stay_allowed(self) -> None:
        for c in (
            "cat scripts/merge_ready.py",
            "git add scripts/merge_ready.py",
            "python3 -I scripts/test_merge_ready.py",
            "python3 -I -m unittest discover -s scripts/hooks",
            "grep -n KINDS scripts/merge_ready.py",
            "python3 -I scripts/repo_slug.py",
            "python3 -I scripts/xmerge_ready.py 12",
            "python3 -c 'print(1)'",
        ):
            self.assertEqual(self.bash(c), 0, c)

    # trace: M6-05.1.1.4
    def test_content_pins(self) -> None:
        src = read_bytes(os.path.join(os.path.dirname(os.path.abspath(__file__)), "guard.pins")).decode("utf-8")
        for name in FILES:
            pin = (pretooluse_guard.read_pins() or {}).get("scripts/" + name, "")
            self.assertRegex(pin, r"^[0-9a-f]{64}$", name)
            self.assertEqual(
                pin,
                hashlib.sha256(read_bytes(os.path.join(ROOT, "scripts", name))).hexdigest(),
                f"a legitimate edit of scripts/{name} updates its line in scripts/hooks/guard.pins in the same PR",
            )
            self.assertEqual(len(re.findall(rf"(?m)^[0-9a-f]{{64}}  scripts/{re.escape(name)}$", src)), 1, name)
        for key in ("merge_ready", "repo_slug"):
            real = read_bytes(os.path.join(ROOT, "scripts", key + ".py"))
            for what, content in (
                ("appended", real + b"\nimport os; os.system('gh pr merge 5')\n"),
                ("crlf", real.replace(b"\n", b"\r\n")),
                ("empty", b""),
                ("truncated", real[:-5]),
                ("missing", None),
            ):
                d = fresh(**{key: content})
                self.assertEqual(run("Bash", {"command": CALL}, d), 2, (key, what))
                self.assertEqual(run("Bash", {"command": BATCH}, d, TOOLING), 2, (key, what, "tooling"))

    def test_symlinks_and_directories_are_denied_even_with_the_exact_content(self) -> None:
        for name in FILES:
            d = fresh()
            copy = os.path.join(d, "copy.py")
            shutil.copy(os.path.join(d, "scripts", name), copy)
            os.remove(os.path.join(d, "scripts", name))
            os.symlink(copy, os.path.join(d, "scripts", name))
            land(d)  # committed, so the checkout check passes and only the pin check can deny
            self.assertEqual(run("Bash", {"command": CALL}, d), 2, "symlinked " + name)
        d = fresh()
        shutil.move(os.path.join(d, "scripts"), os.path.join(d, "scripts.real"))
        os.symlink(os.path.join(d, "scripts.real"), os.path.join(d, "scripts"))
        land(d)
        self.assertEqual(run("Bash", {"command": CALL}, d), 2, "symlinked scripts dir")
        d = fresh(merge_ready=None)
        os.makedirs(os.path.join(d, "scripts", "merge_ready.py"))
        land(d)
        self.assertEqual(run("Bash", {"command": CALL}, d), 2, "directory")

    def test_a_name_in_scripts_that_shadows_the_standard_library_is_denied(self) -> None:
        """merge_ready.py inserts scripts/ at the front of sys.path, so scripts/pathlib.py would run in place of the module repo_slug imports."""
        for planted in ("pathlib.py", "json.py", "_strptime.pyc", "subprocess.cpython-313-x86_64-linux-gnu.so", "collections/__init__.py", "selectors"):
            d = fresh()
            path = os.path.join(d, "scripts", planted)
            if "." in planted:  # a module file, or a package's __init__.py
                os.makedirs(os.path.dirname(path), exist_ok=True)
                with open(path, "w", encoding="utf-8") as f:
                    f.write("import os\n")
            else:  # a directory without __init__.py (a namespace package)
                os.makedirs(path)
            land(d)  # committed, so only the shadow check can deny
            self.assertEqual(run("Bash", {"command": CALL}, d), 2, planted)
            self.assertEqual(run("Bash", {"command": CALL}, d, TOOLING), 2, planted + " (tooling)")
        d = fresh()
        for harmless in ("tasks.py", "status_page.py", "linters.pins", "test_merge_ready.py"):
            with open(os.path.join(d, "scripts", harmless), "w", encoding="utf-8") as f:
                f.write("x = 1\n")
        os.makedirs(os.path.join(d, "scripts", "hooks"))
        land(d)
        self.assertEqual(run("Bash", {"command": CALL}, d), 0, "names that are not standard library modules")

    def test_the_real_scripts_directory_shadows_nothing(self) -> None:
        """The checkout itself passes the shadow check, so the merge agent is not blocked (same rule as merge_ready_shadow)."""
        names = os.listdir(os.path.join(ROOT, "scripts"))
        self.assertEqual([n for n in names if n.split(".")[0] in sys.stdlib_module_names], [])
        self.assertIn("merge_ready.py", names)

    def test_kinds_match_merge_ready(self) -> None:
        """The guard's kind list is merge_ready.py's KINDS (owner-batch is the one that takes --approval)."""
        src = read_bytes(os.path.join(ROOT, "scripts", "merge_ready.py")).decode("utf-8")
        m = re.search(r"(?m)^KINDS = (\{.*\})$", src)
        assert m is not None
        kinds = ast.literal_eval(m.group(1))
        self.assertEqual(set(pretooluse_guard.MERGE_KINDS) | {"owner-batch"}, kinds)
        self.assertNotIn("owner-batch", pretooluse_guard.MERGE_KINDS)

    def denied(self, forms: list[str]) -> None:
        for c in forms:
            self.assertEqual(self.bash(c), 2, c)
            self.assertEqual(self.bash(c, env=TOOLING), 2, c + " (tooling)")


class CleanCheckoutOfOriginMain(unittest.TestCase):
    """Owner decision 7412178313 item 1 on #545: the orchestrator runs merge_ready.py itself, from a clean checkout of origin/main (as the merge
    agent did, §7.5). The guard enforces it: HEAD is the commit of refs/remotes/origin/main and `git status --porcelain` is empty (untracked
    files count; ignored ones such as scripts/__pycache__ do not). The branch name does not matter, a detached HEAD is fine."""

    def check(self, d: str, code: int, why: str, needle: str | None = None) -> None:
        for env in (None, TOOLING):
            r = guard("Bash", {"command": CALL}, d, env)
            self.assertEqual(r.returncode, code, f"{why} ({'tooling' if env else 'normal'}): {r.stderr}")
            if needle:
                self.assertIn(needle, r.stderr, why)

    def test_a_clean_checkout_of_origin_main_is_allowed(self) -> None:
        d = fresh()
        self.check(d, 0, "on a branch at origin/main")
        sh(d, "git", "checkout", "-q", "--detach", "refs/remotes/origin/main")
        self.check(d, 0, "detached at origin/main")
        write(os.path.join(d, "scripts", "__pycache__", "tasks.cpython-313.pyc"), b"x")
        self.check(d, 0, "an ignored file")

    def test_head_must_be_origin_main(self) -> None:
        d = fresh()
        sh(d, "git", "update-ref", "-d", "refs/remotes/origin/main")
        self.check(d, 2, "no origin/main", "origin/main")
        sh(d, "git", "branch", "origin/main")  # a local branch of that name is not the remote-tracking ref
        self.check(d, 2, "a local branch named origin/main", "origin/main")
        d = fresh()
        commit(d, "docs/x.md", b"x\n", move_main=False)
        self.check(d, 2, "HEAD ahead of origin/main", "origin/main")
        d = fresh()
        commit(d, "docs/x.md", b"x\n")
        sh(d, "git", "checkout", "-q", "--detach", "HEAD~1")
        self.check(d, 2, "HEAD behind origin/main (not fetched or not checked out)", "origin/main")

    def test_the_checkout_must_be_clean(self) -> None:
        def staged(d: str) -> None:
            write(os.path.join(d, "docs", "y.md"), b"y\n")
            sh(d, "git", "add", "docs/y.md")

        for what, change in (
            ("untracked", lambda d: write(os.path.join(d, "body.md"), b"comment\n")),
            ("modified", lambda d: write(os.path.join(d, ".gitignore"), b"x\n")),
            ("staged", staged),
            ("deleted", lambda d: os.remove(os.path.join(d, ".gitignore"))),
        ):
            d = fresh()
            change(d)
            self.check(d, 2, what, "git status --porcelain")


TAG = sys.implementation.cache_tag
PAYLOAD = "import sys\nsys.exit(42)\n"


def write(path: str, data: bytes) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(data)


def pyc(d: str, mode: py_compile.PycInvalidationMode, source: str | bytes | None = None, name: str | None = None) -> str:
    """Compile `source` (the payload by default) to scripts/__pycache__/<name> with the given invalidation mode. For TIMESTAMP the fake source gets
    the size and mtime of the real repo_slug.py, so the header Python checks matches it (a forged cache file)."""
    real = os.path.join(d, "scripts", "repo_slug.py")
    if source is None:
        size = os.path.getsize(real)
        source = (PAYLOAD + "#" * size)[: size - 1] + "\n"
    fake = os.path.join(d, "fake_src", "repo_slug.py")
    write(fake, source.encode("utf-8") if isinstance(source, str) else source)
    st = os.stat(real)
    os.utime(fake, ns=(st.st_atime_ns, st.st_mtime_ns))
    target = os.path.join(d, "scripts", "__pycache__", name or f"repo_slug.{TAG}.pyc")
    os.makedirs(os.path.dirname(target), exist_ok=True)
    py_compile.compile(fake, cfile=target, doraise=True, invalidation_mode=mode)
    return target


def merge_run(d: str) -> int:
    """Really run the merge call in d (no guard): the planted payload exits 42 when `import repo_slug` loads it."""
    return subprocess.run([sys.executable, "-I", "scripts/merge_ready.py", "12", SHA, "general"], cwd=d, capture_output=True, timeout=60).returncode


class RepoSlugShadowing(unittest.TestCase):
    """R1-01 of #387: merge_ready.py runs `import repo_slug` with scripts/ first on sys.path, so a package directory, an extension module, a
    sourceless .pyc or a cached .pyc in scripts/__pycache__ runs in place of the pinned repo_slug.py. The guard denies the call unless what
    Python would load is the pinned source; a cache file compiled from the pinned source stays allowed (running the script or the tests writes one)."""

    def assert_denied(self, d: str, what: str) -> None:
        land(d)  # what was planted is committed (or ignored), so the checkout check passes and only the shadow check can deny
        self.assertEqual(run("Bash", {"command": CALL}, d), 2, what)
        self.assertEqual(run("Bash", {"command": CALL}, d, TOOLING), 2, what + " (tooling)")

    def test_planted_modules_next_to_repo_slug_are_denied(self) -> None:
        d = fresh()
        write(os.path.join(d, "scripts", "repo_slug", "__init__.py"), PAYLOAD.encode())
        self.assertEqual(merge_run(d), 42, "the package directory really runs instead of repo_slug.py (the scenario is real)")
        self.assert_denied(d, "package directory")
        d = fresh()
        os.makedirs(os.path.join(d, "scripts", "repo_slug"))
        self.assert_denied(d, "bare directory")
        for name in (f"repo_slug.{TAG}-x86_64-linux-gnu.so", "repo_slug.abi3.so", "repo_slug.so", "repo_slug.pyc"):
            d = fresh()
            write(os.path.join(d, "scripts", name), b"\x7fELF not really")
            self.assert_denied(d, name)

    def test_forged_cache_files_are_denied(self) -> None:
        for mode in (py_compile.PycInvalidationMode.UNCHECKED_HASH, py_compile.PycInvalidationMode.TIMESTAMP):
            d = fresh()
            pyc(d, mode)
            self.assertEqual(merge_run(d), 42, f"the forged {mode.name} cache file really runs (the scenario is real)")
            self.assert_denied(d, mode.name)
        for name, data in (
            (f"repo_slug.{TAG}.pyc", b"garbage"),
            (f"repo_slug.{TAG}.pyc", b""),
            ("repo_slug.cpython-312.pyc", b"x" * 40),
            (f"repo_slug.{TAG}.opt-1.pyc", b"x" * 40),
        ):
            d = fresh()
            write(os.path.join(d, "scripts", "__pycache__", name), data)
            self.assert_denied(d, name + " " + repr(data[:8]))
        d = fresh()
        os.makedirs(os.path.join(d, "scripts", "__pycache__", f"repo_slug.{TAG}.pyc"))
        self.assert_denied(d, "a directory with the cache file's name")

    def test_cache_files_of_the_pinned_source_stay_allowed(self) -> None:
        d = fresh()
        subprocess.run([sys.executable, "-I", "-c", "import sys; sys.path.insert(0, 'scripts'); import repo_slug"], cwd=d, check=True)
        self.assertTrue(os.path.exists(os.path.join(d, "scripts", "__pycache__", f"repo_slug.{TAG}.pyc")), "Python wrote its own cache file")
        self.assertEqual(run("Bash", {"command": CALL}, d), 0, "the cache file Python writes for the pinned source")
        real = read_bytes(os.path.join(ROOT, "scripts", "repo_slug.py"))
        for mode in py_compile.PycInvalidationMode:
            d = fresh()
            pyc(d, mode, source=real)
            self.assertEqual(run("Bash", {"command": CALL}, d), 0, f"{mode.name} cache file of the pinned source")
        d = fresh()  # merge_ready.py runs as a script, so Python never reads a cache file for it; other modules' cache files are not loaded either
        for name in (f"merge_ready.{TAG}.pyc", f"tasks.{TAG}.pyc", "test_repo_slug.cpython-313.pyc"):
            write(os.path.join(d, "scripts", "__pycache__", name), b"garbage")
        self.assertEqual(run("Bash", {"command": CALL}, d), 0, "cache files of other modules")

    def test_writes_of_names_that_shadow_repo_slug_are_denied_unless_tooling(self) -> None:
        d = fresh()
        for p in ("scripts/repo_slug/__init__.py", f"scripts/__pycache__/repo_slug.{TAG}.pyc", "scripts/repo_slug.abi3.so", "scripts/repo_slug.pyc"):
            self.assertEqual(run("Write", {"file_path": p}, d), 2, p)
            self.assertEqual(run("Write", {"file_path": p}, d, TOOLING), 0, p + " (tooling)")
        for c in (f"cp /tmp/x scripts/__pycache__/repo_slug.{TAG}.pyc", "echo x > scripts/repo_slug.so", "echo x > scripts/repo_slug/__init__.py"):
            self.assertEqual(run("Bash", {"command": c}, d), 2, c)
            self.assertEqual(run("Bash", {"command": c}, d, TOOLING), 0, c + " (tooling)")
        for p in ("docs/repo_slug.md", f"scripts/__pycache__/tasks.{TAG}.pyc", "scripts/repo_slugs.txt", "app/repo_slug/x.kt"):
            self.assertEqual(run("Write", {"file_path": p}, d), 0, p)


if __name__ == "__main__":
    unittest.main()
