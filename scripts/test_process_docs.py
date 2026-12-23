"""Checks that the shared documents (docs/tasks.toml, docs/PLAN.md, docs/ORCHESTRATION.md) still say what agents rely on.

They were hook tests until M2-207. They live outside scripts/hooks/ so that no hook test reads these documents
(scripts/hooks/test_prepush_scope.py holds that): almost every PR edits docs/tasks.toml, and the hook suite is to be skipped for
a PR that changes nothing it reads. verify.sh, the CI `tasks` job and pre-push run this file on every change.
BrokenDocuments breaks a copy of each document's text and requires the check to fail on it.
Run: python3 -I scripts/test_process_docs.py"""

import os
import re
import sys
import unittest
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, os.path.join(HERE, "hooks"))

import run_hook_tests  # noqa: E402  # justified: the same skip gate as the hook suite (R12-04)
from test_settings_permissions import ADD_REPO_RULE, MERGE_RULE, WRAPPER_RULE  # noqa: E402  # justified: one source for the rules

PLAN = "docs/PLAN.md"
ORCHESTRATION = "docs/ORCHESTRATION.md"
TASKS = "docs/tasks.toml"


def read(*parts):
    with open(os.path.join(ROOT, *parts), encoding="utf-8") as f:
        return f.read()


class Has(unittest.TestCase):
    pass


def drop(needle):
    """Removes every occurrence, ignoring case and line wrapping."""
    pattern = r"\s+".join(map(re.escape, needle.split()))
    return lambda text: re.sub(pattern, "", text, flags=re.I)


def add(line):
    return lambda text: f"{text}\n{line}\n"


def in_lines(start, old, new):
    """Replaces `old` with `new` in the lines that start with `start`."""
    return lambda text: "".join(ln.replace(old, new) if ln.startswith(start) else ln for ln in text.splitlines(True))


# check -> [(document, the way it is broken)]; every check needs a row, and a row that reads two documents breaks each of them.
BROKEN = {
    "test_the_process_docs_state_the_same_reviewer_rule": [(ORCHESTRATION, drop("area:sync-merge")), (PLAN, drop("area:sync-merge"))],
    "test_the_plan_role_table_gives_the_second_reviewer_high_effort_in_three_areas": [(PLAN, in_lines("| **Second reviewer**", "high", "max"))],
    "test_the_process_docs_state_the_implementer_split_and_the_merge_agent": [
        (ORCHESTRATION, in_lines("| **Merge agent**", "Merge agent", "Merger")), (PLAN, in_lines("| **Implementer", "Sonnet", "x"))],
    "test_the_merge_agent_rows_follow_7007421567": [
        (ORCHESTRATION, drop("except for update-branch merge commits of main")), (PLAN, drop("`batch approval:` record"))],
    "test_deescalation_allows_an_owner_decision_and_the_roles_header_names_the_exception": [(PLAN, drop("or an owner decision"))],
    "test_plan_no_longer_says_the_owner_merges_every_pr": [(PLAN, add("the owner squash-merges")), (PLAN, add("you squash-merge"))],
    "test_plan_agrees_with_review_md_on_deferred_findings": [
        (PLAN, drop("deferred findings do not count")), (PLAN, drop("only nits or deferred findings remain")), (PLAN, add("deferred minors"))],
    "test_plan_describes_the_pre_push_scope_skip": [(PLAN, drop("skips the gradle unit tests"))],
    "test_status_exception_no_longer_lists_m0_11": [(ORCHESTRATION, drop("Exception: tasks whose PR branch is the tasks ref"))],
    "test_delivered_m0_11_notes_say_so": [(TASKS, drop("Delivered by PR #80."))],
    "test_orchestration_documents_the_wrapper_and_who_merges": [(ORCHESTRATION, drop("**Marking a PR ready:**"))],
    "test_both_wrapper_bullets_name_the_planted_gh_and_the_injected_environment": [(ORCHESTRATION, drop("shell snapshot"))],
    "test_merge_call_bullet_names_the_merge_ready_rule_and_its_limits": [(ORCHESTRATION, drop("`refs/remotes/origin/main`"))],
    "test_add_repo_bullet_names_the_rule_and_its_limits": [(ORCHESTRATION, drop("**Attaching the repository"))],
    "test_orchestration_names_the_rules_and_their_limits": [(ORCHESTRATION, drop("install_linters.sh"))],
}


def checks():
    """{test method name: its class} for every document check in this module."""
    return {n: c for c in Has.__subclasses__() for n in unittest.TestLoader().getTestCaseNames(c)}


def run_check(name, texts=None):
    """Runs one check, reading `texts` ({document: text}) in place of those files; True when it passed."""
    real = read

    def fake(*parts):
        path = "/".join(parts)
        return texts[path] if texts and path in texts else real(*parts)

    result = unittest.TestResult()
    with mock.patch.dict(globals(), {"read": fake}):
        checks()[name](name).run(result)
    return result.wasSuccessful() and not result.skipped


def gate(suite):
    """Exit code of a run: a failure, or a skipped or missing test, is 1."""
    result = unittest.TextTestRunner(stream=sys.stdout, verbosity=1).run(suite)
    problems = run_hook_tests.result_problems(result)
    for p in problems:
        print(f"process docs: {p}", file=sys.stderr)
    return 0 if result.wasSuccessful() and not problems else 1


class BrokenDocuments(unittest.TestCase):
    def test_every_check_has_a_broken_case_and_every_case_a_check(self):
        self.assertEqual(sorted(checks()), sorted(BROKEN))

    def test_each_check_passes_on_the_documents_and_fails_on_each_broken_one(self):
        for name, breaks in BROKEN.items():
            with self.subTest(check=name):
                self.assertIn(name, checks())
                self.assertTrue(run_check(name), "fails on the documents as they are")
                for i, (path, broken) in enumerate(breaks):
                    text = broken(read(path))
                    self.assertNotEqual(text, read(path), f"break {i} leaves {path} unchanged")
                    self.assertFalse(run_check(name, {path: text}), f"break {i} of {path} is not caught")

    def test_each_check_that_reads_a_document_fails_on_an_empty_one(self):
        absence_only = {"test_plan_no_longer_says_the_owner_merges_every_pr"}
        for name in BROKEN.keys() - absence_only:
            with self.subTest(check=name):
                self.assertFalse(run_check(name, {PLAN: "", ORCHESTRATION: "", TASKS: ""}))

    def test_the_gate_fails_on_a_skipped_check_and_on_no_checks(self):
        class Skipped(unittest.TestCase):
            def test_x(self):
                self.skipTest("x")

        self.assertEqual(gate(unittest.TestSuite([Skipped("test_x")])), 1)
        self.assertEqual(gate(unittest.TestSuite()), 1)


if __name__ == "__main__":
    sys.exit(gate(unittest.defaultTestLoader.loadTestsFromModule(sys.modules[__name__])))
