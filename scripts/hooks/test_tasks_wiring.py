"""Wiring tests for M0-10: scripts/tasks.py and its tests must run in verify.sh and CI, and the process docs need explicit
CODEOWNERS entries. Includes negative cases for the helpers, so a commented-out step or a missing entry cannot pass.
Run: python3 -I -m unittest discover -s scripts/hooks"""

import os
import re
import sys
import unittest

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "scripts"))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above

TASKS_TESTS = "python3 -I scripts/test_tasks.py"
TASKS_VALIDATE = "python3 -I scripts/tasks.py validate"
COVERAGE_MODEL_TESTS = "python3 -I scripts/test_coverage_model.py"
COVERAGE_MODEL = "python3 -I scripts/coverage_model.py"
TRACE_CHECK = "python3 -I scripts/trace_check.py check"
PROCESS_DOCS = (
    "docs/ORCHESTRATION.md",
    "docs/orchestrator-state.md",
    "docs/tasks.toml",
    "docs/tasks-done/",  # M2-303.1.2: the finished rows
    "docs/FOLLOW-UPS.md",
    "scripts/tasks.py",
)
OWNER = "@bondo"


def read(*parts: str) -> str:
    with open(os.path.join(ROOT, *parts), encoding="utf-8") as f:
        return f.read()


def active_lines(text: str) -> list[str]:
    """Non-empty lines that are not comments (so a commented-out step does not count)."""
    return [ln.strip() for ln in text.splitlines() if ln.strip() and not ln.strip().startswith("#")]


def runs(text: str, command: str) -> bool:
    """True if an active line is exactly the command, as a verify.sh `step <name> <cmd>` or a workflow `run: <cmd>`.
    Anything after the command (`|| true`, `; true`, extra arguments) or before it makes the line not match."""
    pattern = re.compile(rf"^(?:step\s+[\w-]+\s+|(?:-\s+)?run:\s+){re.escape(command)}$")
    return any(pattern.match(ln) for ln in active_lines(text))


def top_level_step(text: str, command: str) -> bool:
    """Like runs(), but the line must not be indented, so a step moved into an if/else branch does not count."""
    top = "\n".join(ln for ln in text.splitlines() if ln == ln.lstrip())
    return runs(top, command)


def job(text: str, name: str) -> str | None:
    m = re.search(rf"^  {re.escape(name)}:\n(.*?)(?=^  [A-Za-z][\w-]*:\n|\Z)", text, re.S | re.M)
    return m.group(1) if m else None


def tasks_job() -> str:
    """The `tasks` job as the checks read it: its command list as one `run:` step per command (M2-224, ci_jobs.expand)."""
    found = job(ci_jobs.expand(read(".github", "workflows", "ci.yml")), "tasks")
    assert found is not None, "ci.yml needs a `tasks` job"
    return found


def github_reads(job_text: str) -> list[str]:
    """The active lines of a job that let it read GitHub state: a token, an issue or PR permission, or `gh` itself."""
    reads = r"GH_TOKEN|github\.token|secrets\.GITHUB_TOKEN|\b(issues|pull-requests):|permissions:\s*(read|write)-all|\bgh\s+(api|issue|pr|search)\b"
    return [ln for ln in active_lines(job_text) if re.search(reads, ln)]


def explicit_owners(codeowners: str, path: str) -> list[str] | None:
    """Owners of a line that names exactly /<path> (a directory pattern such as /scripts/ does not count)."""
    for ln in active_lines(codeowners):
        parts = ln.split()
        if parts and parts[0] == "/" + path:
            return parts[1:]
    return None


class HelperNegativeCases(unittest.TestCase):
    def test_commented_out_command_does_not_count(self) -> None:
        self.assertFalse(runs(f"# {TASKS_VALIDATE}\n", TASKS_VALIDATE))
        self.assertTrue(runs(f"step tasks {TASKS_VALIDATE}\n", TASKS_VALIDATE))

    def test_missing_job_is_none(self) -> None:
        self.assertIsNone(job("jobs:\n  a:\n    x: 1\n", "tasks"))

    def test_directory_pattern_is_not_an_explicit_entry(self) -> None:
        self.assertIsNone(explicit_owners("/scripts/    @bondo\n", "scripts/tasks.py"))
        self.assertIsNone(explicit_owners("# /scripts/tasks.py @bondo\n", "scripts/tasks.py"))
        self.assertEqual(explicit_owners("/scripts/tasks.py @bondo\n", "scripts/tasks.py"), ["@bondo"])

    def test_entry_without_owner_is_not_ownership(self) -> None:
        self.assertEqual(explicit_owners("/docs/tasks.toml\n", "docs/tasks.toml"), [])


