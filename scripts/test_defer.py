"""Tests for scripts/defer.py (M1-232): the FOLLOW-UPS section 2 gate, the follow-up issue with checked labels, the decision and accepted: text.
Run: python3 -I scripts/test_defer.py
"""

import io
import json
import random
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Iterable, Sequence
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import defer  # noqa: E402  # justified: must follow the sys.path insert above
import findings  # noqa: E402  # justified: must follow the sys.path insert above

R0, R1, R2 = "bbbbbbb", "1111111", "2222222"
HEAD = R2 + "0" * 33
REASONS = [
    "--not-small",
    "about 120 lines in two modules",
    "--criteria-independent",
    "no acceptance test uses it",
    "--not-regression",
    "the code never handled this case",
]
TASKS = """milestones = ["M1"]

[[milestone]]
id = "M1"
title = "One"
purpose = "Test."

[[task]]
id = "M1-03"
title = "Nine"
milestone = "M1"
status = "todo"
assignee = "implementer"
risk_class = "B"
risk = "normal"
depends_on = []

[[task]]
id = "M1-04"
title = "Eight"
milestone = "M1"
status = "todo"
assignee = "implementer"
risk_class = "A"
risk = "high"
depends_on = []
"""


def finding(fid: str, severity: str = "minor", status: str = "open", area: str = "general", title: str = "Something wrong") -> dict[str, Any]:
    return {
        "id": fid,
        "severity": severity,
        "status": status,
        "area": area,
        "title": title,
        "file": "scripts/a.py",
        "line": 42,
        "detail": "Failing scenario: x",
        "recommend": "defer",
        "recommend_reason": "cosmetic",
    }


def comment(cid: int, rnd: int, rng: str, found: list[dict[str, Any]], verdict: str = "changes_requested") -> dict[str, Any]:
    data = {"round": rnd, "reviewed_range": rng, "findings": found, "verdict": verdict}
    return {
        "id": cid,
        "author_association": "OWNER",
        "created_at": "2026-12-01T10:00:00Z",
        "body": "```json\n" + json.dumps(data) + "\n```\n\nWORKER-RESULT\nstatus: done\nrole: reviewer\nsession: session_r1\npr: 7\n",
    }


def followup(num: int, fid: str, pr: int = 7, author: str = "OWNER", reason: str | None = None) -> dict[str, Any]:
    body = f"**Finding:** {fid} (major, area: general)\n**Source:** PR #{pr}, review round 1, batch M1-03\n"
    return {"number": num, "author_association": author, "state_reason": reason, "body": body}


def pr_json(title: str = "M1-03: nine", head: str = HEAD) -> dict[str, Any]:
    return {"number": 7, "title": title, "body": "Scope", "author_association": "OWNER", "head": {"ref": "m1/nine-9", "sha": head}}


class FakeGh:
    """The one function the gh calls sit behind: records every call, answers the issue calls."""

    def __init__(self, labels_dropped: Iterable[str] = (), create_fails: bool = False, answers: dict[str, Any] | None = None) -> None:
        self.calls: list[list[str]] = []
        self.created: dict[str, Any] = {}  # the payload of the last create
        self.dropped, self.create_fails, self.answers = set(labels_dropped), create_fails, answers or {}

    def __call__(self, argv: Sequence[str]) -> subprocess.CompletedProcess[str]:
        self.calls.append(list(argv))
        if "-X" not in argv or argv[argv.index("-X") + 1] == "GET":
            got = [v for k, v in self.answers.items() if argv[2].startswith(k)]
            if got:
                return subprocess.CompletedProcess(argv, 0, json.dumps(got[0]), "")
        if "-X" in argv and argv[argv.index("-X") + 1] == "POST":
            if self.create_fails:
                return subprocess.CompletedProcess(argv, 1, "", "HTTP 403")
            self.created = json.loads(Path(argv[argv.index("--input") + 1]).read_text(encoding="utf-8"))
            return subprocess.CompletedProcess(argv, 0, json.dumps({"number": 52, "labels": self.kept()}), "")
        if "-X" in argv and argv[argv.index("-X") + 1] == "PATCH":
            return subprocess.CompletedProcess(argv, 0, json.dumps({"number": 52, "state": "closed"}), "")
        return subprocess.CompletedProcess(argv, 0, json.dumps({"number": 52, "labels": self.kept()}), "")

    def kept(self) -> list[dict[str, str]]:
        return [{"name": n} for n in self.created.get("labels", []) if n not in self.dropped]

    def writes(self) -> list[list[str]]:
        return [c for c in self.calls if "-X" in c and c[c.index("-X") + 1] in ("POST", "PATCH")]


