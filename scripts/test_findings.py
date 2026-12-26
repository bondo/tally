"""Tests for the shared findings parser scripts/findings.py (M1-231 part A).
Run: python3 -I scripts/test_findings.py
"""

import inspect
import json
import random
import sys
import unittest
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import findings  # noqa: E402  # justified: must follow the sys.path insert above
import round_rows  # noqa: E402  # justified: must follow the sys.path insert above
import spawn_msg  # noqa: E402  # justified: must follow the sys.path insert above

R0, R1, R2 = "bbbbbbb", "1111111", "2222222"


def finding(fid: str, severity: str = "minor", status: str = "open", title: str = "Something wrong") -> dict[str, str]:
    return {"id": fid, "severity": severity, "title": title, "status": status}


def comment(
    cid: int,
    rnd: int,
    rng: str,
    found: tuple[object, ...] | list[object] = (),
    verdict: str = "changes_requested",
    session: str = "session_r1",
    prefix: str = "",
    assoc: str = "OWNER",
    created: bool = True,
    worker: bool = True,
    role: str = "reviewer",
) -> dict[str, Any]:
    data = {"round": rnd, "reviewed_range": rng, "findings": list(found), "verdict": verdict}
    body = prefix + "\n```json\n" + json.dumps(data, indent=1) + "\n```\n"
    if worker:
        body += f"\nWORKER-RESULT\nstatus: done\nrole: {role}\n" + (f"session: {session}\n" if session else "") + "pr: 7\n"
    out: dict[str, Any] = {"id": cid, "author_association": assoc, "body": body}
    if created:
        out["created_at"] = "2026-12-01T10:00:00Z"
    return out


def text_comment(cid: int, text: str, assoc: str = "OWNER") -> dict[str, Any]:
    return {"id": cid, "author_association": assoc, "body": text, "created_at": "2026-12-01T10:00:00Z"}


def raw(cid: int, body: str) -> dict[str, Any]:
    return {"id": cid, "author_association": "OWNER", "created_at": "2026-12-01T10:00:00Z", "body": body}


class StrictTest(unittest.TestCase):
    def refused(self, comments: list[dict[str, Any]], *needles: str) -> None:
        with self.assertRaises(findings.FindingsError) as caught:
            findings.rounds(comments, strict=True)
        for needle in needles:
            self.assertIn(needle, str(caught.exception))

    def test_a_good_round_keeps_every_field(self) -> None:
        got = findings.rounds([comment(3, 1, f"{R0}..{R1}", [finding("R1-01")])], strict=True)
        self.assertEqual(
            [(r.round, r.cid, r.base, r.head, r.session, r.created_at, r.verdict) for r in got],
            [(1, 3, R0, R1, "session_r1", "2026-12-01", "changes_requested")],
        )

    def test_malformed_findings_blocks_are_refused_naming_the_comment_and_the_field(self) -> None:
        def block(**over: object) -> dict[str, Any]:
            data = {"round": 1, "reviewed_range": f"{R0}..{R1}", "findings": [], "verdict": "x", **over}
            return raw(23, "```json\n" + json.dumps({k: v for k, v in data.items() if v is not ...}) + "\n```\n")

        cases = [("round", block(round=v)) for v in ("1", 1.5, True, None, 0, -1, ...)]
        not_lists: tuple[object, ...] = ({}, "none", None, ...)
        cases += [("findings", block(findings=v)) for v in not_lists]
        entries: tuple[object, ...] = (
            {"severity": "minor", "status": "open"},
            {"id": "X1-01", "severity": "minor", "status": "open"},
            {"id": "R1-01", "severity": "critical", "status": "open"},
            {"id": "R1-01", "status": "open"},
            {"id": "R1-01", "severity": "minor", "status": "done"},
            {"id": "R1-01", "severity": "minor"},
            "R1-01",
        )
        cases += [("finding", block(findings=[v])) for v in entries]
        cases += [("reviewed_range", block(reviewed_range=v)) for v in ("", R0, f"{R0}...{R1}", f"..{R1}", f"{R0}..", "xyz..abc", f"{R0}..{R1[:5]}", 12, ...)]
        cases += [("verdict", block(verdict=v)) for v in ("  ", None, ...)]
        for field, bad in cases:
            self.refused([bad], "comment 23", field)

    def test_invalid_json_in_a_findings_block_names_the_comment(self) -> None:
        self.refused([raw(22, '```json\n{"round": 2, "findings": [\n```\n')], "comment 22", "not valid JSON")

    def test_a_missing_or_malformed_creation_date_is_not_guessed(self) -> None:
        bad = comment(29, 1, f"{R0}..{R1}", [])
        for value in (None, "yesterday"):
            bad.pop("created_at", None) if value is None else bad.update(created_at=value)
            self.refused([bad], "comment 29", "created_at")

    def test_a_session_value_that_is_not_a_session_id_is_an_empty_session(self) -> None:
        for value in ("=cmd|calc", "this session"):
            self.assertEqual(findings.rounds([comment(30, 1, f"{R0}..{R1}", [], session=value)], strict=True)[0].session, "", value)

    def test_one_bad_comment_among_good_rounds_refuses_all(self) -> None:
        self.refused([comment(11, 1, f"{R0}..{R1}", []), comment(12, 2, f"{R1}..{R2}", [{"id": "R2-01"}])], "comment 12")


