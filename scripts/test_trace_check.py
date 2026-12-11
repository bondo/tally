"""Tests for scripts/trace_check.py check and report (M2-66, M2-67). Run: python3 -I scripts/test_trace_check.py

Fixture stories files: a well-formed one passes; each rule fails with exit 1 naming file:line and the reason.
Fixture trees (M2-67): trace tags in test files, the untraced-line check, charters, report. A fixture file's tag line is built
from pieces so that no line of this file is itself a tag.
"""

import json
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
    def __init__(self, stories, tasks=TASKS, files=None, charters=None):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        (self.root / "docs" / "product").mkdir(parents=True)
        (self.root / "docs" / "product" / "stories.md").write_text(stories, encoding="utf-8")
        (self.root / "docs" / "tasks.toml").write_text(tasks, encoding="utf-8")
        if charters is not None:
            (self.root / "docs" / "TESTING.md").write_text(charters, encoding="utf-8")
        for rel, text in (files or {}).items():
            (self.root / rel).parent.mkdir(parents=True, exist_ok=True)
            (self.root / rel).write_text(text, encoding="utf-8")

    def errors(self, milestone=None):
        return trace.check(self.root, milestone)

    def run(self, *args, cmd="check"):
        return subprocess.run([sys.executable, "-I", str(SCRIPT), cmd, "--root", str(self.root), *args], capture_output=True, text=True)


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


def rows(*specs):
    """tasks.toml text with one row per (id, milestone, status)."""
    out = TASKS
    for tid, ms, status in specs:
        out += f'\n[[task]]\nid = "{tid}"\nmilestone = "{ms}"\nstatus = "{status}"\n'
    return out


ROWS = rows(("M1-01", "M1", "done"), ("M1-02", "M1", "todo"), ("M2-30", "M2", "todo"), ("M2-78", "M2", "todo"))
KT = "core/domain/src/test/kotlin/FooTest.kt"
ANDROID = "app/src/androidTest/kotlin/A.kt"


def tag(text, marker="//"):
    return f"{marker} trace: {text}\n"


def charters(*cells):
    head = ["## 7. Charters", "", "| # | Explore | With | To discover | Lines |", "|---|---|---|---|---|"]
    return "\n".join(head + [f"| C{i + 1} | a | b | c | {cell} |" for i, cell in enumerate(cells)] + ["", "## 8. Next", ""])


class TagTest(unittest.TestCase):
    def fixture(self, files, tasks=ROWS):
        f = Fixture(GOOD, tasks, files)
        self.addCleanup(f.tmp.cleanup)
        return f

    def levels(self, f, ident="LIST-02.1"):
        return trace.report(f.root)["lines"][ident]["levels"]

    def test_a_tag_in_each_language_and_tree_is_found_at_its_level(self):
        cases = {
            KT: ("//", "component"),
            "core/data/src/test/kotlin/A.kt": ("//", "component"),
            "app/src/test/kotlin/A.kt": ("//", "component"),
            "scripts/test_a.py": ("#", "component"),
            "scripts/hooks/test_a.py": ("#", "component"),
            "firebase/test/a.test.ts": ("//", "integration"),
            "core/data/src/androidTest/kotlin/A.kt": ("//", "integration"),
            ANDROID: ("//", "system"),
        }
        for rel, (marker, level) in cases.items():
            with self.subTest(rel):
                f = self.fixture({rel: tag("M2-30 LIST-02.1", marker) + "fun x() {}\n"})
                self.assertEqual(f.errors(), [])
                self.assertEqual(self.levels(f), [level])

    def test_indented_tag_with_several_ids_counts_for_each(self):
        f = self.fixture({KT: "class T {\n    " + tag("M2-30 LIST-02.1 LIST-02.2 LIST-03.1") + "}\n"})
        self.assertEqual(f.errors(), [])
        for ident in ("LIST-02.1", "LIST-02.2", "LIST-03.1"):
            self.assertEqual(self.levels(f, ident), ["component"])

    def test_levels_of_one_line_collect_in_order(self):
        f = self.fixture({ANDROID: tag("M2-30 LIST-02.1"), KT: tag("M2-30 LIST-02.1")})
        self.assertEqual(self.levels(f), ["component", "system"])

    def test_task_only_tag_is_accepted_and_counts_for_its_row_only(self):
        f = self.fixture({"scripts/test_a.py": tag("M2-78", "#")})
        self.assertEqual(f.errors(), [])
        rep = trace.report(f.root)
        self.assertEqual(rep["tasks"], {"M2-78": ["component"]})
        self.assertTrue(all(v["status"] == "untraced" for v in rep["lines"].values()))

    def test_plain_comments_and_strings_are_not_tags(self):
        f = self.fixture({KT: '// traces nothing: M9-99 nope\n// the trace of M9-99\nval s = "// trace: x"\n'})
        self.assertEqual(f.errors(), [])

    def test_skipped_directories_are_not_scanned(self):
        f = self.fixture({"firebase/node_modules/x/test/a.ts": tag("M9-99 NOPE-01.1"), "app/build/a.kt": tag("M9-99")})
        self.assertEqual(f.errors(), [])

    def bad(self, text, reason, rel=KT, marker="//", line=1):
        f = self.fixture({rel: tag(text, marker)})
        errs = f.errors()
        self.assertEqual(len(errs), 1, errs)
        self.assertTrue(errs[0].startswith(f"{rel}:{line}: "), errs[0])
        self.assertIn(reason, errs[0])
        r = f.run()
        self.assertEqual(r.returncode, 1)
        self.assertIn(f"{rel}:{line}:", r.stdout)

    def test_unknown_line_id(self):
        self.bad("M2-30 LIST-09.9", "unknown line id LIST-09.9")

    def test_unknown_task_id(self):
        self.bad("M2-99 LIST-02.1", "unknown task id M2-99")

    def test_task_id_not_first(self):
        self.bad("LIST-02.1 M2-30", "task id must come first")

    def test_lowercase_ids(self):
        self.bad("M2-30 list-02.1", "malformed")
        self.bad("m2-30 LIST-02.1", "malformed")

    def test_line_id_without_its_story(self):
        self.bad("M2-30 2.1", "malformed")
        self.bad("M2-30 LIST-02", "malformed")

    def test_empty_tag(self):
        self.bad("", "no task id")

    def test_tag_in_a_main_source_file(self):
        self.bad("M2-30 LIST-02.1", "outside the test trees", rel="core/domain/src/main/kotlin/A.kt")
        self.bad("M2-30", "outside the test trees", rel="scripts/other.py", marker="#")

    def test_wrong_comment_marker_for_the_language(self):
        self.bad("M2-30 LIST-02.1", "comment marker", rel="scripts/test_a.py", marker="//")
        self.bad("M2-30 LIST-02.1", "comment marker", rel=KT, marker="#")

    def test_error_names_the_line_of_the_tag(self):
        f = self.fixture({KT: "package x\n\n" + tag("M2-99")})
        self.assertTrue(f.errors()[0].startswith(f"{KT}:3: "), f.errors())


