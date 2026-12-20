"""Tests for session_sweep.py plan --state BODY (M1-262.2). Run: python3 -I scripts/test_session_sweep_plan.py

Mode: archive of agents/prompts/session-sweep.md: the ids, role, env, batch, PR, tasks, result and the round come from the state body, the
session tags and the PR's findings comments (round_rows.py), not from a spec the orchestrator types (owner decision 7861872451 on #1088).
The runner is injected, so no test calls gh; the state bodies are built with the fixtures of test_state_body.py.
"""

import copy
import csv
import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import agent_metrics  # noqa: E402  # justified: must follow the sys.path insert above
import session_sweep as ss  # noqa: E402  # justified: must follow the sys.path insert above
import test_state_body as tsb  # noqa: E402  # justified: must follow the sys.path insert above

DATE = "2026-12-19"


def row(sid, role="implementer", expects="archive: result read", **kw):
    base = {"id": sid, "role": role, "tags": ["batch:M1-9"], "spawned": "2026-12-19T01:00Z", "status": "idle-with-result", "expects": expects}
    return {**base, **kw}


def state_text(*sessions, branches=None):
    data = copy.deepcopy(tsb.STATE)
    data["sessions"], data["branches"] = list(sessions), branches or []
    return tsb.body(data)


def round_block(pr, rnd, session):
    buf = io.StringIO()
    writer = csv.writer(buf, lineterminator="\n")
    writer.writerow(agent_metrics.ROUND_REQ)
    writer.writerow([DATE, "M1-9", pr, rnd, session, "aaa1111", "bbb2222", 0, 1, 0, 0, 0, 0, 0, "ready"])
    return "# metrics:round\n" + buf.getvalue()


class Fake:
    """Stands in for round_rows.py: `rounds` maps a PR number to the (round, reviewer session) pairs it prints, `fail` to a message."""

    def __init__(self, rounds=None, fail=None):
        self.rounds, self.fail, self.calls, self.gh = rounds or {}, fail or {}, [], []

    def __call__(self, argv):
        if argv[0] == "gh":  # the state issue's comments: none posted yet
            self.gh.append(argv)
            return 0, "[]", ""
        self.calls.append(argv)
        assert Path(argv[2]).name == "round_rows.py", argv
        pr = argv[argv.index("--pr") + 1]
        if pr in self.fail:
            return 1, "", self.fail[pr]
        return 0, "\n".join(round_block(pr, n, s) for n, s in self.rounds.get(pr, [])), ""


class Case(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)

    def plan(self, text, run=None, extra=("--date", DATE), issue="15"):
        path = self.dir / "state.md"
        path.write_text(text, encoding="utf-8")
        (self.dir / "spec.json").unlink(missing_ok=True)
        self.fake = run or Fake()
        argv = ["plan", "--state", str(path), "--dir", str(self.dir), *(["--issue", issue] if issue else []), "--repo", "bondo/tally", *extra]
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = ss.main(argv, run=self.fake)
        return code, out.getvalue(), err.getvalue()

    def spec(self):
        return json.loads((self.dir / "spec.json").read_text(encoding="utf-8"))

    def refused(self, text, *needles, **kw):
        code, out, err = self.plan(text, **kw)
        self.assertEqual((code, out), (1, ""))
        self.assertFalse((self.dir / "spec.json").exists())
        for needle in needles:
            self.assertIn(needle, err)


