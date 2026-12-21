#!/usr/bin/env python3
"""M6-05.1.1.4.1 (issue 40): scripts/test_repo_slug.py is ruff-formatted, and the check itself is not vacuous."""

import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TARGET = ROOT / "scripts" / "test_repo_slug.py"


def ruff_format_check(*paths: Path) -> subprocess.CompletedProcess:
    return subprocess.run(
        ["ruff", "format", "--config", str(ROOT / "ruff.toml"), "--check", "--no-cache", *map(str, paths)],
        capture_output=True,
        text=True,
        cwd=ROOT,
    )


class RuffFormatRepoSlug(unittest.TestCase):
    def test_target_is_formatted(self):
        self.assertTrue(TARGET.is_file(), f"{TARGET} is missing")
        result = ruff_format_check(TARGET)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_the_check_rejects_an_unformatted_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            bad = Path(tmp) / "bad.py"
            bad.write_text("x = {  'a':1 }\n")
            self.assertNotEqual(ruff_format_check(bad).returncode, 0)

    def test_the_check_accepts_a_formatted_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            good = Path(tmp) / "good.py"
            good.write_text('x = {"a": 1}\n')
            self.assertEqual(ruff_format_check(good).returncode, 0)


if __name__ == "__main__":
    unittest.main()
