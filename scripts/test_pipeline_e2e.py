"""End-to-end test of the review and merge pipeline (M1-254, tooling review #937 proposal 6): one fixture PR world served by a fake `gh` on PATH
(scripts/testdata/fake_gh.py), and the real scripts run as subprocesses in the order the orchestrator uses them: spawn_msg reviewer, a canned reviewer
comment, round_rows, defer, approve_facts --low-risk, then merge_ready.py with the merge PUT captured. The negative cases are the ones the unit tests
of each script cannot show together: a disputed finding (M1-249), a round block quoted by a non-reviewer (M1-251), a veto, an edited approval.
Run: python3 -I scripts/test_pipeline_e2e.py
"""

import json
import os
import re
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Callable
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above

FAKE = HERE / "testdata" / "fake_gh.py"
BASE, C1, HEAD = "b" * 40, "1" * 40, "2" * 40
RANGE = f"{BASE[:7]}..{HEAD[:7]}"
ORCH, REVIEWER, APPROVER = "session_orch1", "session_rev1", "session_orch1"
SLUG = repo_slug.resolve(owner=merge_ready.OWNER)
STATE, PREVIOUS = 1088, 1012  # the numbers of the fake state issues
APPROVAL_ID = "5001"


def block(rnd: int, found: list[dict[str, Any]], role: str = "reviewer", head: str = HEAD, verdict: str = "changes_requested", session: str = REVIEWER) -> str:
    data = {"round": rnd, "reviewed_range": f"{BASE[:7]}..{head[:7]}", "findings": found, "verdict": verdict}
    return "```json\n" + json.dumps(data) + f"\n```\n\nWORKER-RESULT\nstatus: done\nrole: {role}\nsession: {session}\npr: 7\n"


def finding(fid: str = "R1-01", severity: str = "major", status: str = "open") -> dict[str, Any]:
    return {
        "id": fid,
        "severity": severity,
        "status": status,
        "area": "general",
        "title": "Missing check",
        "file": "app/src/main/kotlin/x/Y.kt",
        "line": 3,
        "detail": "Failing scenario: an empty list",
        "recommend": "defer",
        "recommend_reason": "larger than the PR",
    }


def comment(cid: int, body: str, assoc: str = "OWNER", login: str = "bondo") -> dict[str, Any]:
    return {
        "id": cid,
        "body": body,
        "author_association": assoc,
        "user": {"login": login},
        "created_at": "2026-12-01T10:00:00Z",
        "updated_at": "2026-12-01T10:00:00Z",
    }


SLOW_OK = [{"id": 10 + i, "name": n, "status": "completed", "conclusion": "success", "app": {"id": 15368}} for i, n in enumerate(merge_ready.SLOW_JOBS)]


def state_issue(number: int, closed_at: str | None) -> dict[str, Any]:
    owned = {"number": number, "user": {"login": "bondo"}, "author_association": "OWNER", "labels": [{"name": "orchestrator-state"}]}
    return {**owned, "state": "open" if closed_at is None else "closed", "closed_at": closed_at, "updated_at": closed_at}


