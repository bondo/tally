"""Checks that the shared documents (docs/tasks.toml, docs/PLAN.md, docs/ORCHESTRATION.md, the role prompts and others) still say what
agents rely on.

They were hook tests until M2-207. They live outside scripts/hooks/ so that no hook test reads these documents
(scripts/hooks/test_prepush_scope.py holds that): almost every PR edits docs/tasks.toml, and the hook suite is to be skipped for
a PR that changes nothing it reads. verify.sh, the CI `tasks` job and pre-push run this file on every change.
BrokenDocuments breaks a copy of each document's text and requires the check to fail on it.
Run: python3 -I scripts/test_process_docs.py"""

import os
import re
import sys
import unittest
from collections.abc import Callable
from pathlib import Path
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, os.path.join(HERE, "hooks"))
sys.path.insert(0, HERE)

import pretooluse_guard  # noqa: E402  # justified: its PROTECTED list is the source of the process files
import run_hook_tests  # noqa: E402  # justified: the same skip gate as the hook suite (R12-04)
import trace_check  # noqa: E402  # justified: must follow the sys.path insert above
from test_guard_pins import RECOVERY  # noqa: E402  # justified: the command its tests run is the one the document must quote
from test_settings_permissions import ADD_REPO_RULE, MERGE_RULE, PINNED_DENY, WRAPPER_RULE, named_in  # noqa: E402  # justified: one source for the rules

PLAN = "docs/PLAN.md"
ORCHESTRATION = "docs/ORCHESTRATION.md"
TASKS = "docs/tasks.toml"
TESTING = "docs/TESTING.md"
IMPLEMENTER = "agents/prompts/implementer.md"
REVIEWER = "agents/prompts/reviewer.md"
CHECKLIST = "REVIEW.md"


def read(*parts: str) -> str:
    if "/".join(parts) == TASKS:  # with the finished rows of docs/tasks-done/ (M2-303.1.2)
        return trace_check.task_text(Path(ROOT))
    with open(os.path.join(ROOT, *parts), encoding="utf-8") as f:
        return f.read()


class Has(unittest.TestCase):
    def has(self, text: str, *needles: str) -> None:
        low = " ".join(text.lower().split())  # line wrapping must not matter
        for n in needles:
            self.assertIn(n.lower(), low, n)


class RoleRows(Has):
    def test_the_process_docs_state_the_same_reviewer_rule(self) -> None:
        for path in (ORCHESTRATION, PLAN):
            row = next(line for line in read(path).splitlines() if line.startswith("| **Reviewer**"))
            for needle in ("first reviewer", "area:security-rules", "area:sync-merge"):
                self.assertIn(needle, row, f"{path}: {needle}")
            self.assertNotIn("max for `risk:high`", row, f"{path}: the old max-for-risk:high rule")

    @staticmethod
    def second_reviewer_row_is_high_in_three_areas(row: str) -> bool:
        """The PLAN role-table row of the second reviewer: high effort (no max) and only the security-rules, sync-merge and release areas."""
        return "max" not in row.split("|")[2] and all(area in row for area in ("security-rules", "sync-merge", "release")) and "risk:high" not in row

    def test_the_plan_role_table_gives_the_second_reviewer_high_effort_in_three_areas(self) -> None:  # owner decision 7153510972 item 1
        row = next(line for line in read(PLAN).splitlines() if line.startswith("| **Second reviewer**"))
        self.assertTrue(self.second_reviewer_row_is_high_in_three_areas(row), row)
        for stale in (
            "| **Second reviewer** | Opus / high (max for `risk:high` and `area:security-rules`) | x security-rules sync-merge release |",
            "| **Second reviewer** | Opus / high | for `risk:high` and the protected areas |",
            "| **Second reviewer** | Opus / high | security-rules and sync-merge only |",
        ):
            self.assertFalse(self.second_reviewer_row_is_high_in_three_areas(stale), stale)

    def test_the_process_docs_state_the_implementer_split_and_the_merge_agent(self) -> None:
        for path in (ORCHESTRATION, PLAN):
            rows = [line for line in read(path).splitlines() if line.startswith("| **")]
            impl = " ".join(r for r in rows if r.startswith("| **Implementer"))
            for needle in ("Opus", "Sonnet"):
                self.assertIn(needle, impl, f"{path}: {needle}")
            self.assertTrue(any(r.startswith("| **Merge agent**") for r in rows), f"{path}: no merge agent row")

    def test_the_merge_agent_rows_follow_7007421567(self) -> None:  # R1-03: D2 update-branch heads, D1 and D3 owner-approved owner-only PRs
        orch = next(line for line in read(ORCHESTRATION).splitlines() if line.startswith("| **Merge agent**"))
        plan = next(line for line in read(PLAN).splitlines() if line.startswith("| **Merge agent**"))
        self.assertIn("except for update-branch merge commits of main", orch)
        self.assertIn("once the approver's `batch approval:` record is on the state issue", plan)


