"""Tests for scripts/round_rows.py and the shared findings parser scripts/findings.py (M1-231).
Run: python3 -I scripts/test_round_rows.py
"""

import csv
import inspect
import io
import json
import random
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import agent_metrics  # noqa: E402  # justified: must follow the sys.path insert above
import findings  # noqa: E402  # justified: must follow the sys.path insert above
import round_rows  # noqa: E402  # justified: must follow the sys.path insert above
import spawn_msg  # noqa: E402  # justified: must follow the sys.path insert above

HEADER = "date,batch,pr,round,reviewer_session,base_sha,head_sha,blocker,major,minor,nit,disputed,withdrawn,deferred,verdict"
R0, R1, R2, R3 = "bbbbbbb", "1111111", "2222222", "3333333"


def finding(fid, severity="minor", status="open", title="Something wrong"):
    return {"id": fid, "severity": severity, "title": title, "status": status}


def comment(
    cid,
    rnd,
    rng,
    found=(),
    verdict="changes_requested",
    session="session_r1",
    day="2026-12-01",
    assoc="OWNER",
    prefix="",
    worker=True,
    created=True,
    role="reviewer",
):
    data = {"round": rnd, "reviewed_range": rng, "findings": list(found), "verdict": verdict}
    body = prefix + "\n```json\n" + json.dumps(data, indent=1) + "\n```\n"
    if worker:
        body += f"\nWORKER-RESULT\nstatus: done\nrole: {role}\n" + (f"session: {session}\n" if session else "") + "pr: 7\n"
    out = {"id": cid, "author_association": assoc, "body": body}
    if created:
        out["created_at"] = f"{day}T10:00:00Z"
    return out


def text_comment(cid, text, assoc="OWNER"):
    return {"id": cid, "author_association": assoc, "body": text, "created_at": "2026-12-01T10:00:00Z"}


def pr_json(body="Scope"):
    return {
        "number": 7,
        "title": "M1-9: nine",
        "body": body,
        "author_association": "OWNER",
        "head": {"ref": "m1/nine-9", "sha": "a" * 40},
        "base": {"ref": "main", "sha": "b" * 40},
    }


def three_rounds():
    """A three-round PR: round 1; round 2 by a reviewer and a second reviewer; round 3 a delta review. One deferral by a decision comment."""
    return [
        comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "major"), finding("R1-02", "minor"), finding("R1-03", "nit")], session="session_r1"),
        comment(12, 2, f"{R1}..{R2}", [finding("R1-01", "major", "fixed")], prefix="ROUND IN PROGRESS", session="session_x", day="2026-12-02"),
        comment(
            13,
            2,
            f"{R1}..{R2}",
            [finding("R1-01", "major", "fixed"), finding("R1-02", "minor"), finding("R1-03", "nit", "withdrawn"), finding("R2-01", "minor")],
            session="session_r2",
            day="2026-12-02",
        ),
        comment(14, 2, f"{R1}..{R2}", [finding("S2-01", "major")], session="session_s2", day="2026-12-02"),
        text_comment(15, "decision: defer R1-02 -> #52"),
        comment(
            16,
            3,
            f"{R2}..{R3}",
            [finding("R2-01", "minor", "fixed"), finding("S2-01", "major", "fixed"), finding("R1-02", "minor")],
            verdict="ready_nits_only",
            session="session_r3",
            day="2026-12-03",
        ),
    ]


ROWS_OF_THREE = (
    f"# metrics:round\n{HEADER}\n2026-12-01,M1-9,7,1,session_r1,{R0},{R1},0,1,1,1,0,1,1,changes_requested\n\n"
    f"# metrics:round\n{HEADER}\n2026-12-02,M1-9,7,2,session_r2,{R1},{R2},0,1,1,0,0,0,0,changes_requested\n\n"
    f"# metrics:round\n{HEADER}\n2026-12-03,M1-9,7,3,session_r3,{R2},{R3},0,0,0,0,0,0,0,ready_nits_only\n"
)
TABLE_OF_THREE = (
    "| Round | Range | Blocker | Major | Minor | Nit | Fixed | Deferred | Verdict |\n"
    "|---|---|---|---|---|---|---|---|---|\n"
    f"| 1 | {R0}..{R1} | 0 | 1 | 1 | 1 | 1 | R1-02 -> #52 | changes_requested |\n"
    f"| 2 | {R1}..{R2} | 0 | 1 | 1 | 0 | 2 | none | changes_requested |\n"
    f"| 3 | {R2}..{R3} | 0 | 0 | 0 | 0 | 0 | none | ready_nits_only |\n"
)


class Base(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)

    def save(self, comments, pr=None):
        (self.dir / "pr.json").write_text(json.dumps(pr or pr_json()), encoding="utf-8")
        (self.dir / "comments.json").write_text(json.dumps([list(comments)]), encoding="utf-8")

    def run_cli(self, comments, *extra):
        self.save(comments)
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = round_rows.main(["--offline", str(self.dir), *extra])
        return code, out.getvalue(), err.getvalue()

    def assert_refused(self, comments, *needles):
        code, out, err = self.run_cli(comments, "--batch", "M1-9")
        self.assertEqual((code, out), (1, ""), err)
        self.assertTrue(err.startswith("PROBLEM: "), err)
        for needle in needles:
            self.assertIn(needle, err)