class RunsNegativeCases(unittest.TestCase):
    def test_masked_exit_status_does_not_count(self) -> None:
        self.assertFalse(runs(f"step tasks-validate {TASKS_VALIDATE} || true\n", TASKS_VALIDATE))
        self.assertFalse(runs(f"        run: {TASKS_VALIDATE} || true\n", TASKS_VALIDATE))
        self.assertFalse(runs(f"        run: {TASKS_VALIDATE} ; true\n", TASKS_VALIDATE))
        self.assertFalse(runs(f"step t {TASKS_VALIDATE} && true\n", TASKS_VALIDATE))

    def test_extra_arguments_or_prefix_do_not_count(self) -> None:
        self.assertFalse(runs(f"step t echo {TASKS_VALIDATE}\n", TASKS_VALIDATE))
        self.assertFalse(runs(f"step t {TASKS_VALIDATE} --dry\n", TASKS_VALIDATE))

    def test_plain_forms_count(self) -> None:
        self.assertTrue(runs(f"step tasks-validate {TASKS_VALIDATE}\n", TASKS_VALIDATE))
        self.assertTrue(runs(f"      - run: {TASKS_VALIDATE}\n", TASKS_VALIDATE))
        self.assertTrue(runs(f"        run: {TASKS_VALIDATE}\n", TASKS_VALIDATE))

    def test_step_inside_a_branch_is_not_top_level(self) -> None:
        nested = f'if [ "$FAST" = 0 ]; then\n  step t {TASKS_VALIDATE}\nelse\n  echo skip\nfi\n'
        self.assertFalse(top_level_step(nested, TASKS_VALIDATE))
        self.assertTrue(top_level_step(f"step t {TASKS_VALIDATE}\n", TASKS_VALIDATE))
        self.assertFalse(top_level_step(f"# step t {TASKS_VALIDATE}\n", TASKS_VALIDATE))
        self.assertFalse(top_level_step(f"step t {TASKS_VALIDATE} || true\n", TASKS_VALIDATE))


class VerifyRunsTasks(unittest.TestCase):
    def test_verify_runs_tasks_tests(self) -> None:
        self.assertTrue(top_level_step(read("scripts", "verify.sh"), TASKS_TESTS))

    def test_verify_runs_tasks_validate(self) -> None:
        self.assertTrue(top_level_step(read("scripts", "verify.sh"), TASKS_VALIDATE))

    def test_verify_runs_them_even_in_fast_mode(self) -> None:
        """They take under a second; --fast only skips the slow Gradle tests."""
        verify = read("scripts", "verify.sh")
        fast = re.search(r'if \[ "\$FAST" = 0 \]; then(.*?)\nelse', verify, re.S)
        self.assertIsNotNone(fast, "verify.sh FAST block not found")
        assert fast is not None
        self.assertNotIn("tasks.py", fast.group(1))
        self.assertNotIn("test_tasks.py", fast.group(1))


# trace: M2-136
class NoOwnerDriftGate(unittest.TestCase):
    """M2-136 (review C-02): a closed owner to-do whose row still says todo must not turn a PR red. The orchestrator's wake
    digest reports it (scripts/test_orch_wake.py); the CI gate of #92 is gone."""

    def test_helper_sees_each_way_to_read_github_and_skips_comments(self) -> None:
        for line in (
            "GH_TOKEN: ${{ github.token }}",
            "issues: read",
            "pull-requests: read",
            "run: gh api repos/x/y/issues",
            "T: ${{ github.token }}",
            "TOKEN: ${{ secrets.GITHUB_TOKEN }}",
            "GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}",
            "permissions: read-all",
            "permissions: write-all",
        ):
            with self.subTest(line=line):
                self.assertEqual(github_reads(f"      {line}\n"), [line])
        self.assertEqual(github_reads("      # issues: read\n      contents: read\n      run: python3 -I scripts/tasks.py validate\n"), [])

    def test_tasks_job_reads_nothing_from_github(self) -> None:
        text = job(read(".github", "workflows", "ci.yml"), "tasks")
        assert text is not None, "ci.yml needs a `tasks` job"
        reads = github_reads(text)
        self.assertEqual(reads, [], "M2-136: GitHub state in the tasks job turns unrelated PRs red; see ORCHESTRATION 4.4")

    def test_nothing_runs_or_owns_the_removed_gate(self) -> None:
        for path in (("scripts", "verify.sh"), (".github", "workflows", "ci.yml"), (".github", "CODEOWNERS")):
            with self.subTest(path=path):
                self.assertNotRegex("\n".join(active_lines(read(*path))), r"check_owner_drift|test_owner_drift")

    def test_the_gate_files_are_gone(self) -> None:
        for name in ("check_owner_drift.sh", "test_owner_drift_check.py"):
            self.assertFalse(os.path.exists(os.path.join(ROOT, "scripts", name)), name)