class FinishedRows(Has):
    def test_the_schema_and_status_sections_say_where_finished_rows_are(self) -> None:  # M2-303.1.2
        text = read(ORCHESTRATION)
        for start, end in (("### 4.2 ", "### 4.3"), ("### 4.4 ", "### 4.5")):
            self.has(text.partition(start)[2].partition(end)[0], "docs/tasks-done/<milestone>.toml")


class PlanRules(Has):
    def test_deescalation_allows_an_owner_decision_and_the_roles_header_names_the_exception(self) -> None:  # R1-06
        self.assertIn("only through the metrics retro (section 9.4) or an owner decision", " ".join(read(PLAN).split()))
        self.assertIn("7032210967", "\n".join(read("agents", "roles.yaml").splitlines()[:6]))

    def test_plan_no_longer_says_the_owner_merges_every_pr(self) -> None:
        plan = read(PLAN)
        for old in ("the owner squash-merges", "you squash-merge"):
            self.assertNotIn(old, plan)

    def test_plan_agrees_with_review_md_on_deferred_findings(self) -> None:
        """R10-54, R12-53, R1-01 of #496: the merge condition agrees with the verdict rule (REVIEW.md's half stays a hook test)."""
        plan = read(PLAN)
        self.has(plan, "only nits or deferred findings remain", "deferred findings do not count", "deferred")
        self.assertNotIn("deferred minors", plan)

    def test_plan_describes_the_pre_push_scope_skip(self) -> None:
        """R10-58"""
        self.has(read(PLAN), "pre-push", "skips the gradle unit tests")


class M011Status(Has):
    def test_status_exception_no_longer_lists_m0_11(self) -> None:
        """R1-03: M0-11 is delivered by its own PR to main (the tasks ref), so 4.4's leave-it-todo exception must not name it."""
        rows = [ln for ln in read(ORCHESTRATION).splitlines() if "Exception: tasks whose PR branch is the tasks ref" in ln]
        self.assertEqual(len(rows), 1)
        self.assertNotIn("M0-11", rows[0])
        self.assertIn("M0-12", rows[0])

    def test_delivered_m0_11_notes_say_so(self) -> None:
        """R1-04: a done task's notes do not start with 'Still open'."""
        m = re.search(r'id = "M0-11"\n.*?\nnotes = """(.*?)"""', read(TASKS), re.S)
        self.assertTrue(m)
        assert m is not None
        self.assertTrue(m.group(1).startswith("Delivered by PR #80."), m.group(1)[:40])
        self.assertNotIn("Still open", m.group(1))


