"""Tests for scripts/pr_next.py (M1-263): the NEXT line per open PR and the merge_ready.py refusal handler.
Run: python3 -I scripts/test_pr_next.py"""

import io
import json
import re
import shutil
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import pr_next  # noqa: E402  # justified: must follow the sys.path insert above

HEAD, OLD = "a" * 40, "b" * 40
CODE = {"filename": "app/src/main/kotlin/dk/bjarkebjarke/tally/Foo.kt"}
DOC = {"filename": "docs/PLAN.md"}  # a path kind `general` may merge
RETAINED = {"filename": ".claude/settings.json"}
TOOLING = {"filename": "scripts/foo.py"}
LOW_RISK_ONLY = {"filename": "core/testing/src/main/kotlin/dk/bjarkebjarke/tally/testing/X.kt"}  # owner-only path the low-risk record covers


def facts(**kw):
    base = {"number": 7, "head": HEAD, "draft": False, "labels": [], "ci": "green", "round": 1, "verdicts": ["R:ready_nits_only"], "above_nit": 0,
            "progress": False, "unparsed": False, "reviewed": HEAD, "goldens": None, "holder": "session_W", "needs_owner": [], "files": [DOC],
            "delta": None, "approvals": []}
    return {**base, **kw}


def delta(lines, files=("docs/PLAN.md",), merge=False):
    return {"lines": lines, "files": list(files), "merge": merge}


class FullReviewerFallbackTests(unittest.TestCase):
    """Anything the script cannot decide is a full reviewer, never a cheaper step."""

    def check(self, **kw):
        out = pr_next.next_step(facts(**kw))
        self.assertTrue(out.startswith("reviewer (full"), out)
        return out

    def test_no_round_and_no_reviewed_head_is_a_first_round(self):
        self.assertIn("round 1", self.check(round=None, verdicts=[], reviewed=None))

    def test_unparsed_comment(self):
        self.assertIn("unparsed", self.check(unparsed=True))

    def test_unknown_verdict(self):
        self.assertIn("verdict", self.check(verdicts=["R:something_new"]))

    def test_no_verdict_with_a_round(self):
        self.check(verdicts=[])

    def test_moved_head_without_compare(self):
        self.assertIn("compare", self.check(head=HEAD, reviewed=OLD, delta=None))

    def test_moved_head_over_a_merge_commit(self):
        self.assertIn("merge commit", self.check(reviewed=OLD, delta=delta(3, merge=True)))

    def test_ci_unknown_on_a_clean_round(self):
        self.assertIn("ci", self.check(ci=None).lower())

    def test_file_list_unknown_on_a_ready_pr(self):
        self.assertIn("files", self.check(files=None))


class WaitAndOwnerTests(unittest.TestCase):
    def test_round_in_progress_waits_even_when_everything_else_says_merge(self):
        self.assertTrue(pr_next.next_step(facts(progress=True)).startswith("wait"))

    def test_needs_owner_comes_first(self):
        out = pr_next.next_step(facts(progress=True, needs_owner=["decision on X"]))
        self.assertTrue(out.startswith("owner"), out)
        self.assertIn("decision on X", out)

    def test_ci_pending_waits_and_ci_red_goes_to_triage(self):
        self.assertTrue(pr_next.next_step(facts(ci="pending")).startswith("wait"))
        self.assertIn("ci-red-check", pr_next.next_step(facts(ci="red")))


