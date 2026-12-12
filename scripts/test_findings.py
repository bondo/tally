"""Tests for the shared findings parser scripts/findings.py (M1-231 part A).
Run: python3 -I scripts/test_findings.py
"""

import inspect
import json
import random
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import findings  # noqa: E402  # justified: must follow the sys.path insert above
import spawn_msg  # noqa: E402  # justified: must follow the sys.path insert above

R0, R1, R2 = "bbbbbbb", "1111111", "2222222"


def finding(fid, severity="minor", status="open", title="Something wrong"):
    return {"id": fid, "severity": severity, "title": title, "status": status}


def comment(cid, rnd, rng, found=(), verdict="changes_requested", session="session_r1", prefix="", assoc="OWNER", created=True, worker=True):
    data = {"round": rnd, "reviewed_range": rng, "findings": list(found), "verdict": verdict}
    body = prefix + "\n```json\n" + json.dumps(data, indent=1) + "\n```\n"
    if worker:
        body += "\nWORKER-RESULT\nstatus: done\nrole: reviewer\n" + (f"session: {session}\n" if session else "") + "pr: 7\n"
    out = {"id": cid, "author_association": assoc, "body": body}
    if created:
        out["created_at"] = "2026-12-01T10:00:00Z"
    return out


def text_comment(cid, text, assoc="OWNER"):
    return {"id": cid, "author_association": assoc, "body": text, "created_at": "2026-12-01T10:00:00Z"}


def raw(cid, body):
    return {"id": cid, "author_association": "OWNER", "created_at": "2026-12-01T10:00:00Z", "body": body}


class StrictTest(unittest.TestCase):
    def refused(self, comments, *needles):
        with self.assertRaises(findings.FindingsError) as caught:
            findings.rounds(comments, strict=True)
        for needle in needles:
            self.assertIn(needle, str(caught.exception))

    def test_a_good_round_keeps_every_field(self):
        got = findings.rounds([comment(3, 1, f"{R0}..{R1}", [finding("R1-01")])], strict=True)
        self.assertEqual([(r.round, r.cid, r.base, r.head, r.session, r.created_at, r.verdict) for r in got],
                         [(1, 3, R0, R1, "session_r1", "2026-12-01", "changes_requested")])

    def test_invalid_json_in_a_findings_block_names_the_comment(self):
        self.refused([raw(22, '```json\n{"round": 2, "findings": [\n```\n')], "comment 22", "not valid JSON")

    def test_a_round_that_is_not_a_whole_number_from_1(self):
        for value in ('"1"', "1.5", "true", "null", "0", "-1"):
            body = f'```json\n{{"round": {value}, "reviewed_range": "{R0}..{R1}", "findings": [], "verdict": "x"}}\n```\n'
            self.refused([raw(23, body)], "comment 23", "round")

    def test_a_findings_block_without_a_round_is_malformed(self):
        self.refused([raw(24, f'```json\n{{"reviewed_range": "{R0}..{R1}", "findings": [], "verdict": "x"}}\n```\n')], "comment 24", "round")

    def test_findings_missing_or_not_a_list(self):
        for fields in ('"findings": {}', '"findings": "none"', '"findings": null', '"x": 1'):
            body = f'```json\n{{"round": 1, "reviewed_range": "{R0}..{R1}", {fields}, "verdict": "x"}}\n```\n'
            self.refused([raw(25, body)], "comment 25", "findings")

    def test_a_finding_that_is_not_well_formed(self):
        bad = [{"severity": "minor", "status": "open"}, {"id": "X1-01", "severity": "minor", "status": "open"},
               {"id": "R1-01", "severity": "critical", "status": "open"}, {"id": "R1-01", "status": "open"},
               {"id": "R1-01", "severity": "minor", "status": "done"}, {"id": "R1-01", "severity": "minor"}, "R1-01"]
        for item in bad:
            self.refused([comment(26, 1, f"{R0}..{R1}", [item])], "comment 26", "finding")

    def test_a_bad_reviewed_range(self):
        for rng in ("", R0, f"{R0}...{R1}", f"..{R1}", f"{R0}..", "xyz..abc", f"{R0}..{R1[:5]}", 12):
            self.refused([comment(27, 1, rng, [])], "comment 27", "reviewed_range")

    def test_a_missing_or_blank_verdict(self):
        for fields in ("", ', "verdict": "  "'):
            self.refused([raw(28, f'```json\n{{"round": 1, "reviewed_range": "{R0}..{R1}", "findings": []{fields}}}\n```\n')], "comment 28", "verdict")

    def test_a_missing_or_malformed_creation_date_is_not_guessed(self):
        self.refused([comment(29, 1, f"{R0}..{R1}", [], created=False)], "comment 29", "created_at")
        bad = comment(29, 1, f"{R0}..{R1}", [])
        bad["created_at"] = "yesterday"
        self.refused([bad], "comment 29", "created_at")

    def test_a_session_value_that_is_not_a_session_id(self):
        self.refused([comment(30, 1, f"{R0}..{R1}", [], session="=cmd|calc")], "comment 30", "session")

    def test_one_bad_comment_among_good_rounds_refuses_all(self):
        self.refused([comment(11, 1, f"{R0}..{R1}", []), comment(12, 2, f"{R1}..{R2}", [{"id": "R2-01"}])], "comment 12")


