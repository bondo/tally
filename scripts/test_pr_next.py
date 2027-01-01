"""Tests for scripts/pr_next.py (M1-263): the NEXT line per open PR.
Run: python3 -I scripts/test_pr_next.py"""

import io
import json
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Sequence
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from typing import Any, NoReturn
from unittest import mock

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import approve_facts  # noqa: E402  # justified: must follow the sys.path insert above
import label_notes  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import orch_wake  # noqa: E402  # justified: must follow the sys.path insert above
import pr_next  # noqa: E402  # justified: must follow the sys.path insert above

HEAD, OLD = "a" * 40, "b" * 40
CODE = {"filename": "app/src/main/kotlin/dk/bjarkebjarke/tally/Foo.kt"}
DOC = {"filename": "docs/PLAN.md"}  # a path kind `general` may merge
RETAINED = {"filename": ".claude/settings.json"}
TOOLING = {"filename": "scripts/foo.py"}
LOW_RISK_ONLY = {"filename": "core/testing/src/main/kotlin/dk/bjarkebjarke/tally/testing/X.kt"}  # owner-only path the low-risk record covers


def facts(**kw: Any) -> dict[str, Any]:
    base = {
        "number": 7,
        "head": HEAD,
        "draft": False,
        "labels": [],
        "ci": "green",
        "round": 1,
        "verdicts": ["R:ready_nits_only"],
        "above_nit": 0,
        "progress": False,
        "unparsed": False,
        "reviewed": HEAD,
        "goldens": None,
        "holder": "session_W",
        "needs_owner": [],
        "files": [DOC],
        "delta": None,
        "approvals": [],
        "batch_round": None,
        "escalation": None,
        "accepted": None,
        "disputed": 0,
        "held": {},
        "refusals": {"content": [], "tasks": []},
    }
    return {**base, **kw}


def delta(lines: int, files: Sequence[str] = ("docs/PLAN.md",), merge: bool = False, only_main: bool = False) -> dict[str, Any]:
    return {"lines": lines, "files": list(files), "merge": merge, "only_main": only_main}


class FullReviewerFallbackTests(unittest.TestCase):
    """Anything the script cannot decide is a full reviewer, never a cheaper step."""

    def check(self, **kw: Any) -> str:
        out = pr_next.next_step(facts(**kw))
        self.assertTrue(out.startswith("reviewer (full"), out)
        return out

    def test_no_round_and_no_reviewed_head_is_a_first_round(self) -> None:
        self.assertIn("round 1", self.check(round=None, verdicts=[], reviewed=None))

    def test_no_round_with_a_reviewed_head_says_the_pr_has_no_round_comment(self) -> None:  # trace: M2-292 (all the PR's comments were read)
        self.assertIn("no round comment on the PR", self.check(round=None, verdicts=[]))

    def test_unparsed_comment(self) -> None:
        self.assertIn("unparsed", self.check(unparsed=True))

    def test_unknown_verdict(self) -> None:
        self.assertIn("verdict", self.check(verdicts=["R:something_new"]))

    def test_no_verdict_with_a_round(self) -> None:
        self.check(verdicts=[])

    def test_moved_head_without_compare(self) -> None:
        self.assertIn("compare", self.check(head=HEAD, reviewed=OLD, delta=None))

    def test_moved_head_over_a_merge_commit(self) -> None:
        self.assertIn("merge commit", self.check(reviewed=OLD, delta=delta(3, merge=True)))

    def test_ci_unknown_on_a_clean_round(self) -> None:
        self.assertIn("ci", self.check(ci=None).lower())

    def test_file_list_unknown_on_a_ready_pr(self) -> None:
        self.assertIn("files", self.check(files=None))


class WaitAndOwnerTests(unittest.TestCase):
    def test_round_in_progress_waits_even_when_everything_else_says_merge(self) -> None:
        self.assertTrue(pr_next.next_step(facts(progress=True)).startswith("wait"))

    def test_needs_owner_comes_first(self) -> None:
        out = pr_next.next_step(facts(progress=True, needs_owner=["decision on X"]))
        self.assertTrue(out.startswith("owner"), out)
        self.assertIn("decision on X", out)

    def test_ci_pending_waits_and_ci_red_goes_to_triage(self) -> None:
        self.assertTrue(pr_next.next_step(facts(ci="pending")).startswith("wait"))
        self.assertIn("ci-red-check", pr_next.next_step(facts(ci="red")))