def make_world(comments: list[dict[str, Any]], labels: tuple[str, ...] | list[str] = ()) -> dict[str, Any]:
    pr = {
        "number": 7,
        "title": "M1-254: a thing",
        "body": "Scope",
        "author_association": "OWNER",
        "created_at": "2026-12-19T00:00:00Z",
        "state": "open",
        "merged": False,
        "base": {"ref": "main", "sha": BASE},
        "head": {"ref": "m1/thing-7", "sha": HEAD},
        "mergeable_state": "clean",
        "changed_files": 2,
        "commits": 2,
        "labels": [{"name": x} for x in labels],
    }
    run = {"id": 1, "name": "unit", "status": "completed", "conclusion": "success", "app": {"id": 1, "slug": "github-actions"}}
    return {
        "pr": pr,
        "comments": comments,
        "issue_comments": {str(STATE): [], str(PREVIOUS): []},
        "comment_by_id": {},
        "issues": {str(n): state_issue(n, closed) for n, closed in ((STATE, None), (PREVIOUS, "2026-12-18T21:03:28Z"))},
        "next_issue": 100,
        "tasks_toml": {},
        "check_runs": [run, *SLOW_OK],
        "statuses": [],
        "rules": [{"type": "required_status_checks", "parameters": {"required_status_checks": [{"context": "unit"}]}}],
        "compare": {"status": "ahead", "merge_base_commit": {"sha": BASE}, "base_commit": {"sha": BASE}},
        "commits": [
            {"sha": C1, "parents": [{"sha": BASE}], "commit": {"message": "test first"}},
            {"sha": HEAD, "parents": [{"sha": C1}], "commit": {"message": "code"}},
        ],
        "commit_files": {C1: ["app/src/test/kotlin/x/YTest.kt"], HEAD: ["app/src/main/kotlin/x/Y.kt"]},
        "files": [
            {"filename": "app/src/test/kotlin/x/YTest.kt", "status": "added", "additions": 40, "deletions": 0, "patch": "@@ -0,0 +1 @@\n+test"},
            {"filename": "app/src/main/kotlin/x/Y.kt", "status": "added", "additions": 30, "deletions": 0, "patch": "@@ -0,0 +1 @@\n+code"},
        ],
    }


class World(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory(prefix="pipeline-e2e-")
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)
        shim = self.dir / "bin" / "gh"
        shim.parent.mkdir()
        shim.write_text(f'#!/bin/sh\nexec "{sys.executable}" -I "{FAKE}" "$@"\n', encoding="utf-8")
        shim.chmod(0o755)
        self.world = self.dir / "world.json"
        self.env = {k: v for k, v in os.environ.items() if not k.startswith(("CLAUDE_CODE", "GH_", "GITHUB_"))}
        self.env.update(PATH=f"{shim.parent}{os.pathsep}{os.environ['PATH']}", FAKE_GH_WORLD=str(self.world), GH_TOKEN="x")

    def put(self, w: dict[str, Any]) -> None:
        self.world.write_text(json.dumps(w), encoding="utf-8")

    def get(self) -> dict[str, Any]:
        world: dict[str, Any] = json.loads(self.world.read_text(encoding="utf-8"))
        return world

    def edit(self, fn: Callable[[dict[str, Any]], object]) -> None:
        w = self.get()
        fn(w)
        self.put(w)

    def run_script(self, name: str, *args: str) -> tuple[int, str, str]:
        done = subprocess.run([sys.executable, "-I", str(HERE / name), *args], capture_output=True, text=True, env=self.env, cwd=self.dir, timeout=120)
        return done.returncode, done.stdout, done.stderr

    def facts(self, *extra: str) -> tuple[int, str, str]:
        return self.run_script("approve_facts.py", "--pr", "7", "--sha", HEAD, "--low-risk", *extra)

    def merge(self, sha: str = HEAD, approval: str = APPROVAL_ID) -> tuple[int, str, str]:
        return self.run_script("merge_ready.py", "--approval", approval, "7", sha, "owner-batch")

    def post_record(self, line: str, **over: object) -> None:
        record = {**comment(int(APPROVAL_ID), line), **over}
        self.edit(lambda w: w["comment_by_id"].update({APPROVAL_ID: {**record, "issue_url": f"https://api.github.com/repos/{SLUG}/issues/{STATE}"}}))

    def defer(self) -> tuple[int, str, str]:
        return self.run_script(
            "defer.py",
            "--pr",
            "7",
            "--finding",
            "R1-01",
            "--target",
            "M1",
            "--decider",
            ORCH,
            "--task",
            "M1-254",
            "--not-small",
            "about 120 lines in two modules",
            "--criteria-independent",
            "no acceptance test uses it",
            "--not-regression",
            "the code never handled this case",
        )