class UntracedTest(unittest.TestCase):
    CLOSED = rows(("M1-01", "M1", "done"), ("M1-02", "M1", "dropped"), ("M2-30", "M2", "todo"))
    OPEN = rows(("M1-01", "M1", "done"), ("M1-02", "M1", "todo"), ("M2-30", "M2", "todo"))

    def fixture(self, tasks, files=None, charter=None):
        f = Fixture(GOOD, tasks, files, charter)
        self.addCleanup(f.tmp.cleanup)
        return f

    def test_closed_milestone_with_an_untraced_line_fails_naming_it(self):
        f = self.fixture(self.CLOSED)
        errs = f.errors()
        self.assertEqual(len(errs), 1, errs)
        self.assertTrue(errs[0].startswith("docs/product/stories.md:12: "), errs[0])
        self.assertIn("LIST-03.1", errs[0])
        r = f.run()
        self.assertEqual(r.returncode, 1)
        self.assertIn("LIST-03.1", r.stdout)

    def test_the_same_milestone_with_a_row_still_open_passes(self):
        f = self.fixture(self.OPEN)
        self.assertEqual(f.errors(), [])
        self.assertEqual(f.run().returncode, 0)

    def test_parked_or_todo_row_keeps_the_milestone_open(self):
        for status in ("parked", "todo"):
            f = self.fixture(rows(("M1-01", "M1", "done"), ("M1-O1", "M1", status)))
            self.assertEqual(f.errors(), [], status)

    def test_milestone_option_checks_an_open_milestone(self):
        f = self.fixture(self.OPEN)
        errs = f.errors("M1")
        self.assertEqual(len(errs), 1, errs)
        self.assertIn("LIST-03.1", errs[0])
        r = f.run("--milestone", "M1")
        self.assertEqual(r.returncode, 1)
        self.assertIn("LIST-03.1", r.stdout)

    def test_milestone_option_lists_every_untraced_id(self):
        errs = self.fixture(self.OPEN).errors("M2")
        self.assertEqual(len(errs), 2, errs)
        self.assertIn("LIST-02.1", errs[0])
        self.assertIn("LIST-02.2", errs[1])

    def test_milestone_option_passes_when_every_line_is_traced(self):
        f = self.fixture(self.OPEN, {KT: tag("M1-01 LIST-03.1")})
        self.assertEqual(f.errors("M1"), [])
        self.assertEqual(f.run("--milestone", "M1").returncode, 0)
        self.assertEqual(len(f.errors("M2")), 2)

    def test_closed_milestone_passes_when_its_line_is_traced(self):
        self.assertEqual(self.fixture(self.CLOSED, {KT: tag("M1-01 LIST-03.1")}).errors(), [])

    def test_unknown_milestone_option_fails(self):
        f = self.fixture(self.OPEN)
        errs = f.errors("M9")
        self.assertEqual(len(errs), 1, errs)
        self.assertIn("M9", errs[0])
        self.assertEqual(f.run("--milestone", "M9").returncode, 1)

    def test_a_line_named_only_by_a_charter_is_charter_only_not_traced(self):
        f = self.fixture(self.CLOSED, charter=charters("LIST-03.1"))
        self.assertEqual(f.errors(), [])
        self.assertEqual(f.errors("M1"), [])
        rep = trace.report(f.root)
        self.assertEqual(rep["lines"]["LIST-03.1"]["status"], "charter-only")
        self.assertEqual(rep["milestones"]["M1"], {"traced": 0, "charter_only": 1, "untraced": 0, "untraced_ids": []})

    def test_a_tag_wins_over_a_charter(self):
        f = self.fixture(self.CLOSED, {KT: tag("M1-01 LIST-03.1")}, charters("LIST-03.1"))
        self.assertEqual(trace.report(f.root)["lines"]["LIST-03.1"]["status"], "traced")

    def test_charter_naming_an_unknown_or_malformed_line_fails(self):
        for cell, reason in (("LIST-09.9", "unknown line id"), ("LIST-03", "malformed"), ("list-03.1", "malformed")):
            errs = self.fixture(self.OPEN, charter=charters(cell)).errors()
            self.assertEqual(len(errs), 1, (cell, errs))
            self.assertTrue(errs[0].startswith("docs/TESTING.md:5: "), errs[0])
            self.assertIn(reason, errs[0])

    def test_charter_table_outside_section_7_is_ignored(self):
        f = self.fixture(self.OPEN, charter="## 6. Other\n\n| C1 | a | b | c | LIST-09.9 |\n")
        self.assertEqual(f.errors(), [])