class FixRoundTests(unittest.TestCase):
    def test_changes_requested_goes_to_the_holder(self) -> None:
        out = pr_next.next_step(facts(verdicts=["R:changes_requested"], above_nit=2))
        self.assertTrue(out.startswith("fix round"), out)
        self.assertIn("session_W", out)

    def test_open_above_nit_is_a_fix_round_even_if_the_verdict_says_nits_only(self) -> None:
        self.assertTrue(pr_next.next_step(facts(above_nit=1)).startswith("fix round"))

    def test_no_holder_says_so(self) -> None:
        self.assertIn("no session holds", pr_next.next_step(facts(verdicts=["R:changes_requested"], above_nit=1, holder=None)))

    def test_a_second_reviewer_request_counts(self) -> None:
        self.assertTrue(pr_next.next_step(facts(verdicts=["R:ready_nits_only", "S:changes_requested"], above_nit=1)).startswith("fix round"))

    def test_round_cap_goes_to_the_escalation_reviewer(self) -> None:
        out = pr_next.next_step(facts(round=pr_next.MAX_ROUNDS, verdicts=["R:changes_requested"], above_nit=1))
        self.assertTrue(out.startswith("escalation reviewer"), out)
        self.assertTrue(pr_next.next_step(facts(round=pr_next.MAX_ROUNDS - 1, verdicts=["R:changes_requested"], above_nit=1)).startswith("fix round"))

    def test_the_cap_counts_rounds_of_the_batch(self) -> None:
        open_ = {"verdicts": ["R:changes_requested"], "above_nit": 1}
        self.assertTrue(pr_next.next_step(facts(round=5, batch_round=1, **open_)).startswith("fix round"))
        self.assertTrue(pr_next.next_step(facts(round=5, batch_round=pr_next.MAX_ROUNDS, **open_)).startswith("escalation reviewer"))

    def test_after_an_escalation_ruling_there_is_no_second_escalation(self) -> None:
        open_ = {"verdicts": ["R:changes_requested"], "above_nit": 1}
        fix = {"ruling": "fix", "round": pr_next.MAX_ROUNDS}
        self.assertTrue(pr_next.next_step(facts(round=pr_next.MAX_ROUNDS, escalation=fix, **open_)).startswith("fix round"))
        for r in (pr_next.MAX_ROUNDS + 1, pr_next.MAX_ROUNDS + 2):
            out = pr_next.next_step(facts(round=r, escalation=fix, **open_))
            self.assertTrue(out.startswith("owner"), out)
        owner = {"ruling": "owner", "round": pr_next.MAX_ROUNDS}
        self.assertTrue(pr_next.next_step(facts(round=pr_next.MAX_ROUNDS, escalation=owner, **open_)).startswith("fix round"))

    def test_the_ruling_round_is_a_pr_round_not_a_batch_round(self) -> None:
        fix = {"ruling": "fix", "round": pr_next.MAX_ROUNDS}
        open_ = {"verdicts": ["R:changes_requested"], "above_nit": 1}
        out = pr_next.next_step(facts(round=pr_next.MAX_ROUNDS + 1, batch_round=None, escalation=fix, **open_))  # the escalated batch's round 5
        self.assertTrue(out.startswith("owner"), out)
        self.assertTrue(pr_next.next_step(facts(round=pr_next.MAX_ROUNDS, batch_round=pr_next.MAX_ROUNDS, escalation=fix, **open_)).startswith("fix round"))

    def test_a_ruling_of_an_earlier_batch_leaves_the_next_batch_its_fresh_rounds(self) -> None:
        fix = {"ruling": "fix", "round": pr_next.MAX_ROUNDS}  # batch 1 ended at PR round 5; batch 2 starts at round 6 (ORCHESTRATION 6.2)
        open_ = {"verdicts": ["R:changes_requested"], "above_nit": 1}
        for batch in range(1, pr_next.MAX_ROUNDS):
            out = pr_next.next_step(facts(round=pr_next.MAX_ROUNDS + 1 + batch, batch_round=batch, escalation=fix, **open_))
            self.assertTrue(out.startswith("fix round"), (batch, out))
        out = pr_next.next_step(facts(round=pr_next.MAX_ROUNDS * 2 + 1, batch_round=pr_next.MAX_ROUNDS, escalation=fix, **open_))
        self.assertTrue(out.startswith("owner"), out)  # the batch cap, and the PR's one escalation is used

    def test_a_dispute_in_a_later_batch_is_a_reviewer_round_until_its_cap(self) -> None:
        fix = {"ruling": "fix", "round": pr_next.MAX_ROUNDS}
        out = pr_next.next_step(facts(round=7, batch_round=2, escalation=fix, verdicts=["R:changes_requested"], above_nit=1, disputed=1))
        self.assertTrue(out.startswith("reviewer (full"), out)

    def test_a_split_ruling_moves_the_work_to_a_new_pr(self) -> None:
        split = {"ruling": "split", "round": pr_next.MAX_ROUNDS}
        out = pr_next.next_step(facts(round=pr_next.MAX_ROUNDS, verdicts=["R:changes_requested"], above_nit=1, escalation=split))
        self.assertTrue(out.startswith("split"), out)

    def test_an_unreadable_ruling_goes_to_the_owner(self) -> None:
        bad = {"ruling": "?", "round": 4}
        self.assertTrue(pr_next.next_step(facts(round=4, verdicts=["R:changes_requested"], above_nit=1, escalation=bad)).startswith("owner"))

    def test_goldens_not_intended_is_a_fix_round(self) -> None:
        out = pr_next.next_step(facts(goldens="not_intended"))
        self.assertTrue(out.startswith("fix round"), out)
        self.assertIn("golden", out)

    def test_cap_matches_roles_yaml(self) -> None:
        text = (HERE.parent / "agents" / "roles.yaml").read_text(encoding="utf-8")
        found = re.search(r"^\s*max_rounds:\s*(\d+)", text, re.M)
        assert found is not None
        self.assertEqual(int(found.group(1)), pr_next.MAX_ROUNDS)


class DisputeTests(unittest.TestCase):
    """REVIEW.md Loop and cap item 5: a finding the author disputed (no new commit) goes to the next reviewer round, which withdraws or restates it."""

    def test_every_open_finding_disputed_is_a_reviewer_round(self) -> None:
        out = pr_next.next_step(facts(round=2, verdicts=["R:changes_requested"], above_nit=2, disputed=2))
        self.assertTrue(out.startswith("reviewer (full"), out)
        self.assertIn("disputed", out)

    def test_one_finding_still_open_is_a_fix_round(self) -> None:
        self.assertTrue(pr_next.next_step(facts(verdicts=["R:changes_requested"], above_nit=2, disputed=1)).startswith("fix round"))

    def test_a_dispute_at_the_cap_reaches_the_escalation_reviewer(self) -> None:
        out = pr_next.next_step(facts(round=pr_next.MAX_ROUNDS, verdicts=["R:changes_requested"], above_nit=1, disputed=1))
        self.assertTrue(out.startswith("escalation reviewer"), out)

    def test_a_dispute_after_the_ruling_goes_to_the_owner(self) -> None:
        fix = {"ruling": "fix", "round": pr_next.MAX_ROUNDS}
        out = pr_next.next_step(facts(round=pr_next.MAX_ROUNDS + 1, verdicts=["R:changes_requested"], above_nit=1, disputed=1, escalation=fix))
        self.assertTrue(out.startswith("owner"), out)

    def test_nothing_disputed_is_unchanged(self) -> None:
        self.assertTrue(pr_next.next_step(facts(verdicts=["R:changes_requested"], above_nit=1, disputed=0)).startswith("fix round"))


class DeferralTests(unittest.TestCase):
    """REVIEW.md Loop and cap items 3 and 4: findings above nit that were all deferred end in the decider's acceptance, then READY."""

    deferred = {"verdicts": ["R:changes_requested"], "above_nit": 0}

    def test_an_acceptance_for_the_reviewed_head_goes_on_to_ready(self) -> None:
        self.assertTrue(pr_next.next_step(facts(draft=True, accepted=HEAD, **self.deferred)).startswith("mark ready"))

    def test_deferred_findings_do_not_count_at_the_cap(self) -> None:
        out = pr_next.next_step(facts(draft=True, round=pr_next.MAX_ROUNDS, accepted=HEAD, **self.deferred))
        self.assertTrue(out.startswith("mark ready"), out)

    def test_no_acceptance_yet_is_the_deciders_step(self) -> None:
        out = pr_next.next_step(facts(draft=True, **self.deferred))
        self.assertTrue(out.startswith("accept"), out)
        self.assertIn("accepted:", out)

    def test_an_acceptance_for_an_older_head_does_not_count(self) -> None:
        self.assertTrue(pr_next.next_step(facts(draft=True, accepted=OLD, **self.deferred)).startswith("accept"))

    def test_one_finding_not_deferred_is_still_a_fix_round(self) -> None:
        out = pr_next.next_step(facts(accepted=HEAD, verdicts=["R:changes_requested"], above_nit=1))
        self.assertTrue(out.startswith("fix round"), out)

    def test_a_ready_deferred_verdict_is_known(self) -> None:
        self.assertTrue(pr_next.next_step(facts(draft=True, verdicts=["R:ready_deferred"])).startswith("mark ready"))