class Pipeline(World):
    def test_the_whole_pipeline_from_spawn_to_the_merge_put(self) -> None:
        self.put(make_world([comment(1, block(1, [finding()]))]))
        rc, out, err = self.run_script("spawn_msg.py", "reviewer", "--pr", "7", "--orchestrator", ORCH)
        self.assertEqual(rc, 0, err)
        self.assertIn("PR #7, round 2", out)  # the canned round 1 is read as the history
        self.assertIn("R1-01 Missing check", out)
        self.assertIn(ORCH, out)
        rc, out, err = self.run_script("round_rows.py", "--pr", "7", "--batch", "M1-254")
        self.assertEqual(rc, 0, err)
        self.assertRegex(out, rf"7,1,{REVIEWER},{BASE[:7]},{HEAD[:7]},0,1,0,0,")  # one major, nothing deferred yet
        rc, out, err = self.facts()  # the open major refuses the low-risk record
        self.assertEqual(rc, 1, out)
        self.assertRegex(out, r"4 round: FAIL .*open above nit: R1-01")
        self.assertNotIn("batch approval:", out)
        rc, out, err = self.defer()
        self.assertEqual(rc, 0, err)
        self.assertIn("decision: defer R1-01 -> #100", out)
        self.assertIn("accepted: all findings above nit deferred (#100)", out)
        issue = self.get()["issues"]["100"]
        self.assertEqual({x["name"] for x in issue["labels"]}, {"follow-up", "severity:major", "target:M1", "owner-ok"})
        self.edit(lambda w: w["comments"].append(comment(2, "decision: defer R1-01 -> #100 (target M1)")))
        rc, out, err = self.facts("--record", APPROVER)
        self.assertEqual(rc, 0, out + err)
        self.assertNotIn("FAIL", out)
        record = re.search(r"^batch approval: .*$", out, re.M)
        self.assertTrue(record, out)
        assert record is not None
        self.assertIn(f"#7@{HEAD}", record.group(0))
        self.post_record(record.group(0))
        rc, out, err = self.merge()
        self.assertEqual(rc, 0, out + err)
        w = self.get()
        self.assertTrue(w["pr"]["merged"])
        self.assertEqual(w["merged_with"]["sha"], HEAD)
        self.assertEqual(w["merged_with"]["merge_method"], "squash")
        puts = [c for c in w["log"] if c[0] == "PUT"]
        self.assertEqual(len(puts), 1, puts)
        self.assertTrue(puts[0][1].endswith("/pulls/7/merge"))

    def test_a_disputed_major_blocks_the_record_and_the_deferral_link_does_not_clear_it(self) -> None:  # M1-249
        self.put(make_world([comment(1, block(1, [finding(status="disputed")])), comment(2, "decision: defer R1-01 -> #100")]))
        rc, out, _ = self.facts("--record", APPROVER)
        self.assertEqual(rc, 1, out)
        self.assertRegex(out, r"open above nit: R1-01")
        self.assertNotIn("batch approval:", out)

    def test_a_round_block_quoted_by_a_non_reviewer_counts_for_nothing(self) -> None:  # M1-251
        quoted = block(1, [], role="implementer", verdict="ready_nits_only")
        self.put(make_world([comment(1, quoted)]))
        rc, out, _ = self.facts("--record", APPROVER)
        self.assertEqual(rc, 1, out)
        self.assertRegex(out, r"4 round: FAIL no finished findings round")
        self.assertNotIn("batch approval:", out)
        self.assertEqual(self.run_script("round_rows.py", "--pr", "7", "--batch", "M1-254")[0], 1)

    def test_a_round_that_stops_before_the_head_does_not_cover_it(self) -> None:
        self.put(make_world([comment(1, block(1, [], head=C1, verdict="ready_nits_only"))]))
        rc, out, _ = self.facts("--record", APPROVER)
        self.assertEqual(rc, 1, out)
        self.assertIn("does not cover head", out)

    def test_a_veto_on_the_state_issue_refuses_the_record(self) -> None:
        # trace: M2-138.1
        w = make_world([comment(1, block(1, [], verdict="ready_nits_only"))])
        w["issue_comments"][str(STATE)] = [comment(9, "veto #7\nnot this one")]
        self.put(w)
        rc, out, _ = self.facts("--record", APPROVER)
        self.assertEqual(rc, 1, out)
        self.assertRegex(out, r"6 veto: FAIL veto #7")
        self.assertNotIn("batch approval:", out)

    def test_a_clean_review_gives_a_record_and_the_labels_and_a_red_check_still_refuse(self) -> None:
        self.put(make_world([comment(1, block(1, [], verdict="ready_nits_only"))], labels=["risk:high"]))
        rc, out, _ = self.facts("--record", APPROVER)
        self.assertEqual(rc, 1, out)
        self.assertRegex(out, r"2 low-risk labels: FAIL .*risk:high")
        w = make_world([comment(1, block(1, [], verdict="ready_nits_only"))])
        w["check_runs"][0]["conclusion"] = "failure"
        self.put(w)
        rc, out, _ = self.facts()
        self.assertEqual(rc, 1, out)
        self.assertRegex(out, r"5 checks: FAIL .*failure")


