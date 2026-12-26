"""Tests for scripts/coverage_model.py (M2-73, docs/TESTING.md sections 3, 6 and 8). Run: python3 -I scripts/test_coverage_model.py

Fixture trees with known counts, one per slice. A fixture tag line is built from pieces so that no line of this file is a tag.
"""

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import coverage_model as cm  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "coverage_model.py"

STORIES = """# Stories

## 1. All

**LIST-02 Create.** As a user.
* Given a name, then a list exists. <!-- ac: LIST-02.1 M2 -->
* Given no name, then nothing. <!-- ac: LIST-02.2 M2 -->

**LIST-03 Rename.** As a user.
* Given a name, then renamed. <!-- ac: LIST-03.1 M1 -->

**AUTH-01 Sign in.** As a user.
* Given a user, then signed in. <!-- ac: AUTH-01.1 M2 -->

**SYNC-01 Sync.** As a user.
* Given two devices, then they merge. <!-- ac: SYNC-01.1 M2 -->
"""

FLOW = """# Flow

## 9. Story coverage

| Section | Stories |
|---|---|
| 1. Screen map | LIST-02, LIST-03, AUTH-01, SYNC-01, HH-01 |
| 2. Other | LIST-02, AUTH-01 |
"""

COMPONENT = "app/src/test/kotlin/A.kt"
INTEGRATION = "core/data/src/androidTest/kotlin/B.kt"
SYSTEM = "app/src/androidTest/kotlin/C.kt"
RULES = "firebase/test/rules.test.ts"
TOOL = "scripts/test_tool.py"
MAIN = "app/src/main/kotlin/Main.kt"
# The marks of an app test that runs against the emulators (trace_check.py, M2-216).
EMULATOR = '@HiltAndroidTest\nclass T\nval harness = FlowHarnessRule(x)\n@Test\nfun t() {}\nval doc = AdminReads.ids("lists")\n'


def tag(text: str, ext: str = "kt") -> str:
    return ("//" if ext in ("kt", "ts") else "#") + " trace:" + " " + text + "\n"


def row(
    tid: str,
    status: str = "done",
    risk_class: str | None = None,
    title: str | None = None,
    assignee: str = "implementer",
    ms: str = "M2",
    risk: str | None = None,
) -> str:
    risk = risk or ("high" if risk_class == "A" else "normal")
    out = f'[[task]]\nid = "{tid}"\ntitle = "{title or "Row " + tid}"\nmilestone = "{ms}"\nstatus = "{status}"\n'
    out += f'assignee = "{assignee}"\nrisk = "{risk}"\ndepends_on = []\n'
    if risk_class:
        out += f'risk_class = "{risk_class}"\n'
    return out + "\n"


def tasks(*rows: str, ms: str = '["M0", "M1", "M2"]') -> str:
    return f"milestones = {ms}\n\n" + "".join(rows)


class Fixture:
    def __init__(
        self,
        task_text: str,
        files: dict[str, str] | None = None,
        stories: str = STORIES,
        flow: str = FLOW,
        charters: str | None = None,
    ) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        (self.root / "docs" / "product").mkdir(parents=True)
        (self.root / "docs" / "product" / "stories.md").write_text(stories, encoding="utf-8")
        (self.root / "docs" / "product" / "flow.md").write_text(flow, encoding="utf-8")
        (self.root / "docs" / "tasks.toml").write_text(task_text, encoding="utf-8")
        if charters is not None:
            (self.root / "docs" / "TESTING.md").write_text(charters, encoding="utf-8")
        for rel, text in (files or {}).items():
            (self.root / rel).parent.mkdir(parents=True, exist_ok=True)
            (self.root / rel).write_text(text, encoding="utf-8")

    def model(self) -> dict[str, Any]:
        return cm.model(self.root)


class Base(unittest.TestCase):
    def fx(
        self,
        task_text: str,
        files: dict[str, str] | None = None,
        stories: str = STORIES,
        flow: str = FLOW,
        charters: str | None = None,
    ) -> Fixture:
        f = Fixture(task_text, files, stories, flow, charters)
        self.addCleanup(f.tmp.cleanup)
        return f