class DeltaReviewTests(unittest.TestCase):
    """reviewed_through..head: a recheck-reviewer for a small fix, a full reviewer otherwise (ORCHESTRATION 7.2.3, agents/roles.yaml)."""

    def step(self, lines: int, files: list[str], merge: bool = False) -> str:
        return pr_next.next_step(facts(reviewed=OLD, verdicts=["R:changes_requested"], above_nit=1, delta=delta(lines, files, merge)))

    def test_thirty_code_lines_are_a_recheck_thirty_one_are_not(self) -> None:
        self.assertTrue(self.step(30, ["app/src/main/kotlin/dk/bjarkebjarke/tally/Foo.kt"]).startswith("recheck-reviewer"))
        self.assertTrue(self.step(31, ["app/src/main/kotlin/dk/bjarkebjarke/tally/Foo.kt"]).startswith("reviewer (full"))

    def test_a_hundred_fifty_test_or_doc_lines_are_a_recheck_more_are_not(self) -> None:
        files = ["scripts/test_foo.py", "docs/PLAN.md", "app/src/test/kotlin/dk/bjarkebjarke/tally/FooTest.kt"]
        self.assertTrue(self.step(150, files).startswith("recheck-reviewer"))
        self.assertTrue(self.step(151, files).startswith("reviewer (full"))

    def test_one_code_file_makes_a_large_delta_full(self) -> None:
        self.assertTrue(self.step(100, ["docs/PLAN.md", "scripts/foo.py"]).startswith("reviewer (full"))

    def test_process_markdown_is_code_not_docs(self) -> None:
        for name in ("CLAUDE.md", "REVIEW.md", "agents/prompts/implementer.md", "docs/ORCHESTRATION.md", "app/CLAUDE.md", "docs/FOLLOW-UPS.md"):
            self.assertTrue(self.step(100, [name]).startswith("reviewer (full"), name)

    def test_handoff_and_readme_markdown_are_docs(self) -> None:
        self.assertTrue(self.step(40, ["handoff/m1-x.md", "scripts/README.md"]).startswith("recheck-reviewer"))
        self.assertTrue(self.step(150, ["handoff/m1-x.md", "docs/PLAN.md", "scripts/test_foo.py"]).startswith("recheck-reviewer"))
        self.assertTrue(self.step(40, ["handoff/m1-x.md", "scripts/foo.py"]).startswith("reviewer (full"))

    def test_a_merge_commit_in_the_range_is_full(self) -> None:
        self.assertTrue(self.step(2, ["docs/PLAN.md"], merge=True).startswith("reviewer (full"))

    def test_a_moved_head_after_a_clean_round_also_gets_the_delta_review(self) -> None:
        out = pr_next.next_step(facts(reviewed=OLD, delta=delta(5)))
        self.assertTrue(out.startswith("recheck-reviewer"), out)

    def test_a_short_reviewed_sha_matches_its_head(self) -> None:
        self.assertTrue(pr_next.next_step(facts(draft=True, reviewed=HEAD[:9])).startswith("mark ready"))
        self.assertTrue(pr_next.next_step(facts(draft=True, reviewed=OLD[:9], delta=delta(3))).startswith("recheck-reviewer"))


class MainOnlyHeadTests(unittest.TestCase):
    """M2-295.1: every commit since the reviewed head is an update-branch merge of main (`delta.only_main`, ORCHESTRATION 7.2.3 item 2)."""

    # trace: M2-295.1
    TOOK_MAIN = delta(900, ["scripts/foo.py"], merge=True, only_main=True)  # main's lines, far above any recheck limit

    def step(self, **kw: Any) -> str:
        return pr_next.next_step(facts(reviewed=OLD, delta=self.TOOK_MAIN, **kw))

    def test_a_clean_head_that_only_took_main_gets_the_recheck_whatever_main_brought(self) -> None:
        for kw in ({}, {"draft": True}, {"ci": "pending"}, {"goldens": "intended", "labels": ["golden-update"]}):
            with self.subTest(kw=kw):
                self.assertEqual(self.step(**kw), f"recheck-reviewer (only merges of main since the reviewed head): reviewed {OLD[:7]}..{HEAD[:7]}")

    def test_a_merge_beside_new_work_is_a_full_reviewer(self) -> None:
        for above in (0, 1):
            with self.subTest(above_nit=above):
                out = pr_next.next_step(facts(reviewed=OLD, above_nit=above, delta=delta(3, merge=True)))
                self.assertTrue(out.startswith("reviewer (full): a merge commit"), out)

    def test_open_findings_stay_a_fix_round_because_main_fixes_nothing(self) -> None:
        for kw in ({"above_nit": 1, "verdicts": ["R:changes_requested"]}, {"goldens": "not_intended"}):
            with self.subTest(kw=kw):
                out = self.step(**kw)
                self.assertTrue(out.startswith("fix round"), out)

    def test_a_fix_round_on_a_head_that_only_took_main_names_the_recheck_for_when_main_was_the_fix(self) -> None:
        hint = "; the head only took main since the review: if that was the fix, spawn_msg.py recheck"
        self.assertEqual(self.step(above_nit=1, verdicts=["R:changes_requested"]), f"fix round (1 finding(s) above nit open): session_W{hint}")
        self.assertNotIn("recheck", pr_next.next_step(facts(above_nit=1, verdicts=["R:changes_requested"])))  # the head is the reviewed one
        self.assertNotIn("recheck", self.step(above_nit=1, verdicts=["R:changes_requested"], batch_round=4))  # escalation, not a fix round

    def test_open_findings_that_are_all_disputed_stay_a_full_reviewer(self) -> None:
        out = self.step(above_nit=1, disputed=1, verdicts=["R:changes_requested"])
        self.assertIn("disputed", out)
        self.assertTrue(out.startswith("reviewer (full)"), out)