class CiRunsTasks(unittest.TestCase):
    def setUp(self) -> None:
        self.tasks_job = tasks_job()

    def test_ci_has_a_tasks_job(self) -> None:
        self.assertIsNotNone(self.tasks_job, "ci.yml needs a `tasks` job")

    def test_tasks_job_checks_out_and_runs_both_commands(self) -> None:
        self.assertIn("actions/checkout", self.tasks_job)
        self.assertTrue(runs(self.tasks_job, TASKS_TESTS))
        self.assertTrue(runs(self.tasks_job, TASKS_VALIDATE))

    def test_tasks_job_is_not_disabled_or_allowed_to_fail(self) -> None:
        self.assertNotRegex(self.tasks_job, r"(?m)^\s*if:")
        self.assertNotIn("continue-on-error", self.tasks_job)


class CiRunsCoverageModel(unittest.TestCase):
    """M2-73.1: the tasks job lists the coverage model tests and script after the trace steps, in verify.sh's order (M2-224: it runs them side by side)."""

    def setUp(self) -> None:
        self.tasks_job = tasks_job()

    def test_tasks_job_runs_the_model_tests_and_the_script(self) -> None:
        self.assertTrue(runs(self.tasks_job, COVERAGE_MODEL_TESTS))
        self.assertTrue(runs(self.tasks_job, COVERAGE_MODEL))

    def test_steps_come_after_the_trace_check_and_tests_before_script(self) -> None:
        steps = [ln.split("run: ", 1)[1] for ln in active_lines(self.tasks_job) if "run: " in ln]
        trace, tests, script = (steps.index(c) for c in (TRACE_CHECK, COVERAGE_MODEL_TESTS, COVERAGE_MODEL))
        self.assertLess(trace, tests)
        self.assertLess(tests, script)

    def test_verify_runs_both_in_the_same_order(self) -> None:
        verify = read("scripts", "verify.sh")
        self.assertTrue(top_level_step(verify, COVERAGE_MODEL_TESTS))
        self.assertTrue(top_level_step(verify, COVERAGE_MODEL))

    def test_runs_helper_rejects_a_commented_out_or_softened_step(self) -> None:
        self.assertFalse(runs(f"      # run: {COVERAGE_MODEL}\n", COVERAGE_MODEL))
        self.assertFalse(runs(f"      - run: {COVERAGE_MODEL} || true\n", COVERAGE_MODEL))
        self.assertTrue(runs(f"      - run: {COVERAGE_MODEL}\n", COVERAGE_MODEL))


PROCESS_DOC_TESTS = "python3 -I scripts/test_process_docs.py"


# trace: M2-207
class ProcessDocChecksRun(unittest.TestCase):
    """M2-207: the document checks left the hook suite; verify.sh (also with --fast) and the CI tasks job run them."""

    def test_verify_runs_them_outside_every_branch(self) -> None:
        self.assertTrue(top_level_step(read("scripts", "verify.sh"), PROCESS_DOC_TESTS))

    def test_ci_tasks_job_runs_them(self) -> None:
        self.assertTrue(runs(tasks_job(), PROCESS_DOC_TESTS))

    def test_a_softened_step_does_not_count(self) -> None:
        self.assertFalse(runs(f"        run: {PROCESS_DOC_TESTS} || true\n", PROCESS_DOC_TESTS))
        self.assertFalse(runs(f"# step t {PROCESS_DOC_TESTS}\n", PROCESS_DOC_TESTS))


class CodeownersCoverProcessDocs(unittest.TestCase):
    def test_every_process_doc_has_an_explicit_owner_entry(self) -> None:
        owners = read(".github", "CODEOWNERS")
        for path in PROCESS_DOCS:
            self.assertEqual(explicit_owners(owners, path), [OWNER], path)


if __name__ == "__main__":
    unittest.main()