class SkipTest(unittest.TestCase):
    def test_a_round_in_progress_is_skipped_in_both_modes_even_when_malformed(self):
        broken = raw(20, 'ROUND IN PROGRESS\n```json\n{"round": 2, "findings": [\n```\n')
        for strict in (False, True):
            got = findings.rounds([comment(11, 1, f"{R0}..{R1}", []), broken, comment(12, 2, f"{R1}..{R2}", [], prefix="ROUND IN PROGRESS")], strict=strict)
            self.assertEqual([r.round for r in got], [1])

    def test_a_non_owner_comment_is_ignored_even_when_malformed(self):
        broken = {"id": 20, "author_association": "COLLABORATOR", "created_at": "2026-12-01T10:00:00Z", "body": '```json\n{"round": 2, "findings": [\n```\n'}
        stranger = comment(21, 9, f"{R0}..{R1}", [finding("R9-01")], assoc="COLLABORATOR")
        self.assertEqual([r.round for r in findings.rounds([comment(11, 1, f"{R0}..{R1}", []), broken, stranger], strict=True)], [1])

    def test_a_json_block_that_is_not_a_findings_block_is_ignored(self):
        state = text_comment(20, '```json\n{"inbox_since": "2026-12-01", "sessions": []}\n```\n')
        unrelated = text_comment(21, "```json\n{not json at all\n```\n")
        self.assertEqual([r.round for r in findings.rounds([comment(11, 1, f"{R0}..{R1}", []), state, unrelated], strict=True)], [1])

    def test_no_findings_block_gives_no_rounds(self):
        self.assertEqual(findings.rounds([text_comment(20, "just prose")], strict=True), [])
        self.assertEqual(findings.rounds([]), [])

    def test_a_session_line_outside_the_worker_result_is_not_read(self):
        got = findings.rounds([comment(11, 1, f"{R0}..{R1}", [], worker=False, prefix="session: session_wrong")], strict=True)
        self.assertEqual(got[0].session, "")

    def test_a_missing_session_line_is_an_empty_field_never_a_guess(self):
        self.assertEqual(findings.rounds([comment(11, 1, f"{R0}..{R1}", [], session="")], strict=True)[0].session, "")