# trace: M2-287
class DeniedTools(unittest.TestCase):
    """The orchestrator's sections name no tool that .claude/settings.json denies (the role prompts: test_settings_permissions.py)."""

    def test_sections_5_7_and_8_name_no_denied_tool(self) -> None:
        sections = re.split(r"(?m)^(?=## )", read(ORCHESTRATION))
        for number in ("5", "7", "8"):
            text = "".join(s for s in sections if s.startswith(f"## {number}. "))
            self.assertIn("### ", text, f"section {number}: nothing to search")
            self.assertEqual(named_in(PINNED_DENY, text), [], f"section {number}")


class Permissions(Has):
    """What ORCHESTRATION says about the allow rules of .claude/settings.json (scripts/hooks/test_settings_permissions.py)."""

    def bullet(self, title: str) -> str:
        m = re.search(r"\* \*\*" + title + r".*?(?=\n\* \*\*|\n\n)", read(ORCHESTRATION), re.S)
        self.assertIsNotNone(m, title)
        assert m is not None
        return m.group(0)

    def test_orchestration_documents_the_wrapper_and_who_merges(self) -> None:
        bullet = self.bullet(r"Marking a PR ready:\*\*")
        self.assertIn("scripts/mark-ready.sh", bullet)
        self.assertIn(WRAPPER_RULE, bullet)
        self.assertRegex(bullet, r"(?i)merg\w* stays with the (orchestrator and the owner|owner)")
        self.assertRegex(bullet, r"(?i)orchestrator")
        self.assertIn("SHA-256", bullet)  # R3-01: the guard pins the wrapper's content
        self.assertRegex(bullet, r"first word")  # R3-02: say what the run check really covers
        self.assertNotIn("any command that runs", bullet)
        for stale in ("any agent session", "no wildcard on the repo", "gh api"):
            self.assertNotIn(stale, bullet, stale)

    # R1-03 of #237: the owner accepts the wrappers' residual risks by merging, so the list names them all.
    def test_both_wrapper_bullets_name_the_planted_gh_and_the_injected_environment(self) -> None:
        marking, updating = self.bullet("Marking a PR ready:"), self.bullet("Updating a branch")
        for needle in (
            "fixed directories",
            "root session",
            "LD_PRELOAD",
            "shell snapshot",
            "function named `scripts/mark-ready.sh` or `scripts/update-branch.sh`",
        ):
            self.assertIn(needle, marking, needle)
        self.assertRegex(updating, r"residual risks are those of `mark-ready\.sh`")
        self.assertIn("GH_HOST/GH_REPO cannot redirect the call", updating)
        self.assertNotIn("no environment redirect", updating)

    def test_merge_call_bullet_names_the_merge_ready_rule_and_its_limits(self) -> None:
        bullet = self.bullet(r"Merge call \(issue 136\):")
        for needle in (
            MERGE_RULE,
            "whole command",
            "project root",
            "SHA-256",
            "`scripts/repo_slug.py`",
            "standard library",
            "`PATH`",
            "`-I`",
            "classifier",
            "not a guarantee",
            "pin",
            "`refs/remotes/origin/main`",
            "`git status --porcelain`",
            "7412178313 item 1",
        ):
            self.assertIn(needle, bullet, needle)

    def test_add_repo_bullet_names_the_rule_and_its_limits(self) -> None:
        bullet = self.bullet(r"Attaching the repository")
        for needle in (ADD_REPO_RULE, "orchestrator", "bondo/tally", "push", "every session", "classifier", "not a guarantee", "argument"):
            self.assertIn(needle, bullet, needle)

    def test_orchestration_names_the_rules_and_their_limits(self) -> None:
        m = re.search(r"^\* \*\*Linter permission\b.*?(?=^\* \*\*|^### )", read(ORCHESTRATION), re.S | re.M)
        self.assertIsNotNone(m, "section 7.5 needs a 'Linter permission' bullet")
        assert m is not None
        bullet = m.group(0).lower()
        for needle in (
            "shellcheck",
            "actionlint",
            "zizmor --offline",
            ".tools/bin",
            "install_linters.sh",
            "sha256",
            "compound",
            "planted",
            "classifier",
            "owner-only",
            "`cd`",
            "-shellcheck",
            "-pyflakes",
            "pretooluse_guard",
            "--fix",
            "wrapper",
        ):
            self.assertIn(needle, bullet, needle)