class IdsTests(Case):
    def test_only_rows_whose_expects_says_archive_are_planned_in_body_order(self):
        text = state_text(row("session_b"), row("session_c", expects="WORKER-RESULT + push", status="running"), row("session_a", expects="Archive"))
        code, out, err = self.plan(text)
        self.assertEqual((code, err), (0, ""))
        self.assertEqual([line.split(" | ")[0] for line in out.splitlines()], ["session_b", "session_a"])
        self.assertEqual([s["id"] for s in self.spec()["sessions"]], ["session_b", "session_a"])

    def test_archive_must_be_the_first_word_of_expects(self):
        for expects in ("do not archive yet", "archived by the owner", "WORKER-RESULT, then archive", "archive-later"):
            self.refused(state_text(row("session_a", expects=expects)), "archive")

    def test_a_row_the_branch_row_covers_has_no_expects_and_is_not_planned(self):
        covered = {k: v for k, v in row("session_a", branch="m1/x", pr=5).items() if k != "expects"}
        self.refused(state_text(covered, branches=[{"name": "m1/x", "pr": 5, "disposition": "R1 next"}]), "no session row")

    def test_no_row_saying_archive_is_refused_with_nothing_written(self):
        self.refused(state_text(row("session_a", expects="WORKER-RESULT", status="running")), "no session row", "archive")

    def test_the_state_issue_and_repo_go_into_the_spec(self):
        self.plan(state_text(row("session_a")))
        spec = self.spec()
        self.assertEqual((spec["issue"], spec["repo"]), (15, "bondo/tally"))

    def test_a_bad_body_or_missing_flags_are_messages_with_nothing_written(self):
        self.refused("no json block here", "json")
        self.refused(state_text(row("session_a")), "usage", issue="")
        for argv in (["plan"], ["plan", "--state"], ["plan", "--state", "/nonexistent/state.md", "--dir", str(self.dir), "--issue", "15"]):
            out, err = io.StringIO(), io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                self.assertEqual(ss.main(argv, run=Fake()), 1)
            self.assertEqual(out.getvalue(), "")
        self.assertFalse((self.dir / "spec.json").exists())


class CoveredRowTests(Case):
    """R1-01 of #1151: a row a branch row covers loses its expects when the body is rendered, unless the marker starts with archive."""

    def rendered(self, *sessions):
        branches = [{"name": "m1/x", "pr": 7, "disposition": "R1 next"}]
        text = tsb.state_body.render(state_text(*sessions, branches=branches))
        self.assertIn('"expects": "archive', text)
        return text

    def test_a_reviewer_and_an_implementer_a_branch_row_covers_are_planned_after_a_render(self):
        text = self.rendered(
            row("session_r", role="reviewer", pr=7, branch="m1/x", expects="archive: round 1 posted"),
            row("session_i", pr=7, branch="m1/x", expects="archive: merged"),
            row("session_k", role="reviewer", pr=7, branch="m1/x", expects="WORKER-RESULT"),
        )
        code, out, err = self.plan(text, run=Fake(rounds={"7": [(1, "session_r")]}))
        self.assertEqual((code, err), (0, ""), err)
        self.assertEqual([line.split(" | ")[0] for line in out.splitlines()], ["session_r", "session_i"])
        self.assertEqual([s.get("round") for s in self.spec()["sessions"]], [1, None])