class MilestoneTest(Base):
    def test_counts_per_milestone(self) -> None:
        charters = "## 7. Charters\n\n| C1 | x | AUTH-01.1 |\n"
        f = self.fx(tasks(row("M2-1")), {COMPONENT: tag("M2-1 LIST-02.1"), SYSTEM: tag("M2-1 LIST-03.1")}, charters=charters)
        ms = f.model()["milestones"]
        self.assertEqual(ms["M2"], {"traced": 1, "charter_only": 1, "untraced": 2})
        self.assertEqual(ms["M1"], {"traced": 1, "charter_only": 0, "untraced": 0})

    def test_milestone_without_lines_is_absent(self) -> None:
        f = self.fx(tasks(row("M2-1")))
        self.assertNotIn("M0", f.model()["milestones"])


class ClassTest(Base):
    # trace: M2-303.1.2
    def test_a_row_moved_to_tasks_done_still_counts(self) -> None:
        moved = {"docs/tasks-done/M2.toml": row("M2-1", risk_class="B"), COMPONENT: tag("M2-1")}
        self.assertEqual(self.fx(tasks(), moved).model()["classes"]["B"]["covered"], 1)

    def cls(self, rows: list[str], files: dict[str, str], c: str = "A") -> dict[str, Any]:
        got: dict[str, Any] = self.fx(tasks(*rows), files).model()["classes"][c]
        return got

    def covered(self, rows: list[str], files: dict[str, str], c: str = "A") -> int:
        count: int = self.cls(rows, files, c)["covered"]
        return count

    def test_class_a_app_code_with_component_only_is_not_covered(self) -> None:
        got = self.cls([row("M2-1", risk_class="A")], {COMPONENT: tag("M2-1")})
        self.assertEqual((got["covered"], got["not_covered"], got["not_covered_ids"]), (0, 1, ["M2-1"]))

    def test_class_a_app_code_with_component_and_integration_is_covered(self) -> None:
        self.assertEqual(self.covered([row("M2-1", risk_class="A")], {COMPONENT: tag("M2-1"), INTEGRATION: tag("M2-1")}), 1)

    def test_class_a_app_code_with_integration_only_is_not_covered(self) -> None:
        self.assertEqual(self.covered([row("M2-1", risk_class="A")], {INTEGRATION: tag("M2-1")}), 0)

    def test_class_a_rules_row_with_integration_only_is_covered(self) -> None:
        self.assertEqual(self.covered([row("M2-1", risk_class="A")], {RULES: tag("M2-1", "ts")}), 1)

    def test_class_a_tooling_row_with_component_only_is_covered(self) -> None:
        self.assertEqual(self.covered([row("M2-1", risk_class="A")], {TOOL: tag("M2-1", "py")}), 1)

    def test_class_a_rules_and_tooling_mix_needs_both_levels(self) -> None:
        self.assertEqual(self.covered([row("M2-1", risk_class="A")], {RULES: tag("M2-1", "ts"), TOOL: tag("M2-1", "py")}), 1)

    def test_class_a_without_a_tag_is_not_covered(self) -> None:
        self.assertEqual(self.cls([row("M2-1", risk_class="A")], {})["not_covered"], 1)

    def test_task_only_tag_counts_like_one_with_line_ids(self) -> None:
        rows = [row("M2-1", risk_class="A"), row("M2-2", risk_class="A")]
        got = self.cls(rows, {TOOL: tag("M2-1", "py"), "scripts/test_two.py": tag("M2-2 LIST-02.1", "py")})
        self.assertEqual((got["covered"], got["not_covered"]), (2, 0))

    def test_class_b_and_c_any_level(self) -> None:
        rows = [row("M2-1", risk_class="B"), row("M2-2", risk_class="B"), row("M2-3", risk_class="C"), row("M2-4", risk_class="C")]
        m = self.fx(tasks(*rows), {COMPONENT: tag("M2-1"), SYSTEM: tag("M2-3")}).model()["classes"]
        self.assertEqual((m["B"]["covered"], m["B"]["not_covered"], m["B"]["not_covered_ids"]), (1, 1, ["M2-2"]))
        self.assertEqual((m["C"]["covered"], m["C"]["not_covered"]), (1, 1))

    def test_class_b_row_with_no_tag_is_not_covered(self) -> None:
        self.assertEqual(self.cls([row("M2-1", risk_class="B")], {}, "B")["not_covered"], 1)

    def test_tag_outside_the_test_trees_counts_nothing(self) -> None:
        self.assertEqual(self.covered([row("M2-1", risk_class="B")], {MAIN: tag("M2-1")}, "B"), 0)

    def test_only_done_implementer_rows_count(self) -> None:
        rows = [row("M2-1", "todo", "B"), row("M2-2", "parked", "B"), row("M2-3", "dropped", "B"), row("M2-4", "done", "B", assignee="owner")]
        m = self.fx(tasks(*rows), {}).model()
        self.assertEqual((m["classes"]["B"]["covered"], m["classes"]["B"]["not_covered"]), (0, 0))
        self.assertEqual(m["unclassed"], [])

    def test_done_row_without_a_class_is_shown_apart(self) -> None:
        m = self.fx(tasks(row("M2-1"), row("M2-2", risk_class="B")), {COMPONENT: tag("M2-1")}).model()
        self.assertEqual(m["unclassed"], ["M2-1"])
        self.assertEqual(sum(c["covered"] + c["not_covered"] for c in m["classes"].values()), 1)

    def test_classless_docs_row_is_unclassed_not_docs_only(self) -> None:
        m = self.fx(tasks(row("M2-1", title="Write the plan (docs)")), {}).model()
        self.assertEqual(m["unclassed"], ["M2-1"])
        self.assertEqual(m["docs_only"], [])

    def test_class_b_docs_row_without_a_tag_is_docs_only(self) -> None:
        m = self.fx(tasks(row("M2-1", risk_class="B", title="Write the plan (docs)")), {}).model()
        self.assertEqual(m["docs_only"], ["M2-1"])
        self.assertEqual(m["unclassed"], [])

    def test_class_a_docs_row_without_a_tag_is_docs_only(self) -> None:
        m = self.fx(tasks(row("M2-1", risk_class="A", title="Write the plan (docs)")), {}).model()
        self.assertEqual(m["docs_only"], ["M2-1"])
        self.assertEqual((m["classes"]["A"]["covered"], m["classes"]["A"]["not_covered"]), (0, 0))

    def test_class_a_docs_row_with_a_component_tag_only_is_not_covered(self) -> None:
        m = self.fx(tasks(row("M2-1", risk_class="A", title="Write the plan (docs)")), {COMPONENT: tag("M2-1")}).model()
        self.assertEqual(m["docs_only"], [])
        self.assertEqual(m["classes"]["A"]["not_covered_ids"], ["M2-1"])

    def test_docs_marker_must_end_the_title(self) -> None:
        m = self.fx(tasks(row("M2-1", risk_class="B", title="A (docs) page")), {}).model()
        self.assertEqual(m["docs_only"], [])
        self.assertEqual(m["classes"]["B"]["not_covered"], 1)

    def test_empty_class_gives_zeros(self) -> None:
        m = self.fx(tasks(), {}).model()
        for c in "ABC":
            self.assertEqual(m["classes"][c], {"covered": 0, "not_covered": 0, "not_covered_ids": []})
        self.assertEqual(m["unclassed"], [])
        self.assertEqual(m["docs_only"], [])

    # trace: M2-216
    # M2-216 (#1367): app/ classes reach the integration level only through an app test that runs against the emulators.
    def test_class_a_app_code_with_an_emulator_app_test_is_covered(self) -> None:
        self.assertEqual(self.covered([row("M2-1", risk_class="A")], {COMPONENT: tag("M2-1"), SYSTEM: tag("M2-1") + EMULATOR}), 1)

    def test_class_a_app_code_with_an_app_test_on_fakes_is_not_covered(self) -> None:
        got = self.cls([row("M2-1", risk_class="A")], {COMPONENT: tag("M2-1"), SYSTEM: tag("M2-1") + "@Test\nfun t() {}\n"})
        self.assertEqual((got["covered"], got["not_covered_ids"]), (0, ["M2-1"]))

    def test_class_a_app_code_with_an_emulator_app_test_only_is_not_covered(self) -> None:
        self.assertEqual(self.covered([row("M2-1", risk_class="A")], {SYSTEM: tag("M2-1") + EMULATOR}), 0)

    def test_class_a_rules_row_with_an_emulator_app_tag_needs_both_levels(self) -> None:
        self.assertEqual(self.covered([row("M2-1", risk_class="A")], {RULES: tag("M2-1", "ts"), SYSTEM: tag("M2-1") + EMULATOR}), 0)

    def test_real_repository_list_dialog_row_is_covered(self) -> None:
        self.assertNotIn("M2-180.4", cm.model(ROOT)["classes"]["A"]["not_covered_ids"])