class GuardConflict(Has):
    # trace: M2-244
    def test_orchestration_gives_the_way_out_of_a_merge_that_conflicts_in_the_guard(self) -> None:
        m = re.search(r"^\* \*\*A merge that may conflict in the guard\b.*?(?=^\* \*\*|^### )", read(ORCHESTRATION), re.S | re.M)
        self.assertIsNotNone(m, "section 7.1 needs an 'A merge that may conflict in the guard' bullet")
        assert m is not None
        bullet = m.group(0)
        self.assertIn(RECOVERY, bullet)  # the exact command scripts/hooks/test_guard_pins.py runs
        for needle in ("scripts/hooks/guard.pins", "`git merge --abort`", "one command", "sha256sum", "fresh session", "/tmp/pretooluse_guard.conflict"):
            self.assertIn(needle, " ".join(bullet.split()), needle)
        for needle in ("exit 0", "`git status`"):  # the command succeeds although the merge is unfinished
            self.assertIn(needle, bullet, needle)
        self.has(read("agents", "prompts", "implementer.md"), "changes `pretooluse_guard.py` merges `main` only with the command of")


class ProcessFileLists(Has):
    # trace: M2-144.1
    def test_the_documented_lists_name_every_process_file(self) -> None:
        for doc in ("CLAUDE.md", ORCHESTRATION):
            m = re.search(r"\(the whole list: (.*?)\)", read(doc))
            self.assertIsNotNone(m, doc)
            assert m is not None
            for entry in pretooluse_guard.PROTECTED:
                self.assertIn(entry, m.group(1), f"{doc} does not list {entry}")


# trace: M2-398.3
class OutsideCalls(Has):
    """The rule of docs/TESTING.md section 12 has its own line in the implementer prompt, the reviewer prompt and REVIEW.md."""

    def rule(self, path: str, start: str) -> str:
        lines = [ln for ln in read(path).splitlines() if re.match(start, ln)]
        self.assertEqual(len(lines), 1, f"{path}: one line about calls to outside libraries")
        self.has(
            lines[0],
            "`docs/TESTING.md` section 12",
            "`docs/OUTSIDE-CALLS.md`",
            "new or changed",
            "real library",
            "in every case",
            "no such test is possible",
            "row says none and why",
        )
        return lines[0]

    def test_the_implementer_prompt_carries_the_rule_about_outside_calls(self) -> None:
        line = self.rule(IMPLEMENTER, r"Calls to outside libraries")
        self.has(line, "has a test in which it succeeds with the real library", "PR body names the call")
        self.has(line, "a fake or a refusal-only test does not count")

    def test_the_reviewer_prompt_carries_the_rule_about_outside_calls(self) -> None:
        self.has(self.rule(REVIEWER, r"Calls to outside libraries"), "`REVIEW.md` item 17", "PR description names the call")

    def test_the_review_checklist_has_the_item_about_outside_calls(self) -> None:
        line = self.rule(CHECKLIST, r"17\. \*\*Calls to outside libraries")
        self.has(line, "asserts the success", "does not count", "nor does a test of a refusal only", "PR description names the call")

    def test_the_test_strategy_no_longer_says_the_prompts_still_lack_the_rule(self) -> None:
        section = read(TESTING).partition("## 12. ")[2]
        self.has(section, "`REVIEW.md` item 17")
        self.assertNotIn("in M2-398.3", " ".join(section.split()))


def drop(needle: str) -> Callable[[str], str]:
    """Removes every occurrence, ignoring case and line wrapping."""
    pattern = r"\s+".join(map(re.escape, needle.split()))
    return lambda text: re.sub(pattern, "", text, flags=re.I)


