"""Tests for scripts/approve_facts.py (M1-233): the approver's mechanical facts and the checked record line.
Run: python3 -I scripts/test_approve_facts.py
"""

import base64
import io
import itertools
import json
import re
import sys
import threading
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import pr_size  # noqa: E402  # justified: must follow the sys.path insert above
import approve_facts  # noqa: E402  # justified: must follow the sys.path insert above
import gh_pages  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above

REPO = "bondo/tally"
HEAD = "a" * 40
BASE = "b" * 40
C1, C2 = "c" * 40, "d" * 40
SESSION = "session_013srDQh1pEYyCSyEJNiLWh7"
ENV = "cse_013srDQh1pEYyCSyEJNiLWh7"
CURRENT, PREVIOUS = 1088, 1012  # the numbers of the fake state issues
STATE_LIST = f"repos/{REPO}/issues?labels=orchestrator-state&state=all&per_page=100&page="


def state_issue(number, day=None):
    """An item of the issues list by label: open, or closed (and last updated) on this day of December."""
    at = None if day is None else f"2026-12-{day:02d}T10:00:00Z"
    return {
        "number": number,
        "state": "open" if day is None else "closed",
        "closed_at": at,
        "updated_at": at or "2026-12-20T10:00:00Z",
        "user": {"login": "bondo"},
        "author_association": "OWNER",
        "labels": [{"name": "orchestrator-state"}],
    }


def state_pages(*items):
    return {f"{STATE_LIST}1": list(items), f"{STATE_LIST}2": []}


class FakeApi:
    """The merge_ready.GhApi calls the script makes, answered from a dict path -> JSON (a missing path is an ApiError)."""

    def __init__(self, data):
        self.data = data

    def get(self, path):
        if path not in self.data:
            m = re.fullmatch(r"(.*/issues/\d+)", path)
            if m and f"{path}/comments" in self.data:  # a state issue object: its own comment count, as GitHub reports it
                return {"comments": len(self.data[f"{path}/comments"])}
            raise merge_ready.ApiError(path)
        if path.endswith("/pulls/7"):  # the PR's own comment count, as GitHub reports it, unless a test sets one
            counts = {"comments": path.replace("pulls", "issues") + "/comments", "commits": path + "/commits", "changed_files": path + "/files"}
            return {**{k: len(self.data[v]) for k, v in counts.items() if v in self.data}, **self.data[path]}
        return self.data[path]

    def pages(self, path, key=None):  # merge_ready's own checks still read through this
        return self.get(path)

    def _gh(self, args):
        """One page of a list endpoint as `gh api -X GET path?per_page=N&page=M` answers it."""
        path, query = args[-1].split("?", 1)
        q = dict(x.split("=") for x in query.split("&"))
        size, n = int(q["per_page"]), int(q["page"])
        return json.dumps(self.get(path)[(n - 1) * size : n * size])


def findings_comment(cid, rnd, rng, found=(), verdict="ready_nits_only", role="reviewer"):
    data = {"round": rnd, "reviewed_range": rng, "findings": list(found), "verdict": verdict}
    return {
        "id": cid,
        "author_association": "OWNER",
        "created_at": "2026-12-01T10:00:00Z",
        "body": "```json\n" + json.dumps(data) + f"\n```\nWORKER-RESULT\nstatus: done\nrole: {role}\nsession: session_r\n",
    }


def slow_runs(**conclusions):
    """One finished run of each slow job (7956734919), a success unless named otherwise."""
    return [
        {"id": 10 + i, "name": n, "status": "completed", "conclusion": conclusions.get(n, "success"), "app": {"id": 15368}}
        for i, n in enumerate(merge_ready.SLOW_JOBS)
    ]


def world(**over):
    """A PR 7 that passes every mechanical item; keyword arguments replace entries."""
    pr = {
        "head": {"sha": HEAD},
        "base": {"ref": "main", "sha": BASE},
        "title": "M1-1: a thing",
        "body": "see issue 5",
        "author_association": "OWNER",
        "created_at": "2026-12-19T00:00:00Z",
    }
    d = {
        f"repos/{REPO}/pulls/7": pr,
        f"repos/{REPO}/pulls/7/commits": [
            {"sha": C1, "parents": [{"sha": BASE}], "commit": {"message": "test first"}},
            {"sha": HEAD, "parents": [{"sha": C1}], "commit": {"message": "code"}},
        ],
        f"repos/{REPO}/pulls/7/files": [
            {"filename": "scripts/test_x.py", "additions": 50, "deletions": 0},
            {"filename": "scripts/x.py", "additions": 40, "deletions": 10},
        ],
        f"repos/{REPO}/commits/{C1}": {"files": [{"filename": "scripts/test_x.py"}]},
        f"repos/{REPO}/commits/{HEAD}": {"files": [{"filename": "scripts/x.py"}]},
        f"repos/{REPO}/compare/main...{HEAD}": {"merge_base_commit": {"sha": BASE}},
        f"repos/{REPO}/issues/7/comments": [findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}")],
        f"repos/{REPO}/issues/{CURRENT}/comments": [],
        f"repos/{REPO}/issues/{PREVIOUS}/comments": [],
        **state_pages(state_issue(CURRENT), state_issue(PREVIOUS, 18)),
        f"repos/{REPO}/rules/branches/main": [{"type": "required_status_checks", "parameters": {"required_status_checks": [{"context": "unit"}]}}],
        f"repos/{REPO}/commits/{HEAD}/check-runs": [{"id": 1, "name": "unit", "status": "completed", "conclusion": "success", "app": {"id": 1}}, *slow_runs()],
    }
    d.update(over)
    return d


def facts(data, sha=HEAD):
    return approve_facts.facts(FakeApi(data), REPO, 7, sha, None)


def fact(fs, item, label):
    """(status, text) of the one fact with this item and label."""
    got = [f[2:] for f in fs if f[:2] == (item, label)]
    assert got, f"no fact {item} {label} in {fs}"
    return got[0]


class Counting(FakeApi):
    """FakeApi that counts the state-issue comment reads, and, with a barrier, makes concurrent commit lookups prove they overlap."""

    def __init__(self, data, barrier=None):
        super().__init__(data)
        self.reads, self.barrier = [], barrier

    def _gh(self, args):
        self.reads.append(args[-1])
        return super()._gh(args)

    def get(self, path):
        if self.barrier and re.search(r"/commits/[acd]{40}$", path):
            self.barrier.wait(timeout=10)  # sequential lookups never meet here: BrokenBarrierError
        return super().get(path)


class Fetches(unittest.TestCase):  # #1021
    STATE_PATHS = (f"/issues/{CURRENT}/comments?", f"/issues/{PREVIOUS}/comments?")

    def state_reads(self, api):
        return [r for r in api.reads if any(p in r for p in self.STATE_PATHS)]

    def test_the_state_comments_are_read_once_per_issue_for_a_batch_of_prs(self):
        api, cache = Counting(world()), {}
        for _ in range(3):
            approve_facts.facts(api, REPO, 7, HEAD, None, cache=cache)
        self.assertEqual(len(self.state_reads(api)), 2, api.reads)  # one page for each of the two state issues

    def test_without_a_cache_each_call_reads_again(self):
        api = Counting(world())
        for _ in range(2):
            approve_facts.facts(api, REPO, 7, HEAD, None)
        self.assertEqual(len(self.state_reads(api)), 4)

    def test_a_cached_read_still_finds_the_veto_of_each_pr(self):
        veto = {"id": 9, "author_association": "OWNER", "body": "veto #7"}
        api, cache = Counting(world(**{f"repos/{REPO}/issues/{CURRENT}/comments": [veto]})), {}
        for _ in range(2):
            fs = approve_facts.facts(api, REPO, 7, HEAD, None, cache=cache)
            self.assertEqual(fact(fs, "6", "veto")[0], "FAIL")
        fs = approve_facts.veto_facts(api, REPO, 8, "2026-12-19T00:00:00Z", None, cache)
        self.assertEqual(fs[0], "PASS")  # a veto for #7 is no veto for #8

    def test_the_commit_lookups_of_one_pr_overlap_and_keep_their_order(self):
        self.assertEqual(fact(approve_facts.facts(Counting(world(), threading.Barrier(2)), REPO, 7, HEAD, None), "3", "test-first")[0], "PASS")
        code_first = [
            {"sha": C1, "parents": [{"sha": BASE}], "commit": {"message": "code"}},
            {"sha": HEAD, "parents": [{"sha": C1}], "commit": {"message": "test"}},
        ]
        d = world(
            **{
                f"repos/{REPO}/pulls/7/commits": code_first,
                f"repos/{REPO}/commits/{C1}": {"files": [{"filename": "scripts/x.py"}]},
                f"repos/{REPO}/commits/{HEAD}": {"files": [{"filename": "scripts/test_x.py"}]},
            }
        )
        status, text = fact(approve_facts.facts(Counting(d, threading.Barrier(2)), REPO, 7, HEAD, None), "3", "test-first")
        self.assertEqual(status, "FAIL", text)  # the order of the commits still decides
        self.assertIn(C1[:7], text)