class ContentRefusalTests(unittest.TestCase):
    """M2-415 (3): what merge_ready.py's `general` content checks refuse is never a `general` merge."""

    DRAFT = {"filename": "docs/milestones/M2.md"}
    ROWS = {"filename": "docs/tasks.toml"}
    CONTENT = {"content": ["docs/milestones/M2.md: the head has no working-draft status paragraph"], "tasks": []}
    TASKS = {"content": [], "tasks": ["docs/tasks.toml: more than the `status` and `pr` lines changed"]}

    # trace: M2-415
    def test_a_content_refusal_goes_to_the_approver(self) -> None:
        for files in ([self.DRAFT], [self.ROWS, self.DRAFT], [LOW_RISK_ONLY]):
            out = pr_next.next_step(facts(files=files, refusals=self.CONTENT))
            self.assertTrue(out.startswith("approver"), out)
            self.assertIn("content checks refuse it", out)

    # trace: M2-415
    def test_a_tasks_toml_refusal_gets_the_owner_batch_record_route(self) -> None:
        out = pr_next.next_step(facts(files=[self.ROWS], refusals=self.TASKS))
        self.assertTrue(out.startswith("low-risk record"), out)
        self.assertTrue(pr_next.next_step(facts(files=[self.ROWS], refusals=self.TASKS, labels=["risk:high"])).startswith("approver"))

    # trace: M2-415
    def test_a_record_for_the_head_merges_a_refused_pr_as_owner_batch(self) -> None:
        for refusals in (self.CONTENT, self.TASKS, None):
            out = pr_next.next_step(facts(files=[self.DRAFT], refusals=refusals, approvals=[{"id": 5, "head": HEAD[:7]}]))
            self.assertEqual(out, f"merge: python3 -I scripts/merge_ready.py --wait --approval 5 7 {HEAD} owner-batch")

    # trace: M2-415
    def test_unread_content_checks_ask_for_a_rerun_never_an_agent_or_a_general_merge(self) -> None:
        out = pr_next.next_step(facts(refusals=None))
        self.assertTrue(out.startswith("rerun orch_wake.py"), out)
        self.assertIn("content checks", out)

    # trace: M2-415
    def test_the_steps_before_the_merge_are_unchanged(self) -> None:
        self.assertTrue(pr_next.next_step(facts(draft=True, refusals=self.CONTENT)).startswith("mark ready"))
        self.assertTrue(pr_next.next_step(facts(ci="red", refusals=self.CONTENT)).startswith("ci-red-check"))
        self.assertTrue(pr_next.next_step(facts(files=[self.DRAFT, RETAINED], refusals=self.CONTENT)).startswith("owner"))


class ReadyTests(unittest.TestCase):
    def test_a_clean_draft_is_marked_ready(self) -> None:
        self.assertEqual(pr_next.next_step(facts(draft=True)), "mark ready: scripts/mark-ready.sh 7")

    def test_sensitive_areas_need_the_second_reviewer_first(self) -> None:
        for label in ("area:security-rules", "area:sync-merge", "area:release"):
            out = pr_next.next_step(facts(draft=True, labels=[label]))
            self.assertTrue(out.startswith("second-reviewer"), out)
        done = pr_next.next_step(facts(draft=True, labels=["area:release"], verdicts=["R:ready_nits_only", "S:ready_nits_only"]))
        self.assertTrue(done.startswith("mark ready"), done)

    def test_intended_goldens_without_the_label_get_the_label_and_note(self) -> None:
        out = pr_next.next_step(facts(draft=True, goldens="intended"))
        self.assertIn("golden-update", out)
        self.assertIn(f"#7 at {HEAD[:7]}", out)
        self.assertIn("round 1", out)
        self.assertTrue(pr_next.next_step(facts(draft=True, goldens="intended", labels=["golden-update"])).startswith("mark ready"))

    # trace: M2-154.1
    def test_the_suggested_golden_note_is_one_approve_facts_accepts(self) -> None:
        out = pr_next.next_step(facts(draft=True, goldens="intended", round=3))
        found = re.search(r'with the note "([^"]*)"', out)
        assert found is not None, out
        note = found.group(1)
        self.assertTrue(note.startswith(f"golden-update: #7 at {HEAD[:7]}, round 3:"), note)
        posted = {"body": note, "author_association": "OWNER", "created_at": "t", "updated_at": "t"}
        self.assertIs(vars(approve_facts)["golden_note"], label_notes.golden_note)  # the function approve_facts itself uses
        self.assertTrue(label_notes.golden_note(posted, 7, HEAD), note)
        for what, comment, n, sha in (
            ("another PR", posted, 8, HEAD),
            ("another head", posted, 7, OLD),
            ("edited since", {**posted, "updated_at": "u"}, 7, HEAD),
            ("not the owner account", {**posted, "author_association": "NONE"}, 7, HEAD),
            ("without the leading keyword", {**posted, "body": note.removeprefix("golden-update: ")}, 7, HEAD),
        ):
            with self.subTest(what):
                self.assertFalse(label_notes.golden_note(comment, n, sha))

    def test_a_general_pr_is_merged_with_the_head(self) -> None:
        self.assertEqual(pr_next.next_step(facts()), f"merge: python3 -I scripts/merge_ready.py --wait 7 {HEAD} general")

    def test_retained_path_goes_to_the_owner(self) -> None:
        self.assertTrue(pr_next.next_step(facts(files=[DOC, RETAINED])).startswith("owner"))

    def test_a_retained_path_with_a_record_for_the_head_is_merged_not_asked_again(self) -> None:
        out = pr_next.next_step(facts(files=[DOC, RETAINED], approvals=[{"id": 5, "head": HEAD[:7]}]))
        self.assertEqual(out, f"merge: python3 -I scripts/merge_ready.py --wait --approval 5 7 {HEAD} owner-batch")

    def test_a_retained_path_with_a_record_for_an_older_head_still_asks_the_owner(self) -> None:
        self.assertTrue(pr_next.next_step(facts(files=[RETAINED], approvals=[{"id": 5, "head": OLD[:7]}])).startswith("owner"))

    def test_low_risk_paths_get_the_orchestrators_record(self) -> None:
        out = pr_next.next_step(facts(files=[LOW_RISK_ONLY]))
        self.assertTrue(out.startswith("low-risk record"), out)
        self.assertIn(f"--pr 7 --sha {HEAD} --low-risk", out)

    def test_risk_high_or_area_label_or_tooling_goes_to_the_approver(self) -> None:
        self.assertTrue(pr_next.next_step(facts(files=[LOW_RISK_ONLY], labels=["risk:high"])).startswith("approver"))
        self.assertTrue(pr_next.next_step(facts(files=[TOOLING])).startswith("approver"))

    def test_a_record_for_this_head_means_merge_owner_batch(self) -> None:
        out = pr_next.next_step(facts(files=[TOOLING], approvals=[{"id": 99, "head": HEAD[:7]}]))
        self.assertEqual(out, f"merge: python3 -I scripts/merge_ready.py --wait --approval 99 7 {HEAD} owner-batch")

    def test_a_record_for_an_older_head_does_not_count(self) -> None:
        out = pr_next.next_step(facts(files=[TOOLING], approvals=[{"id": 99, "head": OLD[:7]}]))
        self.assertTrue(out.startswith("approver"), out)


