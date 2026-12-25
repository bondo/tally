#!/usr/bin/env python3
"""M6-05.1.1.1.1.1.1.1 (issue 40): the chunk-6 files are ruff-formatted, and the check itself is not vacuous."""

import re
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CHUNK = [
    "startup_measure",
    "test_coverage_impact",
    "test_screenshots",
    "check_ci_hardening",
    "test_google_services_release_gate",
    "test_orch_delegation",
    "check_ui_emulators",
    "gh_pages",
    "trace_check",
    "ci_scope",
    "review_block",
    "usage_gate",
    "orch_wake",
    "test_check_action_pins",
    "session_sweep",
    "spawn_msg",
    "testdata/fake_gh",
    "test_usage_gate",
    "test_trace_check",
    "handover_check",
    "test_pr_size",
    "findings",
    "test_check_ci_hardening",
    "test_findings",
    "round_rows",
    "defer",
    "test_startup_measure_sets",
    # chunk 7 (M6-05.1.1.1.1.1.1.1.1)
    "test_check_startup_workflow",
    "test_gh_pages",
    "status_publish",
    "status_page",
    "status_donuts",
    "test_session_sweep",
    "pr_next",
    "test_pr_next",
    "test_session_sweep_script",
    "test_review_block",
    # chunk 8 (M6-05.1.1.1.1.1.1.1.1.2)
    "test_handover_check",
    "test_pipeline_e2e",
    "test_defer",
    "approve_facts",
    # chunk 9 (M6-05.1.1.1.1.1.1.1.1.2.1)
    "startup_upgrade",
    "test_min_version_check",
    "test_startup_upgrade",
    "test_status_graph",
    "test_check_gradle_repos",
    # chunk 10 (M6-05.1.1.1.1.1.1.1.1.2.1.1)
    "test_check_java_api_level",
    "test_firebase_ts",
    "test_round_rows",
    # M6-05.1.1.4.1 (a process file, owner merge)
    "test_repo_slug",
    # chunk 11 (M6-05.1.1.1.1.1.1.1.1.2.1.1.1)
    "test_rules_deploy",
    "status_graph",
    # chunk 12 (M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1)
    "test_pages_deploy",
    "state_body",
    # chunk 13 (M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1)
    "status_visual",
    "check_build_guards",
    # chunk 14 (M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1)
    "test_build_site",
    # chunk 15 (M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1.1)
    "test_check_release_smoke",
    "check_prompt_labels",
    "test_approver_rules",
    "test_status_visual",
    # chunk 16 (M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1.1.1)
    "exempt_kinds",
    "test_session_sweep_post",
    "test_exempt_kinds",
    # chunk 17 (M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1.1.1.1)
    "tasks",
    # chunk 18 (M6-05.1.1.1.1.1.1.1.1.2.1.1.1.1.1.1.1.1.1.1)
    "test_tasks",
    # chunk 19 (M6-05.19)
    "check_screenshots",
    "test_state_body",
    # chunk 20 (M6-05.20)
    "agent_metrics",
    # chunk 21 (M6-05.21)
    "test_spawn_msg",
]


COMMAND = "python3 -I scripts/test_ruff_format_chunk6.py"
INSTALL = "pip install --require-hashes -r scripts/requirements-lint.txt"


def job(text: str, name: str) -> str | None:
    m = re.search(rf"^  {re.escape(name)}:\n(.*?)(?=^  [A-Za-z][\w-]*:\n|\Z)", text, re.S | re.M)
    return m.group(1) if m else None


def run_lines(body: str) -> list[str]:
    """The commands of the active `run:` lines of a job, in order (a commented-out line does not count)."""
    return [m.group(1) for m in re.finditer(r"^\s*(?:-\s+)?run:\s+(.*?)\s*$", body, re.M)]