# trace: M2-138.1
class StateIssuesByLabel(unittest.TestCase):
    """M2-138.1: the veto read finds the state issues by their label. `previous` is the newest closed one, so an old issue labelled and closed
    later takes its place; every closed state issue with activity since the PR was created is read too."""

    VETO = [{"id": 9, "body": "veto #7"}]

    def veto(self, data, extra=None):
        return approve_facts.veto_facts(FakeApi(data), REPO, 7, "2026-12-19T00:00:00Z", extra)[:2]

    def test_a_late_labelled_old_issue_does_not_hide_the_veto_on_the_real_previous_one(self):
        items = (state_issue(CURRENT), state_issue(PREVIOUS, 20), state_issue(500, 22))
        d = world(**state_pages(*items), **{f"repos/{REPO}/issues/{PREVIOUS}/comments": self.VETO, f"repos/{REPO}/issues/500/comments": []})
        status, text = fact(facts(d), "6", "veto")
        self.assertEqual(status, "FAIL", text)
        self.assertIn(f"#{PREVIOUS} comment 9", text)

    def test_an_older_issue_without_activity_since_is_not_read(self):
        api = Counting(world(**state_pages(state_issue(CURRENT), state_issue(PREVIOUS, 18), state_issue(900, 3))))
        status, text, _ = approve_facts.veto_facts(api, REPO, 7, "2026-12-19T00:00:00Z", None)
        self.assertEqual((status, text), ("PASS", f"no veto #7 on #{CURRENT}, #{PREVIOUS}"))
        self.assertFalse([r for r in api.reads if "/issues/900/" in r])

    def test_the_state_issue_of_the_spawn_message_is_searched_as_well(self):
        d = world(**{f"repos/{REPO}/issues/4242/comments": self.VETO})
        self.assertEqual(self.veto(d, 4242), ("FAIL", "veto #7 at #4242 comment 9"))

    def test_only_the_current_and_previous_issue_hold_a_record_that_passes_an_item(self):
        record = {"id": 9, "author_association": "OWNER", "body": "big-pr on #7, one concern, round 1"}
        files = [{"filename": "scripts/test_x.py", "additions": 500, "deletions": 0}, {"filename": "scripts/x.py", "additions": 90, "deletions": 0}]
        pr = dict(world()[f"repos/{REPO}/pulls/7"], labels=[{"name": "big-pr"}])
        items = state_pages(state_issue(CURRENT), state_issue(PREVIOUS, 21), state_issue(900, 20))
        for issue, want in ((PREVIOUS, "PASS"), (900, "FAIL")):  # an older issue is read for vetoes only
            d = world(**items, **{f"repos/{REPO}/pulls/7": pr, f"repos/{REPO}/pulls/7/files": files, f"repos/{REPO}/issues/900/comments": []})
            d[f"repos/{REPO}/issues/{issue}/comments"] = [record]
            self.assertEqual(fact(facts(d), "3", "size")[0], want, issue)

    def test_a_state_issue_that_cannot_be_told_is_a_problem_never_a_pass(self):
        pr = {k: v for k, v in world()[f"repos/{REPO}/pulls/7"].items() if k != "created_at"}
        cases = {
            "none open": state_pages(state_issue(PREVIOUS, 18)),
            "two open": state_pages(state_issue(CURRENT), state_issue(PREVIOUS)),
            "no creation time of the PR": {f"repos/{REPO}/pulls/7": pr},
        }
        for name, over in cases.items():
            with self.subTest(name):
                out, err = io.StringIO(), io.StringIO()
                code = approve_facts.main(["--pr", "7", "--sha", HEAD], api=FakeApi(world(**over)), repo=REPO, out=out, err=err)
                self.assertEqual((code, out.getvalue()), (2, ""), err.getvalue())
                self.assertIn("PROBLEM: StateIssueError", err.getvalue())


class Truncated(unittest.TestCase):
    """A list shorter than the PR's own count (commits, changed_files, comments) is an API problem (exit 2), never a verdict (M1-253)."""

    def run_main(self, data):
        err = io.StringIO()
        code = approve_facts.main(["--pr", "7", "--sha", HEAD], api=FakeApi(data), repo=REPO, out=io.StringIO(), err=err)
        return code, err.getvalue()

    def test_a_complete_read_is_fine(self):
        self.assertEqual(self.run_main(world())[0], 0)

    def test_each_short_list_is_a_problem(self):
        for field, path in (("commits", "pulls/7/commits"), ("changed_files", "pulls/7/files"), ("comments", "issues/7/comments")):
            pr = dict(world()[f"repos/{REPO}/pulls/7"], **{field: 9})
            code, err = self.run_main(world(**{f"repos/{REPO}/pulls/7": pr}))
            self.assertEqual(code, 2, field)
            self.assertIn(f"{path}: read ", err)

    def test_a_short_state_issue_read_never_passes_a_veto(self):  # R1-01: the veto read is counted too
        for issue in (CURRENT, PREVIOUS):
            data = world(**{f"repos/{REPO}/issues/{issue}": {"comments": 3}})
            code, err = self.run_main(data)
            self.assertEqual(code, 2, issue)
            self.assertIn(f"issues/{issue}/comments: read 0 of 3", err)

    def test_more_than_one_page_is_read(self):
        many = [{"id": i, "author_association": "NONE", "body": "x"} for i in range(2, 252)]
        comments = [findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}"), *many]
        self.assertEqual(self.run_main(world(**{f"repos/{REPO}/issues/7/comments": comments}))[0], 0)


class Items(unittest.TestCase):
    def test_all_pass_and_a_moved_head_fails(self):
        fs = facts(world())
        for item, label in (("1", "head"), ("3", "size"), ("3", "test-first"), ("5", "checks"), ("6", "veto")):
            self.assertEqual(fact(fs, item, label)[0], "PASS", fs)
        self.assertFalse([f for f in fs if f[2] == "FAIL"], fs)
        self.assertEqual(fact(facts(world(), sha="e" * 40), "1", "head")[0], "FAIL")

    def test_size_counts_the_guard_pathspec(self):
        def sized(files):
            pr = dict(world()[f"repos/{REPO}/pulls/7"], changed_files=len(files))
            return fact(facts(world(**{f"repos/{REPO}/pulls/7/files": files, f"repos/{REPO}/pulls/7": pr})), "3", "size")[0]

        big = [{"filename": "a.kt", "additions": 300, "deletions": 201}]
        self.assertEqual(sized(big), "FAIL")
        ok = [
            {"filename": "a.kt", "additions": 300, "deletions": 200},
            {"filename": "x.png", "additions": 9000, "deletions": 0},
            {"filename": "gradle/wrapper/g.jar", "additions": 9, "deletions": 0},
            {"filename": "app/a.lock", "additions": 9000, "deletions": 0},
        ]
        self.assertEqual(sized(ok), "PASS")
        with self.assertRaises(gh_pages.PageError):  # a files list shorter than changed_files is never counted as small
            facts(world(**{f"repos/{REPO}/pulls/7": dict(world()[f"repos/{REPO}/pulls/7"], changed_files=9)}))

    def test_size_counts_a_whole_file_deletion(self):  # M2-135.3: no path is exempt, as in pr_size.count
        gone = {"filename": "scripts/prompt_rules.py", "status": "removed", "additions": 0, "deletions": 900}
        self.assertEqual(approve_facts.counted_lines([gone, dict(gone, filename="scripts/test_prompt_rules.py")]), 1800)

    def test_size_excludes_are_pr_sizes(self):  # the one pathspec (M1-237): pr_size.py, which guards.sh runs
        self.assertIs(approve_facts.SIZE_EXCLUDES, pr_size.EXCLUDES)

    def test_test_first(self):
        code_first = [
            {"sha": C1, "parents": [{"sha": BASE}], "commit": {"message": "code"}},
            {"sha": HEAD, "parents": [{"sha": C1}], "commit": {"message": "test"}},
        ]
        d = world(
            **{
                f"repos/{REPO}/pulls/7/commits": code_first,
                f"repos/{REPO}/commits/{C1}": {"files": [{"filename": "scripts/x.py"}]},
                f"repos/{REPO}/commits/{HEAD}": {"files": [{"filename": "scripts/test_x.py"}]},
            }
        )
        self.assertEqual(fact(facts(d), "3", "test-first")[0], "FAIL")
        self.assertIn("scripts/x.py", fact(facts(d), "3", "test-first")[1])

    def test_test_first_one_commit_with_both_fails_and_docs_only_passes(self):
        both = {
            f"repos/{REPO}/pulls/7/commits": [{"sha": HEAD, "parents": [{"sha": BASE}], "commit": {"message": "m"}}],
            f"repos/{REPO}/commits/{HEAD}": {"files": [{"filename": "scripts/x.py"}, {"filename": "scripts/test_x.py"}]},
        }
        self.assertEqual(next(f[2] for f in facts(world(**both)) if f[1] == "test-first"), "FAIL")
        docs = {
            f"repos/{REPO}/pulls/7/files": [{"filename": "docs/a.md", "additions": 1, "deletions": 0}],
            **both,
            f"repos/{REPO}/commits/{HEAD}": {"files": [{"filename": "docs/a.md"}]},
        }
        self.assertEqual(next(f[2] for f in facts(world(**docs)) if f[1] == "test-first"), "PASS")

    def test_test_first_accepts_a_compile_stub_in_the_failing_test_commit(self):  # owner decision 7688187519 item 1 on #910
        def run(stub_files, later_files, tail=()):
            commits = [
                {"sha": C1, "parents": [{"sha": BASE}], "commit": {"message": "failing tests and a stub"}},
                {"sha": HEAD, "parents": [{"sha": C1}], "commit": {"message": "real code"}},
            ]
            d = {
                f"repos/{REPO}/pulls/7/commits": commits,
                f"repos/{REPO}/commits/{C1}": {"files": [{"filename": n} for n in stub_files]},
                f"repos/{REPO}/commits/{HEAD}": {"files": [{"filename": n} for n in later_files]},
            }
            return fact(facts(world(**d)), "3", "test-first")

        status, text = run(["scripts/test_x.py", "scripts/x.py"], ["scripts/x.py"])
        self.assertEqual(status, "PASS", text)
        self.assertIn("stub", text)
        self.assertEqual(run(["scripts/test_x.py", "scripts/x.py"], ["docs/a.md"])[0], "FAIL", "the real code must follow in a later commit")
        self.assertEqual(run(["scripts/x.py"], ["scripts/test_x.py"])[0], "FAIL", "code before any test is not a stub")
        self.assertEqual(run(["scripts/x.py", "scripts/y.py"], ["scripts/test_x.py", "scripts/x.py"])[0], "FAIL", "a code-only commit before the tests")

    def test_test_first_skips_update_branch_merges(self):
        merge = {"sha": "f" * 40, "parents": [{"sha": C1}, {"sha": BASE}], "commit": {"message": "Merge branch 'main'"}}
        commits = [world()[f"repos/{REPO}/pulls/7/commits"][0], merge, world()[f"repos/{REPO}/pulls/7/commits"][1]]
        self.assertEqual(next(f[2] for f in facts(world(**{f"repos/{REPO}/pulls/7/commits": commits})) if f[1] == "test-first"), "PASS")

    def test_a_skipped_slow_job_fails_the_checks_item(self):  # 7956734919 (M2-165): a draft's skipped job is no pass
        key = f"repos/{REPO}/commits/{HEAD}/check-runs"
        status, text = fact(facts(world(**{key: [*world()[key][:1], *slow_runs(ui="skipped")]})), "5", "checks")
        self.assertEqual(status, "FAIL")
        self.assertIn("ui: skipped", text)

    def test_the_checks_item_follows_the_newest_workflow_run(self):  # #1338: a replaced run's skip has the higher check run id
        key = f"repos/{REPO}/commits/{HEAD}/check-runs"

        def ui(wf, rid, conclusion="success"):
            return {
                "id": rid,
                "name": "ui",
                "status": "completed",
                "conclusion": conclusion,
                "app": {"id": 15368},
                "details_url": f"https://github.com/{REPO}/actions/runs/{wf}/job/{rid}",
            }

        base = [r for r in world()[key] if r["name"] != "ui"]
        status, text = fact(facts(world(**{key: [*base, ui(101, 10), ui(100, 99, "skipped")]})), "5", "checks")
        self.assertEqual(status, "PASS", text)
        status, text = fact(facts(world(**{key: [*base, ui(101, 10, "cancelled"), ui(100, 99)]})), "5", "checks")
        self.assertEqual(status, "FAIL", text)
        self.assertIn("ui: cancelled", text)

    def test_checks(self):
        red = [{"id": 1, "name": "unit", "status": "completed", "conclusion": "failure", "app": {"id": 1}}]
        self.assertEqual(fact(facts(world(**{f"repos/{REPO}/commits/{HEAD}/check-runs": red})), "5", "checks")[0], "FAIL")

    def test_no_closing_keyword_fact(self):  # owner decision 7695898772 item 1 on #910: the rule is gone, so no item 6 closing line and no FAIL
        pr = dict(world()[f"repos/{REPO}/pulls/7"], title="Fixes #12", body="Closes #12")
        commits = world()[f"repos/{REPO}/pulls/7/commits"]
        commits[0] = dict(commits[0], commit={"message": "fixes #3"})
        fs = facts(world(**{f"repos/{REPO}/pulls/7": pr, f"repos/{REPO}/pulls/7/commits": commits}))
        self.assertFalse([f for f in fs if f[1] == "closing"], fs)
        self.assertFalse([f for f in fs if f[2] == "FAIL"], fs)
        self.assertFalse([f for f in fs if f[0] == "7"], fs)

    # trace: M2-154
    def test_veto_on_current_and_previous_state_issue_only_for_this_pr(self):
        for issue in (CURRENT, PREVIOUS):
            d = world(**{f"repos/{REPO}/issues/{issue}/comments": [{"id": 9, "body": "veto #7"}]})
            self.assertEqual(fact(facts(d), "6", "veto")[0], "FAIL", issue)
        fails = ("\n veto #5, #7: hold", "> **veto #7**", "**Veto** #7: holding this", "veto: #7", "- veto #7", "veto #5 and #7")
        fails += (
            "veto PR #7",
            "veto of #7",
            "**Veto** of PR #7",
            "veto PRs #5, #7",
            "veto #5, and #7",
            "veto #5 or #7",
            "veto #5, or #7",  # #888
            "veto PR #5 and PR #7",
            "veto of: #7",
        )
        for body, want in [(b, "FAIL") for b in fails] + [
            (b, "PASS")
            for b in (
                "veto #70, veto #17",
                "Basis: no `veto #7` on #15",
                "veto #12 until #7 merges",
                f"batch approval: #7@{HEAD} (approver session s)\nno veto #7",
                "I will not write veto #7\nveto #7",
                "veto #12, see #7 for why",
                "veto PR #70",
                "veto of #70 or #17",
                "veto #12, and see #7",
                "veto #12 or wait for #7",
                "vetoof #7",
                "veto offer #7",
                "veto Prague #7",
                "no veto of #7",
                "veto #12 orbit #7",
            )
        ]:
            d = world(**{f"repos/{REPO}/issues/{CURRENT}/comments": [{"id": 9, "body": body}]})
            self.assertEqual(fact(facts(d), "6", "veto")[0], want, f"a veto comment's first line is `veto` and a list of PRs: {body!r}")