class SystemTest(Base):
    def test_story_levels_and_areas(self) -> None:
        files = {
            SYSTEM: tag("M2-1 LIST-02.1"),
            COMPONENT: tag("M2-1 LIST-03.1 AUTH-01.1"),
            INTEGRATION: tag("M2-1 LIST-02.1"),
        }
        m = self.fx(tasks(row("M2-1")), files).model()
        self.assertEqual(m["stories"], {"system": ["LIST-02"], "below": ["AUTH-01", "LIST-03"], "untraced": ["HH-01", "SYNC-01"]})
        self.assertEqual(m["areas"]["LIST"], {"system": True, "stories": 2})
        self.assertEqual(m["areas"]["AUTH"], {"system": False, "stories": 1})
        self.assertEqual(m["areas"]["HH"], {"system": False, "stories": 1})
        self.assertEqual(m["areas"]["SYNC"], {"system": False, "stories": 1})

    def test_all_eight_areas_are_listed_in_order(self) -> None:
        m = self.fx(tasks(), {}).model()
        self.assertEqual(list(m["areas"]), ["START", "AUTH", "HH", "LIST", "ITEM", "VIS", "SYNC", "LANG"])
        self.assertEqual(m["areas"]["START"], {"system": False, "stories": 0})

    def test_charter_only_story_is_untraced(self) -> None:
        charters = "## 7. Charters\n\n| C1 | x | SYNC-01.1 |\n"
        m = self.fx(tasks(row("M2-1")), {}, charters=charters).model()
        self.assertIn("SYNC-01", m["stories"]["untraced"])

    def test_story_not_in_flow_is_left_out(self) -> None:
        m = self.fx(tasks(row("M2-1")), {SYSTEM: tag("M2-1 SYNC-01.1")}, flow=FLOW.replace(", SYNC-01", "")).model()
        for group in m["stories"].values():
            self.assertNotIn("SYNC-01", group)

    def test_missing_flow_file_gives_no_stories(self) -> None:
        f = self.fx(tasks(row("M2-1")), {})
        (f.root / "docs" / "product" / "flow.md").unlink()
        m = f.model()
        self.assertEqual(m["stories"], {"system": [], "below": [], "untraced": []})