def step_problems(body: str) -> list[str]:
    """Why a job body does not run the chunk-6 check after the lint-lock install; empty when it is wired."""
    cmds = run_lines(body)
    if COMMAND not in cmds:
        return ["the chunk-6 format test is not run"]
    if cmds.count(COMMAND) > 1:
        return ["the chunk-6 format test is run more than once"]
    if INSTALL not in cmds:
        return ["the lint-lock install is missing"]
    problems = []
    if cmds.index(COMMAND) < cmds.index(INSTALL):
        problems.append("the chunk-6 format test runs before ruff is installed")
    step = re.search(rf"^      - name:[^\n]*\n(?:        [^\n]*\n)*?        run: {re.escape(COMMAND)}\n(?:        [^\n]*\n)*", body, re.M)
    if step is None:
        problems.append("the chunk-6 format test is not its own step")
    elif re.search(r"(?m)^\s*(?:if:|continue-on-error)", step.group(0)):
        problems.append("the chunk-6 format test step is conditional or may fail")
    return problems


def ruff_format_check(*paths: Path) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["ruff", "format", "--config", str(ROOT / "ruff.toml"), "--check", "--no-cache", *map(str, paths)],
        capture_output=True,
        text=True,
        cwd=ROOT,
    )


class RuffFormatChunk6(unittest.TestCase):
    def test_every_chunk_file_is_formatted(self) -> None:
        for name in CHUNK:
            path = ROOT / "scripts" / f"{name}.py"
            with self.subTest(file=name):
                self.assertTrue(path.is_file(), f"{path} is missing")
                result = ruff_format_check(path)
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_the_check_rejects_an_unformatted_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            bad = Path(tmp) / "bad.py"
            bad.write_text("x = {  'a':1 }\n")
            self.assertNotEqual(ruff_format_check(bad).returncode, 0)

    def test_the_check_accepts_a_formatted_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            good = Path(tmp) / "good.py"
            good.write_text('x = {"a": 1}\n')
            self.assertEqual(ruff_format_check(good).returncode, 0)

    def test_ruff_is_installed(self) -> None:
        self.assertIsNotNone(shutil.which("ruff"))


class CiWiring(unittest.TestCase):
    """The format check is wired into CI as well as verify.sh (issue 40, R1-02 of M6-05.1.1.1.1.1.1.1)."""

    GOOD = f"    steps:\n      - uses: actions/checkout@x\n      - name: ruff and mypy\n        run: {INSTALL}\n      - name: chunk 6\n        run: {COMMAND}\n"

    def test_ci_runs_the_check_in_the_python_lint_job_after_the_install(self) -> None:
        body = job((ROOT / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8"), "python-lint")
        self.assertIsNotNone(body, "ci.yml needs a python-lint job")
        self.assertEqual(step_problems(body or ""), [])

    def test_verify_sh_still_runs_it(self) -> None:
        verify = (ROOT / "scripts" / "verify.sh").read_text(encoding="utf-8")
        self.assertRegex(verify, rf"(?m)^step ruff-format-chunk6-tests {re.escape(COMMAND)}$")

    def test_wiring_check_accepts_the_good_shape(self) -> None:
        self.assertEqual(step_problems(self.GOOD), [])

    def test_wiring_check_rejects_a_missing_step(self) -> None:
        self.assertTrue(step_problems(self.GOOD.replace(COMMAND, "true")))

    def test_wiring_check_rejects_a_commented_out_step(self) -> None:
        self.assertTrue(step_problems(self.GOOD.replace(f"        run: {COMMAND}", f"        # run: {COMMAND}")))

    def test_wiring_check_rejects_the_step_before_the_install(self) -> None:
        swapped = "    steps:\n      - name: chunk 6\n        run: " + COMMAND + "\n      - name: lint\n        run: " + INSTALL + "\n"
        self.assertTrue(step_problems(swapped))

    def test_wiring_check_rejects_a_conditional_step(self) -> None:
        self.assertTrue(step_problems(self.GOOD + "        if: false\n"))

    def test_wiring_check_rejects_continue_on_error(self) -> None:
        self.assertTrue(step_problems(self.GOOD + "        continue-on-error: true\n"))

    def test_wiring_check_rejects_a_duplicated_step(self) -> None:
        self.assertTrue(step_problems(self.GOOD + "      - name: again\n        run: " + COMMAND + "\n"))

    def test_wiring_check_rejects_a_missing_install(self) -> None:
        self.assertTrue(step_problems(self.GOOD.replace(INSTALL, "true")))


if __name__ == "__main__":
    unittest.main()