def refusal(*reasons: str, n: int = 7) -> str:
    return "".join(f"merge_ready: refused PR {n}: {r}\n" for r in reasons)


RACE = "main changed since this PR's base abc1234 2 files this PR also changes: docs/a.md, scripts/b.py; merge main into the PR and let CI run"


class BatchApprovalMergeTests(unittest.TestCase):
    """M1-271: a `batch approval:` record for a ready PR's current head is the merge line, never a wait or a reviewer (an approval posted for a PR
    whose CI was pending, or whose file list was unknown, went unseen for 80 minutes)."""

    MERGE = f"merge: python3 -I scripts/merge_ready.py --wait --approval 5 7 {HEAD} owner-batch"
    RECORD = [{"id": 5, "head": HEAD[:7]}]

    def step(self, **kw: Any) -> str:
        return pr_next.next_step(facts(approvals=kw.pop("approvals", self.RECORD), **kw))

    def test_a_record_for_the_head_beats_a_pending_unknown_or_missing_state(self) -> None:
        for why, kw in (
            ("ci pending", {"ci": "pending"}),
            ("ci unknown", {"ci": None}),
            ("no file list", {"files": None}),
            ("a tooling path with ci pending", {"ci": "pending", "files": [TOOLING]}),
        ):
            with self.subTest(why=why):
                self.assertEqual(self.step(**kw), self.MERGE)

    def test_a_full_head_sha_in_the_record_matches_too(self) -> None:
        self.assertEqual(self.step(ci="pending", approvals=[{"id": 5, "head": HEAD}]), self.MERGE)

    def test_a_record_for_an_older_head_changes_nothing(self) -> None:
        old = [{"id": 5, "head": OLD[:7]}]
        self.assertTrue(self.step(ci="pending", approvals=old).startswith("wait: CI is pending"))
        self.assertTrue(self.step(files=None, approvals=old).startswith("reviewer (full)"))
        self.assertTrue(self.step(ci=None, approvals=old).startswith("reviewer (full)"))

    def test_a_record_for_another_pr_is_not_this_prs_record(self) -> None:  # the facts carry only the records that name this PR; none gives the old steps
        self.assertTrue(self.step(ci="pending", approvals=[]).startswith("wait: CI is pending"))

    def test_the_record_never_overrides_a_review_state_or_a_red_check(self) -> None:
        for why, kw, start in (
            ("red check", {"ci": "red"}, "ci-red-check"),
            ("draft", {"draft": True}, "mark ready"),
            ("draft, ci pending", {"draft": True, "ci": "pending"}, "wait: CI is pending"),
            ("open finding", {"above_nit": 1, "ci": "pending"}, "fix round"),
            ("round in progress", {"progress": True}, "wait: a reviewer round"),
            ("needs the owner", {"needs_owner": ["a question"]}, "owner:"),
            ("head moved past the reviewed one", {"reviewed": OLD, "delta": delta(5), "ci": "pending"}, "recheck-reviewer"),
            ("no round yet", {"round": None, "verdicts": [], "reviewed": None}, "reviewer (full)"),
        ):
            with self.subTest(why=why):
                got = self.step(**kw)
                self.assertTrue(got.startswith(start), got)

    def test_the_green_flow_keeps_its_wait_flag_and_a_record_free_pr_is_unchanged(self) -> None:
        self.assertEqual(self.step(ci="green", files=[TOOLING]), f"merge: python3 -I scripts/merge_ready.py --wait --approval 5 7 {HEAD} owner-batch")
        self.assertEqual(pr_next.next_step(facts()), f"merge: python3 -I scripts/merge_ready.py --wait 7 {HEAD} general")


class StandingApprovalTests(unittest.TestCase):
    """M2-295.2: a `batch approval:` record stands when only update-branch merges of main followed its head (`stands`, ORCHESTRATION 7.5 D2)."""

    # trace: M2-295.2
    STANDS = [{"id": 5, "head": OLD[:7], "stands": True}]
    MERGE = f"merge: python3 -I scripts/merge_ready.py --wait --approval 5 7 {HEAD} owner-batch"

    def step(self, approvals: list[dict[str, Any]] | None = None, **kw: Any) -> str:
        kw.setdefault("files", [TOOLING])
        return pr_next.next_step(facts(approvals=self.STANDS if approvals is None else approvals, **kw))

    def test_a_standing_record_is_merged_not_asked_again(self) -> None:
        for kw in ({}, {"files": [RETAINED]}, {"files": [LOW_RISK_ONLY]}, {"ci": "pending"}, {"files": None}):
            with self.subTest(kw=kw):
                self.assertEqual(self.step(**kw), self.MERGE)

    def test_a_record_that_does_not_stand_asks_for_a_new_one(self) -> None:  # new work after the approved head
        for record in ({"id": 5, "head": OLD[:7], "stands": False}, {"id": 5, "head": OLD[:7]}, {"id": 5, "head": OLD[:6], "stands": True}):
            with self.subTest(record=record):
                self.assertTrue(self.step([record]).startswith("approver"))
                self.assertTrue(self.step([record], files=[RETAINED]).startswith("owner"))
                self.assertTrue(self.step([record], files=[LOW_RISK_ONLY]).startswith("low-risk record"))
                self.assertTrue(self.step([record], ci="pending").startswith("wait: CI is pending"))

    def test_the_record_of_the_head_beats_a_standing_one_and_the_newest_standing_one_counts(self) -> None:
        older = {"id": 3, "head": "c" * 7, "stands": True}
        self.assertEqual(self.step([older, *self.STANDS]), self.MERGE)
        self.assertEqual(self.step([*self.STANDS, older]), self.MERGE)  # the comment id tells the age: the previous state issue is read second
        self.assertEqual(self.step([{"id": 5, "head": HEAD[:7]}, {**older, "id": 9}]), self.MERGE)

    def test_a_standing_record_skips_no_review_step(self) -> None:
        took_main = delta(900, ["scripts/foo.py"], merge=True, only_main=True)
        self.assertTrue(self.step(reviewed=OLD, delta=took_main).startswith("recheck-reviewer"))
        self.assertTrue(self.step(above_nit=1, verdicts=["R:changes_requested"]).startswith("fix round"))

    def test_an_update_branch_says_the_standing_record_still_stands(self) -> None:
        out = pr_next.refusal_steps(refusal(RACE), facts(holder=None, approvals=self.STANDS))
        self.assertIn("approval 5 stands", out[0])


