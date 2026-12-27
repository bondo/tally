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
    def __init__(self, stories: str, tasks: str = TASKS, files: dict[str, str] | None = None, charters: str | None = None) -> None:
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

    def errors(self, milestone: str | None = None) -> list[str]:
        return trace.check(self.root, milestone)

    def run(self, *args: str, cmd: str = "check") -> subprocess.CompletedProcess[str]:
        return subprocess.run([sys.executable, "-I", str(SCRIPT), cmd, "--root", str(self.root), *args], capture_output=True, text=True)


def bad(replace_from: str, replace_to: str) -> str:
    return GOOD.replace(replace_from, replace_to)


class CheckTest(unittest.TestCase):
    def fixture(self, stories: str, tasks: str = TASKS) -> Fixture:
        f = Fixture(stories, tasks)
        self.addCleanup(f.tmp.cleanup)
        return f

    def test_good_file_passes(self) -> None:
        f = self.fixture(GOOD)
        self.assertEqual(f.errors(), [])
        r = f.run()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)

    def one_error(self, stories: str, line: int, reason: str, tasks: str = TASKS) -> None:
        f = self.fixture(stories, tasks)
        errs = f.errors()
        self.assertEqual(len(errs), 1, errs)
        self.assertTrue(errs[0].startswith(f"docs/product/stories.md:{line}: "), errs[0])
        self.assertIn(reason, errs[0])
        r = f.run()
        self.assertEqual(r.returncode, 1)
        self.assertIn(f"docs/product/stories.md:{line}:", r.stdout + r.stderr)

    def test_missing_comment(self) -> None:
        self.one_error(bad(" <!-- ac: LIST-02.1 M2 -->", ""), 6, "no acceptance id")

    def test_missing_comment_on_last_line_of_multiline_bullet(self) -> None:
        self.one_error(bad(" <!-- ac: LIST-02.2 M2 -->", ""), 8, "no acceptance id")

    def test_duplicate_id(self) -> None:
        self.one_error(bad("LIST-02.2 M2", "LIST-02.1 M2"), 8, "duplicate")

    def test_id_under_wrong_story(self) -> None:
        self.one_error(bad("LIST-03.1 M1", "LIST-02.3 M1"), 12, "story LIST-03")

    def test_malformed_id(self) -> None:
        self.one_error(bad("LIST-03.1 M1", "list-03.1 M1"), 12, "malformed")

    def test_two_ids_on_one_line(self) -> None:
        self.one_error(bad("LIST-02.1 M2 -->", "LIST-02.1 M2 --> <!-- ac: LIST-03.1 M2 -->"), 6, "more than one acceptance id")

    def test_id_without_milestone(self) -> None:
        self.one_error(bad("LIST-03.1 M1", "LIST-03.1"), 12, "malformed acceptance id")

    def test_id_not_at_the_end_of_the_line(self) -> None:
        self.one_error(bad("then a list exists. <!-- ac: LIST-02.1 M2 -->", "<!-- ac: LIST-02.1 M2 --> then a list exists."), 6, "not at the end of the line")

    def test_number_zero(self) -> None:
        self.one_error(bad("LIST-03.1 M1", "LIST-03.0 M1"), 12, "malformed")

    def test_leading_zero_number(self) -> None:
        self.one_error(bad("LIST-03.1 M1", "LIST-03.01 M1"), 12, "malformed")

    def test_unknown_milestone(self) -> None:
        self.one_error(bad("LIST-03.1 M1", "LIST-03.1 M9"), 12, "milestone M9")

    def test_comment_on_non_acceptance_line(self) -> None:
        self.one_error(bad("not an acceptance line.", "not an acceptance line. <!-- ac: LIST-02.3 M2 -->"), 9, "not an acceptance line")

    def test_comment_on_first_line_of_multiline_bullet(self) -> None:
        stories = bad("* Given an empty name, when I confirm,\n", "* Given an empty name, when I confirm, <!-- ac: LIST-02.8 M2 -->\n")
        f = self.fixture(stories)
        errs = f.errors()
        self.assertTrue(any(e.startswith("docs/product/stories.md:7: ") and "not the last line" in e for e in errs), errs)
        self.assertEqual(f.run().returncode, 1)

    def test_gaps_are_allowed(self) -> None:
        f = self.fixture(bad("LIST-02.2 M2", "LIST-02.7 M2"))
        self.assertEqual(f.errors(), [])

    def test_section_8_needs_no_comment(self) -> None:
        f = self.fixture(GOOD)
        self.assertEqual(f.errors(), [])

    def test_missing_stories_file(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        (Path(tmp.name) / "docs").mkdir()
        (Path(tmp.name) / "docs" / "tasks.toml").write_text(TASKS)
        errs = trace.check(Path(tmp.name))
        self.assertEqual(len(errs), 1)
        self.assertIn("stories.md", errs[0])

    def test_real_repository_passes(self) -> None:
        self.assertEqual(trace.check(ROOT), [])
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), "check"], capture_output=True, text=True, cwd=ROOT)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)