class FixRoundTests(unittest.TestCase):
    def test_changes_requested_goes_to_the_holder(self):
        out = pr_next.next_step(facts(verdicts=["R:changes_requested"], above_nit=2))
        self.assertTrue(out.startswith("fix round"), out)
        self.assertIn("session_W", out)

    def test_open_above_nit_is_a_fix_round_even_if_the_verdict_says_nits_only(self):
        self.assertTrue(pr_next.next_step(facts(above_nit=1)).startswith("fix round"))

    def test_no_holder_says_so(self):
        self.assertIn("no session holds", pr_next.next_step(facts(verdicts=["R:changes_requested"], above_nit=1, holder=None)))

    def test_a_second_reviewer_request_counts(self):
        self.assertTrue(pr_next.next_step(facts(verdicts=["R:ready_nits_only", "S:changes_requested"], above_nit=1)).startswith("fix round"))

    def test_round_cap_goes_to_the_escalation_reviewer(self):
        out = pr_next.next_step(facts(round=pr_next.MAX_ROUNDS, verdicts=["R:changes_requested"], above_nit=1))
        self.assertTrue(out.startswith("escalation reviewer"), out)
        self.assertTrue(pr_next.next_step(facts(round=pr_next.MAX_ROUNDS - 1, verdicts=["R:changes_requested"], above_nit=1)).startswith("fix round"))

    def test_goldens_not_intended_is_a_fix_round(self):
        out = pr_next.next_step(facts(goldens="not_intended"))
        self.assertTrue(out.startswith("fix round"), out)
        self.assertIn("golden", out)

    def test_cap_matches_roles_yaml(self):
        text = (HERE.parent / "agents" / "roles.yaml").read_text(encoding="utf-8")
        self.assertEqual(int(re.search(r"^\s*max_rounds:\s*(\d+)", text, re.M).group(1)), pr_next.MAX_ROUNDS)


class DeltaReviewTests(unittest.TestCase):
    """reviewed_through..head: a recheck-reviewer for a small fix, a full reviewer otherwise (ORCHESTRATION 7.2.3, agents/roles.yaml)."""

    def step(self, lines, files, merge=False):
        return pr_next.next_step(facts(reviewed=OLD, verdicts=["R:changes_requested"], above_nit=1, delta=delta(lines, files, merge)))

    def test_thirty_code_lines_are_a_recheck_thirty_one_are_not(self):
        self.assertTrue(self.step(30, ["app/src/main/kotlin/dk/bjarkebjarke/tally/Foo.kt"]).startswith("recheck-reviewer"))
        self.assertTrue(self.step(31, ["app/src/main/kotlin/dk/bjarkebjarke/tally/Foo.kt"]).startswith("reviewer (full"))

    def test_a_hundred_fifty_test_or_doc_lines_are_a_recheck_more_are_not(self):
        files = ["scripts/test_foo.py", "docs/PLAN.md", "app/src/test/kotlin/dk/bjarkebjarke/tally/FooTest.kt"]
        self.assertTrue(self.step(150, files).startswith("recheck-reviewer"))
        self.assertTrue(self.step(151, files).startswith("reviewer (full"))

    def test_one_code_file_makes_a_large_delta_full(self):
        self.assertTrue(self.step(100, ["docs/PLAN.md", "scripts/foo.py"]).startswith("reviewer (full"))

    def test_process_markdown_is_code_not_docs(self):
        for name in ("CLAUDE.md", "REVIEW.md", "agents/prompts/implementer.md"):
            self.assertTrue(self.step(100, [name]).startswith("reviewer (full"), name)

    def test_a_merge_commit_in_the_range_is_full(self):
        self.assertTrue(self.step(2, ["docs/PLAN.md"], merge=True).startswith("reviewer (full"))

    def test_a_moved_head_after_a_clean_round_also_gets_the_delta_review(self):
        out = pr_next.next_step(facts(reviewed=OLD, delta=delta(5)))
        self.assertTrue(out.startswith("recheck-reviewer"), out)

    def test_a_short_reviewed_sha_matches_its_head(self):
        self.assertTrue(pr_next.next_step(facts(draft=True, reviewed=HEAD[:9])).startswith("mark ready"))
        self.assertTrue(pr_next.next_step(facts(draft=True, reviewed=OLD[:9], delta=delta(3))).startswith("recheck-reviewer"))