class GoldenTest(Base):
    def test_three_round_pr_with_a_delta_review_and_a_second_reviewer(self):
        code, out, err = self.run_cli(three_rounds(), "--batch", "M1-9")
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(out, ROWS_OF_THREE)

    def test_the_rows_are_read_back_by_the_metrics_parser(self):
        _, out, _ = self.run_cli(three_rounds(), "--batch", "M1-9")
        rows, errors = agent_metrics.build([out], ["rows"])
        self.assertEqual(errors, [])
        self.assertEqual([(r["pr"], r["round"]) for r in rows], [("7", "1"), ("7", "2"), ("7", "3")])

    def test_table(self):
        code, out, err = self.run_cli(three_rounds(), "--table")
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(out, TABLE_OF_THREE)

    def test_a_round_with_no_findings_is_a_zero_row(self):
        _, out, _ = self.run_cli([comment(11, 1, f"{R0}..{R1}", [], verdict="ready_nits_only")], "--batch", "B")
        self.assertIn(f"2026-12-01,B,7,1,session_r1,{R0},{R1},0,0,0,0,0,0,0,ready_nits_only", out)

    def test_the_batch_defaults_to_an_empty_field(self):
        _, out, _ = self.run_cli([comment(11, 1, f"{R0}..{R1}", [])])
        self.assertIn(f"2026-12-01,,7,1,session_r1,{R0},{R1},", out)


class StatusTest(Base):
    def rows(self, comments):
        code, out, err = self.run_cli(comments, "--batch", "B")
        self.assertEqual((code, err), (0, ""))
        parsed, errors = agent_metrics.build([out], ["rows"])
        self.assertEqual(errors, [])
        return {int(r["round"]): r for r in parsed}

    def test_a_withdrawn_and_a_disputed_and_a_deferred_finding_count_under_their_own_round(self):
        later = comment(
            12,
            2,
            f"{R1}..{R2}",
            [finding("R1-01", "major", "withdrawn"), finding("R1-02", "minor", "disputed"), finding("R1-03", "nit", "deferred")],
            day="2026-12-02",
        )
        first = comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "major"), finding("R1-02"), finding("R1-03", "nit")])
        rows = self.rows([first, later])
        r1, r2 = rows[1], rows[2]
        self.assertEqual((r1["major"], r1["minor"], r1["nit"]), ("1", "1", "1"))
        self.assertEqual((r1["withdrawn"], r1["disputed"], r1["deferred"]), ("1", "1", "1"))
        self.assertEqual((r2["blocker"], r2["major"], r2["minor"], r2["nit"], r2["withdrawn"], r2["disputed"], r2["deferred"]), ("0",) * 7)

    def test_a_later_status_overrides_an_earlier_one(self):
        first = comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "major", "withdrawn")])
        later = comment(12, 2, f"{R1}..{R2}", [finding("R1-01", "major", "open")], day="2026-12-02")
        self.assertEqual(self.rows([first, later])[1]["withdrawn"], "0")

    def test_a_finding_open_in_the_json_but_linked_by_a_decision_comment_is_deferred(self):
        rows = self.rows([comment(11, 1, f"{R0}..{R1}", [finding("R1-01")]), text_comment(12, "decision: defer R1-01 -> #52")])
        self.assertEqual(rows[1]["deferred"], "1")

    def test_a_fixed_finding_with_a_stale_link_is_not_deferred(self):
        rows = self.rows([comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "minor", "fixed")]), text_comment(12, "defer R1-01 -> #52")])
        self.assertEqual(rows[1]["deferred"], "0")

    def test_the_blocker_is_counted(self):
        rows = self.rows([comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "blocker"), finding("R1-02", "blocker")])])
        self.assertEqual(rows[1]["blocker"], "2")

    def test_a_blocker_and_a_major_of_two_reviewers_in_one_round_are_one_row(self):
        rows = self.rows(
            [
                comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "blocker")], session="session_a"),
                comment(12, 1, f"{R0}..{R1}", [finding("S1-01", "major")], session="session_b"),
            ]
        )
        self.assertEqual(sorted(rows), [1])
        self.assertEqual((rows[1]["blocker"], rows[1]["major"], rows[1]["reviewer_session"]), ("1", "1", "session_a"))

    def test_changes_requested_wins_over_a_ready_verdict_of_the_same_round(self):
        rows = self.rows(
            [
                comment(11, 1, f"{R0}..{R1}", [], verdict="ready_nits_only"),
                comment(12, 1, f"{R0}..{R1}", [finding("S1-01", "major")], verdict="changes_requested", session="session_b"),
            ]
        )
        self.assertEqual(rows[1]["verdict"], "changes_requested")

    def test_a_design_review_round_is_counted(self):
        rows = self.rows([comment(11, 1, f"{R0}..{R1}", [finding("D1-01", "minor")])])
        self.assertEqual(rows[1]["minor"], "1")

    def test_a_missing_session_line_is_an_empty_field_never_a_guess(self):
        rows = self.rows([comment(11, 1, f"{R0}..{R1}", [], session="")])
        self.assertEqual(rows[1]["reviewer_session"], "")

    def test_a_session_line_outside_the_worker_result_block_is_not_read(self):
        rows = self.rows([comment(11, 1, f"{R0}..{R1}", [], worker=False, prefix="session: session_wrong\nWORKER-RESULT\nrole: reviewer\n")])
        self.assertEqual(rows[1]["reviewer_session"], "")