class AlreadyPostedTests(Case):
    """R1-02 of #1151: a session left in the body after a sweep is planned again; its round row must not be posted twice."""

    def comments(self, *bodies):
        def run(argv):
            if argv[0] != "gh":
                return Fake(rounds={"7": [(1, "session_r"), (2, "session_q")]})(argv)
            self.gh_calls.append(argv)
            page = int(argv[-1].rsplit("page=", 1)[1])
            return 0, json.dumps([{"body": b} for b in bodies][(page - 1) * 100 : page * 100]), ""

        self.gh_calls = []
        return run

    def test_a_round_already_on_the_state_issue_is_not_planned_again(self):
        text = state_text(row("session_r", role="reviewer", pr=7), row("session_q", role="recheck-reviewer", pr=7))
        run = self.comments("sweep\n" + round_block(7, 1, "session_r"))
        code, out, err = self.plan(text, run=run)
        self.assertEqual((code, err), (0, ""), err)
        by_id = {s["id"]: s for s in self.spec()["sessions"]}
        self.assertNotIn("round", by_id["session_r"])
        self.assertEqual(by_id["session_q"]["round"], 2)
        lines = {line.split(" | ")[0]: line for line in out.splitlines()}
        self.assertIn("round 1 of PR 7 already posted", lines["session_r"])
        self.assertNotIn("round_rows", lines["session_r"])
        self.assertIn("round_rows --pr 7 --batch M1-9 --round 2", lines["session_q"])
        self.assertIn("issues/15/comments", self.gh_calls[0][2])

    def test_a_round_of_another_pr_with_the_same_number_does_not_count(self):
        text = state_text(row("session_r", role="reviewer", pr=7))
        self.assertEqual(self.plan(text, run=self.comments(round_block(8, 1, "session_x")))[0], 0)
        self.assertEqual(self.spec()["sessions"][0]["round"], 1)

    def test_the_comments_are_read_page_by_page_and_only_when_a_round_was_found(self):
        text = state_text(row("session_r", role="reviewer", pr=7))
        filler = ["comment"] * 100
        run = self.comments(*filler, round_block(7, 1, "session_r"))
        self.assertEqual(self.plan(text, run=run)[0], 0)
        self.assertNotIn("round", self.spec()["sessions"][0])
        self.assertEqual(len(self.gh_calls), 2)
        self.gh_calls.clear()
        self.assertEqual(self.plan(state_text(row("session_a")), run=run)[0], 0)
        self.assertEqual(self.gh_calls, [])

    def test_an_unreadable_state_issue_refuses_the_plan(self):
        text = state_text(row("session_r", role="reviewer", pr=7))

        def run(argv):
            return Fake(rounds={"7": [(1, "session_r")]})(argv) if argv[0] != "gh" else (1, "", "gh: HTTP 502")

        self.refused(text, "state issue 15", "HTTP 502", run=run)

    def test_a_round_block_followed_by_another_block_refuses_the_plan_without_a_traceback(self):
        # the shape of every archive comment (#1156): int(None) on the row of the next block's header must stay a refusal
        text = state_text(row("session_r", role="reviewer", pr=7))
        run = self.comments(round_block(8, 1, "session_x") + "# metrics:session\n" + ",".join(agent_metrics.SESSION_ROW_COLUMNS) + "\n")
        self.refused(text, "state issue 15", "not readable", "plan nothing", run=run)


class FlagsTests(Case):
    def one(self, *sessions, **kw):
        code, out, err = self.plan(state_text(*sessions), **kw)
        self.assertEqual((code, err), (0, ""), err)
        return self.spec()["sessions"][0], out.splitlines()[0]

    def test_batch_role_date_and_result_come_from_the_row_its_tags_and_the_clock(self):
        s, line = self.one(row("session_a", tags=["batch:M1-9", "role:implementer", "tally:M1"]))
        self.assertEqual((s["batch"], s["role"], s["date"], s["result"]), ("M1-9", "implementer", DATE, "done"))
        self.assertEqual(line, f"session_a | session-row --date {DATE} --batch M1-9 --role implementer --result done")

    def test_the_default_date_is_today_in_utc(self):
        s, _ = self.one(row("session_a"), extra=())
        self.assertRegex(s["date"], r"^\d{4}-\d\d-\d\d$")

    def test_the_result_follows_the_status_and_a_session_still_working_is_refused(self):
        self.assertEqual(self.one(row("session_a", status="failed"))[0]["result"], "failed")
        self.assertEqual(self.one(row("session_a", status="idle-no-result"))[0]["result"], "no-result")
        for status in ("running", "interrupted (usage)", "archived"):
            self.refused(state_text(row("session_a", status=status)), "session_a", status)

    def test_a_missing_batch_tag_or_two_different_ones_are_refused(self):
        self.refused(state_text(row("session_a", tags=["tally:M1"])), "session_a", "batch")
        self.refused(state_text(row("session_a", tags=["batch:M1-9", "batch:M1-10"])), "session_a", "batch")

    def test_the_role_tag_must_agree_with_the_row(self):
        self.refused(state_text(row("session_a", tags=["batch:M1-9", "role:reviewer"])), "session_a", "role")

    def test_env_comes_from_the_env_tag_and_only_normal_or_tooling_are_known(self):
        s, line = self.one(row("session_a", tags=["batch:M1-9", "env:tooling"]))
        self.assertEqual(s["env"], "tooling")
        self.assertIn("--env tooling", line)
        self.assertNotIn("env", self.one(row("session_a"))[0])
        self.refused(state_text(row("session_a", tags=["batch:M1-9", "env:staging"])), "session_a", "env")
        self.refused(state_text(row("session_a", tags=["batch:M1-9", "env:normal", "env:tooling"])), "session_a", "env")

    def test_pr_and_tasks_come_from_the_row_and_the_pr_and_task_tags(self):
        s, line = self.one(row("session_a", pr=7, tasks=["M1-90"], tags=["batch:M1-9", "task:M1-90", "task:M1-91"]))
        self.assertEqual((s["pr"], s["tasks"]), ("7", ["M1-90", "M1-91"]))
        self.assertIn("--pr 7 --tasks M1-90 M1-91", line)
        self.assertEqual(self.one(row("session_a", tags=["batch:M1-9", "pr:8"]))[0]["pr"], "8")
        self.refused(state_text(row("session_a", pr=7, tags=["batch:M1-9", "pr:8"])), "session_a", "pr")

    def test_the_planned_spec_is_one_post_accepts(self):
        self.plan(state_text(row("session_a", pr=7, tasks=["M1-90"]), row("session_b", role="reviewer", pr=7, tags=["batch:M1-9", "env:tooling"])))
        ss.load_spec(str(self.dir / "spec.json"))  # raises SweepError when post would refuse it