def rows(*specs: tuple[str, str, str]) -> str:
    """tasks.toml text with one row per (id, milestone, status)."""
    out = TASKS
    for tid, ms, status in specs:
        out += f'\n[[task]]\nid = "{tid}"\nmilestone = "{ms}"\nstatus = "{status}"\n'
    return out


ROWS = rows(("M1-01", "M1", "done"), ("M1-02", "M1", "todo"), ("M2-30", "M2", "todo"), ("M2-78", "M2", "todo"))
KT = "core/domain/src/test/kotlin/FooTest.kt"
ANDROID = "app/src/androidTest/kotlin/A.kt"


def tag(text: str, marker: str = "//") -> str:
    return f"{marker} trace: {text}\n"


MOVED = '[[task]]\nid = "M2-30"\nmilestone = "M2"\nstatus = "done"\n'


# trace: M2-303.1.2
class MovedRowTest(unittest.TestCase):
    def test_a_row_in_tasks_done_is_a_row(self) -> None:
        f = Fixture(GOOD, rows(("M1-02", "M1", "todo")), files={"docs/tasks-done/M2.toml": MOVED, KT: tag("M2-30 LIST-02.1")})
        self.addCleanup(f.tmp.cleanup)
        self.assertEqual([r[0] for r in trace.task_rows(f.root)], ["M1-02", "M2-30"])
        self.assertEqual([e for e in f.errors() if "M2-30" in e], [])


def charters(*cells: str) -> str:
    head = ["## 7. Charters", "", "| # | Explore | With | To discover | Lines |", "|---|---|---|---|---|"]
    return "\n".join(head + [f"| C{i + 1} | a | b | c | {cell} |" for i, cell in enumerate(cells)] + ["", "## 8. Next", ""])