class UndecidedTest(Base):
    """#858 R1-02: a last round whose findings above nit are still open and undecided leaves disputed, withdrawn and deferred empty (6.2)."""

    def row(self, comments, rnd=1):
        code, out, err = self.run_cli(comments, "--batch", "B")
        self.assertEqual((code, err), (0, ""))
        parsed, errors = agent_metrics.build([out], ["rows"])
        self.assertEqual(errors, [])
        return {int(r["round"]): r for r in parsed}[rnd]

    def counts(self, row):
        return (row["disputed"], row["withdrawn"], row["deferred"])

    def test_an_open_major_in_the_last_round_leaves_the_three_counts_empty(self):
        r = self.row([comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "major")])])
        self.assertEqual(self.counts(r), ("", "", ""))
        self.assertEqual((r["major"], r["verdict"]), ("1", "changes_requested"))

    def test_a_withdrawn_finding_beside_an_open_one_is_still_not_counted_until_the_decision(self):
        r = self.row([comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "major", "withdrawn"), finding("R1-02")])])
        self.assertEqual(self.counts(r), ("", "", ""))

    def test_a_disputed_finding_above_nit_is_undecided_too(self):
        r = self.row([comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "minor", "disputed")])])
        self.assertEqual(self.counts(r), ("", "", ""))

    def test_only_an_open_nit_is_no_undecided_finding(self):
        r = self.row([comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "nit")], verdict="ready_nits_only")])
        self.assertEqual(self.counts(r), ("0", "0", "0"))

    def test_a_later_round_decides_the_earlier_one(self):
        first = comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "major")])
        later = comment(12, 2, f"{R1}..{R2}", [finding("R1-01", "major", "fixed")], day="2026-12-02", verdict="ready_nits_only")
        rows = {1: self.row([first, later], 1), 2: self.row([first, later], 2)}
        self.assertEqual(self.counts(rows[1]), ("0", "0", "0"))
        self.assertEqual(self.counts(rows[2]), ("0", "0", "0"))

    def test_a_deferral_decision_decides_the_round(self):
        r = self.row([comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "major")]), text_comment(12, "decision: defer R1-01 -> #52")])
        self.assertEqual(self.counts(r), ("0", "0", "1"))

    def test_a_last_round_with_every_finding_fixed_or_withdrawn_is_decided(self):
        r = self.row([comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "major", "fixed"), finding("R1-02", "minor", "withdrawn")])])
        self.assertEqual(self.counts(r), ("0", "1", "0"))

    def test_only_the_last_round_is_undecided_by_its_own_open_findings(self):
        first = comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "major")])
        later = comment(12, 2, f"{R1}..{R2}", [finding("R1-01", "major"), finding("R2-01", "minor")], day="2026-12-02")
        self.assertEqual(self.counts(self.row([first, later], 2)), ("", "", ""))
        self.assertEqual(self.counts(self.row([first, later], 1)), ("0", "0", "0"))

    def test_the_table_still_prints_the_round(self):
        code, out, err = self.run_cli([comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "major")])], "--table")
        self.assertEqual((code, err), (0, ""))
        self.assertIn(f"| 1 | {R0}..{R1} | 0 | 1 | 0 | 0 | 0 | none | changes_requested |", out)