class OutputTest(Base):
    def test_same_tree_same_output(self) -> None:
        f = self.fx(tasks(row("M2-1", risk_class="B"), row("M2-2")), {COMPONENT: tag("M2-1 LIST-02.1")})
        self.assertEqual(json.dumps(f.model()), json.dumps(f.model()))
        a = subprocess.run([sys.executable, "-I", str(SCRIPT), "--root", str(f.root), "--json"], capture_output=True, text=True)
        b = subprocess.run([sys.executable, "-I", str(SCRIPT), "--root", str(f.root), "--json"], capture_output=True, text=True)
        self.assertEqual(a.returncode, 0, a.stdout + a.stderr)
        self.assertEqual(a.stdout, b.stdout)
        self.assertEqual(json.loads(a.stdout), f.model())

    def test_ids_are_sorted(self) -> None:
        rows = [row("M2-9", risk_class="B"), row("M2-10", risk_class="B"), row("M2-2", risk_class="B")]
        got = self.fx(tasks(*rows), {}).model()["classes"]["B"]["not_covered_ids"]
        self.assertEqual(got, ["M2-2", "M2-9", "M2-10"])

    def test_text_output(self) -> None:
        f = self.fx(tasks(row("M2-1", risk_class="B")), {COMPONENT: tag("M2-1 LIST-02.1")})
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), "--root", str(f.root)], capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("M2: 1 traced, 0 charter-only, 3 untraced", r.stdout)
        self.assertIn("Class B: 1 covered, 0 not covered", r.stdout)

    def test_missing_stories_file_exits_1(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), "--root", tmp.name], capture_output=True, text=True)
        self.assertEqual(r.returncode, 1)

    def test_real_repository(self) -> None:
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), "--json"], capture_output=True, text=True, cwd=ROOT)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        data = json.loads(r.stdout)
        self.assertEqual(sorted(data), ["areas", "classes", "docs_only", "milestones", "stories", "unclassed"])
        self.assertEqual(list(data["areas"]), ["START", "AUTH", "HH", "LIST", "ITEM", "VIS", "SYNC", "LANG"])


if __name__ == "__main__":
    unittest.main()