class SkipTest(unittest.TestCase):
    def test_a_round_in_progress_is_skipped_in_both_modes_even_when_malformed(self) -> None:
        broken = raw(20, 'ROUND IN PROGRESS\n```json\n{"round": 2, "findings": [\n```\n')
        for strict in (False, True):
            got = findings.rounds([comment(11, 1, f"{R0}..{R1}", []), broken, comment(12, 2, f"{R1}..{R2}", [], prefix="ROUND IN PROGRESS")], strict=strict)
            self.assertEqual([r.round for r in got], [1])

    def test_a_non_owner_comment_is_ignored_even_when_malformed(self) -> None:
        broken = {"id": 20, "author_association": "COLLABORATOR", "created_at": "2026-12-01T10:00:00Z", "body": '```json\n{"round": 2, "findings": [\n```\n'}
        stranger = comment(21, 9, f"{R0}..{R1}", [finding("R9-01")], assoc="COLLABORATOR")
        self.assertEqual([r.round for r in findings.rounds([comment(11, 1, f"{R0}..{R1}", []), broken, stranger], strict=True)], [1])

    def test_a_json_block_that_is_not_a_findings_block_is_ignored(self) -> None:
        state = text_comment(20, '```json\n{"inbox_since": "2026-12-01", "sessions": []}\n```\n')
        unrelated = text_comment(21, "```json\n{not json at all\n```\n")
        self.assertEqual([r.round for r in findings.rounds([comment(11, 1, f"{R0}..{R1}", []), state, unrelated], strict=True)], [1])

    def test_no_findings_block_gives_no_rounds(self) -> None:
        self.assertEqual(findings.rounds([text_comment(20, "just prose")], strict=True), [])
        self.assertEqual(findings.rounds([]), [])

    def test_a_session_line_outside_the_worker_result_is_not_read(self) -> None:
        got = findings.rounds([comment(11, 1, f"{R0}..{R1}", [], worker=False, prefix="session: session_wrong\nWORKER-RESULT\nrole: reviewer\n")], strict=True)
        self.assertEqual(got[0].session, "")

    def test_a_missing_session_line_is_an_empty_field_never_a_guess(self) -> None:
        self.assertEqual(findings.rounds([comment(11, 1, f"{R0}..{R1}", [], session="")], strict=True)[0].session, "")