class AcceptedTest(Base):
    """#858 R1-03: the owner's `accepted: all findings above nit deferred` comment sets the verdict of the round it follows to ready_deferred."""

    ACCEPTED = "accepted: all findings above nit deferred (#52)"

    def verdicts(self, comments):
        code, out, err = self.run_cli(comments, "--batch", "B")
        self.assertEqual((code, err), (0, ""))
        parsed, errors = agent_metrics.build([out], ["rows"])
        self.assertEqual(errors, [])
        return {int(r["round"]): r["verdict"] for r in parsed}

    def deferred_round(self):
        return [comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "minor")]), text_comment(12, "decision: defer R1-01 -> #52")]

    def test_the_accepted_comment_sets_ready_deferred(self):
        self.assertEqual(self.verdicts(self.deferred_round() + [text_comment(13, self.ACCEPTED)]), {1: "ready_deferred"})

    def test_without_the_accepted_comment_the_verdict_is_the_reviewers(self):
        self.assertEqual(self.verdicts(self.deferred_round()), {1: "changes_requested"})

    def test_the_accepted_comment_names_the_latest_round_before_it_only(self):
        second = comment(14, 2, f"{R1}..{R2}", [finding("R1-01", "minor")], day="2026-12-02")
        comments = [self.deferred_round()[0], text_comment(12, "decision: defer R1-01 -> #52"), second, text_comment(15, self.ACCEPTED)]
        self.assertEqual(self.verdicts(comments), {1: "changes_requested", 2: "ready_deferred"})

    def test_an_accepted_comment_before_the_round_is_no_decision_on_it(self):
        comments = [text_comment(10, self.ACCEPTED), comment(11, 1, f"{R0}..{R1}", [finding("R1-01", "minor")])]
        self.assertEqual(self.verdicts(comments), {1: "changes_requested"})

    def test_a_comment_of_a_non_owner_is_ignored(self):
        comments = self.deferred_round() + [text_comment(13, self.ACCEPTED, assoc="NONE")]
        self.assertEqual(self.verdicts(comments), {1: "changes_requested"})

    def test_another_accepted_text_is_not_ready_deferred(self):
        comments = self.deferred_round() + [text_comment(13, "accepted: nits recorded in the table")]
        self.assertEqual(self.verdicts(comments), {1: "changes_requested"})

    def test_the_accepted_line_may_open_a_comment_with_a_round_row_inside(self):
        comments = self.deferred_round() + [text_comment(13, self.ACCEPTED + f"\n\n# metrics:round\n{HEADER}\n")]
        self.assertEqual(self.verdicts(comments), {1: "ready_deferred"})

    def test_the_table_shows_ready_deferred(self):
        code, out, err = self.run_cli(self.deferred_round() + [text_comment(13, self.ACCEPTED)], "--table")
        self.assertEqual((code, err), (0, ""))
        self.assertIn("| 1 | " + f"{R0}..{R1}" + " | 0 | 0 | 1 | 0 | 0 | R1-01 -> #52 | ready_deferred |", out)