class Merge(World):
    """merge_ready.py on a world that holds a record approve_facts printed."""

    def setUp(self) -> None:
        super().setUp()
        self.put(make_world([comment(1, block(1, [], verdict="ready_nits_only"))]))
        record = re.search(r"^batch approval: .*$", self.facts("--record", APPROVER)[1], re.M)
        assert record is not None
        self.line = record.group(0)

    def refused(self, rc_out_err: tuple[int, str, str], reason: str) -> None:
        rc, out, err = rc_out_err
        self.assertEqual(rc, 1, out + err)
        self.assertRegex(err, reason)
        self.assertFalse(self.get().get("merged_with"), "a refused merge never reaches the PUT")

    def test_a_record_from_a_clean_review_merges(self) -> None:
        self.post_record(self.line)
        self.assertEqual(self.merge()[0], 0)
        self.assertTrue(self.get()["pr"]["merged"])

    def test_an_edited_approval_refuses(self) -> None:
        self.post_record(self.line, updated_at="2026-12-01T11:00:00Z")
        self.refused(self.merge(), r"edited after it was posted")

    def test_an_approval_by_another_account_refuses(self) -> None:
        self.post_record(self.line, user={"login": "mallory"}, author_association="CONTRIBUTOR")
        self.refused(self.merge(), r"not by the owner")

    def test_a_note_that_is_not_the_one_approve_facts_prints_refuses(self) -> None:
        self.post_record(self.line.replace("approve_facts.py PASS", "approve_facts.py FAIL"))
        self.refused(self.merge(), r"low-risk record")

    # trace: M2-297
    def test_a_veto_after_the_record_refuses(self) -> None:
        self.post_record(self.line)
        self.edit(lambda w: w["issue_comments"].update({str(STATE): [comment(9, "veto #7")]}))
        self.refused(self.merge(), r"low-risk record: veto fails")

    # trace: M2-297
    def test_a_round_with_an_open_major_after_the_record_refuses(self) -> None:
        self.post_record(self.line)
        self.edit(lambda w: w["comments"].append(comment(2, block(2, [finding()]))))
        self.refused(self.merge(), r"low-risk record: round fails")

    def test_a_moved_head_refuses(self) -> None:
        self.post_record(self.line)
        self.edit(lambda w: w["pr"]["head"].update(sha="3" * 40))
        self.refused(self.merge(), r"the PR changed since it was reviewed")


class FakeGhConcurrency(World):  # R1-01 of #1193: approve_facts asks for the commits of a PR side by side
    def test_calls_at_once_all_answer_and_every_log_entry_is_kept(self) -> None:
        self.put(make_world([]))
        path = f"repos/{SLUG}/commits/{HEAD}"
        calls = 24
        procs = [
            subprocess.Popen(
                [sys.executable, "-I", str(FAKE), "api", "-X", "GET", path], env=self.env, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True
            )
            for _ in range(calls)
        ]
        results = [(p.communicate(timeout=60), p.returncode) for p in procs]
        failed = [(err, code) for (_, err), code in results if code != 0]
        self.assertEqual(failed, [])
        self.assertEqual(len([e for e in self.get()["log"] if e[1] == path]), calls)


if __name__ == "__main__":
    unittest.main()
