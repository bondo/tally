"""Tests for scripts/trace_check.py check (M2-66). Run: python3 -I scripts/test_trace_check.py

Fixture stories files: a well-formed one passes; each rule fails with exit 1 naming file:line and the reason.
"""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import trace_check as trace  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "trace_check.py"

TASKS = 'milestones = ["M0", "M1", "M2"]\n'

GOOD = """# Stories

## 1. Lists

**LIST-02 Create a list.** As a user.
* Given a name, then a list exists. <!-- ac: LIST-02.1 M2 -->
* Given an empty name, when I confirm,
  then nothing is created. <!-- ac: LIST-02.2 M2 -->
* A plain note, not an acceptance line.

**LIST-03 Rename a list.** As a user.
* Given a new name, then it is renamed. <!-- ac: LIST-03.1 M1 -->

## 8. Not in v1

**X-01 Later.**
* Given something later, then nothing is needed.
"""


class Fixture:
    def __init__(self, stories, tasks=TASKS):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        (self.root / "docs" / "product").mkdir(parents=True)
        (self.root / "docs" / "product" / "stories.md").write_text(stories, encoding="utf-8")
        (self.root / "docs" / "tasks.toml").write_text(tasks, encoding="utf-8")

    def errors(self):
        return trace.check(self.root)

    def run(self):
        return subprocess.run([sys.executable, "-I", str(SCRIPT), "check", "--root", str(self.root)], capture_output=True, text=True)


def bad(replace_from, replace_to):
    return GOOD.replace(replace_from, replace_to)


class CheckTest(unittest.TestCase):
    def fixture(self, *a):
        f = Fixture(*a)
        self.addCleanup(f.tmp.cleanup)
        return f

    def test_good_file_passes(self):
        f = self.fixture(GOOD)
        self.assertEqual(f.errors(), [])
        r = f.run()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)

    def one_error(self, stories, line, reason, tasks=TASKS):
        f = self.fixture(stories, tasks)
        errs = f.errors()
        self.assertEqual(len(errs), 1, errs)
        self.assertTrue(errs[0].startswith(f"docs/product/stories.md:{line}: "), errs[0])
        self.assertIn(reason, errs[0])
        r = f.run()
        self.assertEqual(r.returncode, 1)
        self.assertIn(f"docs/product/stories.md:{line}:", r.stdout + r.stderr)

    def test_missing_comment(self):
        self.one_error(bad(" <!-- ac: LIST-02.1 M2 -->", ""), 6, "no acceptance id")

    def test_missing_comment_on_last_line_of_multiline_bullet(self):
        self.one_error(bad(" <!-- ac: LIST-02.2 M2 -->", ""), 8, "no acceptance id")

    def test_duplicate_id(self):
        self.one_error(bad("LIST-02.2 M2", "LIST-02.1 M2"), 8, "duplicate")

    def test_id_under_wrong_story(self):
        self.one_error(bad("LIST-03.1 M1", "LIST-02.3 M1"), 12, "story LIST-03")

    def test_malformed_id(self):
        self.one_error(bad("LIST-03.1 M1", "list-03.1 M1"), 12, "malformed")

    def test_two_ids_on_one_line(self):
        self.one_error(bad("LIST-02.1 M2 -->", "LIST-02.1 M2 --> <!-- ac: LIST-03.1 M2 -->"), 6, "more than one acceptance id")

    def test_id_without_milestone(self):
        self.one_error(bad("LIST-03.1 M1", "LIST-03.1"), 12, "malformed acceptance id")

    def test_id_not_at_the_end_of_the_line(self):
        self.one_error(bad("then a list exists. <!-- ac: LIST-02.1 M2 -->", "<!-- ac: LIST-02.1 M2 --> then a list exists."), 6, "not at the end of the line")

    def test_number_zero(self):
        self.one_error(bad("LIST-03.1 M1", "LIST-03.0 M1"), 12, "malformed")

    def test_leading_zero_number(self):
        self.one_error(bad("LIST-03.1 M1", "LIST-03.01 M1"), 12, "malformed")

    def test_unknown_milestone(self):
        self.one_error(bad("LIST-03.1 M1", "LIST-03.1 M9"), 12, "milestone M9")

    def test_comment_on_non_acceptance_line(self):
        self.one_error(bad("not an acceptance line.", "not an acceptance line. <!-- ac: LIST-02.3 M2 -->"), 9, "not an acceptance line")

    def test_comment_on_first_line_of_multiline_bullet(self):
        stories = bad("* Given an empty name, when I confirm,\n", "* Given an empty name, when I confirm, <!-- ac: LIST-02.8 M2 -->\n")
        f = self.fixture(stories)
        errs = f.errors()
        self.assertTrue(any(e.startswith("docs/product/stories.md:7: ") and "not the last line" in e for e in errs), errs)
        self.assertEqual(f.run().returncode, 1)

    def test_gaps_are_allowed(self):
        f = self.fixture(bad("LIST-02.2 M2", "LIST-02.7 M2"))
        self.assertEqual(f.errors(), [])

    def test_section_8_needs_no_comment(self):
        f = self.fixture(GOOD)
        self.assertEqual(f.errors(), [])

    def test_missing_stories_file(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        (Path(tmp.name) / "docs").mkdir()
        (Path(tmp.name) / "docs" / "tasks.toml").write_text(TASKS)
        errs = trace.check(Path(tmp.name))
        self.assertEqual(len(errs), 1)
        self.assertIn("stories.md", errs[0])

    def test_real_repository_passes(self):
        self.assertEqual(trace.check(ROOT), [])
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), "check"], capture_output=True, text=True, cwd=ROOT)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)


if __name__ == "__main__":
    unittest.main()