class PrimaryReviewerTest(Base):
    """M1-246: the row names the primary reviewer's comment (R ids, or role reviewer / recheck-reviewer), not the first-posted one."""

    def row(self, comments):
        code, out, err = self.run_cli(comments, "--batch", "B")
        self.assertEqual((code, err), (0, ""))
        return out.splitlines()[2].split(",")  # date,batch,pr,round,session,base,head,...

    def test_the_second_reviewer_posted_first_does_not_name_the_row(self):
        s = comment(11, 1, f"{R0}..{R1}", [finding("S1-01", "major")], session="session_s", day="2026-12-01", role="second-reviewer")
        r = comment(12, 1, f"{R0}..{R2}", [finding("R1-01")], session="session_r", day="2026-12-02")
        f = self.row([s, r])
        self.assertEqual((f[0], f[4], f[5], f[6]), ("2026-12-01", "session_r", R0, R2))

    def test_r_only(self):
        self.assertEqual(self.row([comment(11, 1, f"{R0}..{R1}", [finding("R1-01")], session="session_r")])[4], "session_r")

    def test_s_only_falls_back_to_the_first_comment(self):
        s = comment(11, 1, f"{R0}..{R1}", [finding("S1-01")], session="session_s", role="second-reviewer")
        s2 = comment(12, 1, f"{R0}..{R2}", [finding("S1-02")], session="session_t", role="second-reviewer")
        f = self.row([s, s2])
        self.assertEqual((f[4], f[6]), ("session_s", R1))

    def test_r_first_then_s(self):
        r = comment(11, 1, f"{R0}..{R1}", [finding("R1-01")], session="session_r")
        s = comment(12, 1, f"{R0}..{R1}", [finding("S1-01")], session="session_s", role="second-reviewer")
        self.assertEqual(self.row([r, s])[4], "session_r")

    def test_a_recheck_reviewer_without_findings_is_primary_by_role(self):
        s = comment(11, 1, f"{R1}..{R2}", [], session="session_s", role="second-reviewer", verdict="ready_nits_only")
        c = comment(12, 1, f"{R1}..{R2}", [], session="session_c", role="recheck-reviewer", verdict="ready_nits_only")
        self.assertEqual(self.row([s, c])[4], "session_c")

    def test_a_design_review_comment_is_never_primary(self):
        d = comment(11, 1, f"{R0}..{R1}", [finding("D1-01")], session="session_d", role="design-reviewer")
        r = comment(12, 1, f"{R0}..{R1}", [finding("R1-01")], session="session_r")
        self.assertEqual(self.row([d, r])[4], "session_r")
        self.assertEqual(self.row([d])[4], "session_d")  # only a design review: the first comment

    def test_carried_older_r_ids_do_not_make_a_second_reviewer_primary(self):
        s = comment(11, 2, f"{R1}..{R2}", [finding("R1-01", status="fixed"), finding("S2-01")], session="session_s", role="second-reviewer")
        r = comment(12, 2, f"{R1}..{R2}", [finding("R2-01")], session="session_r")
        self.assertEqual(self.row([s, r])[4], "session_r")

    # trace: M1-276
    def test_the_primary_reviewers_final_comment_of_the_round_names_the_row(self):  # #885
        old = comment(11, 1, f"{R0}..{R1}", [finding("R1-01")], session="session_a", day="2026-12-01")
        new = comment(12, 1, f"{R0}..{R2}", [finding("R1-01", status="fixed")], session="session_b", day="2026-12-02", verdict="ready_nits_only")
        f = self.row([old, new])
        self.assertEqual((f[0], f[4], f[6], f[-1]), ("2026-12-01", "session_b", R2, "ready_nits_only"))

    def test_an_id_the_final_comment_drops_is_still_counted(self):
        old = comment(11, 1, f"{R0}..{R1}", [finding("R1-01")])
        new = comment(12, 1, f"{R0}..{R2}", [], verdict="ready_nits_only")
        self.assertEqual(self.row([old, new])[9], "1")  # minor

    def test_a_second_or_design_reviewer_restating_r_ids_later_is_not_the_final_primary_comment(self):
        for role, own in (("second-reviewer", "S1-01"), ("design-reviewer", "D1-01")):
            with self.subTest(role=role):
                r = comment(11, 1, f"{R0}..{R1}", [finding("R1-01")], session="session_r", verdict="ready_nits_only")
                o = comment(12, 1, f"{R0}..{R2}", [finding("R1-01"), finding(own)], session="session_o", role=role)
                f = self.row([r, o])
                self.assertEqual((f[4], f[6], f[-1]), ("session_r", R1, "changes_requested"))  # its request still counts

    def test_with_no_reviewer_comment_the_one_that_carries_r_ids_names_the_row(self):  # R1-01 of #1275: the `or primary` fallback
        d = comment(11, 1, f"{R0}..{R1}", [finding("D1-01")], session="session_d", role="design-reviewer")
        s = comment(12, 1, f"{R0}..{R2}", [finding("R1-01")], session="session_s", role="second-reviewer")
        f = self.row([d, s])
        self.assertEqual((f[4], f[6]), ("session_s", R2))

    def test_a_recheck_of_a_later_round_does_not_name_an_earlier_round(self):
        r = comment(11, 1, f"{R0}..{R1}", [finding("R1-01")], session="session_r")
        s = comment(12, 1, f"{R0}..{R1}", [finding("S1-01")], session="session_s", role="second-reviewer")
        c = comment(13, 2, f"{R1}..{R2}", [finding("R1-01", status="fixed")], session="session_c", role="recheck-reviewer", verdict="ready_nits_only")
        self.assertEqual(self.row([r, s, c])[4], "session_r")

    def test_the_date_stays_the_first_comment_of_the_round(self):
        s = comment(11, 1, f"{R0}..{R1}", [finding("S1-01")], session="session_s", day="2026-12-01", role="second-reviewer")
        r = comment(12, 1, f"{R0}..{R1}", [finding("R1-01")], session="session_r", day="2026-12-04")
        self.assertEqual(self.row([s, r])[0], "2026-12-01")

    def test_a_bulleted_worker_result_block_is_read(self):
        """#918 round 1: the reviewer wrote `- session:` and `- role:` lines inside a fenced block; the row was empty."""
        c = comment(11, 1, f"{R0}..{R1}", [finding("R1-01")], worker=False)
        c["body"] += "\n```\nWORKER-RESULT\n- role: reviewer\n- pr: 7\n- session: session_bullet\n```\n"
        self.assertEqual(self.row([c])[4], "session_bullet")

    def test_a_bulleted_second_reviewer_posted_first_is_still_not_primary(self):
        s = comment(11, 1, f"{R0}..{R1}", [], worker=False, verdict="ready_nits_only")
        s["body"] += "\nWORKER-RESULT\n- role: second-reviewer\n- session: session_s\n"
        r = comment(12, 1, f"{R0}..{R1}", [], worker=False, verdict="ready_nits_only")
        r["body"] += "\nWORKER-RESULT\n- role: reviewer\n- session: session_r\n"
        self.assertEqual(self.row([s, r])[4], "session_r")

    def test_a_bullet_prefix_does_not_make_a_wrong_line_a_session(self):
        c = comment(11, 1, f"{R0}..{R1}", [], worker=False)
        c["body"] += "\nWORKER-RESULT\n- role: reviewer\n- summary: session: session_x\n- session: =cmd\n"
        self.assertEqual(self.row([c])[4], "")

    def test_a_comment_with_no_readable_role_is_no_round_even_with_r_ids(self):  # M1-251, #937 M2
        s = comment(11, 1, f"{R0}..{R1}", [finding("S1-01")], session="session_s", role="second-reviewer")
        r = comment(12, 1, f"{R0}..{R1}", [finding("R1-01")], worker=False)
        r["body"] += "\nWORKER-RESULT\nsession: session_r\n"
        self.assertEqual(self.row([s, r])[4], "session_s")
        for role in ("implementer", "approver"):
            q = comment(13, 1, f"{R0}..{R1}", [finding("R1-02")], session="session_q", role=role)
            self.assertEqual(self.row([s, q])[4], "session_s", role)

    def test_a_second_reviewer_whose_role_says_reviewer_is_not_primary_by_role(self):
        s = comment(11, 1, f"{R0}..{R1}", [finding("S1-01")], session="session_s", role="reviewer")
        r = comment(12, 1, f"{R0}..{R1}", [finding("R1-01")], session="session_r")
        self.assertEqual(self.row([s, r])[4], "session_r")
        d = comment(13, 2, f"{R1}..{R2}", [finding("D2-01")], session="session_d", role="reviewer")
        r2 = comment(14, 2, f"{R1}..{R2}", [finding("R2-01")], session="session_r2")
        self.assertEqual(self.row([d, r2])[4], "session_r2")

    def test_a_role_line_with_trailing_fields_still_reads_the_role(self):
        """#915 round 3: `role: recheck-reviewer; task: M1-244; pr: #915`."""
        s = comment(11, 1, f"{R1}..{R2}", [], session="session_s", role="second-reviewer", verdict="ready_nits_only")
        c = comment(12, 1, f"{R1}..{R2}", [], session="session_c", role="recheck-reviewer; task: M1-244; pr: #915", verdict="ready_nits_only")
        self.assertEqual(self.row([s, c])[4], "session_c")
        x = comment(13, 2, f"{R1}..{R2}", [], session="session_x", role="reviewerish; task: x", verdict="ready_nits_only")
        y = comment(14, 2, f"{R1}..{R2}", [], session="session_y", role="reviewer", verdict="ready_nits_only")
        self.assertEqual(self.row([x, y])[4], "session_y")


