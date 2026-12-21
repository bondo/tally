#!/usr/bin/env python3
"""M6-05.1.1.1.1.1.1.1 (issue 40): the chunk-6 files are ruff-formatted, and the check itself is not vacuous."""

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
    # M6-05.1.1.4.1 (a process file, owner merge)
    "test_repo_slug",
]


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


if __name__ == "__main__":
    unittest.main()
