"""Tests for scripts/review_block.py: the reviewer's pre-post check of its findings block (M1-245).
Run: python3 -I scripts/test_review_block.py
"""

import copy
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import findings  # noqa: E402  # justified: must follow the sys.path insert above
import review_block  # noqa: E402  # justified: must follow the sys.path insert above

RANGE = "96a9e2be22b24195f19ad81c068c986089d93cd1..098c7d46100150a28a7be468cfe6ff3570a8d48f"


def full(fid: str = "R1-01", **kw: object) -> dict[str, object]:
    f: dict[str, object] = {
        "id": fid,
        "severity": "major",
        "file": "a/B.kt",
        "line": 4,
        "title": "t",
        "detail": "d",
        "recommendation": "r",
        "status": "open",
        "area": "general",
        "recommend": "fix-now",
        "recommend_reason": "",
        "verified": "confirmed",
    }
    f.update(kw)
    return {k: v for k, v in f.items() if v is not None}


def block(
    rows: list[dict[str, object]],
    verdict: str = "changes_requested",
    session: str | None = "session_abc123",
    rng: str = RANGE,
    role_line: str = "role: reviewer",
    rnd: int = 2,
    counted: object = None,
    big_pr: object = None,
) -> str:
    data: dict[str, object] = {"round": rnd, "reviewed_range": rng, "findings": rows, "verdict": verdict}
    if counted is not None:
        data["counted_lines"] = counted
    if big_pr is not None:
        data["big_pr"] = big_pr
    body = "Round 2.\n\n```json\n" + json.dumps(data, indent=1) + "\n```\n"
    if session is not None:
        body += f"\n```\nWORKER-RESULT\nstatus: done\n{role_line}\nsession: {session}\npr: 7\n```\n"
    return body


# The two real blocks that made approve_facts.py item 4 fail (#902 comment 7692329162, #907 comment 7693952661).
REAL_902 = block(
    [
        {"id": "R1-01", "status": "fixed", "title": "List-full text is a Polite live region, with a test"},
        {"id": "R1-02", "status": "fixed", "title": "Negative tests for the quiet hint"},
    ],
    verdict="approve",
    session="recheck-reviewer",
)
REAL_907 = block(
    [
        {
            "id": "R1-01",
            "severity": "major",
            "file": "scripts/agent_metrics.py",
            "line": 433,
            "title": "reply_json_text finds no JSON",
            "status": "fixed",
            "verified": "confirmed",
        },
        {
            "id": "R1-02",
            "severity": "nit",
            "file": "scripts/test_session_sweep.py",
            "line": 146,
            "title": "Prompt-pinning test",
            "status": "accepted",
            "recommend": "defer",
        },
    ],
    verdict="approved",
    session="session_013srDQiaBgupa9KLMLezx76",
)


def problems(text: str) -> list[str]:
    return review_block.check_text(text)