class SkipTest(Base):
    def test_a_round_in_progress_is_skipped_even_when_malformed(self):
        broken = {
            "id": 20,
            "author_association": "OWNER",
            "created_at": "2026-12-01T10:00:00Z",
            "body": 'ROUND IN PROGRESS\n```json\n{"round": 2, "findings": [\n```\n',
        }
        code, out, err = self.run_cli([comment(11, 1, f"{R0}..{R1}", []), broken], "--batch", "B")
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(out.count("# metrics:round"), 1)

    def test_a_round_in_progress_with_a_good_block_gives_no_row(self):
        self.assert_refused([comment(11, 1, f"{R0}..{R1}", [], prefix="ROUND IN PROGRESS")], "no findings")

    def test_a_non_owner_comment_is_ignored_even_when_malformed(self):
        broken = {"id": 20, "author_association": "COLLABORATOR", "created_at": "2026-12-01T10:00:00Z", "body": '```json\n{"round": 2, "findings": [\n```\n'}
        stranger = comment(21, 9, f"{R0}..{R1}", [finding("R9-01")], assoc="COLLABORATOR")
        code, out, _ = self.run_cli([comment(11, 1, f"{R0}..{R1}", []), broken, stranger], "--batch", "B")
        self.assertEqual(code, 0)
        self.assertEqual(out.count("# metrics:round"), 1)

    def test_a_json_block_that_is_not_a_findings_block_is_ignored(self):
        state = text_comment(20, '```json\n{"inbox_since": "2026-12-01", "sessions": []}\n```\n')
        unrelated = text_comment(21, "```json\n{not json at all\n```\n")
        code, out, _ = self.run_cli([comment(11, 1, f"{R0}..{R1}", []), state, unrelated], "--batch", "B")
        self.assertEqual(code, 0)
        self.assertEqual(out.count("# metrics:round"), 1)

    def test_no_findings_block_at_all_is_an_error_not_an_empty_answer(self):
        self.assert_refused([text_comment(20, "just prose")], "no findings")
        self.assert_refused([], "no findings")