def deferral_world(
    labels=("follow-up", "severity:minor", "target:M1"), decision=True, link=True, source="**Finding:** R1-01\n**Source:** PR #7, review round 1", **finding
):
    found = [{"id": "R1-01", "severity": "minor", "title": "t", "status": "deferred", **finding}]
    comments = [findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}", found)]
    if decision:
        comments.append({"id": 2, "author_association": "OWNER", "body": "decision: defer R1-01 -> #52 (target M1)"})
    pr = dict(world()[f"repos/{REPO}/pulls/7"], body="### Deferred follow-ups\n- R1-01 minor -> #52 (target M1)\n" if link else "x")
    return world(
        **{
            f"repos/{REPO}/issues/7/comments": comments,
            f"repos/{REPO}/pulls/7": pr,
            f"repos/{REPO}/issues/52": {"number": 52, "labels": [{"name": n} for n in labels], "body": source},
        }
    )


class Rounds(unittest.TestCase):
    def test_last_round_kind_and_head(self):
        self.assertRegex(fact(facts(world()), "4", "round")[1], r"round 1 \(whole-diff\), range .*, covers head")
        delta = world(**{f"repos/{REPO}/issues/7/comments": [findings_comment(1, 2, f"{C1[:7]}..{C2[:7]}")]})
        self.assertRegex(fact(facts(delta), "4", "round")[1], r"round 2 \(delta\), .*does not cover head")

    def test_head_coverage_is_the_primary_reviewers_never_a_later_second_reviewers(self):  # M1-251, #937 M2
        old, new = f"{BASE[:7]}..{C1[:7]}", f"{BASE[:7]}..{HEAD[:7]}"
        late_second = [findings_comment(1, 1, old), findings_comment(2, 1, new, role="second-reviewer")]
        text = fact(facts(world(**{f"repos/{REPO}/issues/7/comments": late_second})), "4", "round")[1]
        self.assertIn("does not cover head", text)
        self.assertIn(f"range {BASE[:7]}..{C1[:7]}", text)
        only_second = [findings_comment(1, 1, new, role="second-reviewer")]
        self.assertIn("no primary reviewer", fact(facts(world(**{f"repos/{REPO}/issues/7/comments": only_second})), "4", "round")[1])
        implementer = [findings_comment(1, 1, new, role="implementer")]
        self.assertIn("no finished findings round", fact(facts(world(**{f"repos/{REPO}/issues/7/comments": implementer})), "4", "round")[1])

    def test_a_second_reviewer_labelled_reviewer_is_not_primary_for_head_coverage(self):  # R1-03 of #943: the ids decide, as in round_rows
        old, new = f"{BASE[:7]}..{C1[:7]}", f"{BASE[:7]}..{HEAD[:7]}"
        s_find = [{"id": "S1-01", "severity": "nit", "title": "t", "status": "open"}]
        comments = [findings_comment(1, 1, old), findings_comment(2, 1, new, s_find, role="reviewer")]
        text = fact(facts(world(**{f"repos/{REPO}/issues/7/comments": comments})), "4", "round")[1]
        self.assertIn("does not cover head", text)
        self.assertIn(f"range {old}", text)

    def test_a_design_reviewer_only_last_round_still_gives_head_coverage(self):  # R2-01 of #943: #246 had this shape
        r1 = findings_comment(1, 1, f"{BASE[:7]}..{C1[:7]}", [{"id": "R1-01", "severity": "minor", "title": "t", "status": "open"}])
        d2 = findings_comment(2, 2, f"{C1[:7]}..{HEAD[:7]}", [{"id": "R1-01", "severity": "minor", "title": "t", "status": "fixed"}], role="design-reviewer")
        text = fact(facts(world(**{f"repos/{REPO}/issues/7/comments": [r1, d2]})), "4", "round")[1]
        self.assertRegex(text, r"last round 2 \(delta\), range .*, covers head")
        d_only = findings_comment(3, 2, f"{C1[:7]}..{C1[:7]}", role="design-reviewer")
        self.assertIn("does not cover head", fact(facts(world(**{f"repos/{REPO}/issues/7/comments": [r1, d_only]})), "4", "round")[1])
        second = findings_comment(3, 2, f"{C1[:7]}..{HEAD[:7]}", role="second-reviewer")
        self.assertIn("no primary reviewer", fact(facts(world(**{f"repos/{REPO}/issues/7/comments": [r1, second]})), "4", "round")[1])

    def test_malformed_block_is_a_fail_not_a_crash(self):
        bad = {"id": 3, "author_association": "OWNER", "created_at": "2026-12-01T10:00:00Z", "body": '```json\n{"round": "x", "findings": []}\n```'}
        self.assertEqual(next(f[2] for f in facts(world(**{f"repos/{REPO}/issues/7/comments": [bad]})) if f[1] == "round"), "FAIL")

    def test_deferral_pass(self):
        self.assertEqual(next(f[2] for f in facts(deferral_world()) if f[1] == "deferral R1-01"), "PASS")

    def test_deferral_matches_only_a_follow_up_that_names_this_pr(self):  # #919: R1-02 matched #908, PR #904's R1-02
        for name, source in (
            ("another PR", "**Source:** PR #904, review round 1"),
            ("a longer number", "**Source:** PR #70"),
            ("none", ""),
            ("PR named off the Source line", "**Source:** PR #904, review round 1\n**Problem:** same gap as PR #7 had"),
            ("Source not at a line start", "see **Source:** PR #7"),
        ):
            with self.subTest(name):
                fs = facts(deferral_world(source=source))
                self.assertEqual(fact(fs, "4", "deferral R1-01")[0], "FAIL")
                self.assertIn("PR #7", fact(fs, "4", "deferral R1-01")[1])
        self.assertEqual(fact(facts(deferral_world(source="**Source:** PR #7, review round 2")), "4", "deferral R1-01")[0], "PASS")

    def test_a_later_decision_for_another_pr_does_not_remove_this_prs_link(self):  # R1-02 of #929
        d = deferral_world(link=False)
        comments = d[f"repos/{REPO}/issues/7/comments"]
        d[f"repos/{REPO}/issues/7/comments"] = [*comments, {"id": 3, "author_association": "OWNER", "body": "decision: defer R1-01 -> #60 (target M2)"}]
        d[f"repos/{REPO}/issues/60"] = {"number": 60, "labels": [{"name": "follow-up"}], "body": "**Source:** PR #904"}
        self.assertEqual(fact(facts(d), "4", "deferral R1-01")[0], "PASS")
        d[f"repos/{REPO}/issues/52"] = dict(d[f"repos/{REPO}/issues/52"], body="**Source:** PR #904")
        self.assertEqual(fact(facts(d), "4", "deferral R1-01")[0], "FAIL", "no follow-up names this PR")

    def test_an_open_finding_linked_to_another_prs_follow_up_stays_open(self):
        found = [{"id": "R1-01", "severity": "minor", "title": "t", "status": "open"}]
        d = deferral_world(source="**Source:** PR #904")
        decision = d[f"repos/{REPO}/issues/7/comments"][1]
        d[f"repos/{REPO}/issues/7/comments"] = [findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}", found, "changes_requested"), decision]
        fs = facts(d)
        self.assertIn("open above nit: R1-01", fact(fs, "4", "round")[1])
        self.assertFalse([f for f in fs if f[1] == "deferral R1-01"], fs)
        good = deferral_world()
        good[f"repos/{REPO}/issues/7/comments"] = d[f"repos/{REPO}/issues/7/comments"]
        self.assertIn("open above nit: none", fact(facts(good), "4", "round")[1])

    def state_decision(self, header, **finding):
        """deferral_world with no PR-side link, and the deferral only in a decision comment on the current state issue (#917)."""
        d = deferral_world(link=False, decision=False, **finding)
        d[f"repos/{REPO}/issues/{CURRENT}/comments"] = [{"id": 9, "author_association": "OWNER", "body": f"{header}\ndefer R1-01 -> #52\n"}]
        return d

    def test_a_state_issue_decision_for_another_pr_is_not_this_prs_deferral(self):  # #917: #894's `defer R1-01 -> #897` matched #913's R1-01
        d = self.state_decision("decision: deferrals of #894 in the parsed FOLLOW-UPS section 2 form (restating 7687102660):", status="open")
        d[f"repos/{REPO}/issues/52"] = dict(d[f"repos/{REPO}/issues/52"], body="")  # a follow-up with no Source line: only the header says whose it is
        fs = facts(d)
        self.assertFalse([f for f in fs if f[1] == "deferral R1-01"], fs)
        self.assertIn("open above nit: R1-01", fact(fs, "4", "round")[1])

    def test_a_state_issue_decision_for_another_pr_with_an_unreadable_follow_up_gives_no_fail(self):
        d = self.state_decision("decision: deferrals of #894:", status="open")
        del d[f"repos/{REPO}/issues/52"]
        fs = facts(d)
        self.assertFalse([f for f in fs if f[1] == "deferral R1-01"], fs)
        self.assertIn("open above nit: R1-01", fact(fs, "4", "round")[1])

    def test_a_state_issue_decision_for_this_pr_is_its_deferral(self):
        for header in ("decision: deferrals of #7:", "decision: deferrals of #7 in the parsed form (restating 7687102660):", "Decision: Deferrals of #7"):
            with self.subTest(header):
                d = self.state_decision(header)
                d[f"repos/{REPO}/issues/52"] = dict(d[f"repos/{REPO}/issues/52"], body="**Source:** PR #7, review round 1")
                self.assertEqual(fact(facts(d), "4", "deferral R1-01")[0], "PASS")

    def test_a_header_for_a_longer_pr_number_is_not_this_pr(self):
        d = self.state_decision("decision: deferrals of #70:", status="open")
        del d[f"repos/{REPO}/issues/52"]
        fs = facts(d)
        self.assertFalse([f for f in fs if f[1] == "deferral R1-01"], fs)
        self.assertIn("open above nit: R1-01", fact(fs, "4", "round")[1])

    def test_one_comment_with_two_headers_scopes_each_group(self):
        d = deferral_world(link=False, decision=False)
        d[f"repos/{REPO}/issues/{CURRENT}/comments"] = [
            {
                "id": 9,
                "author_association": "OWNER",
                "body": "decision: deferrals of #894:\ndefer R1-01 -> #897\n\ndecision: deferrals of #7:\ndefer R1-01 -> #52\n",
            }
        ]
        fs = facts(d)
        self.assertEqual(fact(fs, "4", "deferral R1-01")[0], "PASS")
        self.assertIn("-> #52", fact(fs, "4", "deferral R1-01")[1])

    def test_deferral_without_decision_comment_issue_link_or_label(self):
        self.assertEqual(fact(facts(deferral_world(decision=False)), "4", "deferral R1-01"), ("FAIL", "no `decision` comment names it"))
        self.assertEqual(next(f[2] for f in facts(deferral_world(link=False, decision=False)) if f[1] == "deferral R1-01"), "FAIL")
        self.assertEqual(fact(facts(deferral_world(labels=("follow-up", "severity:minor"))), "4", "deferral R1-01"), ("FAIL", "issue #52 lacks label target:"))

    def test_deferral_severity_rules(self):
        """FOLLOW-UPS 2: a blocker is never deferred; a major or protected-area deferral carries `owner-ok`; the severity label matches."""

        def got(labels, **finding):
            return fact(facts(deferral_world(labels, **finding)), "4", "deferral R1-01")

        base = ("follow-up", "target:M1")
        for labels, finding, want in (
            ((*base, "severity:blocker", "owner-ok"), {"severity": "blocker"}, "blocker"),
            ((*base, "severity:major"), {"severity": "major"}, "owner-ok"),
            ((*base, "severity:major"), {}, "severity:minor"),
            ((*base, "severity:minor"), {"area": "Sync-merge"}, "owner-ok, area:sync-merge"),
        ):
            with self.subTest(finding=finding):
                self.assertEqual((got(labels, **finding)[0], want in got(labels, **finding)[1]), ("FAIL", True), got(labels, **finding))
        self.assertEqual(got((*base, "severity:major", "owner-ok"), severity="major")[0], "PASS")
        self.assertEqual(got((*base, "severity:nit"), severity="nit", area="process")[0], "PASS")

    def test_open_minor_is_above_nit_and_a_deferred_one_is_not(self):
        found = [{"id": "R1-01", "severity": "minor", "title": "t", "status": "open"}, {"id": "R1-02", "severity": "nit", "title": "n", "status": "open"}]
        rnd = world(**{f"repos/{REPO}/issues/7/comments": [findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}", found, "changes_requested")]})
        self.assertIn("open above nit: R1-01", fact(facts(rnd), "4", "round")[1])
        self.assertIn("open above nit: none", fact(facts(deferral_world()), "4", "round")[1])


def patch(*lines):
    """A unified-diff hunk as the commits API gives it: each line already starts with `+`, `-` or a space."""
    return "@@ -1,9 +1,9 @@ dependencies {\n" + "\n".join(lines)


def changed(name, *lines, status="modified"):
    return {"filename": name, "status": status, **({"patch": patch(*lines)} if lines else {})}


BUILD, CATALOG, METADATA = "app/build.gradle.kts", "gradle/libs.versions.toml", "gradle/verification-metadata.xml"
INTENTS = "+    androidTestImplementation(libs.androidx.test.espresso.intents)"
ALIAS = '+androidx-test-espresso-intents = { module = "androidx.test.espresso:espresso-intents", version.ref = "androidxTestEspresso" }'
CHECKSUMS = (  # as d3258ed (#999) added them
    '+      <component group="androidx.test.espresso" name="espresso-intents" version="3.7.0">',
    '+         <artifact name="espresso-intents-3.7.0.aar">',
    '+            <sha256 value="cc757d59a440e36da54fb97e1455cdfd55f666a48484f11f47b16fe31e246be1" origin="Generated by Gradle"/>',
    "+         </artifact>",
    "+      </component>",
)
FLOW_TEST = changed("app/src/androidTest/kotlin/x/JourneyTest.kt", "+class JourneyTest")
UNIT_TEST = changed("app/src/test/kotlin/x/ThingTest.kt", "+class ThingTest")
PRODUCTION = changed("app/src/main/kotlin/x/Thing.kt", "+class Thing")
DEPENDENCY = (changed(BUILD, " dependencies {", INTENTS), changed(CATALOG, ALIAS), changed(METADATA, *CHECKSUMS))


class TestOnlyDependency(unittest.TestCase):  # owner decision 7804682580 (ORCHESTRATION §2.0), case #999 commit d3258ed
    def first(self, *commits, pr_files=None):
        """(status, text) of the test-first fact for a PR of these commits; the PR's files are their union unless given."""
        shas = [C1, C2, "e" * 40][: len(commits)]
        shas[-1] = HEAD
        listed = [{"sha": s, "parents": [{"sha": BASE}], "commit": {"message": "m"}} for s in shas]
        files = pr_files if pr_files is not None else list({f["filename"]: f for c in commits for f in c}.values())
        data = world(**{f"repos/{REPO}/commits/{s}": {"files": list(c)} for s, c in zip(shas, commits, strict=True)})
        data[f"repos/{REPO}/pulls/7/commits"] = listed
        data[f"repos/{REPO}/pulls/7/files"] = files
        return fact(facts(data), "3", "test-first")

    def passes(self, *commits, **kw):
        status, text = self.first(*commits, **kw)
        self.assertEqual(status, "PASS", text)
        return text

    def fails(self, *commits, **kw):
        status, text = self.first(*commits, **kw)
        self.assertEqual(status, "FAIL", text)
        return text

    def test_the_999_shape_passes(self):
        self.assertIn("test-only dependency", self.passes([FLOW_TEST, *DEPENDENCY]))

    def test_code_after_the_failing_test_commit_passes(self):
        self.assertIn("comes before", self.passes([FLOW_TEST, *DEPENDENCY], [PRODUCTION]))

    def test_every_test_only_form_passes(self):
        for line in (
            "+    testImplementation(libs.turbine)",
            '+    testImplementation(project(":core:testing"))',
            '+    testImplementation(testFixtures(project(":core:data")))',
            "+    testImplementation(platform(libs.turbine))",
            "+    testImplementation(libs.turbine) // why it is here",
        ):
            with self.subTest(line=line):
                self.passes([UNIT_TEST, changed(BUILD, line, "+    // a comment", "+")])

    def test_a_new_catalog_version_and_library_that_the_test_line_uses_pass(self):
        library = '+app-turbine = { group = "app.cash", name = "turbine", version.ref = "turbine" }'
        catalog = changed(CATALOG, "+# why", '+turbine = "1.2.0"', " [libraries]", library)
        self.passes([UNIT_TEST, changed(BUILD, "+    testImplementation(libs.app.turbine)"), catalog])

    def test_a_test_dependency_beside_a_compile_stub_passes_when_code_follows(self):
        self.assertIn("compile stub", self.passes([FLOW_TEST, *DEPENDENCY, PRODUCTION], [PRODUCTION]))

    def test_production_code_beside_it_with_no_later_code_commit_fails(self):
        self.assertIn(PRODUCTION["filename"], self.fails([FLOW_TEST, *DEPENDENCY, PRODUCTION]))

    def test_an_ordinary_dependency_is_not_test_only(self):
        for line in ("+    implementation(libs.androidx.test.espresso.intents)", "+    debugImplementation(libs.x)", "+    api(libs.x)", "+    ksp(libs.x)"):
            with self.subTest(line=line):
                self.fails([FLOW_TEST, changed(BUILD, line)])

    def test_an_ordinary_dependency_is_no_compile_stub_either(self):  # 7804682580: still FAIL when it also changes a non-test dependency
        bump = changed(CATALOG, '-kotlin = "2.4.21"', '+kotlin = "2.5.0"')
        for extra in (
            [changed(BUILD, INTENTS, "+    implementation(libs.x)"), changed(CATALOG, ALIAS)],
            [changed(BUILD, "-    implementation(libs.x)")],
            [changed(BUILD, INTENTS), bump],
        ):
            with self.subTest(extra=extra):
                self.assertIn("no compile stub", self.fails([FLOW_TEST, *extra], [PRODUCTION]))

    def test_a_build_file_change_beyond_test_dependency_lines_is_not_test_only(self):
        for lines in (
            (INTENTS, "+    minSdk = 21"),
            (INTENTS, "-    androidTestImplementation(libs.androidx.test.runner)"),
            ("+    androidTestImplementation(libs.a); implementation(libs.b)",),
            ("+    androidTestImplementation(libs.a) { because(implementation(libs.b)) }",),
            (INTENTS, "+    /*"),
            ("+    // only a comment",),
        ):
            with self.subTest(lines=lines):
                self.fails([FLOW_TEST, changed(BUILD, *lines)])

    def test_a_catalog_entry_no_added_test_line_uses_is_not_test_only(self):
        for line in (
            '+other = { module = "a:b", version = "1" }',
            '+unused = "1.0"',
            '+    "androidx-test-espresso-intents",',
            '+androidx-test-espresso-intents = { id = "a.plugin", version = "1" }',
        ):
            with self.subTest(line=line):
                self.fails([FLOW_TEST, changed(BUILD, INTENTS), changed(CATALOG, ALIAS, line)])

    # trace: M2-219.2
    def test_a_catalog_alias_that_takes_over_an_existing_one_is_not_test_only(self):  # R4-01 of #1527: zxing-core, which the app ships
        build = changed(BUILD, "+    testImplementation(libs.zxing.core)")
        self.fails([UNIT_TEST, build, changed(CATALOG, '+zxing_core = { module = "a:b", version = "9" }')])
        self.passes([UNIT_TEST, build, changed(CATALOG, '+zxing-core = { module = "a:b", version = "9" }')])

    def test_verification_metadata_beyond_added_checksums_is_not_test_only(self):
        for line in (
            '+         <trust group=".*" regex="true"/>',
            "+      <verify-metadata>false</verify-metadata>",
            '+               <also-trust value="00"/>',
            '-            <sha256 value="00" origin="Generated by Gradle"/>',
        ):
            with self.subTest(line=line):
                self.fails([FLOW_TEST, changed(BUILD, INTENTS), changed(METADATA, *CHECKSUMS, line)])

    def test_the_dependency_needs_a_test_of_its_module_and_source_set_in_the_same_commit(self):
        other_module = changed("core/data/src/androidTest/kotlin/x/OtherTest.kt", "+class OtherTest")
        for commit in ([*DEPENDENCY], [UNIT_TEST, *DEPENDENCY], [other_module, *DEPENDENCY], [FLOW_TEST, changed(BUILD, "+    testImplementation(libs.x)")]):
            with self.subTest(commit=[f["filename"] for f in commit]):
                self.fails(commit)

    def test_catalog_or_metadata_without_a_test_dependency_line_stays_code(self):
        for file in (changed(CATALOG, ALIAS), changed(METADATA, *CHECKSUMS)):
            with self.subTest(file=file["filename"]):
                self.fails([FLOW_TEST, file])

    def test_an_unreadable_patch_or_a_new_build_file_is_not_test_only(self):
        for file in (changed(BUILD), changed(METADATA), changed(BUILD, INTENTS, status="added")):
            with self.subTest(file=file):
                self.fails([FLOW_TEST, changed(BUILD, INTENTS), file] if file["filename"] != BUILD else [FLOW_TEST, file])

    def test_a_dependency_change_only_a_merge_commit_shows_is_not_passed_over(self):
        pr_files = [FLOW_TEST, changed(BUILD, INTENTS, "+    implementation(libs.x)")]
        self.assertIn(BUILD, self.fails([FLOW_TEST, changed(BUILD, INTENTS)], pr_files=pr_files))

    def test_a_test_only_dependency_no_commit_shows_is_no_pass(self):  # R1-02 of #1317: a merge commit's, so no commit added it with its test
        self.fails([UNIT_TEST], pr_files=[UNIT_TEST, changed(BUILD, "+    testImplementation(libs.turbine)")])

    def test_a_dependency_file_change_that_is_not_test_only_is_no_compile_stub_in_any_form(self):  # fail closed: no list of forms
        build_lines = (
            '+    "benchmarkImplementation"(libs.x)',
            '+    dependencies.add("releaseImplementation", libs.x)',
            "+    detektPlugins(libs.x)",
            "+    implementation (libs.x)",
            "+    dependencies { implementation(libs.x) }",
            "+    testImplementation(libs.a); implementation(libs.x)",
            "+        libs.x,",
            "+    testFixturesApi(libs.x)",
            "+    alias(libs.plugins.x)",
        )
        files = [changed(BUILD, line) for line in build_lines]
        files += [changed(BUILD), changed(CATALOG, '+    "some-library",'), changed(METADATA, '+         <trust group=".*"/>')]
        for file in files:
            with self.subTest(file=file):
                self.assertIn("no compile stub", self.fails([FLOW_TEST, file], [PRODUCTION]))

    def test_a_character_that_ends_a_line_elsewhere_hides_nothing(self):  # str.splitlines splits on more than the diff does
        for file in (
            changed(BUILD, INTENTS + "\x0c; implementation(libs.x)"),
            changed(BUILD, INTENTS, "+    // why\r    implementation(libs.x)"),
            changed(BUILD, INTENTS + "\u2028implementation(libs.x)"),
            changed(BUILD, INTENTS, "+    // why\x85implementation(libs.x)"),
        ):
            with self.subTest(file=file):
                self.fails([FLOW_TEST, file])
                self.fails([FLOW_TEST, file], [PRODUCTION])
        for end in ("\u2028", "\r"):
            with self.subTest(end=end):
                hidden = changed(METADATA, "+      </component>" + end + '<trust group=".*" regex="true"/>')
                self.fails([FLOW_TEST, changed(BUILD, INTENTS), hidden])

    # trace: M2-219.2
    def test_a_comment_mark_in_an_added_build_line_is_no_test_only_dependency(self):  # inside a block comment it would end or open one
        for line in ("+    // */", "+    // /*", "+    testImplementation(libs.a) // */"):
            with self.subTest(line=line):
                self.fails([FLOW_TEST, changed(BUILD, INTENTS, line)])

    def test_a_deleted_test_a_resource_or_another_source_set_is_no_test_of_the_dependency(self):
        line = changed(BUILD, "+    testImplementation(libs.turbine)")
        for other in (
            {**UNIT_TEST, "status": "removed"},
            changed("app/src/test/resources/a.txt", "+a"),
            changed("app/src/testDebug/kotlin/x/ThingTest.kt", "+class ThingTest"),
        ):
            with self.subTest(other=other["filename"], status=other["status"]):
                self.fails([other, line])


class Record(unittest.TestCase):
    ENTRIES = [(7, HEAD), (8, "9" * 40)]

    def test_line(self):
        self.assertEqual(approve_facts.record_line(self.ENTRIES, SESSION, ENV), f"batch approval: #7@{HEAD}, #8@{'9' * 40} (approver session {SESSION})")

    def test_session_must_match_environment_and_entries_must_exist(self):
        with self.assertRaises(approve_facts.RecordError):
            approve_facts.record_line([], SESSION, ENV)
        for bad in ("session_other", "session_013srDQh1pEYyCSyEJNiLWh7x", "cse_013srDQh1pEYyCSyEJNiLWh7", "", "session_a b", "session_"):
            with self.assertRaises(approve_facts.RecordError, msg=bad):
                approve_facts.record_line(self.ENTRIES, bad, ENV)

    def test_format_only_without_environment_id(self):
        for env in (None, "", "local_x"):
            self.assertIn(SESSION, approve_facts.record_line(self.ENTRIES, SESSION, env))
        with self.assertRaises(approve_facts.RecordError):
            approve_facts.record_line(self.ENTRIES, "implementer", None)

    def test_line_is_an_approval_merge_ready_reads(self):
        self.assertEqual(merge_ready.approval_entries(approve_facts.record_line(self.ENTRIES, SESSION, ENV)), [(7, HEAD), (8, "9" * 40)])


KT = "kotlin/dk/bjarkebjarke/tally"
LR_CODE, LR_TEST = f"core/testing/src/main/{KT}/testing/Fake.kt", f"core/testing/src/test/{KT}/testing/FakeTest.kt"


def tasks_at(base, head):
    """The contents API answers for docs/tasks.toml at the merge base and the head; rows are id -> (assignee, status, depends_on)."""

    def toml(rows):
        text = "".join(
            f'[[task]]\nid = "{i}"\nmilestone = "M1"\nstatus = "{st}"\nassignee = "{a}"\ndepends_on = {json.dumps(d)}\n\n' for i, (a, st, d) in rows.items()
        )
        return {"content": base64.b64encode(text.encode()).decode()}

    return {f"repos/{REPO}/contents/docs/tasks.toml?ref={BASE}": toml(base), f"repos/{REPO}/contents/docs/tasks.toml?ref={HEAD}": toml(head)}


ROWS: dict[str, tuple[str, str, list[str]]] = {"M1-5": ("implementer", "todo", []), "M1-O4": ("owner", "todo", [])}
NEW_ROWS = {**ROWS, "M1-300": ("implementer", "todo", ["M1-5"])}


def lr_world(files=(), labels=(), comments=None, state=(), **over):
    """A PR 7 that passes every low-risk fact: a core/testing change, test first, a clean round through the head; `files` are added."""
    files = [
        {"filename": LR_TEST, "additions": 20, "deletions": 0, "patch": "+fun t() = 1"},
        {"filename": LR_CODE, "additions": 20, "deletions": 0, "patch": "+fun f() = 1"},
        *files,
    ]
    pr = dict(world()[f"repos/{REPO}/pulls/7"], changed_files=len(files), labels=[{"name": n} for n in labels])
    return world(
        **{
            f"repos/{REPO}/pulls/7": pr,
            f"repos/{REPO}/pulls/7/files": files,
            f"repos/{REPO}/commits/{C1}": {"files": [{"filename": LR_TEST}]},
            f"repos/{REPO}/commits/{HEAD}": {"files": [{"filename": LR_CODE}]},
            f"repos/{REPO}/issues/{CURRENT}/comments": list(state),
            **({f"repos/{REPO}/issues/7/comments": comments} if comments is not None else {}),
            **over,
        }
    )


def lr(data):
    return approve_facts.facts(FakeApi(data), REPO, 7, HEAD, None, low_risk=True)


def entry(name, patch=None):
    return {"filename": name, "additions": 1, "deletions": 0, **({"patch": patch} if patch is not None else {})}


class LowRisk(unittest.TestCase):
    """Owner decision 7680868799 item 1 (#884): the orchestrator's own record needs approve_facts.py --low-risk to pass; items 2 and 4 become facts."""

    def test_clean_low_risk_pr_passes_every_fact(self):
        fs = lr(lr_world())
        self.assertFalse([f for f in fs if f[2] != "PASS"], fs)
        for label in ("low-risk scope", "low-risk labels", "goldens", "task rows"):
            self.assertEqual(fact(fs, "2", label)[0], "PASS", label)
        self.assertEqual(fact(fs, "4", "round")[0], "PASS")
        self.assertEqual(fact(facts(lr_world()), "4", "round")[0], "INFO", "without --low-risk the round stays a fact for the approver")
        self.assertFalse([f for f in facts(lr_world()) if f[1].startswith("low-risk")], "the approver's run has no low-risk lines")

    def test_scope_passes_low_risk_owner_only_paths(self):
        for name in (
            "app/src/main/kotlin/other/pkg/A.kt",
            "app/src/test/screenshots/A_en_light.png",
            "docs/diagram.svg",
            "docs/tasks.toml",
            f"core/testing/src/main/{KT}/testing/More.kt",
            f"app/src/main/{KT}/ui/Screen.kt",
        ):
            with self.subTest(name):
                self.assertEqual(fact(lr(lr_world([entry(name, "+val x = 1")], labels=("golden-update",))), "2", "low-risk scope")[0], "PASS")

    def test_scope_fails_process_files_tooling_gates_and_protected_paths(self):  # product, privacy, design docs: DECISIONS.md RA1
        for name in (
            "scripts/x.py",
            ".claude/settings.json",
            "docs/ORCHESTRATION.md",
            "agents/prompts/approver.md",
            "CLAUDE.md",
            "REVIEW.md",
            ".github/workflows/ci.yml",
            f"app/src/test/{KT}/architecture/LayersTest.kt",
            "app/build.gradle.kts",
            "core/testing/build.gradle.kts",
            "app/src/main/res/xml/backup_rules.xml",
            "docs/privacy/policy.md",
            "firebase/firestore.rules",
            f"app/src/test/{KT}/ProjectConfig.kt",
            "docs/reviews/r.md",
            "design/tokens.json",
            "docs/product/flows.md",
            "docs/SECURITY.md",
            "gradle/libs.versions.toml",
            "docs/FOLLOW-UPS.md",
            f"app/src/test/{KT}/NoNetworkTest.kt",
            "app/src/test/screenshots/../../../../scripts/x.py",
            "config/licensee/google-sdk-terms.txt",
            f"core/testing/src/test/{KT}/testing/architecture/LayersTest.kt",
            f"core/testing/src/test/{KT}/testing/NoNetworkTest.kt",
            f"core/testing/src/main/{KT}/testing/BlockingSelectorProvider.kt",
            "docs/tools/run.sh",
            "docs/.claude/settings.json",
        ):
            with self.subTest(name):
                status, text = fact(lr(lr_world([entry(name, "+val x = 1")])), "2", "low-risk scope")
                self.assertEqual(status, "FAIL")
                self.assertIn(name, text)

    def test_a_renamed_process_file_fails_the_scope(self):  # R3-01 of #894
        moved = dict(entry("docs/old.svg", "+x"), status="renamed", previous_filename="REVIEW.md")
        self.assertIn("REVIEW.md", fact(lr(lr_world([moved])), "2", "low-risk scope")[1])

    def test_kotest_project_config_or_an_unreadable_kotlin_diff_fails(self):  # merge_ready.py checks this content for `general` only
        for name, f in (
            ("config", entry(f"app/src/test/{KT}/Config.kt", "+object Config : AbstractProjectConfig()")),
            ("no patch", entry(f"app/src/main/{KT}/ui/Big.kt")),
        ):
            with self.subTest(name):
                self.assertEqual(fact(lr(lr_world([f])), "2", "low-risk scope")[0], "FAIL")

    def test_generals_content_checks_fail_the_scope(self):  # R2-01 of #894: the record merges as owner-batch, which skips them
        alias = entry("app/src/main/res/values/aliases.xml", "+<item/>")
        xml = {
            f"repos/{REPO}/contents/{alias['filename']}?ref={HEAD}": {
                "content": base64.b64encode(b'<resources><item name="r" type="xml">@xml/open</item></resources>').decode()
            }
        }
        self.assertEqual(fact(lr(lr_world([alias], **xml)), "2", "low-risk scope")[0], "FAIL")
        draft = entry("docs/PLAN.md", "@@ -1,2 +1 @@\n-Status: working draft; not owner-approved (see issue #15).\n # Plan")
        self.assertIn("working draft", fact(lr(lr_world([draft])), "2", "low-risk scope")[1])

    def test_labels_risk_high_and_the_three_areas_fail(self):
        for labels, want in (
            (("risk:high",), "FAIL"),
            (("area:security-rules",), "FAIL"),
            (("area:sync-merge",), "FAIL"),
            (("area:release",), "FAIL"),
            (("area:ui", "golden-update"), "PASS"),
            ((), "PASS"),
        ):
            with self.subTest(labels):
                self.assertEqual(fact(lr(lr_world(labels=labels)), "2", "low-risk labels")[0], want)

    def test_round_must_cover_the_head_with_nothing_open_above_nit(self):
        open_minor = [{"id": "R1-01", "severity": "minor", "title": "t", "status": "open"}]
        for name, comments in (
            ("not through the head", [findings_comment(1, 2, f"{C1[:7]}..{C2[:7]}")]),
            ("no round", []),
            ("open minor", [findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}", open_minor, "changes_requested")]),
        ):
            with self.subTest(name):
                self.assertEqual(fact(lr(lr_world(comments=comments)), "4", "round")[0], "FAIL")
        nit = [{"id": "R1-01", "severity": "nit", "title": "t", "status": "open"}]
        self.assertEqual(fact(lr(lr_world(comments=[findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}", nit)])), "4", "round")[0], "PASS")

    def test_a_disputed_major_blocks_the_low_risk_round_and_is_listed(self):
        disputed = [{"id": "R1-01", "severity": "major", "title": "t", "status": "disputed"}]
        comments = [findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}", disputed, "changes_requested")]
        got = fact(lr(lr_world(comments=comments)), "4", "round")
        self.assertEqual(got[0], "FAIL")
        self.assertIn("open above nit: R1-01", got[1])
        self.assertIn("open above nit: R1-01", fact(facts(world(**{f"repos/{REPO}/issues/7/comments": comments})), "4", "round")[1])

    def test_goldens_need_the_label_and_the_note_naming_this_pr_and_head(self):
        golden = [entry("app/src/test/screenshots/A_en_light.png")]
        note = {"id": 5, "author_association": "OWNER", "body": f"golden-update: #7 at {HEAD[:7]}, round 1: goldens intended"}
        for name, labels, state, want in (
            ("no label", (), [note], "FAIL"),
            ("no note", ("golden-update",), [], "FAIL"),
            ("note for another head", ("golden-update",), [dict(note, body=f"golden-update: #7 at {C1[:7]}")], "FAIL"),
            ("note for another PR", ("golden-update",), [dict(note, body=f"golden-update: #70 at {HEAD[:7]}")], "FAIL"),
            ("note names no round", ("golden-update",), [dict(note, body=f"golden-update: #7 at {HEAD[:7]}")], "FAIL"),
            ("not the owner's account", ("golden-update",), [dict(note, author_association="NONE")], "FAIL"),
            ("label and note", ("golden-update",), [note], "PASS"),
        ):
            with self.subTest(name):
                self.assertEqual(fact(lr(lr_world(golden, labels=labels, state=state)), "2", "goldens")[0], want)

    def test_a_golden_renamed_away_needs_the_label_and_the_note(self):  # trace: M2-300 (#899)
        moved = [dict(entry("docs/screens/home.png"), status="renamed", previous_filename="app/src/test/screenshots/Home_light.png")]
        note = {"id": 5, "author_association": "OWNER", "body": f"golden-update: #7 at {HEAD[:7]}, round 1: goldens intended"}
        for name, labels, state, want in (
            ("neither", (), [], "FAIL"),
            ("no label", (), [note], "FAIL"),
            ("no note", ("golden-update",), [], "FAIL"),
            ("label and note", ("golden-update",), [note], "PASS"),
        ):
            with self.subTest(name):
                found = fact(lr(lr_world(moved, labels=labels, state=state)), "2", "goldens")
                self.assertEqual(found[0], want)
                self.assertNotIn("no golden changed", found[1])

    def test_a_golden_note_on_the_pr_counts(self):  # trace: M1-291 (#1027)
        golden = [entry("app/src/test/screenshots/A_en_light.png")]
        note = {"id": 6, "author_association": "OWNER", "body": f"golden-update: #7 at {HEAD[:7]}, round 1: goldens intended"}
        clean = findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}")
        for name, extra, want in (
            ("on the PR", note, "PASS"),
            ("another account", dict(note, author_association="NONE"), "FAIL"),
            ("edited", dict(note, created_at="a", updated_at="b"), "FAIL"),
        ):
            with self.subTest(name):
                self.assertEqual(fact(lr(lr_world(golden, labels=("golden-update",), comments=[clean, extra])), "2", "goldens")[0], want)

    def test_a_big_pr_record_on_the_pr_or_the_state_issue_counts(self):  # trace: M1-291 (#1027)
        big = [{"filename": "scripts/y.py", "additions": 900, "deletions": 0}]
        note = {"id": 6, "author_association": "OWNER", "body": "big-pr: #7, one concern"}
        clean = findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}")
        for name, on_pr, on_state, want in (
            ("on the PR", [note], [], "PASS"),
            ("on the state issue", [], [dict(note, body="big-pr on #7")], "PASS"),
            ("none", [], [], "FAIL"),
            ("another account", [dict(note, author_association="NONE")], [], "FAIL"),
            ("edited", [dict(note, created_at="a", updated_at="b")], [], "FAIL"),
            ("only a mention", [dict(note, body="R1-01: the big-pr label on #7")], [], "FAIL"),
        ):
            with self.subTest(name):
                data = lr_world(big, labels=("big-pr",), comments=[clean, *on_pr], state=on_state)
                self.assertEqual(fact(lr(data), "3", "size")[0], want)

    def goldens(self, *bodies, **fields):
        state = [{"id": 10 + i, "author_association": "OWNER", "body": b, **fields} for i, b in enumerate(bodies)]
        return fact(lr(lr_world([entry("app/src/test/screenshots/A_en_light.png")], labels=("golden-update",), state=state)), "2", "goldens")

    # trace: M2-154
    def test_the_real_forms_of_a_golden_note_pass(self):  # #983: the forms on #1012 and #1088
        for body in (
            f"golden-update: #7 at {HEAD}, round 5 (reviewer session_r, comment 9): every golden intended",
            f"golden-update: #7 at {HEAD}, re-note after own head move (MG7, owner decision 1 item 3): round 3 (x) intended",
            f"golden-update: #7 @ {HEAD}, round 2 recheck: judged intended; re-note after a head move from {C1[:7]}",
            f"golden-update: #7 at {HEAD[:8]}, round 3 (recheck): intended",
            f"golden-update: #7@{HEAD[:7]}, round 1, goldens intended\r\n\r\n---\r\n_footer_",
            f"golden-update: #7 at {HEAD}, R2: intended\n\n---\n_footer_",
        ):
            with self.subTest(body):
                self.assertEqual(self.goldens(body)[0], "PASS", body)

    # trace: M2-154
    def test_only_a_note_line_that_names_this_pr_at_this_head_counts(self):  # #983: each of these passed before
        short = HEAD[:7]
        for name, body in (
            ("a handover listing note ids", f"handover: #150 -> #151, round 4. golden-update notes: #7 at {short}, comment 9"),
            ("a note on an older head that mentions this one", f"golden-update: #7 at {C1}, round 2; {short} is not judged yet"),
            ("a note for another PR that mentions this one", f"golden-update: #70 at {HEAD}, round 2 (after #7 merged)"),
            ("a note whose PR differs, this one first named later", f"golden-update: #8 at {HEAD}, round 2, like #7"),
            ("a longer sha that only starts like the head", f"golden-update: #7 at {short}b, round 1 (not {short})"),
            ("more than 40 hex digits", f"golden-update: #7 at {HEAD}a, round 1"),
            ("fewer than 7 hex digits", f"golden-update: #7 at {HEAD[:6]}, round 1 ({short})"),
            ("a voided note", f"VOID golden-update: #7 at {HEAD}, round 1"),
            ("a struck-out note", f"~~golden-update: #7 at {HEAD}, round 1~~"),
            ("a quoted note", f"> golden-update: #7 at {HEAD}, round 1"),
            ("the note is not the first line", f"decision: see below\ngolden-update: #7 at {HEAD}, round 1"),
            ("the round is only on a later line", f"golden-update: #7 at {HEAD}: intended\nafter round 1"),
            ("no colon form", f"golden-update on #7, head {short}, round 1"),
        ):
            with self.subTest(name):
                self.assertEqual(self.goldens(body)[0], "FAIL", body)

    # trace: M2-154
    def test_the_goldens_fail_line_says_what_note_it_reads(self):  # the form is stricter since #983, so a refusal names it
        status, text = self.goldens("handover: golden-update notes follow")
        self.assertEqual(status, "FAIL")
        self.assertIn(f"first line `golden-update: #7 at {HEAD[:7]}, round R`", text)

    # trace: M2-154
    def test_an_edited_golden_note_is_void(self):  # #983
        body = f"golden-update: #7 at {HEAD}, round 1: intended"
        self.assertEqual(self.goldens(body, created_at="2026-12-01T10:00:00Z", updated_at="2026-12-01T10:00:00Z")[0], "PASS")
        self.assertEqual(self.goldens(body, created_at="2026-12-01T10:00:00Z", updated_at="2026-12-01T11:00:00Z")[0], "FAIL")

    # trace: M2-154
    def test_the_goldens_line_names_the_note_not_an_earlier_mention(self):  # #983, as seen on #978
        handover = f"handover: golden-update notes of #7 at {HEAD[:7]}, round 1"
        got = self.goldens(handover, f"golden-update: #7 at {HEAD}, round 3: intended")
        self.assertEqual(got, ("PASS", "1 goldens, label and note 11"))

    def rows(self, head, comments=None, base=ROWS):
        return fact(lr(lr_world([entry("docs/tasks.toml", "+x")], comments=comments, **tasks_at(base, head))), "2", "task rows")

    def test_new_task_rows_must_be_named_by_a_review_round(self):
        rnd = findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}")
        named = dict(rnd, body=rnd["body"] + "checked the new task M1-300: id, depends_on, risk, notes, size\n")
        self.assertEqual(self.rows(NEW_ROWS, [named])[0], "PASS")
        self.assertEqual(self.rows(NEW_ROWS, [rnd]), ("FAIL", "new rows no review round names: M1-300"))
        chatter = {"id": 9, "author_association": "OWNER", "body": "M1-300 looks fine"}
        self.assertEqual(self.rows(NEW_ROWS, [rnd, chatter])[0], "FAIL", "only a review round's comment counts")
        self.assertEqual(self.rows(NEW_ROWS, [rnd, dict(named, author_association="CONTRIBUTOR")])[0], "FAIL", "not the owner's account")

    def test_existing_rows_may_only_flip_an_agent_task_from_todo_to_done(self):  # R1-02 of #894: merge_ready.tasks_problems' rule
        for name, head, want in (
            ("agent todo to done", {**ROWS, "M1-5": ("implementer", "done", [])}, "PASS"),
            ("owner task", {**ROWS, "M1-O4": ("owner", "done", [])}, "FAIL"),
            ("done to todo", {**ROWS, "M1-5": ("implementer", "todo", [])}, "FAIL"),
            ("another field", {**ROWS, "M1-5": ("implementer", "todo", ["M1-1"])}, "FAIL"),
            ("a row removed", {"M1-5": ROWS["M1-5"]}, "FAIL"),
        ):
            with self.subTest(name):
                base = {**ROWS, "M1-5": ("implementer", "done", [])} if name == "done to todo" else ROWS
                self.assertEqual(self.rows(head, base=base)[0], want)
        self.assertEqual(fact(lr(lr_world([entry("docs/tasks.toml", "+x")])), "2", "task rows")[0], "FAIL", "unreadable at the base or head")

    # trace: M2-303.1.2
    def test_a_row_in_tasks_done_is_read(self):
        both = {**ROWS, "M1-6": ("implementer", "done", [])}
        name = "docs/tasks-done/M1.toml"

        def moved(row, status="added", ref=HEAD):
            files = [entry("docs/tasks.toml", "+x"), {**entry(name, "+x"), "status": status}]
            api = tasks_at(both if status == "added" else ROWS, ROWS)
            api[f"repos/{REPO}/contents/{name}?ref={ref}"] = tasks_at(row, {})[f"repos/{REPO}/contents/docs/tasks.toml?ref={BASE}"]
            if status != "added":
                api[f"repos/{REPO}/contents/{name}?ref={BASE}"] = tasks_at({"M1-6": both["M1-6"]}, {})[f"repos/{REPO}/contents/docs/tasks.toml?ref={BASE}"]
            return fact(lr(lr_world(files, **api)), "2", "task rows")

        self.assertEqual(moved({"M1-6": both["M1-6"]})[0], "PASS", "a move edits no row")
        self.assertEqual(moved({"M1-6": ("implementer", "done", ["M1-5"])})[0], "FAIL", "a row edited while it moves")
        self.assertEqual(moved({"M1-6": ("implementer", "todo", [])}, status="modified")[0], "FAIL", "a moved row set back to todo")
        renamed = {**entry("handoff/x.md", "+x"), "status": "renamed", "previous_filename": name}
        api = tasks_at(ROWS, ROWS)
        api[f"repos/{REPO}/contents/{name}?ref={BASE}"] = tasks_at({"M1-6": both["M1-6"]}, {})[f"repos/{REPO}/contents/docs/tasks.toml?ref={BASE}"]
        status, why = fact(lr(lr_world([renamed], **api)), "2", "task rows")
        self.assertEqual(status, "FAIL", "a moved file renamed away is read, not passed as unchanged")
        self.assertIn("M1-6", why, "its old rows are read, so the removed row is named")

    def test_big_pr_label_and_its_record_let_the_size_pass(self):
        big = [{"filename": "a.kt", "additions": 600, "deletions": 0}]
        record = [{"id": 6, "author_association": "OWNER", "body": "big-pr: #7, one concern (sync engine), cannot be split"}]
        data = lr_world(big, labels=("big-pr",), state=record)
        self.assertEqual(fact(lr(data), "3", "size")[0], "PASS")
        self.assertIn("big-pr", fact(lr(data), "3", "size")[1])
        self.assertEqual(fact(facts(data), "3", "size")[0], "PASS", "the approver reads big-pr too (REVIEW.md, 7710221310)")
        for name, d in (
            ("no label", lr_world(big, state=record)),
            ("no record", lr_world(big, labels=("big-pr",))),
            ("record for another PR", lr_world(big, labels=("big-pr",), state=[dict(record[0], body="big-pr: #70")])),
            ("record not by the owner", lr_world(big, labels=("big-pr",), state=[dict(record[0], author_association="CONTRIBUTOR")])),
        ):
            with self.subTest(name):
                self.assertEqual(fact(lr(d), "3", "size")[0], "FAIL")
                self.assertEqual(fact(facts(d), "3", "size")[0], "FAIL")


# trace: M2-154
class NeverLooser(unittest.TestCase):
    """#983 and #888 are checks before a merge: whatever the earlier rules refused is still refused (and every earlier veto hit is one now)."""

    def test_every_veto_the_earlier_pattern_read_is_still_read(self):
        earlier = re.compile(r"[\W_]*veto\W*((?:#\d+(?:\s*(?:,|and|&)\s*)?)+)", re.I)  # as it was before #888
        leads = ("", "> **", "- ")
        gaps = ("", " ", ": ", "** ")
        seps = ("", " ", ",", ", ", " and ", "and", " & ", ", and ", " or ", " then ")
        seen = 0
        for lead, gap, a, b in itertools.product(leads, gaps, seps, seps):
            body = f"{lead}veto{gap}#5{a}#6{b}#7"
            if (m := earlier.match(body)) and "7" in re.findall(r"#(\d+)", m.group(1)):
                seen += 1
                data = world(**{f"repos/{REPO}/issues/{CURRENT}/comments": [{"id": 9, "body": body}]})
                self.assertEqual(approve_facts.veto_facts(FakeApi(data), REPO, 7, "2026-12-19T00:00:00Z", None)[0], "FAIL", repr(body))
        self.assertGreater(seen, 100)

    def test_every_golden_note_the_earlier_rule_refused_is_still_refused(self):
        short = HEAD[:7]

        def earlier(b):  # as it was before #983
            return "golden-update" in b and re.search(r"#7\b", b) and short in b and re.search(r"\bround\s*\d+|\bR\d+\b", b, re.I)

        marks = ("golden-update: ", "golden-update on ", "golden: ")
        prs = ("#7", "#70", "#007", "#\u0667", "PR 7")  # int() would read the last two #-forms as 7
        shas = (f" at {HEAD}", f" @ {short}", f" at {C1}", f" at {HEAD[:6]}", "")
        rounds = (", round 1", ", R2", ", first pass", "")
        for body in map("".join, itertools.product(marks, prs, shas, rounds)):
            if not earlier(body):
                state = [{"id": 1, "author_association": "OWNER", "body": body}]
                golden = [entry("app/src/test/screenshots/A_en_light.png")]
                self.assertEqual(fact(lr(lr_world(golden, labels=("golden-update",), state=state)), "2", "goldens")[0], "FAIL", repr(body))


class Main(unittest.TestCase):
    def run_main(self, argv, data=None, env=ENV):
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = approve_facts.main(argv, api=FakeApi(world() if data is None else data), repo=REPO, env_session=env)
        return code, out.getvalue(), err.getvalue()

    def test_record_for_passing_pr(self):
        code, out, _ = self.run_main(["--pr", "7", "--sha", HEAD, "--record", SESSION])
        self.assertEqual(code, 0)
        self.assertIn(f"batch approval: #7@{HEAD} (approver session {SESSION})", out)
        self.assertIn("PASS", out)
        code, out, _ = self.run_main(["--pr", "7", "--sha", HEAD])
        self.assertEqual((code, "batch approval:" in out), (0, False), "no --record, no record line")

    def test_failing_pr_is_left_out_and_exit_1(self):
        code, out, _ = self.run_main(["--pr", "7", "--sha", "e" * 40, "--record", SESSION])
        self.assertEqual(code, 1)
        self.assertIn("FAIL", out)
        self.assertNotIn("batch approval:", out)

    def test_wrong_session_prints_no_record_and_exits_2(self):
        code, out, err = self.run_main(["--pr", "7", "--sha", HEAD, "--record", "session_other"])
        self.assertEqual(code, 2)
        self.assertNotIn("batch approval:", out)
        self.assertIn("session", err)

    def test_low_risk_record_only_when_every_low_risk_fact_passes(self):
        code, out, _ = self.run_main(["--pr", "7", "--sha", HEAD, "--low-risk", "--record", SESSION], data=lr_world())
        self.assertEqual(code, 0, out)
        self.assertIn(f"batch approval: #7@{HEAD} (orchestrator session {SESSION}, low-risk approval, 7680868799, approve_facts.py PASS)", out)
        self.assertNotIn("approver session", out)
        self.assertEqual(merge_ready.low_risk_problems(out.splitlines()[-2], (), lr_world()[f"repos/{REPO}/pulls/7/files"]), [], "merge_ready accepts it")
        code, out, _ = self.run_main(["--pr", "7", "--sha", HEAD, "--low-risk", "--record", SESSION], data=lr_world([entry("scripts/x.py")]))
        self.assertEqual((code, "batch approval:" in out), (1, False), "a FAIL sends the PR to the approver: no record line")
        code, out, _ = self.run_main(["--pr", "7", "--sha", HEAD, "--low-risk", "--record", SESSION])
        self.assertEqual((code, "batch approval:" in out), (1, False), "world() changes scripts/: not low-risk")

    def test_usage_errors(self):
        for argv in ([], ["--pr", "7"], ["--pr", "7", "--sha", "abc"], ["--pr", "7", "--sha", HEAD, "--pr", "8"]):
            with self.assertRaises(SystemExit) as cm, redirect_stderr(io.StringIO()):
                approve_facts.main(argv, api=FakeApi(world()), repo=REPO, env_session=ENV)
            self.assertEqual(cm.exception.code, 2, argv)

    def test_api_error_is_a_problem_not_a_traceback(self):
        code, out, err = self.run_main(["--pr", "7", "--sha", HEAD], data={})
        self.assertEqual(code, 2)
        self.assertIn("PROBLEM", err)


if __name__ == "__main__":
    unittest.main()