class Check(unittest.TestCase):
    def test_a_valid_block_passes(self) -> None:
        self.assertEqual(
            problems(
                block(
                    [full(), full("R1-02", severity="nit", status="fixed", recommend="defer", recommend_reason="taste", verified=None)],
                    verdict="ready_nits_only",
                )
            ),
            [],
        )

    def test_a_restated_finding_with_all_fields_passes(self) -> None:
        self.assertEqual(problems(block([full(status="fixed")])), [])

    def test_real_902_block_fails_with_every_problem(self) -> None:
        out = " | ".join(problems(REAL_902))
        for want in ("R1-01", "severity", "file", "line", "area", "recommend", "verdict 'approve'", "session 'recheck-reviewer'"):
            self.assertIn(want, out)

    def test_real_907_block_fails_on_status_and_missing_fields(self) -> None:
        out = " | ".join(problems(REAL_907))
        self.assertIn("'accepted'", out)
        self.assertIn("verdict 'approved'", out)
        self.assertIn("area", out)

    def test_each_missing_field_is_named(self) -> None:
        for field in ("severity", "file", "line", "title", "detail", "recommendation", "status", "area", "recommend"):
            blank: dict[str, Any] = {field: None}
            out = problems(block([full(**blank)]))
            self.assertTrue(any("R1-01" in p and field in p for p in out), (field, out))

    def test_bad_values(self) -> None:
        for kw, word in (
            (dict(area="misc"), "area"),
            (dict(recommend="later"), "recommend"),
            (dict(line="4"), "line"),
            (dict(line=0), "line"),
            (dict(severity="critical"), "severity"),
            (dict(file=""), "file"),
        ):
            out = problems(block([full(**kw)]))
            self.assertTrue(any(word in p for p in out), (kw, out))

    def test_blocker_and_major_need_verified_and_defer_needs_a_reason(self) -> None:
        self.assertTrue(any("verified" in p for p in problems(block([full(verified=None)]))))
        self.assertTrue(any("verified" in p for p in problems(block([full(verified="yes")]))))
        out = problems(block([full(severity="minor", verified=None, recommend="defer", recommend_reason="")]))
        self.assertTrue(any("recommend_reason" in p for p in out), out)
        self.assertTrue(any("defer" in p for p in problems(block([full(recommend="defer", recommend_reason="x")]))), "a major is never deferred")

    def test_verdict_must_be_the_reviewers(self) -> None:
        for v in ("approve", "ready_deferred", "cap_reached", ""):
            self.assertTrue(any("verdict" in p for p in problems(block([full()], verdict=v))), v)

    def test_session_must_be_a_session_id(self) -> None:
        for s in ("recheck-reviewer", "session_", "none", ""):
            self.assertTrue(any("session" in p for p in problems(block([full()], session=s))), s)
        self.assertTrue(any("WORKER-RESULT" in p for p in problems(block([full()], session=None))))

    def test_a_missing_or_non_reviewer_role_is_named_not_blamed_on_round_in_progress(self) -> None:  # R1-01 of #943
        for line in ("pr: 7", "role: implementer", "  role: reviewer", "role: reviewers"):
            out = problems(block([full()], role_line=line))
            self.assertTrue(any("role" in p and "reviewer" in p for p in out), line)
            self.assertFalse(any("ROUND IN PROGRESS" in p for p in out), line)
        for role in ("reviewer", "recheck-reviewer", "second-reviewer", "design-reviewer"):
            self.assertEqual(problems(block([full()], role_line=f"role: {role}")), [], role)

    def test_no_block_in_progress_and_bad_json(self) -> None:
        self.assertTrue(any("no findings block" in p for p in problems("just words")))
        self.assertTrue(any("no findings block" in p or "ROUND IN PROGRESS" in p for p in problems("ROUND IN PROGRESS\n" + block([full()]))))
        self.assertTrue(any("JSON" in p for p in problems('```json\n{"round": 1,\n```\n')))

    def test_duplicate_and_bad_ids(self) -> None:
        self.assertTrue(any("twice" in p for p in problems(block([full(), full()]))))
        self.assertTrue(any("id" in p for p in problems(block([full("X1")]))))

    def test_every_bad_severity_and_status_is_listed_not_only_the_first(self) -> None:
        out = problems(block([full("R1-01", severity=None), full("R1-02", severity=None), full("R1-03", status="accepted")]))
        for fid, word in (("R1-01", "severity"), ("R1-02", "severity"), ("R1-03", "status")):
            self.assertTrue(any(fid in p and word in p for p in out), (fid, word, out))

    def test_an_in_progress_edit_fails_only_on_the_two_final_edit_lines(self) -> None:
        out = problems("ROUND IN PROGRESS\n" + block([full()], session=None))
        self.assertEqual(len(out), 2, out)
        self.assertTrue(any("ROUND IN PROGRESS" in p for p in out) and any("WORKER-RESULT" in p for p in out))

    def test_the_reviewer_prompt_says_the_check_runs_on_the_final_edit(self) -> None:
        text = (Path(__file__).resolve().parent.parent / "agents/prompts/reviewer.md").read_text()
        self.assertIn("review_block.py check", text)
        self.assertRegex(text, r"final edit[^.]*ROUND IN PROGRESS")
        orch = (Path(__file__).resolve().parent.parent / "docs/ORCHESTRATION.md").read_text()
        self.assertRegex(orch, r"review_block\.py check FILE`[^.]*final edit")

    def test_round_1_must_report_the_counted_size(self) -> None:  # M1-260
        out = problems(block([full()], rnd=1))
        self.assertTrue(any("counted_lines" in p for p in out), out)
        self.assertEqual(problems(block([full()], rnd=1, counted=412)), [])
        self.assertEqual(problems(block([], verdict="ready_nits_only", rnd=1, counted=0)), [])

    def test_a_bad_counted_size_is_refused_in_any_round(self) -> None:
        for bad in ("412", -1, 4.5, True, None):
            data = json.loads(block([full()], rnd=1, counted=1).split("```json\n")[1].split("\n```")[0])
            data["counted_lines"] = bad
            body = "```json\n" + json.dumps(data) + "\n```\n\n```\nWORKER-RESULT\nstatus: done\nrole: reviewer\nsession: session_abc\npr: 7\n```\n"
            self.assertTrue(any("counted_lines" in p for p in problems(body)), bad)
        self.assertTrue(any("counted_lines" in p for p in problems(block([full()], counted="x"))))

    def test_later_rounds_may_leave_the_size_out_or_restate_it(self) -> None:
        self.assertEqual(problems(block([full()])), [])
        self.assertEqual(problems(block([full()], counted=380)), [])

    def test_a_pr_above_500_counted_lines_cannot_be_ready(self) -> None:
        self.assertEqual(problems(block([full()], rnd=1, counted=500)), [])
        self.assertTrue(any("split" in p for p in problems(block([], verdict="ready_nits_only", rnd=1, counted=501))))
        self.assertTrue(any("split" in p for p in problems(block([full(severity="nit", verified=None)], verdict="ready_nits_only", rnd=1, counted=595))))
        # changes_requested with the split named is fine
        self.assertEqual(problems(block([full(area="process", title="PR above 500 counted lines: split before approval")], rnd=1, counted=505)), [])

    def test_a_big_pr_with_its_label_may_be_ready_above_500(self) -> None:  # R1-01: approve_facts item 3 passes a `big-pr` PR with its record
        self.assertEqual(problems(block([], verdict="ready_nits_only", rnd=1, counted=620, big_pr=True)), [])
        for bad in (False, "true", 1):
            self.assertTrue(any("split" in p or "big_pr" in p for p in problems(block([], verdict="ready_nits_only", rnd=1, counted=620, big_pr=bad))), bad)
        self.assertTrue(any("big_pr" in p for p in problems(block([], verdict="changes_requested", rnd=1, counted=300, big_pr="yes"))))

    def test_only_the_primary_reviewer_needs_counted_lines_in_round_1(self) -> None:  # R1-02
        for role in ("second-reviewer", "design-reviewer"):
            self.assertEqual(problems(block([], verdict="ready_nits_only", rnd=1, role_line=f"role: {role}")), [], role)
        for role in ("reviewer", "recheck-reviewer"):
            self.assertTrue(any("counted_lines" in p for p in problems(block([], rnd=1, role_line=f"role: {role}"))), role)
        # an in-progress edit has no WORKER-RESULT yet: a primary reviewer's R ids still need it, a second reviewer's S ids do not
        self.assertTrue(any("counted_lines" in p for p in problems(block([full()], rnd=1, session=None))))
        self.assertFalse(any("counted_lines" in p for p in problems(block([full("S1-01")], rnd=1, session=None))))

    def test_the_input_is_not_changed(self) -> None:
        f = [full()]
        before = copy.deepcopy(f)
        problems(block(f))
        self.assertEqual(f, before)


