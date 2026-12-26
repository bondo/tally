"""Git settings from outside must not reach the hook tests. R11-51: pushing from a linked worktree makes git export GIT_DIR to the
pre-push hook, and tests that create repos must never touch the repository it names. R12-52: signing or hooks in the
global git config must not matter to fixture repos. One run (M2-223) has both at once: GIT_DIR points at a sentinel repo that must
stay unchanged, and the suites must pass, with every test run, under a hostile global config. A failure does not say which of the
two settings caused it. Run: python3 -I -m unittest discover -s scripts/hooks"""

import concurrent.futures
import os
import re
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
HOSTILE_CONFIG = "[commit]\n\tgpgsign = true\n[gpg]\n\tprogram = {gpg}\n[core]\n\thooksPath = /nonexistent\n"


def git(cwd: str, *args: str, env: Mapping[str, str] | None = None) -> str:
    return subprocess.run(["git", *args], cwd=cwd, capture_output=True, text=True, env=env, check=True).stdout


def sentinel() -> str:
    d = tempfile.mkdtemp(prefix="sentinel-")
    git(d, "init", "-q", "-b", "work")
    git(d, "-c", "user.name=s", "-c", "user.email=s@s", "commit", "-q", "--allow-empty", "-m", "sentinel")
    return d


def run_suites(suites: tuple[str, ...], env: Mapping[str, str], start: str) -> dict[str, subprocess.CompletedProcess[str]]:
    """Runs each suite in its own process, all at once (issue 229: the serial loop was the slowest hook test). Returns {suite: result}."""

    def run(suite: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run([sys.executable, "-I", "-m", "unittest", "discover", "-s", start, "-p", suite], cwd=ROOT, env=env, capture_output=True, text=True)

    with concurrent.futures.ThreadPoolExecutor(max_workers=len(suites)) as pool:
        return dict(zip(suites, pool.map(run, suites), strict=True))


def snapshot(d: str) -> tuple[str, str, str]:
    return (git(d, "rev-parse", "HEAD"), git(d, "log", "--oneline"), git(d, "config", "--local", "--list"))


def discovered(start: str, suite: str) -> int:
    """How many tests `suite` holds, counted in a process of its own that has neither setting."""
    code = "import sys, unittest; print(unittest.TestLoader().discover(sys.argv[1], pattern=sys.argv[2]).countTestCases())"
    r = subprocess.run([sys.executable, "-I", "-c", code, start, suite], cwd=start, capture_output=True, text=True, check=True)
    return int(r.stdout.split()[-1])


def isolation_problems(suites: tuple[str, ...], start: str = HERE) -> list[str]:
    """Runs the suites once with both git settings; returns what went wrong, so an empty list means isolated."""
    s = sentinel()
    before = snapshot(s)
    hostile = tempfile.mkdtemp(prefix="hostile-")
    # A leaked commit fails to sign and so leaves the sentinel as it was: the signing program records that it was asked.
    cfg, gpg, signed = (os.path.join(hostile, n) for n in ("config", "gpg", "signed"))
    with open(gpg, "w", encoding="utf-8") as f:
        f.write(f"#!/bin/sh\n: >'{signed}'\nexit 1\n")
    os.chmod(gpg, 0o755)
    with open(cfg, "w", encoding="utf-8") as f:
        f.write(HOSTILE_CONFIG.format(gpg=gpg))
    env = dict(os.environ, GIT_DIR=os.path.join(s, ".git"), GIT_CONFIG_GLOBAL=cfg)
    problems = []
    for suite, r in run_suites(suites, env, start).items():
        ran = re.findall(r"^Ran (\d+) tests? in ", r.stderr, re.MULTILINE)
        expected = discovered(start, suite)
        if r.returncode != 0:
            problems.append(f"{suite} failed: {r.stderr[-600:]}")
        # A plain "OK" on the last line: no skip and no expected failure, which unittest names in brackets after it.
        elif not expected or ran[-1:] != [str(expected)] or r.stderr.rstrip().splitlines()[-1] != "OK":
            problems.append(f"{suite} did not run every test, or ended with more than a plain OK ({expected} collected): {r.stderr[-600:]}")
    # The suites run at the same time, so neither of these can be pinned on one of them (PR 232 R1-04).
    if os.path.exists(signed):
        problems.append(f"one of {', '.join(suites)} tried to sign a commit: the hostile global config reached it")
    if snapshot(s) != before:
        problems.append(f"one of {', '.join(suites)} modified the repository named by GIT_DIR")
    return problems


def fixture(name: str, body: str) -> str:
    """A directory with one test file, `name`, whose single class has `body`. It does not import gitenv, so nothing scrubs the settings."""
    d = tempfile.mkdtemp(prefix="isolation-fixture-")
    with open(os.path.join(d, name), "w", encoding="utf-8") as f:
        f.write("import os\nimport subprocess\nimport tempfile\nimport unittest\n\n\nclass T(unittest.TestCase):\n")
        f.write(textwrap.indent(textwrap.dedent(body), "    "))
    return d


REPO = """
def git(self, *args, **env):
    e = {k: v for k, v in {**os.environ, **env}.items() if v}
    return subprocess.run(["git", "-c", "user.name=f", "-c", "user.email=f@f", *args], cwd=self.d, env=e, capture_output=True, text=True)
"""
# Needs GIT_DIR unset: with it, `git init` makes no .git in the new directory and the probe lands in the sentinel.
NEEDS_NO_GIT_DIR = (
    REPO
    + """
def test_a(self):
    self.d = tempfile.mkdtemp()
    self.git("init", "-q", GIT_CONFIG_GLOBAL=os.devnull)
    self.assertEqual(self.git("config", "fixture.probe", "1", GIT_CONFIG_GLOBAL=os.devnull).returncode, 0)
    self.assertTrue(os.path.isdir(os.path.join(self.d, ".git")), "git init made no repository here")
"""
)
# Needs a harmless global config: it drops GIT_DIR itself, so only the signing setting can make its commit fail.
NEEDS_NO_GLOBAL_CONFIG = (
    REPO
    + """
def test_a(self):
    self.d = tempfile.mkdtemp()
    self.git("init", "-q", GIT_DIR="")
    r = self.git("commit", "-q", "--allow-empty", "-m", "c", GIT_DIR="")
    self.assertEqual(r.returncode, 0, r.stderr)
"""
)
# Needs a harmless global config and writes nothing: it only reads, so no commit or sentinel change can show it.
READS_GLOBAL_CONFIG = (
    REPO
    + """
def test_a(self):
    self.d = tempfile.mkdtemp()
    self.git("init", "-q")
    self.assertNotEqual(self.git("config", "--get", "commit.gpgsign").stdout.strip(), "true")
"""
)
# A leak that reports nothing itself: the commit's exit status is ignored, so only the sentinel can show it.
SILENT_LEAK = (
    REPO
    + """
def test_a(self):
    self.d = tempfile.mkdtemp()
    self.git("commit", "-q", "--allow-empty", "-m", "leaked")
"""
)


# trace: M2-223
class CombinedRun(unittest.TestCase):
    """The one run has both git settings at once; it must still fail for a test that depends on either."""

    def problems(self, name: str, body: str) -> str:
        return "\n".join(isolation_problems((name,), fixture(name, body)))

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

    def test_a_test_that_only_reads_the_global_config_fails(self) -> None:
        self.passes_without_settings("test_fx_read.py", READS_GLOBAL_CONFIG)
        self.assertIn("test_fx_read.py failed", self.problems("test_fx_read.py", READS_GLOBAL_CONFIG))

    def test_the_hostile_config_does_not_hide_a_leak_into_git_dir(self) -> None:
        """The signing setting makes a leaked commit fail, so the sentinel stays as it was: the signing attempt itself is reported."""
        self.assertIn("tried to sign", self.problems("test_fx_leak.py", SILENT_LEAK))

    def test_a_test_skipped_in_the_combined_run_is_a_problem(self) -> None:
        for setting in ("GIT_DIR", "GIT_CONFIG_NOSYSTEM"):
            body = "@unittest.sk" + f"ipIf('{setting}' in os.environ, 'x')\ndef test_a(self):\n    pass\n"
            self.assertIn("test_fx_skip.py did not run every test", self.problems("test_fx_skip.py", body), setting)

    def test_a_test_missing_from_the_combined_run_is_a_problem(self) -> None:
        body = "def test_a(self):\n    pass\nif 'GIT_DIR' not in os.environ:\n    def test_b(self):\n        pass\n"
        self.assertIn("test_fx_hide.py did not run every test", self.problems("test_fx_hide.py", body))

    def test_a_suite_that_runs_nothing_is_a_problem(self) -> None:
        self.assertNotEqual(isolation_problems(("test_no_such_suite.py",), tempfile.mkdtemp()), [])


# trace: M2-223
class GitEnvIsolation(unittest.TestCase):
    def test_suites_pass_and_stay_isolated_with_both_git_settings_at_once(self) -> None:
        self.assertEqual(isolation_problems(SUITES), [])

    def test_leak_detection_works(self) -> None:
        """Negative case: a process that really inherits GIT_DIR does change the sentinel, so the check above can fail."""
        s = sentinel()
        before = snapshot(s)
        t = tempfile.mkdtemp()
        subprocess.run(["git", "config", "leak.probe", "1"], cwd=t, env=dict(os.environ, GIT_DIR=os.path.join(s, ".git")), check=True)
        self.assertNotEqual(snapshot(s), before)


if __name__ == "__main__":
    unittest.main()