class MalformedTest(Base):
    def broken(self, cid, body):
        return {"id": cid, "author_association": "OWNER", "created_at": "2026-12-01T10:00:00Z", "body": body}

    def test_invalid_json_names_the_comment_and_gives_no_row(self):
        good = comment(11, 1, f"{R0}..{R1}", [])
        self.assert_refused([good, self.broken(22, '```json\n{"round": 2, "findings": [\n```\n')], "comment 22", "not valid JSON")

    def test_a_round_that_is_not_a_whole_number(self):
        for value in ('"1"', "1.5", "true", "null", "0", "-1"):
            body = f'```json\n{{"round": {value}, "reviewed_range": "{R0}..{R1}", "findings": [], "verdict": "changes_requested"}}\n```\n'
            self.assert_refused([self.broken(23, body)], "comment 23", "round")

    def test_a_block_without_a_round_but_with_findings_is_malformed(self):
        body = f'```json\n{{"reviewed_range": "{R0}..{R1}", "findings": [], "verdict": "changes_requested"}}\n```\n'
        self.assert_refused([self.broken(24, body)], "comment 24", "round")

    def test_findings_that_is_not_a_list_or_is_missing(self):
        for fields in ('"findings": {}', '"findings": "none"', '"findings": null', '"x": 1'):
            body = f'```json\n{{"round": 1, "reviewed_range": "{R0}..{R1}", {fields}, "verdict": "changes_requested"}}\n```\n'
            self.assert_refused([self.broken(25, body)], "comment 25", "findings")

    def test_a_finding_that_is_not_well_formed(self):
        bad = [
            {"severity": "minor", "status": "open"},
            {"id": "X1-01", "severity": "minor", "status": "open"},
            {"id": "R1-01", "severity": "critical", "status": "open"},
            {"id": "R1-01", "status": "open"},
            {"id": "R1-01", "severity": "minor", "status": "done"},
            {"id": "R1-01", "severity": "minor"},
            "R1-01",
        ]
        for item in bad:
            self.assert_refused([comment(26, 1, f"{R0}..{R1}", [item])], "comment 26", "finding")

    def test_a_bad_reviewed_range(self):
        for rng in ("", f"{R0}", f"{R0}...{R1}", f"..{R1}", f"{R0}..", "xyz..abc", f"{R0}..{R1[:5]}", 12):
            self.assert_refused([comment(27, 1, rng, [])], "comment 27", "reviewed_range")

    def test_a_missing_verdict(self):
        body = f'```json\n{{"round": 1, "reviewed_range": "{R0}..{R1}", "findings": []}}\n```\n'
        self.assert_refused([self.broken(28, body)], "comment 28", "verdict")

    def test_a_missing_creation_date_is_not_guessed(self):
        self.assert_refused([comment(29, 1, f"{R0}..{R1}", [], created=False)], "comment 29", "created_at")

    def test_a_session_value_that_is_not_a_session_id_is_an_empty_field_never_written(self):
        for value in ("=cmd|calc", "this session", "+1"):
            code, out, err = self.run_cli([comment(30, 1, f"{R0}..{R1}", [], session=value)], "--batch", "M1-9")
            self.assertEqual((code, err), (0, ""), value)
            self.assertIn("2026-12-01,M1-9,7,1,," + R0, out)
            self.assertNotIn("cmd", out)
            self.assertNotIn("session", out.splitlines()[2])

    def test_one_bad_comment_among_good_rounds_still_gives_no_rows(self):
        self.assert_refused([comment(11, 1, f"{R0}..{R1}", []), comment(12, 2, f"{R1}..{R2}", [{"id": "R2-01"}])], "comment 12")


class ParserTest(unittest.TestCase):
    def test_the_lenient_parser_still_skips_what_the_strict_one_refuses(self):
        bad = {"id": 5, "author_association": "OWNER", "body": '```json\n{"round": 2, "findings": [\n```\n'}
        self.assertEqual(findings.rounds([bad]), [])
        with self.assertRaises(findings.FindingsError) as caught:
            findings.rounds([bad], strict=True)
        self.assertIn("comment 5", str(caught.exception))

    def test_rounds_are_sorted_and_keep_comment_order_within_a_round(self):
        got = findings.rounds(
            [
                comment(2, 2, f"{R1}..{R2}", []),
                comment(3, 1, f"{R0}..{R1}", [finding("R1-01")]),
                comment(4, 2, f"{R1}..{R2}", [finding("S2-01")], session="session_s"),
            ],
            strict=True,
        )
        self.assertEqual([(r.round, r.cid) for r in got], [(1, 3), (2, 2), (2, 4)])
        self.assertEqual((got[0].base, got[0].head, got[0].session, got[0].created_at), (R0, R1, "session_r1", "2026-12-01"))

    def test_latest_findings_lets_a_later_round_override(self):
        got = findings.rounds([comment(1, 1, f"{R0}..{R1}", [finding("R1-01")]), comment(2, 2, f"{R1}..{R2}", [finding("R1-01", status="fixed")])], strict=True)
        self.assertEqual(findings.latest_findings(got)["R1-01"]["status"], "fixed")

    def test_deferral_links_come_from_owner_decision_comments_and_the_pr_body_section(self):
        pr = {"author_association": "OWNER", "body": "Text\n\n### Deferred follow-ups\n- R2-01 minor -> #60 (target M1)\n\n### Next\n"}
        comments = [text_comment(1, "decision: defer R1-01 -> #52"), text_comment(2, "defer R1-09 -> #99", assoc="COLLABORATOR")]
        self.assertEqual(findings.deferral_links(pr, comments), {"R1-01": "52", "R2-01": "60"})

    def test_spawn_msg_reads_the_shared_module_and_keeps_no_parser_of_its_own(self):
        source = inspect.getsource(spawn_msg)
        for name in ("JSON_BLOCK_RE =", "DEFER_RE =", "DEFERRED_SECTION_RE =", "RANGE_HEAD_RE =", "def rounds(", "def latest_findings("):
            self.assertNotIn(name, source)
        self.assertIs(spawn_msg.findings, findings)