class RoundAuthorshipTest(unittest.TestCase):
    """M1-251 (#937 M2, m1): a round block counts only from a comment whose WORKER-RESULT role is a reviewer role."""

    RNG = f"{R0}..{R1}"

    def both(self, comments: list[dict[str, Any]]) -> tuple[list[findings.Round], list[findings.Round]]:
        return findings.rounds(comments), findings.rounds(comments, strict=True)

    def test_the_three_reviewer_roles_count(self) -> None:
        for role in ("reviewer", "recheck-reviewer", "second-reviewer", "design-reviewer"):
            for got in self.both([comment(1, 1, self.RNG, [finding("R1-01")], role=role)]):
                self.assertEqual([(r.round, r.role) for r in got], [(1, role)], role)

    def test_other_roles_never_count(self) -> None:
        for role in ("implementer", "approver", "orchestrator", "reviewers", "reviewer-x", "design", ""):
            for got in self.both([comment(1, 1, self.RNG, [finding("R1-01")], role=role)]):
                self.assertEqual(got, [], role)

    def test_a_block_with_no_worker_result_never_counts(self) -> None:
        for got in self.both([comment(1, 1, self.RNG, [], worker=False)]):
            self.assertEqual(got, [])

    def test_a_quoted_worker_result_or_block_never_counts(self) -> None:
        quoted = "> WORKER-RESULT\n> role: reviewer\n> session: session_q\n"
        for got in self.both([comment(1, 1, self.RNG, [], worker=False, prefix=quoted)]):
            self.assertEqual(got, [])
        c = comment(2, 1, self.RNG, [finding("R1-01")], role="implementer")
        c["body"] = "Replying to this review:\n\n" + "".join("> " + ln + "\n" for ln in c["body"].splitlines()) + "\nWORKER-RESULT\nrole: implementer\n"
        for got in self.both([c]):
            self.assertEqual(got, [])

    def test_an_implementer_comment_that_pastes_a_reviewer_result_line_after_its_own_never_counts(self) -> None:
        c = comment(1, 1, self.RNG, [finding("R1-01")], role="implementer")
        c["body"] += "\nWORKER-RESULT\nrole: reviewer\n"
        for got in self.both([c]):
            self.assertEqual(got, [])

    def test_a_malformed_block_from_a_non_reviewer_is_not_an_error(self) -> None:
        c = raw(5, '```json\n{"round": 2, "findings": [\n```\n\nWORKER-RESULT\nrole: implementer\n')
        self.assertEqual(findings.rounds([c], strict=True), [])
        c = raw(6, '```json\n{"round": 2, "findings": [\n```\n\nWORKER-RESULT\nrole: reviewer\n')
        with self.assertRaises(findings.FindingsError):
            findings.rounds([c], strict=True)

    def test_an_implementer_round_does_not_displace_the_reviewers(self) -> None:
        real = comment(1, 1, self.RNG, [finding("R1-01")])
        fake = comment(2, 1, f"{R1}..{R2}", [finding("R1-01", status="fixed")], role="implementer")
        for got in self.both([real, fake]):
            self.assertEqual([r.cid for r in got], [1])
            self.assertEqual(findings.latest_findings(got)["R1-01"]["status"], "open")


class PrimaryTest(unittest.TestCase):
    def test_is_primary_is_decided_by_ids_then_role_and_lives_in_findings(self) -> None:  # R1-03 of #943
        def entry(ids: list[str], role: str) -> findings.Round:
            return findings.rounds([comment(1, 1, f"{R0}..{R1}", [finding(i) for i in ids], role=role)], strict=True)[0]

        self.assertTrue(findings.is_primary(entry(["R1-01"], "second-reviewer"), 1))
        self.assertTrue(findings.is_primary(entry([], "recheck-reviewer"), 1))
        self.assertFalse(findings.is_primary(entry(["S1-01"], "reviewer"), 1))
        self.assertFalse(findings.is_primary(entry(["D1-01"], "reviewer"), 1))
        self.assertFalse(findings.is_primary(entry([], "second-reviewer"), 1))
        self.assertFalse(findings.is_primary(entry([], "design-reviewer"), 1))
        for name in ("is_primary", "round_of"):
            self.assertNotIn(f"def {name}(", inspect.getsource(round_rows))


class ResultParserTest(unittest.TestCase):
    def test_result_fields_reads_the_first_block_only_with_bullets_and_trailing_fields(self) -> None:
        body = "x\nWORKER-RESULT\n- status: done\n- role: recheck-reviewer; task: M1-1\nsession: session_a\nsession: session_b\n"
        got = findings.result_fields(body)
        self.assertEqual((got["status"], got["role"], got["session"]), ("done", "recheck-reviewer", "session_a"))
        self.assertEqual(findings.result_fields("> WORKER-RESULT\nrole: reviewer\n"), {})
        self.assertEqual(findings.result_fields("role: reviewer\n"), {})

    def test_a_value_that_is_no_session_id_is_empty(self) -> None:
        for bad in ("=cmd", "a b", "x" * 101, ""):
            self.assertEqual(findings.result_fields(f"WORKER-RESULT\nsession: {bad}\n").get("session", ""), "", bad)

    def test_one_parser_and_one_session_regex(self) -> None:
        import orch_wake
        import review_block

        self.assertIs(spawn_msg.SESSION_RE, findings.SESSION_RE)
        self.assertNotIn("RESULT_FIELDS", inspect.getsource(orch_wake))
        self.assertNotIn("WORKER_RESULT_RE", inspect.getsource(orch_wake))
        self.assertNotIn("WORKER-RESULT[ \\t]*$.*?", inspect.getsource(review_block))