class TagTest(unittest.TestCase):
    def fixture(self, files: dict[str, str], tasks: str = ROWS) -> Fixture:
        f = Fixture(GOOD, tasks, files)
        self.addCleanup(f.tmp.cleanup)
        return f

    def levels(self, f: Fixture, ident: str = "LIST-02.1") -> list[str]:
        levels: list[str] = trace.report(f.root)["lines"][ident]["levels"]
        return levels

    def test_a_tag_in_each_language_and_tree_is_found_at_its_level(self) -> None:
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

    def test_indented_tag_with_several_ids_counts_for_each(self) -> None:
        f = self.fixture({KT: "class T {\n    " + tag("M2-30 LIST-02.1 LIST-02.2 LIST-03.1") + "}\n"})
        self.assertEqual(f.errors(), [])
        for ident in ("LIST-02.1", "LIST-02.2", "LIST-03.1"):
            self.assertEqual(self.levels(f, ident), ["component"])

    def test_levels_of_one_line_collect_in_order(self) -> None:
        f = self.fixture({ANDROID: tag("M2-30 LIST-02.1"), KT: tag("M2-30 LIST-02.1")})
        self.assertEqual(self.levels(f), ["component", "system"])

    def test_task_only_tag_is_accepted_and_counts_for_its_row_only(self) -> None:
        f = self.fixture({"scripts/test_a.py": tag("M2-78", "#")})
        self.assertEqual(f.errors(), [])
        rep = trace.report(f.root)
        self.assertEqual(rep["tasks"], {"M2-78": ["component"]})
        self.assertTrue(all(v["status"] == "untraced" for v in rep["lines"].values()))

    def test_plain_comments_and_strings_are_not_tags(self) -> None:
        f = self.fixture({KT: '// traces nothing: M9-99 nope\n// the trace of M9-99\nval s = "// trace: x"\n'})
        self.assertEqual(f.errors(), [])

    def test_skipped_directories_are_not_scanned(self) -> None:
        f = self.fixture(
            {
                "firebase/node_modules/x/test/a.ts": tag("M9-99 NOPE-01.1"),
                "app/build/a.kt": tag("M9-99"),
                ".claude/worktrees/w/scripts/test_x.py": tag("M2-30", "#"),
            }
        )
        self.assertEqual(f.errors(), [])

    def bad(self, text: str, reason: str, rel: str = KT, marker: str = "//", line: int = 1) -> None:
        f = self.fixture({rel: tag(text, marker)})
        errs = f.errors()
        self.assertEqual(len(errs), 1, errs)
        self.assertTrue(errs[0].startswith(f"{rel}:{line}: "), errs[0])
        self.assertIn(reason, errs[0])
        r = f.run()
        self.assertEqual(r.returncode, 1)
        self.assertIn(f"{rel}:{line}:", r.stdout)

    def test_unknown_ids_and_malformed_tags(self) -> None:
        for text, reason in (
            ("M2-30 LIST-09.9", "unknown line id LIST-09.9"),
            ("M2-99 LIST-02.1", "unknown task id M2-99"),
            ("LIST-02.1 M2-30", "task id must come first"),
            ("M2-30 list-02.1", "malformed"),
            ("m2-30 LIST-02.1", "malformed"),
            ("M2-30 2.1", "malformed"),
            ("M2-30 LIST-02", "malformed"),
            ("", "no task id"),
        ):
            with self.subTest(text):
                self.bad(text, reason)

    def test_tag_in_a_main_source_file(self) -> None:
        self.bad("M2-30 LIST-02.1", "outside the test trees", rel="core/domain/src/main/kotlin/A.kt")
        self.bad("M2-30", "outside the test trees", rel="scripts/other.py", marker="#")

    def test_the_other_languages_comment_marker_is_not_a_tag(self) -> None:
        self.assertEqual(self.fixture({"scripts/test_a.py": tag("M9-99", "//"), KT: tag("M9-99", "#")}).errors(), [])


# What an app test that runs against the emulators holds (M2-216), one mark per part so a case can leave one out.
EMULATOR_PARTS = {
    "hilt": "@HiltAndroidTest\n",
    "class": "class T\n",
    "harness": "val harness = FlowHarnessRule(HiltAndroidRule(this))\n",
    "test": "@Test\nfun t() {}\n",
    "server": 'val doc = EmulatorAdminReads.read("lists/1")\n',
}


def app_test(drop: str | None = None, server: str | None = None, before: str = "") -> str:
    parts = dict(EMULATOR_PARTS)
    if server is not None:
        parts["server"] = server
    if drop:
        del parts[drop]
    return tag("M2-30 LIST-02.1") + before + "".join(parts.values())