class DeferTest(unittest.TestCase):
    def run_defer(
        self,
        comments: list[dict[str, Any]],
        fid: str = "R1-02",
        extra: Sequence[str] = (),
        gh: FakeGh | None = None,
        pr: dict[str, Any] | None = None,
        tasks: str = TASKS,
        reasons: list[str] = REASONS,
        target: str = "M1",
        issues: Sequence[dict[str, Any]] = (),
    ) -> tuple[int, str, str, FakeGh]:
        gh = gh or FakeGh()
        with tempfile.TemporaryDirectory() as tmp:
            d = Path(tmp)
            (d / "pr.json").write_text(json.dumps(pr or pr_json()), encoding="utf-8")
            (d / "comments.json").write_text(json.dumps(comments), encoding="utf-8")
            (d / "tasks.toml").write_text(tasks, encoding="utf-8")
            (d / "issues.json").write_text(json.dumps(list(issues)), encoding="utf-8")
            argv = [
                "--offline",
                str(d),
                "--tasks",
                str(d / "tasks.toml"),
                "--repo",
                "o/r",
                "--finding",
                fid,
                "--target",
                target,
                "--decider",
                "session_orch",
                *reasons,
                *extra,
            ]
            out, err = io.StringIO(), io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = defer.main(argv, run=gh)
        return code, out.getvalue(), err.getvalue(), gh

    # trace: M2-303.1.2
    def test_a_row_moved_to_tasks_done_gives_its_risk(self) -> None:
        moved = TASKS.partition('[[task]]\nid = "M1-04"')
        done = ('[[task]]\nid = "M1-04"' + moved[2]).replace('status = "todo"', 'status = "done"')
        with tempfile.TemporaryDirectory() as tmp:
            d = Path(tmp)
            (d / "tasks.toml").write_text(moved[0], encoding="utf-8")
            (d / "tasks-done").mkdir()
            (d / "tasks-done" / "M1.toml").write_text(done, encoding="utf-8")
            self.assertEqual(defer.task_risk("M1-04", None, d / "tasks.toml"), ("M1-04", "high"))

    def test_a_minor_is_deferred_with_the_issue_labels_and_the_decision_text(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-01", "major", "fixed"), finding("R1-02")])]
        code, out, err, gh = self.run_defer(comments)
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(sorted(gh.created["labels"]), ["follow-up", "severity:minor", "target:M1"])
        self.assertEqual(gh.created["title"], "Follow-up from PR #7: Something wrong")
        for line in (
            "**Finding:** R1-02 (minor, area: general)",
            "**Where:** `scripts/a.py:42`",
            "**Source:** PR #7, review round 1, batch M1-03",
            "about 120 lines in two modules",
            "**Owner OK:** not required",
            "**Decided by:** session_orch",
        ):
            self.assertIn(line, gh.created["body"])
        self.assertIn("defer R1-02 -> #52, owner-ok label: no", out)

    def test_the_781_r1_06_shape_a_minor_while_a_major_is_open_refuses_and_writes_nothing(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-01", "major"), finding("R1-06")])]
        code, out, err, gh = self.run_defer(comments, fid="R1-06")
        self.assertEqual((code, out), (1, ""))
        self.assertIn("R1-01", err)
        self.assertIn("major", err)
        self.assertEqual(gh.calls, [])

    def test_a_nit_while_a_blocker_is_open_refuses(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-01", "blocker"), finding("R1-02", "nit")])]
        code, _, err, gh = self.run_defer(comments)
        self.assertEqual((code, gh.calls), (1, []))
        self.assertIn("R1-01", err)

    def test_a_blocker_is_never_deferred(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-01", "blocker")])]
        code, _, err, gh = self.run_defer(comments, fid="R1-01")
        self.assertEqual((code, gh.calls), (1, []))
        self.assertIn("blocker", err)

    def test_a_major_is_deferrable_a_fixed_major_no_longer_blocks_and_a_later_round_status_wins(self) -> None:
        comments = [
            comment(1, 1, f"{R0}..{R1}", [finding("R1-01", "major"), finding("R1-02")]),
            comment(2, 2, f"{R1}..{R2}", [finding("R1-01", "major", "fixed")]),
        ]
        self.assertEqual(self.run_defer(comments)[0], 0)
        self.assertEqual(self.run_defer(comments, fid="R1-01")[0], 1)  # fixed: nothing to defer

    def test_a_major_in_sync_merge_gets_the_owner_ok_label_and_the_area_label(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-01", "major", area="sync-merge")])]
        code, out, _, gh = self.run_defer(comments, fid="R1-01")
        self.assertEqual(code, 0)
        self.assertEqual(sorted(gh.created["labels"]), ["area:sync-merge", "follow-up", "owner-ok", "severity:major", "target:M1"])
        self.assertIn("**Owner OK:** owner decision 7325527346", gh.created["body"])
        self.assertIn("owner-ok label: yes", out)

    def test_a_high_risk_task_gets_owner_ok_for_a_minor(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-02")])]
        code, _, _, gh = self.run_defer(comments, pr=pr_json("M1-04: eight"))
        self.assertEqual(code, 0)
        self.assertIn("owner-ok", gh.created["labels"])

    def test_the_area_label_only_for_the_protected_areas(self) -> None:
        for area, expect in (("general", False), ("process", False), ("release", True), ("security-rules", True)):
            comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-02", area=area)])]
            _, _, _, gh = self.run_defer(comments)
            self.assertEqual(f"area:{area}" in gh.created["labels"], expect, area)

    def test_a_missing_label_on_the_returned_issue_closes_it_and_refuses(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-02")])]
        code, out, err, gh = self.run_defer(comments, gh=FakeGh(labels_dropped={"target:M1"}))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("target:M1", err)
        self.assertTrue(any("-X" in c and c[c.index("-X") + 1] == "PATCH" and "repos/o/r/issues/52" in c for c in gh.calls))
        self.assertIn("closed", json.dumps(gh.calls))

    def test_a_failed_create_refuses_with_the_reason(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-02")])]
        code, out, err, _ = self.run_defer(comments, gh=FakeGh(create_fails=True))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("HTTP 403", err)

    def test_dry_run_writes_nothing_and_prints_the_decision(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-02")])]
        code, out, _, gh = self.run_defer(comments, extra=["--dry-run"])
        self.assertEqual((code, gh.writes()), (0, []))
        self.assertIn("dry run", out)
        self.assertIn("defer R1-02", out)

    def test_the_decision_opens_with_the_deferrals_of_header_that_scopes_it_to_its_pr(self) -> None:  # R1-03 of #1103
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-02")])]
        code, out, _, _ = self.run_defer(comments, extra=["--dry-run"])
        self.assertEqual(code, 0)
        lines = out.splitlines()
        at = lines.index(next(x for x in lines if x.startswith("decision: defer R1-02 -> #")))
        self.assertEqual(lines[at - 1], "decision: deferrals of #7")  # the PR of pr_json

    def test_dry_run_still_refuses_a_refused_deferral(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-01", "major"), finding("R1-02")])]
        self.assertEqual(self.run_defer(comments, extra=["--dry-run"])[0], 1)

    def test_each_of_the_three_reasons_is_required_and_not_blank(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-02")])]
        for drop in range(0, 6, 2):
            reasons = REASONS[:drop] + REASONS[drop + 2 :]
            with self.assertRaises(SystemExit), redirect_stderr(io.StringIO()):
                self.run_defer(comments, reasons=reasons)
            blank = list(REASONS)
            blank[drop + 1] = "  "
            code, _, err, gh = self.run_defer(comments, reasons=blank)
            self.assertEqual((code, gh.calls), (1, []))
            self.assertIn(REASONS[drop], err)

    def test_an_unknown_finding_a_bad_target_and_a_bad_decider_refuse(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-02")])]
        self.assertEqual(self.run_defer(comments, fid="R1-09")[0], 1)
        for target in ("M0.5", "m1", "1", "M1-FU"):
            code, _, err, gh = self.run_defer(comments, target=target)
            self.assertEqual((code, gh.calls), (1, []), target)
        code, _, _, _ = self.run_defer(comments, extra=["--decider", "bad id!"])
        self.assertEqual(code, 1)

    def test_an_already_deferred_finding_refuses(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-02", status="deferred")])]
        code, _, _, gh = self.run_defer(comments)
        self.assertEqual((code, gh.calls), (1, []))

    def test_an_unknown_task_or_a_title_without_a_task_id_refuses_rather_than_guessing_the_risk(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-02")])]
        for title in ("M1-77: gone", "no task id"):
            code, _, err, gh = self.run_defer(comments, pr=pr_json(title))
            self.assertEqual((code, gh.calls), (1, []), title)
            self.assertIn("task", err)
        self.assertEqual(self.run_defer(comments, pr=pr_json("no task id"), extra=["--task", "M1-03"])[0], 0)

    def test_accepted_line_when_nothing_above_nit_is_left_and_no_commit_followed(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R2}", [finding("R1-01", "major", "deferred"), finding("R1-02"), finding("R1-03", "nit")])]
        pr = pr_json()
        links = {"id": 9, "author_association": "OWNER", "body": "decision: defer R1-01 -> #51", "created_at": "2026-12-01T10:00:00Z"}
        code, out, _, _ = self.run_defer(comments + [links], pr=pr)
        self.assertEqual(code, 0)
        self.assertIn("accepted: all findings above nit deferred (#51, #52)", out)

    def test_no_accepted_line_when_a_fix_follows_the_range_or_something_above_nit_is_open(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R2}", [finding("R1-02")])]
        out = self.run_defer(comments, pr=pr_json(head="9" * 40))[1]
        self.assertNotIn("accepted:", out)
        self.assertIn("commit follows the reviewed range", out)
        comments = [comment(1, 1, f"{R0}..{R2}", [finding("R1-02"), finding("R1-03", "minor")])]
        out = self.run_defer(comments)[1]
        self.assertNotIn("accepted:", out)
        self.assertIn("R1-03", out)

    def test_property_a_minor_or_nit_is_deferred_iff_no_blocker_or_major_is_open(self) -> None:
        rng = random.Random(232)
        for _ in range(60):
            others = [finding(f"R1-{i + 2:02d}", rng.choice(findings.SEVERITIES), rng.choice(findings.STATUSES)) for i in range(rng.randint(0, 5))]
            sev = rng.choice(("minor", "nit"))
            comments = [comment(1, 1, f"{R0}..{R1}", [finding("R1-01", sev), *others])]
            blocked = any(f["severity"] in ("blocker", "major") and f["status"] in ("open", "disputed") for f in others)
            code, _, _, gh = self.run_defer(comments, fid="R1-01")
            self.assertEqual(code, 1 if blocked else 0, (sev, others))
            self.assertEqual(bool(gh.writes()), not blocked)

    def test_a_deferral_recorded_only_by_its_follow_up_issue_counts_as_deferred(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R2}", [finding("R1-01", "major"), finding("R1-02")])]
        code, out, _, _ = self.run_defer(comments, issues=[followup(51, "R1-01")])
        self.assertEqual(code, 0)
        self.assertIn("accepted: all findings above nit deferred (#51, #52)", out)
        code, out, err, gh = self.run_defer(comments, fid="R1-01", issues=[followup(51, "R1-01")])
        self.assertEqual((code, out, gh.calls), (1, "", []))
        self.assertIn("R1-01 is already deferred to #51", err)
        for issue in (followup(51, "R1-01", pr=8), followup(51, "R1-01", reason="not_planned"), followup(51, "R1-01", author="NONE")):
            self.assertEqual(self.run_defer(comments, issues=[issue])[0], 1, issue)

    def test_online_the_follow_up_issues_of_the_repo_are_read(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R2}", [finding("R1-01", "major"), finding("R1-02")])]
        gh = FakeGh(
            answers={
                "repos/o/r/pulls/7": pr_json(),
                "repos/o/r/issues/7/comments": comments,
                "repos/o/r/issues?labels=follow-up&state=all": [followup(51, "R1-01")],
            }
        )
        with tempfile.TemporaryDirectory() as tmp, redirect_stdout(io.StringIO()) as out:
            (Path(tmp) / "t.toml").write_text(TASKS, encoding="utf-8")
            argv = ["--pr", "7", "--repo", "o/r", "--tasks", str(Path(tmp) / "t.toml"), "--finding", "R1-02", "--target", "M1"]
            self.assertEqual(defer.main(argv + ["--decider", "session_orch", *REASONS], run=gh), 0)
        self.assertIn("(#51, #52)", out.getvalue())

    def test_no_accepted_line_for_a_deferred_finding_without_an_issue_or_with_nothing_above_nit_deferred(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R2}", [finding("R1-01", "major", "deferred"), finding("R1-02")])]
        code, out, _, _ = self.run_defer(comments)
        self.assertEqual(code, 0)
        self.assertNotIn("accepted:", out)
        self.assertIn("no follow-up issue names R1-01", out)
        comments = [
            comment(1, 1, f"{R0}..{R1}", [finding("R1-01")]),
            comment(2, 2, f"{R1}..{R2}", [finding("R1-01", status="fixed"), finding("R2-01", "nit")], "ready_nits_only"),
        ]
        code, out, _, _ = self.run_defer(comments, fid="R2-01")
        self.assertEqual(code, 0)
        self.assertNotIn("accepted:", out)
        self.assertIn("nothing above nit was deferred", out)

    def test_hand_filed_follow_up_issues_with_a_varied_source_or_finding_line_count_as_deferred(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R2}", [finding("R1-01", "major"), finding("R1-02")])]

        def issue(source: str, finding_line: str = "**Finding:** R1-01 (major, area: general)") -> dict[str, Any]:
            return {"number": 51, "author_association": "OWNER", "state_reason": None, "body": f"{finding_line}\n**Source:** {source}\n"}

        for shape in (
            issue("PR #7 round 3 (comment 7677842836), batch M1-03"),
            issue("PR #7, round 1", "**Findings:** R1-03 and R1-01"),
            issue("PR #7, round 1", "**Finding:** R1-03, R1-01, R1-04"),
        ):
            self.assertEqual(self.run_defer(comments, issues=[shape])[0], 0, shape)
            code, out, err, gh = self.run_defer(comments, fid="R1-01", issues=[shape])
            self.assertEqual((code, out, gh.calls), (1, "", []), shape)
            self.assertIn("already deferred to #51", err)
        self.assertEqual(defer.issue_links([issue("PR #7, round 1", "**Findings:** R1-03 and R1-01 (batch M1-03)")], 7), {"R1-03": "51", "R1-01": "51"})
        for other in (issue("PR #70 round 3, batch M1-03"), issue("PR #77, round 1"), issue("PR #7, round 1", "**Finding:** see the review")):
            self.assertEqual(self.run_defer(comments, issues=[other])[0], 1, other)

    def test_a_disputed_major_still_blocks_a_minor(self) -> None:
        comments = [comment(1, 1, f"{R0}..{R2}", [finding("R1-01", "major", "disputed"), finding("R1-02")])]
        code, out, err, gh = self.run_defer(comments)
        self.assertEqual((code, out, gh.calls), (1, "", []))
        self.assertIn("R1-01", err)


if __name__ == "__main__":
    unittest.main()