class RefusalTests(unittest.TestCase):
    """merge_ready.py refusals (7.5, MG4, MG7) map to the next step; a reason it does not know is `NEXT: read the refusal`."""

    def steps(self, *reasons: str, **kw: Any) -> list[str]:
        return pr_next.refusal_steps(refusal(*reasons), facts(**kw))

    def test_behind_with_no_writer_updates_the_branch(self) -> None:
        out = self.steps("mergeable_state is behind, not clean (x)", holder=None)
        self.assertEqual(len(out), 1)
        self.assertTrue(out[0].startswith(f"NEXT: scripts/update-branch.sh 7 {HEAD}"), out)
        self.assertIn("MG4", out[0])

    def test_behind_with_a_writer_goes_to_the_writer(self) -> None:
        out = self.steps("mergeable_state is behind, not clean (x)", holder="session_W")
        self.assertEqual(len(out), 1)
        self.assertIn("session_W", out[0])
        self.assertNotIn("update-branch.sh", out[0])

    def test_the_main_merge_race_is_an_update_too(self) -> None:
        out = self.steps(RACE, holder=None)
        self.assertIn(f"update-branch.sh 7 {HEAD}", out[0])
        self.assertIn("session_W", self.steps(RACE, holder="session_W")[0])

    def test_after_an_update_the_new_head_comes_from_a_rerun_not_the_old_sha(self) -> None:
        out = self.steps(RACE, holder=None)[0]
        self.assertIn("orch_wake.py", out)
        self.assertNotIn("merge_ready.py --wait", out)

    def test_an_approval_stands_for_the_update_branch_merge_only_when_there_is_one(self) -> None:
        with_record = self.steps(RACE, holder=None, approvals=[{"id": 4, "head": HEAD[:7]}])[0]
        self.assertIn("approval 4 stands", with_record)
        self.assertNotIn("approval", self.steps(RACE, holder=None)[0])

    def test_a_stale_approval_is_not_said_to_stand(self) -> None:  # R1-01
        out = self.steps(RACE, holder=None, approvals=[{"id": 1, "head": OLD[:7]}])[0]
        self.assertNotIn("approval", out)
        self.assertIn("update-branch.sh", out)

    def test_the_approval_named_is_the_one_for_the_head(self) -> None:  # R1-01
        out = self.steps(RACE, holder=None, approvals=[{"id": 1, "head": OLD[:7]}, {"id": 2, "head": HEAD[:7]}])[0]
        self.assertIn("approval 2 stands", out)
        self.assertNotIn("approval 1", out)

    def merged_tree_failures(self) -> list[str]:
        """The reason merge_ready.py itself gives when each of its document checks fails on the merged tree, so the two texts cannot drift apart."""
        failed = mock.Mock(returncode=1, stdout="", stderr="dup id")
        with mock.patch.object(subprocess, "run", return_value=failed):
            reasons = [r for script, args in merge_ready.DOCUMENT_CHECKS for r in merge_ready.GitMergeTree(7)._check(script, args, merge_ready.DOCUMENTS, ".")]
        self.assertEqual(len(reasons), len(merge_ready.DOCUMENT_CHECKS))
        return [f"{r}; merge main into the PR and let CI run" for r in reasons]

    # trace: M2-205
    def test_a_document_check_that_did_not_fail_on_the_merged_tree_is_still_an_update(self) -> None:
        for reason in (
            "the scripts/tasks.py of the merged tree is not the one this checkout checks with (the PR or main changed it)",
            "cannot check the merge of docs/PLAN.md with main: scripts/docs_check.py failed to run: TimeoutExpired",
        ):
            with self.subTest(reason):
                out = self.steps(f"{reason}; merge main into the PR and let CI run", holder=None)
                self.assertEqual(len(out), 1)
                self.assertIn(f"update-branch.sh 7 {HEAD}", out[0])

    # trace: M2-205
    def test_conflicts_never_use_update_branch(self) -> None:
        for reason in (
            "mergeable_state is dirty, not clean (x)",
            "the merge with the change of main conflicts in git; merge main into the PR and let CI run",
            *self.merged_tree_failures(),
        ):
            out = self.steps(reason, holder=None)
            self.assertEqual(len(out), 1, reason)
            self.assertNotIn("update-branch.sh", out[0], reason)
            self.assertIn("merges main", out[0], reason)
        self.assertIn("session_W", self.steps("mergeable_state is dirty, not clean (x)")[0])

    def test_conflicts_beat_the_race_suffix_when_both_are_listed(self) -> None:
        out = self.steps("mergeable_state is dirty, not clean (x)", RACE, holder=None)
        self.assertEqual(len(out), 1, out)
        self.assertNotIn("update-branch.sh", out[0])

    def test_pending_or_missing_checks_wait(self) -> None:
        for r in (
            "required check build: pending (queued)",
            "required check build: missing (no check run on aaaaaaa)",
            "timed out after 1800s waiting for the required checks",
        ):
            out = self.steps(r, "mergeable_state is blocked, not clean (x)")
            self.assertEqual(len(out), 1, r)
            self.assertIn("--wait", out[0])

    def test_a_red_check_goes_to_ci_triage_and_beats_waiting(self) -> None:
        out = self.steps("required check build: failure", "required check lint: pending (queued)")
        self.assertEqual(len(out), 1)
        self.assertIn("ci-red-check", out[0])
        self.assertIn("MG6", out[0])

    def test_behind_and_pending_gives_both_steps_in_order(self) -> None:
        out = self.steps("mergeable_state is behind, not clean (x)", "required check build: pending (queued)", holder=None)
        self.assertEqual(len(out), 2)
        self.assertIn("update-branch.sh", out[0])
        self.assertIn("--wait", out[1])

    def test_a_blocked_state_alone_reads_the_refusal(self) -> None:
        self.assertEqual(self.steps("mergeable_state is blocked, not clean (x)"), ["NEXT: read the refusal"])

    def test_an_earlier_pr_in_the_batch_is_merged_first(self) -> None:
        out = self.steps("PR 5 comes earlier in the batch and is not merged yet (the batch is merged in order)")
        self.assertEqual(len(out), 1)
        self.assertIn("#5", out[0])

    def test_head_moved_names_the_new_head_and_the_rerun(self) -> None:
        out = self.steps(f"head is {OLD[:7]}, not {HEAD[:7]}: the PR changed since it was reviewed")
        self.assertEqual(len(out), 1)
        self.assertIn(OLD[:7], out[0])
        self.assertIn("orch_wake.py", out[0])

    def test_head_moved_says_what_happens_to_the_approval_and_the_golden_note(self) -> None:
        out = self.steps(f"head is {OLD[:7]}, not {HEAD[:7]}: x", approvals=[{"id": 4, "head": HEAD[:7]}], labels=["golden-update"])[0]
        self.assertIn("approval 4", out)
        self.assertIn("fresh approver", out)
        self.assertIn("update-branch", out)
        self.assertIn("golden-update", out)
        plain = self.steps(f"head is {OLD[:7]}, not {HEAD[:7]}: x")[0]
        self.assertNotIn("approval", plain)
        self.assertNotIn("golden-update", plain)

    def test_head_moved_names_only_the_approval_of_the_asked_head(self) -> None:
        out = self.steps(f"head is {OLD[:7]}, not {HEAD[:7]}: x", approvals=[{"id": 4, "head": OLD[:7]}])[0]
        self.assertNotIn("approval", out)

    def test_head_moved_hides_the_reasons_about_the_gone_head(self) -> None:
        out = self.steps(f"head is {OLD[:7]}, not {HEAD[:7]}: x", "mergeable_state is behind, not clean (x)", "required check build: failure")
        self.assertEqual(len(out), 1)
        self.assertIn("orch_wake.py", out[0])

    def test_a_batch_approval_problem_needs_a_fresh_record(self) -> None:
        for r in (
            "approved sha abc is not exactly one of the commits of PR 7",
            "PR 7 is not in the batch approval (4)",
            f"commit {OLD[:7]} after the approved sha is not an update-branch merge of main",
            f"head {OLD[:7]} does not descend from the approved commit {HEAD[:7]} (within the PR's commits)",
            "approval comment 4 was edited after it was posted (post a new batch approval)",
        ):
            out = self.steps(r)
            self.assertEqual(len(out), 1, r)
            self.assertIn(f"approver: a fresh `batch approval:` record for #7@{HEAD}", out[0], r)

    def test_an_owner_only_path_follows_the_normal_next_step(self) -> None:
        out = self.steps("path outside kind general: scripts/foo.py", files=[TOOLING])
        self.assertTrue(out[0].startswith("NEXT: approver"), out)

    def test_an_owner_only_path_without_the_file_list_reads_the_refusal(self) -> None:
        self.assertEqual(self.steps("path outside kind general: scripts/foo.py", files=None), ["NEXT: read the refusal"])

    def test_unknown_refusal_reads_the_refusal(self) -> None:
        for r in ("something new broke", "base is dev, not main", "cannot check the merge abc1234: x"):
            self.assertEqual(self.steps(r), ["NEXT: read the refusal"], r)

    def test_one_unknown_reason_among_known_ones_reads_the_refusal(self) -> None:
        self.assertEqual(self.steps("mergeable_state is behind, not clean (x)", "something new broke"), ["NEXT: read the refusal"])

    def test_no_refused_line_reads_the_refusal(self) -> None:
        self.assertEqual(pr_next.refusal_steps("Traceback ...\n", facts()), ["NEXT: read the refusal"])
        self.assertEqual(pr_next.refusal_steps("", facts()), ["NEXT: read the refusal"])

    def test_a_refusal_of_another_pr_is_not_read_as_this_one(self) -> None:
        self.assertEqual(pr_next.refusal_steps(refusal("mergeable_state is behind, not clean (x)", n=8), facts()), ["NEXT: read the refusal"])
        mixed = refusal("mergeable_state is dirty, not clean (x)", n=8) + refusal("required check build: pending (queued)")
        self.assertIn("--wait", pr_next.refusal_steps(mixed, facts())[0])

    def test_a_usage_error_of_merge_ready_is_not_a_refusal(self) -> None:
        self.assertEqual(pr_next.refusal_steps("merge_ready: usage: x\n", facts()), ["NEXT: read the refusal"])