class ParserTest(unittest.TestCase):
    def test_the_lenient_parser_still_skips_what_the_strict_one_refuses(self) -> None:
        bad = {"id": 5, "author_association": "OWNER", "body": '```json\n{"round": 2, "findings": [\n```\n'}
        self.assertEqual(findings.rounds([bad]), [])
        with self.assertRaises(findings.FindingsError) as caught:
            findings.rounds([bad], strict=True)
        self.assertIn("comment 5", str(caught.exception))

    def test_lenient_keeps_a_block_without_a_readable_range_and_a_bad_session_as_empty(self) -> None:
        got = findings.rounds([comment(1, 1, "zz", [finding("R1-01"), "junk"], session="=x")])
        self.assertEqual((got[0].head, got[0].session, [f["id"] for f in got[0].findings]), (None, "", ["R1-01"]))

    def test_rounds_are_sorted_and_keep_comment_order_within_a_round(self) -> None:
        got = findings.rounds(
            [
                comment(2, 2, f"{R1}..{R2}", []),
                comment(3, 1, f"{R0}..{R1}", [finding("R1-01")]),
                comment(4, 2, f"{R1}..{R2}", [finding("S2-01")], session="session_s"),
            ],
            strict=True,
        )
        self.assertEqual([(r.round, r.cid) for r in got], [(1, 3), (2, 2), (2, 4)])

    def test_latest_findings_lets_a_later_round_override(self) -> None:
        got = findings.rounds([comment(1, 1, f"{R0}..{R1}", [finding("R1-01")]), comment(2, 2, f"{R1}..{R2}", [finding("R1-01", status="fixed")])], strict=True)
        self.assertEqual(findings.latest_findings(got)["R1-01"]["status"], "fixed")

    def test_deferral_links_come_from_owner_decision_comments_and_the_pr_body_section(self) -> None:
        pr = {"author_association": "OWNER", "body": "Text\n\n### Deferred follow-ups\n- R2-01 minor -> #60 (target M1)\n\n### Next\n- R3-01 -> #1\n"}
        comments = [text_comment(1, "decision: defer R1-01 -> #52"), text_comment(2, "defer R1-09 -> #99", assoc="COLLABORATOR")]
        self.assertEqual(findings.deferral_links(pr, comments), {"R1-01": "52", "R2-01": "60"})
        self.assertEqual(findings.deferral_links({**pr, "author_association": "COLLABORATOR"}, []), {})

    def test_a_deferrals_of_header_scopes_the_lines_below_it_to_that_pr(self) -> None:  # #917, R1-03 of #1103: the header defer.py prints
        text = "decision: deferrals of #7\ndecision: defer R1-01 -> #51, owner-ok label: no\n\ndecision: deferrals of #8\ndefer R1-01 -> #60\n"
        for number, expected in ((7, {"R1-01": "51"}), (8, {"R1-01": "60"}), (9, {}), (70, {}), (None, {"R1-01": "60"})):
            self.assertEqual(findings.deferral_links({}, [text_comment(1, text)], number=number), expected, number)

    def test_text_before_the_first_header_and_text_without_one_is_every_prs(self) -> None:
        self.assertEqual(
            findings.deferral_links({}, [text_comment(1, "defer R1-01 -> #51\ndecision: deferrals of #8\ndefer R1-02 -> #60")], number=7), {"R1-01": "51"}
        )
        self.assertEqual(findings.deferral_links({}, [text_comment(1, "decision: defer R1-01 -> #51")], number=7), {"R1-01": "51"})

    def test_is_deferred_counts_a_link_unless_the_finding_is_closed(self) -> None:
        links = {"R1-01": "52"}
        for status, expected in (("deferred", True), ("open", True), ("fixed", False), ("withdrawn", False), ("disputed", False)):
            self.assertIs(findings.is_deferred({"status": status}, "R1-01", links), expected, status)
        self.assertFalse(findings.is_deferred({"status": "open"}, "R1-02", links))

    def test_spawn_msg_reads_the_shared_module_and_keeps_no_parser_of_its_own(self) -> None:
        source = inspect.getsource(spawn_msg)
        for name in ("JSON_BLOCK_RE =", "DEFER_RE =", "DEFERRED_SECTION_RE =", "RANGE_HEAD_RE =", "def rounds(", "def latest_findings(", "def read_json("):
            self.assertNotIn(name, source)
        self.assertIs(vars(spawn_msg)["findings"], findings)

    def test_random_rounds_sort_and_the_latest_status_wins(self) -> None:
        rng = random.Random(231)
        for case in range(40):
            order = list(range(1, rng.randint(2, 6)))
            rng.shuffle(order)
            statuses = {n: rng.choice(findings.STATUSES) for n in order}
            comments = [comment(100 + n, n, f"{n:07x}..{n + 1:07x}", [finding("R1-01", status=statuses[n])]) for n in order]
            got = findings.rounds(comments, strict=True)
            self.assertEqual([r.round for r in got], sorted(order), case)
            self.assertEqual(findings.latest_findings(got)["R1-01"]["status"], statuses[max(order)], case)