# trace: M2-216
class EmulatorAppTest(unittest.TestCase):
    """M2-216 (#1367): an app/src/androidTest file that runs against the emulators is at the integration level too."""

    def levels_of_file(self, text: str, rel: str = ANDROID) -> list[str]:
        f = Fixture(GOOD, ROWS, {rel: text})
        self.addCleanup(f.tmp.cleanup)
        self.assertEqual(f.errors(), [])
        levels: list[str] = trace.report(f.root)["lines"]["LIST-02.1"]["levels"]
        return levels

    def test_an_emulator_test_is_at_integration_and_system(self) -> None:
        self.assertEqual(self.levels_of_file(app_test()), ["integration", "system"])

    def test_every_server_call_counts(self) -> None:
        for call in (
            'AdminReads.field("lists/1", "name")',
            "AuthEmulator.openVerificationLink(link)",
            'EmulatorRest.seedFields("lists/1", mapOf())',
            'EmulatorRest.seedDocument("lists/1", mapOf())',
            "EmulatorRest.commitAsAdmin(write)",
            "EmulatorRest.putRules(rules)",
        ):
            with self.subTest(call):
                self.assertEqual(self.levels_of_file(app_test(server=call + "\n")), ["integration", "system"])

    def test_each_missing_mark_leaves_it_at_system_only(self) -> None:
        for part in EMULATOR_PARTS:
            with self.subTest(part):
                self.assertEqual(self.levels_of_file(app_test(drop=part)), ["system"])

    def test_a_file_with_a_second_class_is_at_system_only(self) -> None:
        # The marks are read per file: a tagged class on fakes beside an emulator class must not borrow its marks.
        for name, second in (
            ("fakes beside", "class Fake {\n    @Test\n    fun f() {}\n}\n"),
            ("nested", "    private class Helper\n"),
        ):
            with self.subTest(name):
                self.assertEqual(self.levels_of_file(app_test(before=second)), ["system"])

    def test_a_class_reference_is_not_a_second_class(self) -> None:
        self.assertEqual(self.levels_of_file(app_test(before="val a = MainActivity::class\nval b = Intent::class.java\n")), ["integration", "system"])

    def test_reaching_the_emulators_without_reading_or_writing_them_is_not_enough(self) -> None:
        for call in ("EmulatorRest.requireRunning()", "val port = EmulatorRest.FIRESTORE_PORT", "useEmulator(EmulatorRest.HOST, 1)"):
            with self.subTest(call):
                self.assertEqual(self.levels_of_file(app_test(server=call + "\n")), ["system"])

    def test_the_test_annotation_is_not_a_longer_name(self) -> None:
        self.assertEqual(self.levels_of_file(app_test(drop="test", before="@TestInstallIn(x)\n")), ["system"])

    def test_a_mark_in_a_comment_or_a_string_does_not_count(self) -> None:
        call = 'EmulatorRest.seedFields("a", b)'
        for name, text in (
            ("line comment", f"// {call}\n"),
            ("block comment", f"/* {call} */\n"),
            ("KDoc", f"/**\n * {call}\n */\n"),
            ("nested comment", f"/* a /* b */ {call} */\n"),
            ("string", 'val s = "EmulatorRest.seedFields("\n'),
            ("escaped quote", 'val s = "\\" EmulatorRest.seedFields("\n'),
            ("raw string", f'val s = """\n{call}\n"""\n'),
            ("backtick name", "fun `EmulatorRest.seedFields(`() {}\n"),
            ("open comment", f"/* {call}\n"),
        ):
            with self.subTest(name):
                self.assertEqual(self.levels_of_file(app_test(drop="server") + text), ["system"])

    def test_quotes_and_slashes_hide_no_code_that_follows(self) -> None:
        for name, before in (
            ("url in a string", 'val u = "http://x/*"\n'),
            ("apostrophe in a comment", "// the test's own\n"),
            ("quote in a comment", '/* a " quote and // slashes */\n'),
            ("quote character", "val q = '\"'\n"),
            ("raw string of quotes", 'val r = """a "b" // c"""\n'),
        ):
            with self.subTest(name):
                self.assertEqual(self.levels_of_file(app_test(before=before)), ["integration", "system"])

    def test_the_marks_change_no_other_tree(self) -> None:
        for rel, level in (("app/src/test/kotlin/A.kt", "component"), ("core/data/src/androidTest/kotlin/A.kt", "integration")):
            with self.subTest(rel):
                self.assertEqual(self.levels_of_file(app_test(), rel), [level])

    def test_real_repository(self) -> None:
        counted = {
            rel
            for level, rel, _, _ in trace.scan_tags(ROOT, {r[0] for r in trace.task_rows(ROOT)}, set(trace.scan_stories(ROOT)[1]))[1]
            if level == "integration"
        }
        app = "app/src/androidTest/kotlin/dk/bjarkebjarke/tally/"
        self.assertIn(app + "AccountFlowTest.kt", counted)
        self.assertNotIn(app + "TotpTurnOffDialogTest.kt", counted)  # fakes only
        self.assertNotIn(app + "AdminReadsTest.kt", counted)  # no app graph