def add(line: str) -> Callable[[str], str]:
    return lambda text: f"{text}\n{line}\n"


def in_lines(start: str, old: str, new: str) -> Callable[[str], str]:
    """Replaces `old` with `new` in the lines that start with `start`."""
    return lambda text: "".join(ln.replace(old, new) if ln.startswith(start) else ln for ln in text.splitlines(True))


# check -> [(document, the way it is broken)]; every check needs a row, and a row that reads two documents breaks each of them.
BROKEN = {
    "test_the_process_docs_state_the_same_reviewer_rule": [(ORCHESTRATION, drop("area:sync-merge")), (PLAN, drop("area:sync-merge"))],
    "test_the_plan_role_table_gives_the_second_reviewer_high_effort_in_three_areas": [(PLAN, in_lines("| **Second reviewer**", "high", "max"))],
    "test_the_process_docs_state_the_implementer_split_and_the_merge_agent": [
        (ORCHESTRATION, in_lines("| **Merge agent**", "Merge agent", "Merger")),
        (PLAN, in_lines("| **Implementer", "Sonnet", "x")),
    ],
    "test_the_merge_agent_rows_follow_7007421567": [
        (ORCHESTRATION, drop("except for update-branch merge commits of main")),
        (PLAN, drop("`batch approval:` record")),
    ],
    "test_deescalation_allows_an_owner_decision_and_the_roles_header_names_the_exception": [
        (PLAN, drop("or an owner decision")),
        ("agents/roles.yaml", drop("7032210967")),
    ],
    "test_plan_no_longer_says_the_owner_merges_every_pr": [(PLAN, add("the owner squash-merges")), (PLAN, add("you squash-merge"))],
    "test_plan_agrees_with_review_md_on_deferred_findings": [
        (PLAN, drop("deferred findings do not count")),
        (PLAN, drop("only nits or deferred findings remain")),
        (PLAN, add("deferred minors")),
    ],
    "test_plan_describes_the_pre_push_scope_skip": [(PLAN, drop("skips the gradle unit tests"))],
    "test_status_exception_no_longer_lists_m0_11": [(ORCHESTRATION, drop("Exception: tasks whose PR branch is the tasks ref"))],
    "test_delivered_m0_11_notes_say_so": [(TASKS, drop("Delivered by PR #80."))],
    "test_the_schema_and_status_sections_say_where_finished_rows_are": [(ORCHESTRATION, drop("docs/tasks-done/"))],
    "test_orchestration_documents_the_wrapper_and_who_merges": [(ORCHESTRATION, drop("**Marking a PR ready:**"))],
    "test_both_wrapper_bullets_name_the_planted_gh_and_the_injected_environment": [(ORCHESTRATION, drop("shell snapshot"))],
    "test_merge_call_bullet_names_the_merge_ready_rule_and_its_limits": [(ORCHESTRATION, drop("`refs/remotes/origin/main`"))],
    "test_add_repo_bullet_names_the_rule_and_its_limits": [(ORCHESTRATION, drop("**Attaching the repository"))],
    "test_orchestration_names_the_rules_and_their_limits": [(ORCHESTRATION, drop("install_linters.sh"))],
    "test_orchestration_gives_the_way_out_of_a_merge_that_conflicts_in_the_guard": [
        (ORCHESTRATION, drop("git show origin/main:scripts/hooks/pretooluse_guard.py")),
        ("agents/prompts/implementer.md", drop("merges `main` only with the command of")),
    ],
    "test_the_documented_lists_name_every_process_file": [("CLAUDE.md", drop("`scripts/linters.pins`")), (ORCHESTRATION, drop("`scripts/linters.pins`"))],
    "test_the_implementer_prompt_carries_the_rule_about_outside_calls": [
        (IMPLEMENTER, drop("PR body names the call")),
        (IMPLEMENTER, drop("new or changed")),
        (IMPLEMENTER, drop("has a test in which it succeeds with the real library")),
        (IMPLEMENTER, drop("in every case")),
        (IMPLEMENTER, drop("a fake or a refusal-only test does not count")),
    ],
    "test_the_reviewer_prompt_carries_the_rule_about_outside_calls": [
        (REVIEWER, drop("`REVIEW.md` item 17")),
        (REVIEWER, drop("real library")),
        (REVIEWER, drop("in every case")),
        (REVIEWER, drop("PR description names the call")),
    ],
    "test_the_review_checklist_has_the_item_about_outside_calls": [
        (CHECKLIST, drop("does not count")),
        (CHECKLIST, drop("in every case")),
        (CHECKLIST, drop("nor does a test of a refusal only")),
        (CHECKLIST, drop("`docs/OUTSIDE-CALLS.md`")),
    ],
    "test_the_test_strategy_no_longer_says_the_prompts_still_lack_the_rule": [
        (TESTING, drop("`REVIEW.md` item 17")),
        (TESTING, add("the role prompts get the rule in M2-398.3.")),
    ],
}