class ClosingFenceTest(unittest.TestCase):  # #898 (owner decision 7688560645): #890 R1, comment 7683327548, closed its block `}```
    DATA = {"round": 1, "reviewed_range": f"{R0}..{R1}", "findings": [finding("R1-01", title="a ```json block``` in a title")], "verdict": "changes_requested"}
    TAIL = "\n\nNote: the PR no longer merges cleanly.\n\n```\nWORKER-RESULT\nstatus: done\nrole: reviewer\n```\n"

    def body(self, fence: str) -> dict[str, Any]:
        return raw(31, "Reviewer (R1).\n\n```json\n" + json.dumps(self.DATA, indent=1) + fence + self.TAIL)

    def test_a_fence_on_the_last_json_line_closes_the_block(self) -> None:
        for fence in ("```", "``` ", " ```"):
            for strict in (True, False):
                with self.subTest(fence=fence, strict=strict):
                    got = findings.rounds([self.body(fence)], strict=strict)
                    self.assertEqual([(r.round, r.head, [f["id"] for f in r.findings]) for r in got], [(1, R1, ["R1-01"])])

    def test_round_rows_prints_its_row(self) -> None:
        self.assertEqual([r["round"] for r in round_rows.collect({}, [self.body("```")])], [1])

    def test_a_broken_block_closed_that_way_is_still_refused(self) -> None:
        broken = raw(32, '```json\n{"round": 1,}```\n\nWORKER-RESULT\nrole: reviewer\n')
        with self.assertRaisesRegex(findings.FindingsError, "comment 32: the findings block is not valid JSON"):
            findings.rounds([broken], strict=True)


class EscalationRoundTest(unittest.TestCase):  # #898: #890's escalation comment 7687969420 writes `"round": "escalation"`
    BODY = '```json\n{"round": "escalation", "reviewed_range": "1111111..2222222", "findings": []}\n```\n\nWORKER-RESULT\nstatus: done\n'

    def test_the_escalation_reviewers_block_is_neither_refused_nor_counted(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-01")]), raw(2, self.BODY + "role: escalation-reviewer\n")]
        self.assertEqual([r.cid for r in findings.rounds(comments, strict=True)], [1])

    def test_a_reviewer_cannot_use_the_word_as_its_round(self) -> None:
        for role in ("role: reviewer\n", ""):
            with self.subTest(role=role), self.assertRaisesRegex(findings.FindingsError, "round is 'escalation'"):
                findings.rounds([raw(3, self.BODY + role)], strict=True)


class OpenAboveNitTest(unittest.TestCase):
    """findings.open_above_nit(latest, links): the one rule for what blocks (#937 M1): open or disputed, above nit, not deferred."""

    def got(self, found: list[dict[str, str]], links: dict[str, str] | None = None) -> dict[str, dict[str, Any]]:
        return findings.open_above_nit({f["id"]: f for f in found}, links or {})

    def test_open_and_disputed_above_nit_are_in_and_everything_else_is_out(self) -> None:
        found = [
            finding("R1-01", "blocker"),
            finding("R1-02", "major", "disputed"),
            finding("R1-03", "minor"),
            finding("R1-04", "nit"),
            finding("R1-05", "nit", "disputed"),
            finding("R1-06", "major", "fixed"),
            finding("R1-07", "major", "withdrawn"),
            finding("R1-08", "major", "deferred"),
        ]
        self.assertEqual(sorted(self.got(found)), ["R1-01", "R1-02", "R1-03"])

    def test_a_link_defers_an_open_finding_but_never_a_disputed_one(self) -> None:
        found = [finding("R1-01", "major"), finding("R1-02", "major", "disputed")]
        self.assertEqual(sorted(self.got(found, {"R1-01": "5", "R1-02": "6"})), ["R1-02"])

    def test_it_returns_the_records(self) -> None:
        rec = finding("R1-01", "major", "disputed")
        self.assertEqual(self.got([rec]), {"R1-01": rec})


if __name__ == "__main__":
    unittest.main()
