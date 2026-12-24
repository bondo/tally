"""R11-51: pushing from a linked worktree makes git export GIT_DIR to the pre-push hook, and the hook runs these tests.
Tests that create repos must never touch the enclosing one. Each case points GIT_DIR at a sentinel repo and proves the sentinel
is unchanged. Run: python3 -I -m unittest discover -s scripts/hooks"""

import concurrent.futures
import os
import subprocess
import sys
import tempfile
import textwrap
import unittest
from collections.abc import Mapping

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
SUITES = (
    "test_prepush_hook.py",
    "test_precommit_hook.py",
    "test_prepush_scope.py",
    "test_guards_sh.py",
    "test_pretooluse_guard.py",
    "test_stop_verify_guard.py",
)


def git(cwd: str, *args: str, env: Mapping[str, str] | None = None) -> str:
    return subprocess.run(["git", *args], cwd=cwd, capture_output=True, text=True, env=env, check=True).stdout


def sentinel() -> str:
    d = tempfile.mkdtemp(prefix="sentinel-")
    git(d, "init", "-q", "-b", "work")
    git(d, "-c", "user.name=s", "-c", "user.email=s@s", "commit", "-q", "--allow-empty", "-m", "sentinel")
    return d


def run_suites(suites: tuple[str, ...], env: Mapping[str, str]) -> dict[str, subprocess.CompletedProcess[str]]:
    """Runs each suite in its own process, all at once (issue 229: the serial loop was the slowest hook test). Returns {suite: result}."""

    def run(suite: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run([sys.executable, "-I", "-m", "unittest", "discover", "-s", HERE, "-p", suite], cwd=ROOT, env=env, capture_output=True, text=True)

    with concurrent.futures.ThreadPoolExecutor(max_workers=len(suites)) as pool:
        return dict(zip(suites, pool.map(run, suites), strict=True))


def snapshot(d: str) -> tuple[str, str, str]:
    return (git(d, "rev-parse", "HEAD"), git(d, "log", "--oneline"), git(d, "config", "--local", "--list"))


def fixture(name: str, body: str, head: str = "") -> str:
    """A directory with one test file, `name`, whose single class has `body`. It does not import gitenv, so nothing scrubs the settings."""
    d = tempfile.mkdtemp(prefix="isolation-fixture-")
    with open(os.path.join(d, name), "w", encoding="utf-8") as f:
        f.write("import os\nimport subprocess\nimport tempfile\nimport unittest\n" + head + "\n\nclass T(unittest.TestCase):\n")
        f.write(textwrap.indent(textwrap.dedent(body), "    "))
    return d


REPO = """
def git(self, *args, **env):
    e = {k: v for k, v in {**os.environ, **env}.items() if v}
    return subprocess.run(["git", "-c", "user.name=f", "-c", "user.email=f@f", *args], cwd=self.d, env=e, capture_output=True, text=True)
"""
# Needs GIT_DIR unset: with it, `git init` makes no .git in the new directory and the probe lands in the sentinel.
NEEDS_NO_GIT_DIR = REPO + """
def test_a(self):
    self.d = tempfile.mkdtemp()
    self.git("init", "-q", GIT_CONFIG_GLOBAL=os.devnull)
    self.assertEqual(self.git("config", "fixture.probe", "1", GIT_CONFIG_GLOBAL=os.devnull).returncode, 0)
    self.assertTrue(os.path.isdir(os.path.join(self.d, ".git")), "git init made no repository here")
"""
# Needs a harmless global config: it drops GIT_DIR itself, so only the signing setting can make its commit fail.
NEEDS_NO_GLOBAL_CONFIG = REPO + """
def test_a(self):
    self.d = tempfile.mkdtemp()
    self.git("init", "-q", GIT_DIR="")
    r = self.git("commit", "-q", "--allow-empty", "-m", "c", GIT_DIR="")
    self.assertEqual(r.returncode, 0, r.stderr)
"""
# A leak that reports nothing itself: the commit's exit status is ignored, so only the sentinel can show it.
SILENT_LEAK = REPO + """
def test_a(self):
    self.d = tempfile.mkdtemp()
    self.git("commit", "-q", "--allow-empty", "-m", "leaked")
"""


class CombinedRun(unittest.TestCase):
    """trace: M2-223. The one run has both git settings at once; it must still fail for a test that depends on either."""

    def problems(self, name: str, body: str, head: str = "") -> str:
        return "\n".join(isolation_problems((name,), fixture(name, body, head)))

    def passes_without_settings(self, name: str, body: str) -> None:
        d = fixture(name, body)
        r = run_suites((name,), dict(os.environ), d)[name]
        self.assertEqual(r.returncode, 0, r.stderr)

    def test_every_suite_of_both_former_runs_is_in_the_combined_run(self) -> None:
        former_git_dir = {
            "test_prepush_hook.py",
            "test_precommit_hook.py",
            "test_prepush_scope.py",
            "test_guards_sh.py",
            "test_pretooluse_guard.py",
            "test_stop_verify_guard.py",
        }
        former_hostile_config = {"test_prepush_hook.py", "test_precommit_hook.py", "test_guards_sh.py"}
        self.assertLessEqual(former_git_dir | former_hostile_config, set(SUITES))

    def test_a_clean_suite_has_no_problem(self) -> None:
        self.assertEqual(self.problems("test_fx_clean.py", "def test_a(self):\n    pass\n"), "")

    def test_a_test_that_depends_on_git_dir_fails(self) -> None:
        self.passes_without_settings("test_fx_dir.py", NEEDS_NO_GIT_DIR)
        out = self.problems("test_fx_dir.py", NEEDS_NO_GIT_DIR)
        self.assertIn("test_fx_dir.py failed", out)
        self.assertIn("modified the repository named by GIT_DIR", out)

    def test_a_test_that_depends_on_the_global_config_fails(self) -> None:
        self.passes_without_settings("test_fx_cfg.py", NEEDS_NO_GLOBAL_CONFIG)
        out = self.problems("test_fx_cfg.py", NEEDS_NO_GLOBAL_CONFIG)
        self.assertIn("test_fx_cfg.py failed", out)
        self.assertIn("gpg", out)
        self.assertNotIn("modified the repository", out)

    def test_the_hostile_config_does_not_hide_a_leak_into_git_dir(self) -> None:
        """The signing setting would make a leaked commit fail, so the sentinel would stay as it was: the sentinel switches it off."""
        out = self.problems("test_fx_leak.py", SILENT_LEAK)
        self.assertIn("modified the repository named by GIT_DIR", out)

    def test_a_test_skipped_in_the_combined_run_is_a_problem(self) -> None:
        for setting in ("GIT_DIR", "GIT_CONFIG_NOSYSTEM"):
            body = f"@unittest.sk" + f"ipIf('{setting}' in os.environ, 'x')\ndef test_a(self):\n    pass\n"
            self.assertIn("test_fx_skip.py did not run every test", self.problems("test_fx_skip.py", body), setting)

    def test_a_test_missing_from_the_combined_run_is_a_problem(self) -> None:
        body = "def test_a(self):\n    pass\nif 'GIT_DIR' not in os.environ:\n    def test_b(self):\n        pass\n"
        self.assertIn("test_fx_hide.py did not run every test", self.problems("test_fx_hide.py", body))

    def test_a_suite_that_runs_nothing_is_a_problem(self) -> None:
        self.assertNotEqual(isolation_problems(("test_no_such_suite.py",), tempfile.mkdtemp()), [])


class GitEnvIsolation(unittest.TestCase):
    def test_suites_never_touch_the_repo_named_by_git_dir(self) -> None:
        s = sentinel()
        before = snapshot(s)
        env = dict(os.environ, GIT_DIR=os.path.join(s, ".git"))
        for suite, r in run_suites(SUITES, env).items():
            self.assertEqual(r.returncode, 0, suite + r.stderr[-600:])
        # The suites run at the same time, so a change to the sentinel cannot be pinned on one of them (PR 232 R1-04).
        self.assertEqual(snapshot(s), before, f"one of {', '.join(SUITES)} modified the repository named by GIT_DIR")

    def test_leak_detection_works(self) -> None:
        """Negative case: a process that really inherits GIT_DIR does change the sentinel, so the check above can fail."""
        s = sentinel()
        before = snapshot(s)
        t = tempfile.mkdtemp()
        subprocess.run(["git", "config", "leak.probe", "1"], cwd=t, env=dict(os.environ, GIT_DIR=os.path.join(s, ".git")), check=True)
        self.assertNotEqual(snapshot(s), before)


if __name__ == "__main__":
    unittest.main()