def checks() -> dict[str, type[Has]]:
    """{test method name: its class} for every document check in this module."""
    return {n: c for c in Has.__subclasses__() for n in unittest.TestLoader().getTestCaseNames(c)}


def run_check(name: str, texts: dict[str, str] | None = None) -> bool:
    """Runs one check, reading `texts` ({document: text}) in place of those files; True when it passed."""
    real = read

    def fake(*parts: str) -> str:
        path = "/".join(parts)
        return texts[path] if texts and path in texts else real(*parts)

    result = unittest.TestResult()
    with mock.patch.dict(globals(), {"read": fake}):
        checks()[name](name).run(result)
    return result.wasSuccessful() and not result.skipped


def gate(suite: unittest.TestSuite) -> int:
    """Exit code of a run: a failure, or a skipped or missing test, is 1."""
    result = unittest.TextTestRunner(stream=sys.stdout, verbosity=1).run(suite)
    problems = run_hook_tests.result_problems(result)
    for p in problems:
        print(f"process docs: {p}", file=sys.stderr)
    return 0 if result.wasSuccessful() and not problems else 1


# trace: M2-207
class BrokenDocuments(unittest.TestCase):
    def test_every_check_has_a_broken_case_and_every_case_a_check(self) -> None:
        self.assertEqual(sorted(checks()), sorted(BROKEN))

    def test_each_check_passes_on_the_documents_and_fails_on_each_broken_one(self) -> None:
        for name, breaks in BROKEN.items():
            with self.subTest(check=name):
                self.assertIn(name, checks())
                self.assertTrue(run_check(name), "fails on the documents as they are")
                for i, (path, broken) in enumerate(breaks):
                    text = broken(read(path))
                    self.assertNotEqual(text, read(path), f"break {i} leaves {path} unchanged")
                    self.assertFalse(run_check(name, {path: text}), f"break {i} of {path} is not caught")

    def test_each_check_that_reads_a_document_fails_on_an_empty_one(self) -> None:
        absence_only = {"test_plan_no_longer_says_the_owner_merges_every_pr"}
        for name in BROKEN.keys() - absence_only:
            with self.subTest(check=name):
                self.assertFalse(run_check(name, dict.fromkeys((PLAN, ORCHESTRATION, TASKS, TESTING, IMPLEMENTER, REVIEWER, CHECKLIST), "")))

    def test_the_gate_fails_on_a_skipped_check_and_on_no_checks(self) -> None:
        class Skipped(unittest.TestCase):
            def test_x(self) -> None:
                self.skipTest("x")

        self.assertEqual(gate(unittest.TestSuite([Skipped("test_x")])), 1)
        self.assertEqual(gate(unittest.TestSuite()), 1)


if __name__ == "__main__":
    sys.exit(gate(unittest.defaultTestLoader.loadTestsFromModule(sys.modules[__name__])))