class UntracedTest(unittest.TestCase):
    CLOSED = rows(("M1-01", "M1", "done"), ("M1-02", "M1", "dropped"), ("M2-30", "M2", "todo"))
    OPEN = rows(("M1-01", "M1", "done"), ("M1-02", "M1", "todo"), ("M2-30", "M2", "todo"))

    def fixture(self, tasks: str, files: dict[str, str] | None = None, charter: str | None = None) -> Fixture:
        f = Fixture(GOOD, tasks, files, charter)
        self.addCleanup(f.tmp.cleanup)
        return f

    def test_closed_milestone_with_an_untraced_line_fails_naming_it(self) -> None:
        f = self.fixture(self.CLOSED)
        errs = f.errors()
        self.assertEqual(len(errs), 1, errs)
        self.assertTrue(errs[0].startswith("docs/product/stories.md:12: "), errs[0])
        self.assertIn("LIST-03.1", errs[0])
        r = f.run()
        self.assertEqual(r.returncode, 1)
        self.assertIn("LIST-03.1", r.stdout)

    def test_the_same_milestone_with_a_row_still_open_passes(self) -> None:
        f = self.fixture(self.OPEN)
        self.assertEqual(f.errors(), [])
        self.assertEqual(f.run().returncode, 0)

    def test_a_todo_row_keeps_the_milestone_open(self) -> None:
        self.assertEqual(self.fixture(rows(("M1-01", "M1", "done"), ("M1-O1", "M1", "todo"))).errors(), [])

    def test_a_parked_row_is_deferred_out_of_the_milestone_as_in_tasks_py(self) -> None:
        f = self.fixture(rows(("M1-01", "M1", "done"), ("M1-02", "M1", "parked")))
        self.assertEqual(len(f.errors()), 1)
        self.assertIn("LIST-03.1", f.errors()[0])
        self.assertEqual(f.run().returncode, 1)

    def test_a_milestone_of_parked_rows_only_stays_open(self) -> None:
        self.assertEqual(self.fixture(rows(("M1-01", "M1", "parked"))).errors(), [])

    def test_milestone_option_checks_an_open_milestone(self) -> None:
        f = self.fixture(self.OPEN)
        errs = f.errors("M1")
        self.assertEqual(len(errs), 1, errs)
        self.assertIn("LIST-03.1", errs[0])
        r = f.run("--milestone", "M1")
        self.assertEqual(r.returncode, 1)
        self.assertIn("LIST-03.1", r.stdout)

    def test_milestone_option_lists_every_untraced_id(self) -> None:
        errs = self.fixture(self.OPEN).errors("M2")
        self.assertEqual(len(errs), 2, errs)
        self.assertIn("LIST-02.1", errs[0])
        self.assertIn("LIST-02.2", errs[1])

    def test_a_traced_line_passes_for_a_closed_milestone_and_for_the_option(self) -> None:
        for tasks, args in ((self.CLOSED, ()), (self.OPEN, ("--milestone", "M1"))):
            self.assertEqual(self.fixture(tasks, {KT: tag("M1-01 LIST-03.1")}).run(*args).returncode, 0)

    def test_unknown_milestone_option_fails(self) -> None:
        f = self.fixture(self.OPEN)
        errs = f.errors("M9")
        self.assertEqual(len(errs), 1, errs)
        self.assertIn("M9", errs[0])
        self.assertEqual(f.run("--milestone", "M9").returncode, 1)

    def test_a_line_named_only_by_a_charter_is_charter_only_not_traced(self) -> None:
        f = self.fixture(self.CLOSED, charter=charters("LIST-03.1"))
        self.assertEqual(f.errors(), [])
        self.assertEqual(f.errors("M1"), [])
        rep = trace.report(f.root)
        self.assertEqual(rep["lines"]["LIST-03.1"]["status"], "charter-only")
        self.assertEqual(rep["milestones"]["M1"], {"traced": 0, "charter_only": 1, "untraced": 0, "untraced_ids": []})

    def test_a_tag_wins_over_a_charter(self) -> None:
        f = self.fixture(self.CLOSED, {KT: tag("M1-01 LIST-03.1")}, charters("LIST-03.1"))
        self.assertEqual(trace.report(f.root)["lines"]["LIST-03.1"]["status"], "traced")

    def test_charter_naming_an_unknown_or_malformed_line_fails(self) -> None:
        for cell, reason in (("LIST-09.9", "unknown line id"), ("LIST-03", "malformed"), ("list-03.1", "malformed")):
            errs = self.fixture(self.OPEN, charter=charters(cell)).errors()
            self.assertEqual(len(errs), 1, (cell, errs))
            self.assertTrue(errs[0].startswith("docs/TESTING.md:5: "), errs[0])
            self.assertIn(reason, errs[0])

    def test_charter_table_outside_section_7_is_ignored(self) -> None:
        f = self.fixture(self.OPEN, charter="## 6. Other\n\n| C1 | a | b | c | LIST-09.9 |\n")
        self.assertEqual(f.errors(), [])


