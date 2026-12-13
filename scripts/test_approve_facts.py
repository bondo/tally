"""Tests for scripts/approve_facts.py (M1-233): the approver's mechanical facts and the checked record line.
Run: python3 -I scripts/test_approve_facts.py
"""

import io
import json
import re
import sys
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import approve_facts  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above

REPO = "bondo/tally"
HEAD = "a" * 40
BASE = "b" * 40
C1, C2 = "c" * 40, "d" * 40
SESSION = "session_013srDQh1pEYyCSyEJNiLWh7"
ENV = "cse_013srDQh1pEYyCSyEJNiLWh7"


class FakeApi:
    """The merge_ready.GhApi calls the script makes, answered from a dict path -> JSON (a missing path is an ApiError)."""

    def __init__(self, data):
        self.data = data

    def get(self, path):
        if path not in self.data:
            raise merge_ready.ApiError(path)
        return self.data[path]

    def pages(self, path, key=None):
        return self.get(path)


def findings_comment(cid, rnd, rng, found=(), verdict="ready_nits_only"):
    data = {"round": rnd, "reviewed_range": rng, "findings": list(found), "verdict": verdict}
    return {"id": cid, "author_association": "OWNER", "created_at": "2026-12-01T10:00:00Z",
            "body": "```json\n" + json.dumps(data) + "\n```\nWORKER-RESULT\nstatus: done\nrole: reviewer\nsession: session_r\n"}


