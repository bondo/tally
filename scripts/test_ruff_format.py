#!/usr/bin/env python3
"""M2-294.10 (issue 40): every tracked .py file is ruff-formatted, except those named in EXCEPTIONS, and the check is wired into
verify.sh and CI. Needs the pinned ruff on PATH: pip install --require-hashes -r scripts/requirements-lint.txt
Run: python3 -I scripts/test_ruff_format.py"""
# trace: M2-294.10

import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts" / "hooks"))
import gitenv  # noqa: E402, F401  # justified: imported to drop the git variables a hook exports

# The only files the check leaves out, each with the task that formats it (and then drops its entry). They are named here and not in
# ruff.toml, so no other tool or setting widens the list.
EXCEPTIONS: dict[str, str] = {
    "scripts/test_check_build_guards.py": "M6-05.1.1.6",
    "scripts/test_check_pit_config.py": "M6-05.1.1.5",
}
COMMAND = "python3 -I scripts/test_ruff_format.py"
INSTALL = "pip install --require-hashes -r scripts/requirements-lint.txt"
UNFORMATTED = "x = {  'a':1 }\n"
FORMATTED = 'x = {"a": 1}\n'
# Stands in for EXCEPTIONS where a test needs entries: the real list shrinks as its files are formatted.
SAMPLE = {"scripts/a.py": "M0-01", "scripts/b.py": "M0-02"}


def tracked_python(root: Path) -> list[str]:
    out = subprocess.run(["git", "ls-files", "-z", "--", "*.py"], capture_output=True, text=True, check=True, cwd=root).stdout
    return [path for path in out.split("\0") if path]


def ruff_format_check(root: Path, files: list[str]) -> subprocess.CompletedProcess[str]:
    """Files are passed by name, so ruff's default excludes (build, node_modules and others) leave none out."""
    command = ["ruff", "format", "--config", str(ROOT / "ruff.toml"), "--check", "--no-cache", "--", *files]
    return subprocess.run(command, capture_output=True, text=True, cwd=root)


def format_problems(root: Path) -> str:
    """Empty when every tracked .py file of `root` but the EXCEPTIONS is formatted."""
    files = [path for path in tracked_python(root) if path not in EXCEPTIONS]
    if not files:
        return "no tracked .py file to check"
    result = ruff_format_check(root, files)
    return "" if result.returncode == 0 else result.stdout + result.stderr


def exception_problems(exceptions: dict[str, str], tracked: list[str]) -> list[str]:
    """Why a list of exceptions is not the agreed one: at most the two agreed files, each still tracked."""
    agreed = {"scripts/test_check_build_guards.py", "scripts/test_check_pit_config.py"}
    problems = [f"{path} is not an agreed exception" for path in sorted(set(exceptions) - agreed)]
    problems += [f"{path} is excepted but not tracked" for path in sorted(set(exceptions) - set(tracked))]
    return problems


def stale_exceptions(root: Path) -> list[str]:
    """The excepted files tracked in `root` that the formatter would leave as they are: their entries must go."""
    excepted = [path for path in tracked_python(root) if path in EXCEPTIONS]
    return [f"{path} is formatted: drop its entry" for path in excepted if ruff_format_check(root, [path]).returncode == 0]


def job(text: str, name: str) -> str | None:
    m = re.search(rf"^  {re.escape(name)}:\n(.*?)(?=^  [A-Za-z][\w-]*:\n|\Z)", text, re.S | re.M)
    return m.group(1) if m else None


def run_lines(body: str) -> list[str]:
    """The commands of the active `run:` lines of a job, in order (a commented-out line does not count)."""
    return [m.group(1) for m in re.finditer(r"^\s*(?:-\s+)?run:\s+(.*?)\s*$", body, re.M)]


def step_problems(body: str) -> list[str]:
    """Why a job body does not run the format check after the lint-lock install; empty when it is wired."""
    cmds = run_lines(body)
    if COMMAND not in cmds:
        return ["the format check is not run"]
    if cmds.count(COMMAND) > 1:
        return ["the format check is run more than once"]
    if INSTALL not in cmds:
        return ["the lint-lock install is missing"]
    problems = []
    if cmds.index(COMMAND) < cmds.index(INSTALL):
        problems.append("the format check runs before ruff is installed")
    step = re.search(rf"^      - name:[^\n]*\n(?:        [^\n]*\n)*?        run: {re.escape(COMMAND)}\n(?:        [^\n]*\n)*", body, re.M)
    if step is None:
        problems.append("the format check is not its own step")
    elif re.search(r"(?m)^\s*(?:if:|continue-on-error)", step.group(0)):
        problems.append("the format check step is conditional or may fail")
    return problems


class TreeIsFormatted(unittest.TestCase):
    def test_every_tracked_python_file_is_formatted(self) -> None:
        self.assertGreater(len(tracked_python(ROOT)), 200)
        self.assertEqual(format_problems(ROOT), "")

    def test_the_exceptions_are_the_two_agreed_files(self) -> None:
        self.assertEqual(exception_problems(EXCEPTIONS, tracked_python(ROOT)), [])

    def test_every_exception_still_needs_to_be_one(self) -> None:
        self.assertEqual(stale_exceptions(ROOT), [])

    def test_a_third_exception_fails(self) -> None:
        tracked = tracked_python(ROOT)
        third = {**EXCEPTIONS, "scripts/tasks.py": "M0-00"}
        self.assertEqual(exception_problems(third, tracked), ["scripts/tasks.py is not an agreed exception"])

    def test_an_exception_for_a_file_that_is_gone_fails(self) -> None:
        agreed = {"scripts/test_check_build_guards.py": "M6-05.1.1.6", "scripts/test_check_pit_config.py": "M6-05.1.1.5"}
        self.assertEqual(len(exception_problems(agreed, [])), 2)