class ParserTest(unittest.TestCase):
    def test_the_lenient_parser_still_skips_what_the_strict_one_refuses(self):
        bad = {"id": 5, "author_association": "OWNER", "body": '```json\n{"round": 2, "findings": [\n```\n'}
        self.assertEqual(findings.rounds([bad]), [])
        with self.assertRaises(findings.FindingsError) as caught:
            findings.rounds([bad], strict=True)
        self.assertIn("comment 5", str(caught.exception))

    def test_lenient_keeps_a_block_without_a_readable_range_and_a_bad_session_as_empty(self):
        got = findings.rounds([comment(1, 1, "zz", [finding("R1-01"), "junk"], session="=x")])
        self.assertEqual((got[0].head, got[0].session, [f["id"] for f in got[0].findings]), (None, "", ["R1-01"]))

    def test_rounds_are_sorted_and_keep_comment_order_within_a_round(self):
        got = findings.rounds([comment(2, 2, f"{R1}..{R2}", []), comment(3, 1, f"{R0}..{R1}", [finding("R1-01")]),
                               comment(4, 2, f"{R1}..{R2}", [finding("S2-01")], session="session_s")], strict=True)
        self.assertEqual([(r.round, r.cid) for r in got], [(1, 3), (2, 2), (2, 4)])

    def test_latest_findings_lets_a_later_round_override(self):
        got = findings.rounds([comment(1, 1, f"{R0}..{R1}", [finding("R1-01")]),
                               comment(2, 2, f"{R1}..{R2}", [finding("R1-01", status="fixed")])], strict=True)
        self.assertEqual(findings.latest_findings(got)["R1-01"]["status"], "fixed")

    def test_deferral_links_come_from_owner_decision_comments_and_the_pr_body_section(self):
        pr = {"author_association": "OWNER", "body": "Text\n\n### Deferred follow-ups\n- R2-01 minor -> #60 (target M1)\n\n### Next\n- R3-01 -> #1\n"}
        comments = [text_comment(1, "decision: defer R1-01 -> #52"), text_comment(2, "defer R1-09 -> #99", assoc="COLLABORATOR")]
        self.assertEqual(findings.deferral_links(pr, comments), {"R1-01": "52", "R2-01": "60"})
        self.assertEqual(findings.deferral_links({**pr, "author_association": "COLLABORATOR"}, []), {})

    def test_is_deferred_counts_a_link_unless_the_finding_is_closed(self):
        links = {"R1-01": "52"}
        for status, expected in (("deferred", True), ("open", True), ("fixed", False), ("withdrawn", False), ("disputed", False)):
            self.assertIs(findings.is_deferred({"status": status}, "R1-01", links), expected, status)
        self.assertFalse(findings.is_deferred({"status": "open"}, "R1-02", links))

    def test_spawn_msg_reads_the_shared_module_and_keeps_no_parser_of_its_own(self):
        source = inspect.getsource(spawn_msg)
        for name in ("JSON_BLOCK_RE =", "DEFER_RE =", "DEFERRED_SECTION_RE =", "RANGE_HEAD_RE =", "def rounds(", "def latest_findings(", "def read_json("):
            self.assertNotIn(name, source)
        self.assertIs(spawn_msg.findings, findings)

    def test_random_rounds_sort_and_the_latest_status_wins(self):
        rng = random.Random(231)
        for case in range(40):
            order = list(range(1, rng.randint(2, 6)))
            rng.shuffle(order)
            statuses = {n: rng.choice(findings.STATUSES) for n in order}
            comments = [comment(100 + n, n, f"{n:07x}..{n + 1:07x}", [finding("R1-01", status=statuses[n])]) for n in order]
            got = findings.rounds(comments, strict=True)
            self.assertEqual([r.round for r in got], sorted(order), case)
            self.assertEqual(findings.latest_findings(got)["R1-01"]["status"], statuses[max(order)], case)


class ReadJsonTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)

    def write(self, text):
        (self.dir / "x.json").write_text(text, encoding="utf-8")

    def test_an_object_and_a_flattened_list(self):
        self.write('{"a": 1}')
        self.assertEqual(findings.read_json(self.dir, "x.json"), {"a": 1})
        self.write("[[1, 2], [3], 4]")
        self.assertEqual(findings.read_json(self.dir, "x.json", need_list=True), [1, 2, 3, 4])

    def test_a_missing_empty_unparsable_or_wrong_shaped_file_is_an_error_naming_it(self):
        with self.assertRaises(findings.FindingsError) as caught:
            findings.read_json(self.dir, "x.json")
        self.assertIn("x.json", str(caught.exception))
        for text, need_list in (("", False), ("  \n", True), ("not json", False), ("[]", False), ("{}", True)):
            self.write(text)
            with self.assertRaises(findings.FindingsError, msg=text) as caught:
                findings.read_json(self.dir, "x.json", need_list=need_list)
            self.assertIn("x.json", str(caught.exception))


class FetchListTest(unittest.TestCase):
    @staticmethod
    def runner(pages, calls):
        def run(argv):
            calls.append(argv)
            return subprocess.CompletedProcess(argv, 0, json.dumps(pages[len(calls) - 1]), "")

        return run

    def test_pages_are_read_until_a_short_one(self):
        calls = []
        items = findings.fetch_list(self.runner([[{"i": n} for n in range(100)], [{"i": 100}]], calls), "repos/o/r/issues/7/comments")
        self.assertEqual(len(items), 101)
        self.assertEqual(len(calls), 2)
        self.assertIn("page=2", calls[1])
        self.assertEqual(calls[0][:3], ["gh", "api", "repos/o/r/issues/7/comments"])

    def test_a_failed_empty_or_non_list_answer_is_a_fetch_error(self):
        for done in (subprocess.CompletedProcess([], 1, "", "boom"), subprocess.CompletedProcess([], 0, "", ""),
                     subprocess.CompletedProcess([], 0, '{"message": "Not Found"}', "")):
            with self.assertRaises(findings.FetchError):
                findings.fetch_list(lambda argv, done=done: done, "p")

    def test_more_than_the_page_limit_is_an_error_never_a_cut_list(self):
        full = subprocess.CompletedProcess([], 0, json.dumps([{}] * 100), "")
        with self.assertRaises(findings.FetchError) as caught:
            findings.fetch_list(lambda argv: full, "p")
        self.assertIn("pages", str(caught.exception))


if __name__ == "__main__":
    unittest.main()