class ReadyTests(unittest.TestCase):
    def test_a_clean_draft_is_marked_ready(self):
        self.assertEqual(pr_next.next_step(facts(draft=True)), "mark ready: scripts/mark-ready.sh 7")

    def test_sensitive_areas_need_the_second_reviewer_first(self):
        for label in ("area:security-rules", "area:sync-merge", "area:release"):
            out = pr_next.next_step(facts(draft=True, labels=[label]))
            self.assertTrue(out.startswith("second-reviewer"), out)
        done = pr_next.next_step(facts(draft=True, labels=["area:release"], verdicts=["R:ready_nits_only", "S:ready_nits_only"]))
        self.assertTrue(done.startswith("mark ready"), done)

    def test_intended_goldens_without_the_label_get_the_label_and_note(self):
        out = pr_next.next_step(facts(draft=True, goldens="intended"))
        self.assertIn("golden-update", out)
        self.assertIn(f"#7@{HEAD[:7]}", out)
        self.assertIn("round 1", out)
        self.assertTrue(pr_next.next_step(facts(draft=True, goldens="intended", labels=["golden-update"])).startswith("mark ready"))

    def test_a_general_pr_is_merged_with_the_head(self):
        self.assertEqual(pr_next.next_step(facts()), f"merge: python3 -I scripts/merge_ready.py --wait 7 {HEAD} general")

    def test_retained_path_goes_to_the_owner(self):
        self.assertTrue(pr_next.next_step(facts(files=[DOC, RETAINED])).startswith("owner"))

    def test_low_risk_paths_get_the_orchestrators_record(self):
        out = pr_next.next_step(facts(files=[LOW_RISK_ONLY]))
        self.assertTrue(out.startswith("low-risk record"), out)
        self.assertIn(f"--pr 7 --sha {HEAD} --low-risk", out)

    def test_risk_high_or_area_label_or_tooling_goes_to_the_approver(self):
        self.assertTrue(pr_next.next_step(facts(files=[LOW_RISK_ONLY], labels=["risk:high"])).startswith("approver"))
        self.assertTrue(pr_next.next_step(facts(files=[TOOLING])).startswith("approver"))

    def test_a_record_for_this_head_means_merge_owner_batch(self):
        out = pr_next.next_step(facts(files=[TOOLING], approvals=[{"id": 99, "head": HEAD[:7]}]))
        self.assertEqual(out, f"merge: python3 -I scripts/merge_ready.py --wait --approval 99 7 {HEAD} owner-batch")

    def test_a_record_for_an_older_head_does_not_count(self):
        out = pr_next.next_step(facts(files=[TOOLING], approvals=[{"id": 99, "head": OLD[:7]}]))
        self.assertTrue(out.startswith("approver"), out)


def refusal(*reasons, n=7):
    return "".join(f"merge_ready: refused PR {n}: {r}\n" for r in reasons)