# trace: M2-165
class SlowJobRefusalTests(unittest.TestCase):
    """7956734919 (M2-165): a skipped slow job is not a red check to triage; the full set has not run on the head."""

    def test_a_skipped_slow_job_says_to_get_the_full_run(self) -> None:
        out = pr_next.refusal_steps(refusal("required check ui: skipped", "required check pit: skipped"), facts())
        self.assertEqual(len(out), 1, out)
        self.assertIn("the slow jobs have not run", out[0])
        self.assertNotIn("ci-red-check", out[0])

    def test_the_recovery_of_a_ready_pr_keeps_the_head(self) -> None:  # R1-02: a push would cost a delta round and a new approval
        skip = refusal("required check ui: skipped")
        ready, draft = (pr_next.refusal_steps(skip, facts(draft=d))[0] for d in (False, True))
        self.assertRegex(ready, r"pulls/7/ccr/convert_to_draft.*then scripts/mark-ready\.sh 7\b")
        self.assertIn("wait for a running ci-slow.yml run;", ready)  # trace: M2-206.1
        self.assertIn("scripts/mark-ready.sh 7", draft)
        self.assertNotIn("convert_to_draft", draft)
        for out in (ready, draft):
            self.assertNotIn("push", out)
        waiting = [pr_next.next_step(facts(ci="pending", draft=d)) for d in (False, True)]
        self.assertEqual(["BRANCH-PROTECTION" in w for w in waiting], [True, False], waiting)

    def test_a_skip_of_another_check_or_a_red_slow_job_stays_red(self) -> None:
        for reason in ("required check static: skipped", "required check ui: failure"):
            with self.subTest(reason):
                self.assertIn("ci-red-check", pr_next.refusal_steps(refusal(reason), facts())[0])