class Cli(unittest.TestCase):
    def run_cli(self, text: str) -> tuple[int, str, str]:
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "c.md"
            p.write_text(text)
            out, err = io.StringIO(), io.StringIO()
            return review_block.main(["check", str(p)], out=out, err=err), out.getvalue(), err.getvalue()

    def test_exit_0_and_ok_for_a_valid_block(self) -> None:
        code, out, _ = self.run_cli(block([full()]))
        self.assertEqual((code, out.strip()), (0, "OK: the findings block is valid"))

    def test_exit_1_lists_the_problems(self) -> None:
        code, out, _ = self.run_cli(REAL_902)
        self.assertEqual(code, 1)
        self.assertIn("R1-01", out)

    def test_exit_2_for_bad_usage_or_a_missing_file(self) -> None:
        self.assertEqual(review_block.main(["check", "/nonexistent/x.md"], out=io.StringIO(), err=io.StringIO()), 2)
        self.assertEqual(review_block.main([], out=io.StringIO(), err=io.StringIO()), 2)


class RulesExample(unittest.TestCase):
    """M1-256.1: the example block in REVIEW.md parses and shows the `goldens` key; the reviewer prompts name it."""

    ROOT = Path(__file__).resolve().parent.parent

    def example(self) -> dict[str, Any]:
        text = (self.ROOT / "REVIEW.md").read_text()
        m = findings.JSON_BLOCK_RE.search(text)
        assert m is not None, "REVIEW.md has no json example block"
        data: dict[str, Any] = json.loads(m.group(1))
        return data

    def test_the_example_block_carries_a_goldens_key_the_parser_accepts(self) -> None:
        data = self.example()
        self.assertIn("goldens", data)
        data["reviewed_range"] = RANGE
        body = "```json\n" + json.dumps(data) + "\n```\n\n```\nWORKER-RESULT\nstatus: done\nrole: reviewer\nsession: session_abc123\npr: 7\n```\n"
        self.assertEqual(problems(body), [])

    def test_a_malformed_goldens_key_is_refused(self) -> None:
        for bad in ({"verdict": "ok", "files": ["a.png"]}, {"verdict": "intended", "files": []}, {"verdict": "intended"}, "intended"):
            data = self.example()
            data["reviewed_range"] = RANGE
            data["goldens"] = bad
            body = "```json\n" + json.dumps(data) + "\n```\n"
            self.assertTrue(any("goldens" in p for p in problems(body)), bad)

    def test_the_review_rules_and_reviewer_prompt_name_the_size_key(self) -> None:  # M1-260
        for f in ("REVIEW.md", "agents/prompts/reviewer.md"):
            text = (self.ROOT / f).read_text()
            self.assertIn("`counted_lines`", text, f)
            self.assertIn("pr_size.py", text, f)
            self.assertIn("big_pr", text, f)
        self.assertIn("counted_lines", self.example())

    def test_the_review_rules_and_both_reviewer_prompts_name_the_key(self) -> None:
        for f in ("REVIEW.md", "agents/prompts/reviewer.md", "agents/prompts/second-reviewer.md"):
            text = (self.ROOT / f).read_text()
            self.assertIn("`goldens`", text, f)
            self.assertIn("not_intended", text, f)


if __name__ == "__main__":
    unittest.main()