class RefusalTests(unittest.TestCase):
    def steps(self, *reasons, **kw):
        return pr_next.refusal_steps(refusal(*reasons), facts(**kw))

    def test_behind_with_no_writer_updates_the_branch(self):
        want = [f"NEXT: scripts/update-branch.sh 7 {HEAD}, then merge_ready.py --wait (MG4)"]
        self.assertEqual(self.steps("mergeable_state is behind, not clean (x)", holder=None), want)

    def test_behind_with_a_writer_goes_to_the_writer(self):
        out = self.steps("mergeable_state is behind, not clean (x)", holder="session_W")
        self.assertEqual(len(out), 1)
        self.assertIn("session_W", out[0])
        self.assertNotIn("update-branch.sh", out[0])

    def test_the_race_check_is_an_update_too(self):
        out = self.steps("main changed docs/a.md since the merge base; merge main into the PR and let CI run", holder=None)
        self.assertIn("update-branch.sh", out[0])

    def test_conflicts_never_use_update_branch(self):
        out = self.steps("mergeable_state is dirty, not clean (x)", holder=None)
        self.assertNotIn("update-branch.sh", out[0])
        self.assertIn("conflict", out[0])

    def test_pending_checks_wait(self):
        out = self.steps("required check build: pending (queued)", "mergeable_state is blocked, not clean (x)")
        self.assertEqual(len(out), 1)
        self.assertIn("--wait", out[0])

    def test_a_red_check_goes_to_ci_triage(self):
        self.assertIn("ci-red-check", self.steps("required check build: failure")[0])

    def test_an_earlier_pr_in_the_batch_is_merged_first(self):
        self.assertIn("#5", self.steps("PR 5 comes earlier in the batch and is not merged yet (the batch is merged in order)")[0])

    def test_head_moved_names_the_new_head_and_the_rerun(self):
        out = self.steps(f"head is {OLD[:7]}, not {HEAD[:7]}: the PR changed since it was reviewed")
        self.assertEqual(len(out), 1)
        self.assertIn(OLD[:7], out[0])
        self.assertIn("orch_wake.py", out[0])

    def test_head_moved_says_what_happens_to_the_approval_and_the_golden_note(self):
        out = self.steps(f"head is {OLD[:7]}, not {HEAD[:7]}: x", approvals=[{"id": 4, "head": HEAD[:7]}], labels=["golden-update"])[0]
        self.assertIn("approval", out)
        self.assertIn("fresh approver", out)
        self.assertIn("golden-update", out)
        plain = self.steps(f"head is {OLD[:7]}, not {HEAD[:7]}: x")[0]
        self.assertNotIn("approval", plain)
        self.assertNotIn("golden-update", plain)

    def test_a_batch_approval_problem_needs_a_fresh_record(self):
        self.assertIn("approver", self.steps("approved sha abc is not exactly one of the commits of PR 7")[0])

    def test_an_owner_only_path_follows_the_normal_next_step(self):
        out = self.steps("path outside kind general: scripts/foo.py", files=[TOOLING])
        self.assertTrue(out[0].startswith("NEXT: approver"), out)

    def test_unknown_refusal_reads_the_refusal(self):
        self.assertEqual(self.steps("something new broke"), ["NEXT: read the refusal"])

    def test_one_unknown_reason_among_known_ones_reads_the_refusal(self):
        out = self.steps("mergeable_state is behind, not clean (x)", "something new broke")
        self.assertEqual(out, ["NEXT: read the refusal"])

    def test_no_refused_line_reads_the_refusal(self):
        self.assertEqual(pr_next.refusal_steps("Traceback ...\n", facts()), ["NEXT: read the refusal"])
        self.assertEqual(pr_next.refusal_steps("", facts()), ["NEXT: read the refusal"])

    def test_a_refusal_of_another_pr_is_not_read_as_this_one(self):
        self.assertEqual(pr_next.refusal_steps(refusal("mergeable_state is behind, not clean (x)", n=8), facts()), ["NEXT: read the refusal"])


class CliTests(unittest.TestCase):
    def run_cli(self, argv, stdin=""):
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            old, sys.stdin = sys.stdin, io.StringIO(stdin)
            try:
                code = pr_next.main(argv)
            finally:
                sys.stdin = old
        return code, out.getvalue(), err.getvalue()

    def write(self, data):
        path = Path(tempfile.mkdtemp(prefix="pr-next-test-")) / "facts.json"
        path.write_text(json.dumps(data), encoding="utf-8")
        self.addCleanup(shutil.rmtree, path.parent)
        return str(path)

    def test_next_prints_one_line(self):
        code, out, _ = self.run_cli(["next", self.write(facts(draft=True))])
        self.assertEqual((code, out), (0, "NEXT: mark ready: scripts/mark-ready.sh 7\n"))

    def test_refusal_reads_stderr_from_stdin(self):
        code, out, _ = self.run_cli(["refusal", self.write(facts(holder=None)), "-"], refusal("mergeable_state is behind, not clean (x)"))
        self.assertEqual(code, 0)
        self.assertIn("update-branch.sh", out)

    def test_unreadable_facts_are_a_usage_error(self):
        code, out, err = self.run_cli(["next", "/nonexistent/facts.json"])
        self.assertEqual((code, out), (2, ""))
        self.assertIn("facts", err)

    def test_facts_missing_a_key_are_a_usage_error_not_a_guess(self):
        data = facts()
        del data["head"]
        code, out, _ = self.run_cli(["next", self.write(data)])
        self.assertEqual((code, out), (2, ""))


if __name__ == "__main__":
    unittest.main()