class RoundTests(Case):
    def test_the_primary_reviewers_round_comes_from_round_rows_for_its_pr(self):
        text = state_text(row("session_r", role="reviewer", pr=7))
        code, out, err = self.plan(text, run=Fake(rounds={"7": [(1, "session_x"), (2, "session_r")]}))
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(self.spec()["sessions"][0]["round"], 2)
        self.assertTrue(out.splitlines()[0].endswith(" | round_rows --pr 7 --batch M1-9 --round 2"))
        self.assertEqual([c[3:] for c in self.fake.calls], [["--pr", "7", "--batch", "M1-9"]])

    def test_a_recheck_reviewer_gets_its_round_too(self):
        self.plan(state_text(row("session_r", role="recheck-reviewer", pr=7)), run=Fake(rounds={"7": [(3, "session_r")]}))
        self.assertEqual(self.spec()["sessions"][0]["round"], 3)

    def test_a_reviewer_no_round_names_as_primary_has_no_round(self):
        code, out, _ = self.plan(state_text(row("session_r", role="reviewer", pr=7)), run=Fake(rounds={"7": [(1, "session_x")]}))
        self.assertEqual(code, 0)
        self.assertNotIn("round", self.spec()["sessions"][0])
        self.assertNotIn("round_rows", out)

    def test_other_roles_and_a_reviewer_without_a_pr_never_ask_round_rows(self):
        text = state_text(row("session_i", pr=7), row("session_s", role="second-reviewer", pr=7), row("session_n", role="reviewer"))
        self.assertEqual(self.plan(text)[0], 0)
        self.assertEqual(self.fake.calls, [])
        self.assertTrue(all("round" not in s for s in self.spec()["sessions"]))

    def test_round_rows_is_asked_once_per_pr(self):
        text = state_text(row("session_r", role="reviewer", pr=7), row("session_q", role="recheck-reviewer", pr=7))
        self.plan(text, run=Fake(rounds={"7": [(1, "session_r"), (2, "session_q")]}))
        self.assertEqual(len(self.fake.calls), 1)
        self.assertEqual([s["round"] for s in self.spec()["sessions"]], [1, 2])

    def test_a_round_rows_failure_refuses_the_plan_naming_the_session(self):
        self.refused(state_text(row("session_r", role="reviewer", pr=7)), "session_r", "no findings block", run=Fake(fail={"7": "no findings block"}))

    def test_a_session_that_is_primary_of_two_rounds_is_refused(self):
        twice = Fake(rounds={"7": [(1, "session_r"), (2, "session_r")]})
        self.refused(state_text(row("session_r", role="reviewer", pr=7)), "session_r", "rounds 1, 2", run=twice)


if __name__ == "__main__":
    sys.exit(0 if unittest.main(exit=False).result.wasSuccessful() else 1)