class ReportTest(unittest.TestCase):
    def setUp(self) -> None:
        self.f = Fixture(GOOD, ROWS, {KT: tag("M2-30 LIST-02.1"), ANDROID: tag("M2-30 LIST-02.1 LIST-03.1")}, charters("LIST-02.2"))
        self.addCleanup(self.f.tmp.cleanup)

    def bare(self) -> Fixture:
        f = Fixture(GOOD, ROWS)
        self.addCleanup(f.tmp.cleanup)
        return f

    def test_counts_per_milestone_and_levels_per_story(self) -> None:
        rep = trace.report(self.f.root)
        self.assertEqual(rep["milestones"]["M2"], {"traced": 1, "charter_only": 1, "untraced": 0, "untraced_ids": []})
        self.assertEqual(rep["milestones"]["M1"], {"traced": 1, "charter_only": 0, "untraced": 0, "untraced_ids": []})
        self.assertEqual(rep["stories"]["LIST-02"], {"lines": 2, "traced": 1, "levels": ["component", "system"]})
        self.assertEqual(rep["stories"]["LIST-03"], {"lines": 1, "traced": 1, "levels": ["system"]})
        self.assertEqual(rep["tasks"], {"M2-30": ["component", "system"]})

    def test_untraced_ids_are_listed(self) -> None:
        f = self.bare()
        rep = trace.report(f.root)
        self.assertEqual(rep["milestones"]["M2"]["untraced_ids"], ["LIST-02.1", "LIST-02.2"])
        self.assertEqual(rep["stories"]["LIST-02"]["levels"], [])
        out = f.run(cmd="report").stdout
        self.assertIn("untraced: LIST-02.1 LIST-02.2", out)
        self.assertIn("LIST-03: -", out)

    def test_text_report(self) -> None:
        r = self.f.run(cmd="report")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("M2: 2 lines, 1 traced, 1 charter-only, 0 untraced", r.stdout)
        self.assertIn("LIST-02: component, system", r.stdout)

    def test_json_report_is_the_same_data(self) -> None:
        r = self.f.run("--json", cmd="report")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(json.loads(r.stdout), trace.report(self.f.root))

    def test_report_does_not_fail_on_bad_tags(self) -> None:
        f = Fixture(GOOD, ROWS, {KT: tag("M2-99 LIST-09.9 LIST-02.1")})
        self.addCleanup(f.tmp.cleanup)
        self.assertEqual(f.run(cmd="report").returncode, 0)
        self.assertEqual(trace.report(f.root)["lines"]["LIST-02.1"]["status"], "traced")

    def test_report_without_a_stories_file_fails(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), "report", "--root", tmp.name], capture_output=True, text=True)
        self.assertEqual(r.returncode, 1)

    def test_real_repository_report(self) -> None:
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), "report", "--json"], capture_output=True, text=True, cwd=ROOT)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertGreater(sum(m["charter_only"] for m in json.loads(r.stdout)["milestones"].values()), 0)


if __name__ == "__main__":
    unittest.main()