class CheckIsNotVacuous(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.repo = Path(tmp.name)
        subprocess.run(["git", "init", "-q"], cwd=self.repo, check=True)

    def put(self, path: str, text: str, *, track: bool = True) -> None:
        target = self.repo / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")
        if track:
            subprocess.run(["git", "add", "-f", "--", path], cwd=self.repo, check=True)

    def test_a_formatted_tree_passes(self) -> None:
        self.put("scripts/good.py", FORMATTED)
        self.assertEqual(format_problems(self.repo), "")

    def test_an_unformatted_file_fails_wherever_it_is(self) -> None:
        for path in ("bad.py", "scripts/bad.py", "scripts/hooks/bad.py", "firebase/tools/bad.py", "build/bad.py", "node_modules/bad.py"):
            with self.subTest(path=path):
                self.put(path, UNFORMATTED)
                self.assertIn(path, format_problems(self.repo))
                self.put(path, FORMATTED)

    @mock.patch.dict(EXCEPTIONS, SAMPLE, clear=True)
    def test_only_the_named_paths_are_left_out(self) -> None:
        self.put("scripts/good.py", FORMATTED)
        for path in SAMPLE:
            self.put(path, UNFORMATTED)
        self.assertEqual(format_problems(self.repo), "")
        self.put("other/a.py", UNFORMATTED)
        self.assertIn("other/a.py", format_problems(self.repo))

    @mock.patch.dict(EXCEPTIONS, SAMPLE, clear=True)
    def test_an_exception_that_is_formatted_is_stale(self) -> None:
        formatted, unformatted = sorted(SAMPLE)
        self.put(formatted, FORMATTED)
        self.put(unformatted, UNFORMATTED)
        self.assertEqual(stale_exceptions(self.repo), [f"{formatted} is formatted: drop its entry"])

    def test_an_untracked_file_is_not_checked(self) -> None:
        self.put("scripts/good.py", FORMATTED)
        self.put("scratch.py", UNFORMATTED, track=False)
        self.assertEqual(format_problems(self.repo), "")

    def test_no_file_to_check_fails(self) -> None:
        self.assertTrue(format_problems(self.repo))


class DroppingAnEntry(unittest.TestCase):
    def test_the_other_tests_pass_with_every_shorter_list(self) -> None:
        """The task that formats an excepted file deletes its entry; no test that leaves the tree's format state alone may need two."""
        for kept in [{}, *({path: task} for path, task in EXCEPTIONS.items())]:
            with self.subTest(kept=sorted(kept)), mock.patch.dict(EXCEPTIONS, kept, clear=True):
                suite = unittest.TestSuite([unittest.defaultTestLoader.loadTestsFromTestCase(CheckIsNotVacuous)])
                suite.addTests([TreeIsFormatted("test_an_exception_for_a_file_that_is_gone_fails"), TreeIsFormatted("test_a_third_exception_fails")])
                result = unittest.TestResult()
                suite.run(result)
                self.assertEqual([text.splitlines()[-1] for _, text in result.failures + result.errors], [])
                self.assertGreater(result.testsRun, 5)


class Wiring(unittest.TestCase):
    GOOD = f"    steps:\n      - uses: actions/checkout@x\n      - name: ruff and mypy\n        run: {INSTALL}\n      - name: format\n        run: {COMMAND}\n"

    def test_ci_runs_the_check_in_the_python_lint_job_after_the_install(self) -> None:
        body = job((ROOT / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8"), "python-lint")
        self.assertIsNotNone(body, "ci.yml needs a python-lint job")
        self.assertEqual(step_problems(body or ""), [])

    def test_verify_sh_runs_it_even_in_fast_mode(self) -> None:
        verify = (ROOT / "scripts" / "verify.sh").read_text(encoding="utf-8")
        self.assertRegex(verify, rf"(?m)^step ruff-format-tests {re.escape(COMMAND)}$")

    def test_wiring_check_accepts_the_good_shape(self) -> None:
        self.assertEqual(step_problems(self.GOOD), [])

    def test_wiring_check_rejects_a_missing_step(self) -> None:
        self.assertTrue(step_problems(self.GOOD.replace(COMMAND, "true")))

    def test_wiring_check_rejects_a_commented_out_step(self) -> None:
        self.assertTrue(step_problems(self.GOOD.replace(f"        run: {COMMAND}", f"        # run: {COMMAND}")))

    def test_wiring_check_rejects_the_step_before_the_install(self) -> None:
        swapped = f"    steps:\n      - name: format\n        run: {COMMAND}\n      - name: lint\n        run: {INSTALL}\n"
        self.assertTrue(step_problems(swapped))

    def test_wiring_check_rejects_a_conditional_step(self) -> None:
        self.assertTrue(step_problems(self.GOOD + "        if: false\n"))

    def test_wiring_check_rejects_continue_on_error(self) -> None:
        self.assertTrue(step_problems(self.GOOD + "        continue-on-error: true\n"))

    def test_wiring_check_rejects_a_duplicated_step(self) -> None:
        self.assertTrue(step_problems(self.GOOD + f"      - name: again\n        run: {COMMAND}\n"))

    def test_wiring_check_rejects_a_missing_install(self) -> None:
        self.assertTrue(step_problems(self.GOOD.replace(INSTALL, "true")))


if __name__ == "__main__":
    unittest.main()