class PropertyTest(Base):
    def test_random_prs_give_rows_the_metrics_parser_accepts_and_counts_that_add_up(self):
        rng = random.Random(231)
        severities, statuses = ("blocker", "major", "minor", "nit"), ("open", "fixed", "disputed", "withdrawn", "deferred")
        for case in range(60):
            rounds = rng.randint(1, 5)
            comments, own = [], {}
            for n in range(1, rounds + 1):
                found = []
                for k in range(1, rng.randint(0, 4) + 1):
                    fid = f"{rng.choice('RS')}{n}-{k:02d}"
                    found.append(finding(fid, rng.choice(severities), rng.choice(statuses)))
                    own.setdefault(n, []).append(fid)
                carried = [finding(f, rng.choice(severities), rng.choice(statuses)) for ids in own.values() for f in ids if rng.random() < 0.3]
                comments.append(
                    comment(
                        100 + n,
                        n,
                        f"{n:07x}..{n + 1:07x}",
                        found + [c for c in carried if c["id"] not in {f["id"] for f in found}],
                        session=f"session_{n}",
                        day=f"2026-12-{n:02d}",
                    )
                )
            code, out, err = self.run_cli(comments, "--batch", f"c{case}")
            self.assertEqual((code, err), (0, ""), case)
            parsed, errors = agent_metrics.build([out], ["rows"])
            self.assertEqual(errors, [], case)
            self.assertEqual(sorted(int(r["round"]) for r in parsed), list(range(1, rounds + 1)), case)
            for r in parsed:
                n = int(r["round"])
                self.assertEqual(sum(int(r[k]) for k in severities), len(own.get(n, [])), (case, n))
                counts = (r["disputed"], r["withdrawn"], r["deferred"])
                if n < rounds:
                    self.assertNotIn("", counts, (case, n))  # only the last round can be undecided (#858)
                elif "" in counts:
                    self.assertEqual(counts, ("", "", ""), (case, n))  # all three empty, never one of them
                    continue
                self.assertLessEqual(sum(int(c) for c in counts), len(own.get(n, [])), (case, n))
            code, table, _ = self.run_cli(comments, "--table")
            self.assertEqual(len(table.splitlines()), 2 + rounds, case)
            self.assertTrue(all(line.startswith("|") and line.endswith("|") for line in table.splitlines()), case)


class OneRoundTest(Base):
    def test_round_prints_only_that_round(self):
        _, out, _ = self.run_cli(three_rounds(), "--batch", "M1-9", "--round", "2")
        self.assertEqual(out, "# metrics:round\n" + HEADER + "\n2026-12-02,M1-9,7,2,session_r2," + R1 + "," + R2 + ",0,1,1,0,0,0,0,changes_requested\n")

    def test_two_sweeps_of_one_pr_are_accepted_together_by_the_metrics_parser(self):
        texts = [self.run_cli(three_rounds(), "--batch", "M1-9", "--round", str(n))[1] for n in (1, 2, 3)]
        _, problems = agent_metrics.build(texts, ["a", "b", "c"])
        self.assertEqual(problems, [])
        # M1-289: the same row saved from two issues counts once; the same round with other figures is still a duplicate
        self.assertEqual(agent_metrics.build([texts[0], texts[0]], ["a", "b"])[1], [])
        self.assertTrue(agent_metrics.build([ROWS_OF_THREE, texts[0].replace("session_r1", "session_x")], ["a", "b"])[1])

    def test_a_round_that_does_not_exist_is_a_problem(self):
        code, out, err = self.run_cli(three_rounds(), "--round", "9")
        self.assertEqual((code, out), (1, ""))
        self.assertIn("round 9", err)


class CliTest(Base):
    def test_exactly_one_of_pr_and_offline(self):
        for argv in ([], ["--pr", "7", "--offline", str(self.dir)]):
            out, err = io.StringIO(), io.StringIO()
            with redirect_stdout(out), redirect_stderr(err), self.assertRaises(SystemExit) as caught:
                round_rows.main(argv)
            self.assertEqual(caught.exception.code, 2)
            self.assertEqual(out.getvalue(), "")

    def test_a_missing_or_empty_or_non_list_comments_file_is_a_problem(self):
        (self.dir / "pr.json").write_text(json.dumps(pr_json()), encoding="utf-8")
        for text in (None, "", "{}", "not json"):
            if text is None:
                (self.dir / "comments.json").unlink(missing_ok=True)
            else:
                (self.dir / "comments.json").write_text(text, encoding="utf-8")
            out, err = io.StringIO(), io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = round_rows.main(["--offline", str(self.dir)])
            self.assertEqual((code, out.getvalue()), (1, ""))
            self.assertIn("comments.json", err.getvalue())

    def test_a_batch_the_metrics_parser_refuses_is_not_written(self):
        code, out, err = self.run_cli(three_rounds(), "--batch", "=1+1")
        self.assertEqual((code, out), (1, ""))
        self.assertIn("PROBLEM", err)

    def test_the_output_is_csv_the_stdlib_reads_back_to_the_header_width(self):
        _, out, _ = self.run_cli(three_rounds(), "--batch", "M1-9")
        for line in out.splitlines():
            if line and not line.startswith("#"):
                self.assertEqual(len(next(csv.reader([line]))), len(HEADER.split(",")))


if __name__ == "__main__":
    unittest.main()