# trace: M2-164.1
class SonnetTrialRemovedTests(unittest.TestCase):
    """M2-164.1 (owner decision 7956655498 on #1088): no Opus check after a clean Sonnet round, and the cap counts every round."""

    def test_the_facts_of_the_trial_are_gone(self) -> None:
        for key in ("trial", "opus_checked", "check_round", "batch_start"):
            self.assertNotIn(key, pr_next.KEYS)
        self.assertFalse(hasattr(pr_next, "OPUS_CHECK"))

    def test_a_clean_round_goes_to_ready_and_merge_without_a_check(self) -> None:
        self.assertTrue(pr_next.next_step(facts(draft=True)).startswith("mark ready"))
        self.assertTrue(pr_next.next_step(facts()).startswith("merge:"))
        self.assertIn("then mark ready", pr_next.next_step(facts(verdicts=["R:changes_requested"])))

    def test_findings_on_round_4_of_a_batch_go_to_escalation(self) -> None:
        cap = {"verdicts": ["R:changes_requested"], "above_nit": 1, "round": 5, "batch_round": pr_next.MAX_ROUNDS}
        for escalation in (None, {"ruling": "?", "round": 1}):
            out = pr_next.next_step(facts(escalation=escalation, **cap))
            self.assertTrue(out.startswith("owner" if escalation else "escalation reviewer"), (escalation, out))
        self.assertTrue(pr_next.next_step(facts(**{**cap, "batch_round": pr_next.MAX_ROUNDS - 1})).startswith("fix round"))


class CliTests(unittest.TestCase):
    def run_cli(self, argv: list[str], stdin: str = "") -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            old, sys.stdin = sys.stdin, io.StringIO(stdin)
            try:
                code = pr_next.main(argv)
            finally:
                sys.stdin = old
        return code, out.getvalue(), err.getvalue()

    def write(self, data: object) -> str:
        path = Path(tempfile.mkdtemp(prefix="pr-next-test-")) / "facts.json"
        path.write_text(json.dumps(data), encoding="utf-8")
        self.addCleanup(shutil.rmtree, path.parent)
        return str(path)

    def test_next_prints_one_line(self) -> None:
        code, out, _ = self.run_cli(["next", self.write(facts(draft=True))])
        self.assertEqual((code, out), (0, "NEXT: mark ready: scripts/mark-ready.sh 7\n"))

    def test_refusal_reads_stderr_from_stdin(self) -> None:
        code, out, _ = self.run_cli(["refusal", self.write(facts(holder=None)), "-"], refusal("mergeable_state is behind, not clean (x)"))
        self.assertEqual(code, 0)
        self.assertIn("update-branch.sh", out)

    def test_refusal_reads_stderr_from_a_file_and_prints_one_line_per_step(self) -> None:
        err = Path(self.write({})).with_name("stderr.txt")
        err.write_text(refusal("mergeable_state is behind, not clean (x)", "required check build: pending (queued)"), encoding="utf-8")
        code, out, _ = self.run_cli(["refusal", self.write(facts(holder=None)), str(err)])
        self.assertEqual(code, 0)
        self.assertEqual(len(out.splitlines()), 2)
        self.assertTrue(all(ln.startswith("NEXT: ") for ln in out.splitlines()))

    def test_refusal_with_an_unreadable_stderr_file_is_a_usage_error(self) -> None:
        code, out, err = self.run_cli(["refusal", self.write(facts()), "/nonexistent/stderr.txt"])
        self.assertEqual((code, out), (2, ""))
        self.assertIn("stderr", err)

    def test_refusal_takes_the_facts_from_the_digest_directory(self) -> None:
        seen = []

        def fake(dest: str, number: int, follow: object = None) -> dict[str, Any]:
            seen.append((str(dest), number, follow))
            return facts(holder=None, number=number)

        with mock.patch.object(orch_wake, "digest_facts", fake):
            code, out, _ = self.run_cli(["refusal", "--digest", "/d", "--pr", "7", "-"], refusal("mergeable_state is behind, not clean (x)"))
        self.assertEqual((code, seen), (0, [("/d", 7, None)]))
        self.assertIn("update-branch.sh 7", out)

    def test_next_takes_the_facts_from_the_digest_directory_too(self) -> None:
        with mock.patch.object(orch_wake, "digest_facts", lambda dest, number, follow=None: facts(draft=True, number=number)):
            code, out, _ = self.run_cli(["next", "--digest", "/d", "--pr", "7"])
        self.assertEqual((code, out), (0, "NEXT: mark ready: scripts/mark-ready.sh 7\n"))

    def test_an_unusable_digest_is_a_usage_error_not_a_guess(self) -> None:
        def boom(dest: str, number: int, follow: object = None) -> NoReturn:
            raise ValueError("PR 9 is not open in open-prs.json")

        with mock.patch.object(orch_wake, "digest_facts", boom):
            code, out, err = self.run_cli(["refusal", "--digest", "/d", "--pr", "9", "-"], refusal("x", n=9))
        self.assertEqual((code, out), (2, ""))
        self.assertIn("not open", err)

    def test_bad_usage_is_exit_two_and_prints_nothing_on_stdout(self) -> None:
        facts_file = self.write(facts())
        for argv in (
            ["refusal", facts_file],  # no stderr argument
            ["next"],
            ["next", facts_file, "x"],
            ["merge", facts_file],
            ["refusal", "--digest", "/d", "-"],  # --digest without --pr
            ["refusal", "--pr", "7", "-"],  # --pr without --digest
            ["refusal", "--digest", "/d", "--pr", "x", "-"],
            ["refusal", "--digest", "/d", "--pr", "0", "-"],
            ["refusal", facts_file, "--digest", "/d", "--pr", "7", "-"],  # two fact sources
            ["refusal", "--digest", "/d", "--pr"],
            [],
        ):
            code, out, err = self.run_cli(argv)
            self.assertEqual((code, out), (2, ""), argv)
            self.assertIn("usage", err, argv)

    def test_unreadable_facts_are_a_usage_error(self) -> None:
        code, out, err = self.run_cli(["next", "/nonexistent/facts.json"])
        self.assertEqual((code, out), (2, ""))
        self.assertIn("facts", err)

    def test_facts_missing_a_key_are_a_usage_error_not_a_guess(self) -> None:
        data = facts()
        del data["head"]
        code, out, _ = self.run_cli(["next", self.write(data)])
        self.assertEqual((code, out), (2, ""))


if __name__ == "__main__":
    unittest.main()