def world(**over):
    """A PR 7 that passes every mechanical item; keyword arguments replace entries."""
    pr = {"head": {"sha": HEAD}, "base": {"ref": "main", "sha": BASE}, "title": "M1-1: a thing", "body": "see issue 5", "changed_files": 2,
          "commits": 2, "author_association": "OWNER"}
    d = {
        f"repos/{REPO}/pulls/7": pr,
        f"repos/{REPO}/pulls/7/commits": [
            {"sha": C1, "parents": [{"sha": BASE}], "commit": {"message": "test first"}},
            {"sha": HEAD, "parents": [{"sha": C1}], "commit": {"message": "code"}}],
        f"repos/{REPO}/pulls/7/files": [{"filename": "scripts/test_x.py", "additions": 50, "deletions": 0},
                                        {"filename": "scripts/x.py", "additions": 40, "deletions": 10}],
        f"repos/{REPO}/commits/{C1}": {"files": [{"filename": "scripts/test_x.py"}]},
        f"repos/{REPO}/commits/{HEAD}": {"files": [{"filename": "scripts/x.py"}]},
        f"repos/{REPO}/compare/main...{HEAD}": {"merge_base_commit": {"sha": BASE}},
        f"repos/{REPO}/issues/7/comments": [findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}")],
        f"repos/{REPO}/issues/{merge_ready.STATE_ISSUE}/comments": [],
        f"repos/{REPO}/issues/{merge_ready.PREVIOUS_STATE_ISSUE}/comments": [],
        f"repos/{REPO}/rules/branches/main": [{"type": "required_status_checks", "parameters": {"required_status_checks": [{"context": "unit"}]}}],
        f"repos/{REPO}/commits/{HEAD}/check-runs": [{"id": 1, "name": "unit", "status": "completed", "conclusion": "success", "app": {"id": 1}}],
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


class Items(unittest.TestCase):
    def test_all_pass_and_a_moved_head_fails(self):
        fs = facts(world())
        for item, label in (("1", "head"), ("3", "size"), ("3", "test-first"), ("5", "checks"), ("6", "closing"), ("7", "veto")):
            self.assertEqual(fact(fs, item, label)[0], "PASS", fs)
        self.assertFalse([f for f in fs if f[2] == "FAIL"], fs)
        self.assertEqual(fact(facts(world(), sha="e" * 40), "1", "head")[0], "FAIL")

    def test_size_counts_the_guard_pathspec(self):
        def sized(files):
            pr = dict(world()[f"repos/{REPO}/pulls/7"], changed_files=len(files))
            return fact(facts(world(**{f"repos/{REPO}/pulls/7/files": files, f"repos/{REPO}/pulls/7": pr})), "3", "size")[0]

        big = [{"filename": "a.kt", "additions": 300, "deletions": 201}]
        self.assertEqual(sized(big), "FAIL")
        ok = [{"filename": "a.kt", "additions": 300, "deletions": 200}, {"filename": "x.png", "additions": 9000, "deletions": 0},
              {"filename": "gradle/wrapper/g.jar", "additions": 9, "deletions": 0}, {"filename": "app/a.lock", "additions": 9000, "deletions": 0}]
        self.assertEqual(sized(ok), "PASS")
        self.assertEqual(fact(facts(world(**{f"repos/{REPO}/pulls/7/files": ok})), "3", "size")[0], "FAIL", "a truncated files list is never counted as small")

    def test_size_excludes_match_guards_sh(self):
        text = (Path(__file__).resolve().parent / "guards.sh").read_text(encoding="utf-8")
        m = re.search(r'git diff --numstat "\$MB" HEAD -- \. (.*?)\|', text, re.S)
        self.assertTrue(m, "the diff size line of guards.sh moved: update this test and SIZE_EXCLUDES together")
        self.assertEqual(set(re.findall(r"':!([^']+)'", m.group(1))), set(approve_facts.SIZE_EXCLUDES))

    def test_test_first(self):
        code_first = [{"sha": C1, "parents": [{"sha": BASE}], "commit": {"message": "code"}},
                      {"sha": HEAD, "parents": [{"sha": C1}], "commit": {"message": "test"}}]
        d = world(**{f"repos/{REPO}/pulls/7/commits": code_first, f"repos/{REPO}/commits/{C1}": {"files": [{"filename": "scripts/x.py"}]},
                     f"repos/{REPO}/commits/{HEAD}": {"files": [{"filename": "scripts/test_x.py"}]}})
        self.assertEqual(fact(facts(d), "3", "test-first")[0], "FAIL")
        self.assertIn("scripts/x.py", fact(facts(d), "3", "test-first")[1])

    def test_test_first_one_commit_with_both_fails_and_docs_only_passes(self):
        both = {f"repos/{REPO}/pulls/7/commits": [{"sha": HEAD, "parents": [{"sha": BASE}], "commit": {"message": "m"}}],
                f"repos/{REPO}/commits/{HEAD}": {"files": [{"filename": "scripts/x.py"}, {"filename": "scripts/test_x.py"}]}}
        self.assertEqual(next(f[2] for f in facts(world(**both)) if f[1] == "test-first"), "FAIL")
        docs = {f"repos/{REPO}/pulls/7/files": [{"filename": "docs/a.md", "additions": 1, "deletions": 0}], **both,
                f"repos/{REPO}/commits/{HEAD}": {"files": [{"filename": "docs/a.md"}]}}
        self.assertEqual(next(f[2] for f in facts(world(**docs)) if f[1] == "test-first"), "PASS")

    def test_test_first_skips_update_branch_merges(self):
        merge = {"sha": "f" * 40, "parents": [{"sha": C1}, {"sha": BASE}], "commit": {"message": "Merge branch 'main'"}}
        commits = [world()[f"repos/{REPO}/pulls/7/commits"][0], merge, world()[f"repos/{REPO}/pulls/7/commits"][1]]
        self.assertEqual(next(f[2] for f in facts(world(**{f"repos/{REPO}/pulls/7/commits": commits})) if f[1] == "test-first"), "PASS")

    def test_checks(self):
        red = [{"id": 1, "name": "unit", "status": "completed", "conclusion": "failure", "app": {"id": 1}}]
        self.assertEqual(fact(facts(world(**{f"repos/{REPO}/commits/{HEAD}/check-runs": red})), "5", "checks")[0], "FAIL")

    def test_closing_keywords(self):
        for where in ("body", "title"):
            pr = dict(world()[f"repos/{REPO}/pulls/7"], **{where: "Closes #12"})
            self.assertEqual(fact(facts(world(**{f"repos/{REPO}/pulls/7": pr})), "6", "closing")[0], "FAIL", where)
        commits = world()[f"repos/{REPO}/pulls/7/commits"]
        commits[0] = dict(commits[0], commit={"message": "fixes #3"})
        self.assertEqual(fact(facts(world(**{f"repos/{REPO}/pulls/7/commits": commits})), "6", "closing")[0], "FAIL")

    def test_veto_on_current_and_previous_state_issue_only_for_this_pr(self):
        for issue in (merge_ready.STATE_ISSUE, merge_ready.PREVIOUS_STATE_ISSUE):
            d = world(**{f"repos/{REPO}/issues/{issue}/comments": [{"id": 9, "body": "veto #7"}]})
            self.assertEqual(fact(facts(d), "7", "veto")[0], "FAIL", issue)
        fails = ("\n veto #5, #7: hold", "> **veto #7**", "**Veto** #7: holding this", "veto: #7", "- veto #7", "veto #5 and #7")
        for body, want in [(b, "FAIL") for b in fails] + [(b, "PASS") for b in ("veto #70, veto #17", "Basis: no `veto #7` on #15", "veto #12 until #7 merges",
                           f"batch approval: #7@{HEAD} (approver session s)\nno veto #7", "I will not write veto #7\nveto #7", "veto #12, see #7 for why")]:
            d = world(**{f"repos/{REPO}/issues/{merge_ready.STATE_ISSUE}/comments": [{"id": 9, "body": body}]})
            self.assertEqual(fact(facts(d), "7", "veto")[0], want, f"a veto comment's first line is `veto` and a list of PRs: {body!r}")


def deferral_world(labels=("follow-up", "severity:minor", "target:M1"), decision=True, link=True, **finding):
    found = [{"id": "R1-01", "severity": "minor", "title": "t", "status": "deferred", **finding}]
    comments = [findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}", found)]
    if decision:
        comments.append({"id": 2, "author_association": "OWNER", "body": "decision: defer R1-01 -> #52 (target M1)"})
    pr = dict(world()[f"repos/{REPO}/pulls/7"], body="### Deferred follow-ups\n- R1-01 minor -> #52 (target M1)\n" if link else "x")
    return world(**{f"repos/{REPO}/issues/7/comments": comments, f"repos/{REPO}/pulls/7": pr,
                    f"repos/{REPO}/issues/52": {"number": 52, "labels": [{"name": n} for n in labels]}})


class Rounds(unittest.TestCase):
    def test_last_round_kind_and_head(self):
        self.assertRegex(fact(facts(world()), "4", "round")[1], r"round 1 \(whole-diff\), range .*, covers head")
        delta = world(**{f"repos/{REPO}/issues/7/comments": [findings_comment(1, 2, f"{C1[:7]}..{C2[:7]}")]})
        self.assertRegex(fact(facts(delta), "4", "round")[1], r"round 2 \(delta\), .*does not cover head")

    def test_malformed_block_is_a_fail_not_a_crash(self):
        bad = {"id": 3, "author_association": "OWNER", "created_at": "2026-12-01T10:00:00Z", "body": '```json\n{"round": "x", "findings": []}\n```'}
        self.assertEqual(next(f[2] for f in facts(world(**{f"repos/{REPO}/issues/7/comments": [bad]})) if f[1] == "round"), "FAIL")

    def test_deferral_pass(self):
        self.assertEqual(next(f[2] for f in facts(deferral_world()) if f[1] == "deferral R1-01"), "PASS")

    def test_deferral_without_decision_comment_issue_link_or_label(self):
        self.assertEqual(fact(facts(deferral_world(decision=False)), "4", "deferral R1-01"), ("FAIL", "no `decision` comment names it"))
        self.assertEqual(next(f[2] for f in facts(deferral_world(link=False, decision=False)) if f[1] == "deferral R1-01"), "FAIL")
        self.assertEqual(fact(facts(deferral_world(labels=("follow-up", "severity:minor"))), "4", "deferral R1-01"), ("FAIL", "issue #52 lacks label target:"))

    def test_deferral_severity_rules(self):
        """FOLLOW-UPS 2: a blocker is never deferred; a major or protected-area deferral carries `owner-ok`; the severity label matches."""
        def got(labels, **finding):
            return fact(facts(deferral_world(labels, **finding)), "4", "deferral R1-01")
        base = ("follow-up", "target:M1")
        for labels, finding, want in (((*base, "severity:blocker", "owner-ok"), {"severity": "blocker"}, "blocker"),
                                      ((*base, "severity:major"), {"severity": "major"}, "owner-ok"), ((*base, "severity:major"), {}, "severity:minor"),
                                      ((*base, "severity:minor"), {"area": "Sync-merge"}, "owner-ok, area:sync-merge")):
            with self.subTest(finding=finding):
                self.assertEqual((got(labels, **finding)[0], want in got(labels, **finding)[1]), ("FAIL", True), got(labels, **finding))
        self.assertEqual(got((*base, "severity:major", "owner-ok"), severity="major")[0], "PASS")
        self.assertEqual(got((*base, "severity:nit"), severity="nit", area="process")[0], "PASS")

    def test_open_minor_is_above_nit_and_a_deferred_one_is_not(self):
        found = [{"id": "R1-01", "severity": "minor", "title": "t", "status": "open"}, {"id": "R1-02", "severity": "nit", "title": "n", "status": "open"}]
        rnd = world(**{f"repos/{REPO}/issues/7/comments": [findings_comment(1, 1, f"{BASE[:7]}..{HEAD[:7]}", found, "changes_requested")]})
        self.assertIn("open above nit: R1-01", fact(facts(rnd), "4", "round")[1])
        self.assertIn("open above nit: none", fact(facts(deferral_world()), "4", "round")[1])


class Record(unittest.TestCase):
    ENTRIES = [(7, HEAD), (8, "9" * 40)]

    def test_line(self):
        self.assertEqual(approve_facts.record_line(self.ENTRIES, SESSION, ENV),
                         f"batch approval: #7@{HEAD}, #8@{'9' * 40} (approver session {SESSION})")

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