class ReportTest(unittest.TestCase):
    def setUp(self):
        self.f = Fixture(GOOD, ROWS, {KT: tag("M2-30 LIST-02.1"), ANDROID: tag("M2-30 LIST-02.1 LIST-03.1")}, charters("LIST-02.2"))
        self.addCleanup(self.f.tmp.cleanup)

    def bare(self):
        f = Fixture(GOOD, ROWS)
        self.addCleanup(f.tmp.cleanup)
        return f

    def test_counts_per_milestone_and_levels_per_story(self):
        rep = trace.report(self.f.root)
        self.assertEqual(rep["milestones"]["M2"], {"traced": 1, "charter_only": 1, "untraced": 0, "untraced_ids": []})
        self.assertEqual(rep["milestones"]["M1"], {"traced": 1, "charter_only": 0, "untraced": 0, "untraced_ids": []})
        self.assertEqual(rep["stories"]["LIST-02"], {"lines": 2, "traced": 1, "levels": ["component", "system"]})
        self.assertEqual(rep["stories"]["LIST-03"], {"lines": 1, "traced": 1, "levels": ["system"]})
        self.assertEqual(rep["tasks"], {"M2-30": ["component", "system"]})

    def test_untraced_ids_are_listed(self):
        rep = trace.report(self.bare().root)
        self.assertEqual(rep["milestones"]["M2"]["untraced_ids"], ["LIST-02.1", "LIST-02.2"])
        self.assertEqual(rep["stories"]["LIST-02"]["levels"], [])

    def test_text_report(self):
        r = self.f.run(cmd="report")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("M2: 2 lines, 1 traced, 1 charter-only, 0 untraced", r.stdout)
        self.assertIn("LIST-02: component, system", r.stdout)

    def test_text_report_names_untraced_ids(self):
        r = self.bare().run(cmd="report")
        self.assertIn("untraced: LIST-02.1 LIST-02.2", r.stdout)
        self.assertIn("LIST-03: -", r.stdout)

    def test_json_report_is_the_same_data(self):
        r = self.f.run("--json", cmd="report")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(json.loads(r.stdout), trace.report(self.f.root))

    def test_report_does_not_fail_on_bad_tags(self):
        f = Fixture(GOOD, ROWS, {KT: tag("M2-99 LIST-09.9 LIST-02.1")})
        self.addCleanup(f.tmp.cleanup)
        self.assertEqual(f.run(cmd="report").returncode, 0)
        self.assertEqual(trace.report(f.root)["lines"]["LIST-02.1"]["status"], "traced")

    def test_report_without_a_stories_file_fails(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), "report", "--root", tmp.name], capture_output=True, text=True)
        self.assertEqual(r.returncode, 1)

    def test_real_repository_report(self):
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), "report", "--json"], capture_output=True, text=True, cwd=ROOT)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        rep = json.loads(r.stdout)
        self.assertGreater(sum(m["traced"] + m["charter_only"] + m["untraced"] for m in rep["milestones"].values()), 100)
        self.assertGreater(sum(m["charter_only"] for m in rep["milestones"].values()), 0)


if __name__ == "__main__":
    unittest.main()
