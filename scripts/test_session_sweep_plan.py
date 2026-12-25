"""Tests for session_sweep.py plan --state BODY (M1-262.2). Run: python3 -I scripts/test_session_sweep_plan.py

Mode: archive of agents/prompts/session-sweep.md: the ids, role, env, batch, PR, tasks, result and the round come from the state body, the
session tags and the PR's findings comments (round_rows.py), not from a spec the orchestrator types (owner decision 7861872451 on #1088).
The runner is injected, so no test calls gh; the state bodies are built with the fixtures of test_state_body.py.
"""

import copy
import csv
import io
import json
import os
import sys
import tempfile
import time
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import agent_metrics  # noqa: E402  # justified: must follow the sys.path insert above
import session_sweep as ss  # noqa: E402  # justified: must follow the sys.path insert above
from test_session_sweep_post import metrics_answer  # noqa: E402  # justified: must follow the sys.path insert above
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


def archive_comment(pr, rnd, session, glued=False):
    """What `post` writes: the session blocks, then the round block, then more session blocks (a metrics:round block is not last)."""
    header = ",".join(agent_metrics.SESSION_ROW_COLUMNS)
    sess = f"# metrics:session\n{header}\n" + ",".join(["2026-12-19", "M1-9", "", "", "reviewer", session] + [""] * 14) + "\n"
    return sess + ("" if glued else "\n") + round_block(pr, rnd, session) + ("" if glued else "\n") + sess


class Fake:
    """Stands in for round_rows.py: `rounds` maps a PR number to the (round, reviewer session) pairs it prints, `fail` to a message."""

    def __init__(self, rounds=None, fail=None, comments=None, previous=None, metrics=None, list_fail=False):
        self.metrics = {50: ("open", [{"id": i, "body": b} for i, b in enumerate(metrics or [], 201)])} if metrics is not None else {}
        self.list_fail = list_fail
        self.rounds, self.fail, self.calls, self.gh = rounds or {}, fail or {}, [], []
        self.comments = [{"id": i, "body": b} for i, b in enumerate(comments or [], 1)]
        self.previous = [{"id": i, "body": b} for i, b in enumerate(previous or [], 101)]

    def __call__(self, argv):
        if argv[0] == "gh":  # the state issue's comments: none posted yet
            answered = metrics_answer(argv, self.metrics, self.list_fail)
            if answered:
                return answered
            self.gh.append(argv)
            rows = self.previous if "/issues/9/" in argv[-1] else self.comments
            return 0, json.dumps(rows if "page=1" in argv[-1] else []), ""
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


def saved_reply(sid, bucket="review_ready"):
    """A get_session reply as a sweep saved it: wrapped (#906), with a number only an unchanged copy keeps."""
    body = {"id": sid, "status_bucket": f"SESSION_STATUS_BUCKET_{bucket.upper()}", "external_metadata": {"usage": {"cost_usd": "1.50"}}}
    return f'<other-session nonce="n1" untrusted="true">\n{json.dumps({"ccr": body}, indent=3)}\n</other-session nonce="n1">\n'


# trace: M1-275
class ReusedReplyTests(Case):
    """#1020 (M1-275): archive mode does not call get_session again for a session a sweep has just saved."""

    def setUp(self):
        super().setUp()
        self.root = self.dir
        self.dir = self.root / "sweep.archive"
        self.dir.mkdir()

    def save(self, directory, sid="session_a", age=30, text=None):
        folder = self.root / directory
        folder.mkdir(exist_ok=True)
        path = folder / f"{sid}.json"
        path.write_text(text if text is not None else saved_reply(sid), encoding="utf-8")
        then = time.time() - age
        os.utime(path, (then, then))
        return path

    def planned(self):
        code, out, err = self.plan(state_text(row("session_a")))
        self.assertEqual((code, err), (0, ""))
        return out.splitlines()[0]

    def assert_fetch(self):
        self.assertNotIn("reply saved", self.planned())
        self.assertFalse((self.dir / "session_a.json").exists())

    def test_a_fresh_sweep_reply_is_copied_unchanged_with_its_age_and_the_line_says_so(self):
        source = self.save("sweep.one")
        self.assertTrue(self.planned().endswith(" | reply saved"))
        copy_ = self.dir / "session_a.json"
        self.assertEqual(copy_.read_bytes(), source.read_bytes())
        self.assertAlmostEqual(copy_.stat().st_mtime, source.stat().st_mtime, delta=1)  # a copy of a copy never gets younger

    def test_the_newest_of_several_sweeps_is_used(self):
        self.save("sweep.old", age=500, text=saved_reply("session_a", "completed"))
        newest = self.save("sweep.new", age=20)
        self.planned()
        self.assertEqual((self.dir / "session_a.json").read_bytes(), newest.read_bytes())

    def test_a_reply_older_than_ten_minutes_is_fetched_again(self):
        self.save("sweep.one", age=ss.REUSE_SECONDS + 5)
        self.assertEqual(ss.REUSE_SECONDS, 600)
        self.assert_fetch()

    def test_a_reply_that_cannot_be_posted_is_fetched_again(self):
        unbucketed = json.dumps({"id": "session_a"})
        for text in (saved_reply("session_a", "working"), saved_reply("session_z"), "{nope", "[]", unbucketed):
            with self.subTest(text=text[-60:]):
                self.save("sweep.one", text=text)
                self.assert_fetch()

    def test_a_newer_working_reply_hides_an_older_idle_one(self):
        self.save("sweep.old", age=300)
        self.save("sweep.new", age=20, text=saved_reply("session_a", "working"))
        self.assert_fetch()

    def test_only_sweep_directories_beside_the_plan_directory_are_read(self):
        self.save("other.dir")
        self.save("nested")
        self.save("sweep.one", sid="session_z")
        self.assert_fetch()

    def test_a_newer_reply_in_the_plan_directory_is_never_overwritten(self):
        self.save("sweep.one", age=300)
        own = self.save("sweep.archive", age=5, text=saved_reply("session_a", "working"))
        kept = own.read_bytes()
        self.assertNotIn("reply saved", self.planned())
        self.assertEqual(own.read_bytes(), kept)

    def test_a_reply_dated_in_the_future_is_fetched_again(self):
        self.save("sweep.one", age=-3600)
        self.assert_fetch()

    def test_a_reply_that_cannot_be_statted_is_fetched_again(self):
        folder = self.root / "sweep.one"
        folder.mkdir()
        (folder / "session_a.json").symlink_to(self.root / "gone.json")
        self.assert_fetch()

    def test_an_orchestrator_row_is_always_fetched_again(self):  # R1-01: its release turns come after the handover sweep
        self.save("sweep.one", sid="session_o")
        code, out, err = self.plan(state_text(row("session_o", role="orchestrator")), run=Fake(comments=[handover("session_o")]))
        self.assertEqual((code, err, "reply saved" in out, (self.dir / "session_o.json").exists()), (0, "", False, False))

    def test_the_marker_follows_the_round_part(self):
        self.save("sweep.one", sid="session_r")
        code, out, err = self.plan(state_text(row("session_r", role="reviewer", pr=7)), run=Fake(rounds={"7": [(1, "session_r")]}))
        self.assertEqual((code, err), (0, ""))
        self.assertTrue(out.strip().endswith("round_rows --pr 7 --batch M1-9 --round 1 | reply saved"), out)

    def test_a_refused_plan_copies_nothing(self):
        self.save("sweep.one")
        self.refused(state_text(row("session_a"), row("session_b", tags=[])), "session_b")
        self.assertFalse((self.dir / "session_a.json").exists())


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
            if "labels=orchestrator-metrics" in argv[-1]:
                return 0, "[]", ""  # no metrics issue: these tests are about the state issues (M1-289)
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

    def test_an_archive_comment_plans_instead_of_refusing(self):
        # #1156: every archive comment is a round block followed by session blocks; their rows are not round rows
        text = state_text(row("session_r", role="reviewer", pr=7), row("session_q", role="recheck-reviewer", pr=7))
        run = self.comments("Archived.\n" + archive_comment(7, 1, "session_r"), "prose\n# metrics:session\nnot a block\n")
        code, out, err = self.plan(text, run=run)
        self.assertEqual((code, err), (0, ""), err)
        by_id = {s["id"]: s for s in self.spec()["sessions"]}
        self.assertNotIn("round", by_id["session_r"])  # round 1 of PR 7 is in the comment
        self.assertEqual(by_id["session_q"]["round"], 2)

    def test_a_round_row_that_is_not_ascii_digits_is_skipped_so_the_round_is_still_planned(self):
        # round_records drops what is not a whole number (agent_metrics.INT), so no row reaches int() and posted_rounds has no refusal of its own
        text = state_text(row("session_r", role="reviewer", pr=7))
        self.assertEqual(self.plan(text, run=self.comments(round_block("\uff17", 1, "session_x")))[0], 0)
        self.assertEqual(self.spec()["sessions"][0]["round"], 1)

    def test_a_page_that_is_not_a_list_refuses_with_a_bounded_message(self):
        text = state_text(row("session_r", role="reviewer", pr=7))

        def run(argv):
            return Fake(rounds={"7": [(1, "session_r")]})(argv) if argv[0] != "gh" else (0, json.dumps({"x": "y" * 5000}), "")

        self.refused(text, "state issue 15", "plan nothing", run=run)
        self.assertLess(len(self.plan(text, run=run)[2]), 600)


class RoundRecordsTests(unittest.TestCase):
    """#1156: a `# metrics:round` block ends at the first blank line, `#` line or fence, as agent_metrics._parse_block ends it."""

    def pairs(self, text):
        return [(r["pr"], r["round"]) for r in ss.round_records(text)]

    def test_a_round_block_followed_by_session_blocks_gives_exactly_the_round_rows(self):
        self.assertEqual(self.pairs(archive_comment(7, 1, "session_r")), [("7", "1")])
        self.assertEqual(self.pairs(archive_comment(7, 1, "session_r", glued=True)), [("7", "1")])

    def test_several_round_blocks_and_a_fence_end(self):
        text = round_block(7, 1, "a") + "\n" + round_block(8, 2, "b") + "```\n" + round_block(9, 3, "c")
        self.assertEqual(self.pairs(text), [("7", "1"), ("8", "2"), ("9", "3")])

    def test_a_row_without_a_whole_number_pr_and_round_is_not_counted(self):
        header = ",".join(agent_metrics.ROUND_REQ)
        short = "# metrics:round\n" + header + "\n" + ",".join(["2026-12-19", "M1-9", "", "", "s"] + ["0"] * 10) + "\n"
        self.assertEqual(self.pairs(short), [])
        self.assertEqual(self.pairs(round_block("x", 1, "s")), [])
        self.assertEqual(self.pairs("no block here\n# metrics:session\nheader\nrow\n"), [])

    def test_only_ascii_digits_count_as_a_whole_number_like_agent_metrics_int(self):
        for pr in ("\uff17", "\u0667", "07", "-7", "7.0", " 7"):
            self.assertEqual(self.pairs(round_block(pr, 1, "s")), [], pr)
        self.assertEqual(self.pairs(round_block(0, 0, "s")), [("0", "0")])

    def test_a_marker_inside_a_line_of_prose_starts_nothing(self):
        self.assertEqual(self.pairs("see # metrics:round below\nheader\n7,1\n"), [])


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


# trace: M2-296
class ApproverOfSeveralPrsTests(Case):
    """Finding T8 of docs/reviews/tooling-review-1.md: a batch approver has one pr: tag per PR, and that refused the whole archive run."""

    def approver(self, *prs, sid="session_a", role="approver", **kw):
        return row(sid, role=role, tags=["batch:approver", f"role:{role}", *(f"pr:{n}" for n in prs)], **kw)

    def test_two_pr_tags_give_an_empty_pr_column_and_the_prs_in_tasks(self):
        code, out, err = self.plan(state_text(self.approver(8, 7)))
        self.assertEqual((code, err), (0, ""), err)
        s = self.spec()["sessions"][0]
        self.assertNotIn("pr", s)
        self.assertEqual((s["batch"], s["tasks"]), ("approver", ["pr:7", "pr:8"]))
        self.assertNotIn("--pr", out)
        self.assertIn("--tasks pr:7 pr:8", out)
        self.assertEqual(self.fake.calls, [])

    def test_the_task_ids_of_the_row_and_its_tags_stay_before_the_prs(self):
        r = self.approver(7, 8, tasks=["M1-90"])
        r["tags"].append("task:M1-91")
        self.plan(state_text(r))
        self.assertEqual(self.spec()["sessions"][0]["tasks"], ["M1-90", "M1-91", "pr:7", "pr:8"])

    def test_the_pr_of_the_row_may_be_one_of_the_tagged_prs_but_no_other(self):
        self.assertEqual(self.plan(state_text(self.approver(7, 8, pr=8)))[0], 0)
        self.assertNotIn("pr", self.spec()["sessions"][0])
        self.refused(state_text(self.approver(7, 8, pr=9)), "session_a", "pr 9")

    def test_one_pr_tag_stays_in_the_pr_column(self):
        self.plan(state_text(self.approver(7)))
        s = self.spec()["sessions"][0]
        self.assertEqual((s["pr"], "tasks" in s), ("7", False))

    def test_a_pr_tag_that_is_not_a_number_is_refused_in_a_batch(self):
        for bad in ("x", "07", "-8", "#8"):
            with self.subTest(bad=bad):
                self.refused(state_text(self.approver(7, bad)), "session_a", "pr:", "not a PR number")

    def test_two_pr_tags_on_another_role_are_still_refused(self):
        for role in ("reviewer", "recheck-reviewer", "second-reviewer", "implementer", "approver-sonnet"):
            with self.subTest(role=role):
                self.refused(state_text(self.approver(7, 8, role=role)), "session_a", "2 different pr: tags")

    def test_a_role_tag_alone_does_not_make_a_row_an_approver(self):
        r = self.approver(7, 8, role="implementer")
        r["tags"] = [t.replace("role:implementer", "role:approver") for t in r["tags"]]
        self.refused(state_text(r), "session_a", "2 different pr: tags", "role")

    def test_a_row_with_a_problem_names_only_itself(self):
        text = state_text(self.approver(7, 8), self.approver(7, 8, sid="session_b", role="reviewer"))
        code, out, err = self.plan(text)
        self.assertEqual((code, out), (1, ""))
        self.assertIn("session_b", err)
        self.assertNotIn("session_a", err)

    def test_the_planned_row_is_one_agent_metrics_accepts(self):
        self.plan(state_text(self.approver(7, 8)))
        s = ss.load_spec(str(self.dir / "spec.json"))["sessions"][0]
        reply = {"id": "session_a", "external_metadata": {"usage": {"cost_usd": 1, "input_tokens": 1, "output_tokens": 1}}}
        reply["external_metadata"]["usage"].update(cache_read_tokens=1, cache_write_tokens=1)
        meta = {k: " ".join(v) if isinstance(v, list) else v for k, v in s.items()}
        text, _, errors = agent_metrics.session_row(reply, meta)
        self.assertEqual(errors, [])
        self.assertIn(f"{DATE},approver,,pr:7 pr:8,approver,session_a,", text)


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


METRICS = "handover-metrics: first_checkin_pct=14.2 handover_pct=33.0 checkin_turns=4"


def handover(sid, metrics=METRICS, head="handover: orchestrator #175"):
    return f"{head} `{sid}`\n\nWhat changed: much.\n\n{metrics}\n" if metrics else f"{head} `{sid}`\n\nWhat changed: much.\n"


# trace: M1-275
class PreviousIssueSpecTests(Case):
    """#1160 (M1-275): `plan` records the previous state issue for `post`, and a round posted there is not planned again."""

    def test_the_previous_issue_goes_into_the_spec_only_when_given(self):
        self.plan(state_text(row("session_a")))
        self.assertNotIn("previous_issue", self.spec())
        self.plan(state_text(row("session_a")), extra=("--date", DATE, "--previous-issue", "9"))
        self.assertEqual(self.spec()["previous_issue"], 9)

    # trace: M1-289
    def test_a_round_posted_on_the_metrics_issue_is_not_planned_again(self):
        text = state_text(row("session_r", role="reviewer", pr=7))
        run = Fake(rounds={"7": [(1, "session_r")]}, metrics=[round_block(7, 1, "session_r")])
        code, out, err = self.plan(text, run=run)
        self.assertEqual((code, err), (0, ""))
        self.assertIn("round 1 of PR 7 already posted", out)

    # trace: M1-289
    def test_a_metrics_list_that_cannot_be_read_plans_nothing(self):
        text = state_text(row("session_r", role="reviewer", pr=7))
        self.refused(text, "orchestrator-metrics", "plan nothing", run=Fake(rounds={"7": [(1, "session_r")]}, list_fail=True))

    def test_a_round_posted_on_the_previous_issue_is_not_planned_again(self):
        text = state_text(row("session_r", role="reviewer", pr=7))
        rounds = {"7": [(1, "session_r")]}
        previous = [round_block(7, 1, "session_r")]
        code, out, err = self.plan(text, run=Fake(rounds=rounds, previous=previous), extra=("--date", DATE, "--previous-issue", "9"))
        self.assertEqual((code, err), (0, ""))
        self.assertIn("round 1 of PR 7 already posted", out)
        self.plan(text, run=Fake(rounds=rounds, previous=previous))
        self.assertEqual(self.spec()["sessions"][0]["round"], 1)  # without the flag the old issue is not read


# trace: M1-270
class OrchestratorHandoverTests(Case):
    """M1-270 (#1167): an orchestrator's row carries the three figures of its own handover comment (ORCHESTRATION 5.2 step 7)."""

    def orch(self, *comments, sid="session_o", **kw):
        return self.plan(state_text(row(sid, role="orchestrator", tags=["batch:orchestrator"])), run=Fake(comments=list(comments)), **kw)

    def refused_orch(self, *comments, needles=("session_o",), **kw):
        code, out, err = self.orch(*comments, **kw)
        self.assertEqual((code, out), (1, ""))
        self.assertFalse((self.dir / "spec.json").exists())
        for n in needles:
            self.assertIn(n, err)

    def test_the_three_figures_become_flags_and_spec_keys(self):
        code, out, err = self.orch(handover("session_o"))
        self.assertEqual((code, err), (0, ""))
        for flag, value in (("--context-pct-first-checkin", "14.2"), ("--context-pct-handover", "33.0"), ("--checkin-turns", "4")):
            self.assertIn(f"{flag} {value}", out)
        s = self.spec()["sessions"][0]
        self.assertEqual((s["context_pct_first_checkin"], s["context_pct_handover"], s["checkin_turns"]), ("14.2", "33.0", "4"))

    def test_unknown_leaves_that_flag_out(self):
        code, out, _ = self.orch(handover("session_o", "handover-metrics: first_checkin_pct=unknown handover_pct=33 checkin_turns=unknown"))
        self.assertEqual(code, 0)
        self.assertNotIn("--context-pct-first-checkin", out)
        self.assertNotIn("--checkin-turns", out)
        self.assertIn("--context-pct-handover 33", out)

    def test_the_comment_that_names_this_session_is_the_one_read(self):
        other = handover("session_p", "handover-metrics: first_checkin_pct=1 handover_pct=2 checkin_turns=3")
        code, out, _ = self.orch(other, handover("session_o"))
        self.assertEqual(code, 0)
        self.assertIn("--context-pct-handover 33.0", out)
        self.assertNotIn("--checkin-turns 3", out)

    def test_a_longer_session_id_is_not_this_session(self):
        self.refused_orch(handover("session_o2"))

    def test_no_handover_comment_refuses_naming_the_session(self):
        self.refused_orch(needles=("session_o", "handover"))
        self.refused_orch("decision (owner): session_o is fine", needles=("session_o", "handover"))

    def test_a_comment_that_merely_mentions_the_session_is_not_its_handover(self):
        self.refused_orch("handover: orchestrator #176 `session_p`\n\npredecessor `session_o`\n" + METRICS + "\n")

    def test_an_addendum_is_no_handover(self):
        self.refused_orch(handover("session_o", head="handover addendum: orchestrator #175"))

    def test_a_handover_without_a_metrics_line_refuses(self):
        self.refused_orch(handover("session_o", metrics=""), needles=("session_o", "handover-metrics"))

    def test_a_malformed_or_fenced_metrics_line_refuses(self):
        self.refused_orch(handover("session_o", "handover-metrics: first_checkin_pct=1"), needles=("session_o", "handover-metrics"))
        self.refused_orch(handover("session_o", "```\n" + METRICS + "\n```"), needles=("session_o", "handover-metrics"))

    def test_r1_01_the_handover_on_the_previous_state_issue_is_read_with_previous_issue(self):
        row_ = state_text(row("session_o", role="orchestrator", tags=["batch:orchestrator"]))
        code, out, err = self.plan(row_, run=Fake(previous=[handover("session_o")]), extra=("--date", DATE, "--previous-issue", "9"))
        self.assertEqual((code, err), (0, ""))
        self.assertIn("--context-pct-handover 33.0", out)

    def test_r1_01_without_the_flag_or_when_the_previous_issue_has_none_it_still_refuses(self):
        row_ = state_text(row("session_o", role="orchestrator", tags=["batch:orchestrator"]))
        code, out, err = self.plan(row_, run=Fake(previous=[handover("session_o")]))
        self.assertEqual((code, out), (1, ""))
        code, out, err = self.plan(row_, run=Fake(), extra=("--date", DATE, "--previous-issue", "9"))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("session_o", err)

    def test_r1_01_this_issue_wins_over_the_previous_one(self):
        old = handover("session_o", "handover-metrics: first_checkin_pct=1 handover_pct=2 checkin_turns=3")
        row_ = state_text(row("session_o", role="orchestrator", tags=["batch:orchestrator"]))
        code, out, _ = self.plan(row_, run=Fake(comments=[handover("session_o")], previous=[old]), extra=("--date", DATE, "--previous-issue", "9"))
        self.assertEqual(code, 0)
        self.assertIn("--checkin-turns 4", out)

    def test_r1_02_a_takeover_naming_the_dead_session_leaves_all_three_flags_out(self):
        takeover = "takeover: orchestrator #177 `session_n`\n\nthe holder `session_o` is dead (usage limit)\n"
        code, out, err = self.orch(takeover)
        self.assertEqual((code, err), (0, ""))
        self.assertNotIn("--context-pct", out)
        self.assertNotIn("--checkin-turns", out)
        self.assertNotIn("context_pct_handover", self.spec()["sessions"][0])

    def test_r1_02_a_takeover_that_names_another_session_or_claims_by_this_one_is_no_excuse(self):
        self.refused_orch("takeover: orchestrator #177 `session_n`\n\nthe holder `session_p` is dead\n")
        self.refused_orch("takeover: orchestrator #175 `session_o`\n\nthe holder `session_p` is dead\n")

    def test_r1_02_a_real_handover_wins_over_a_takeover(self):
        takeover = "takeover: orchestrator #177 `session_n`\n\nthe holder `session_o` is dead\n"
        code, out, _ = self.orch(takeover, handover("session_o"))
        self.assertIn("--context-pct-handover 33.0", out)

    def test_r1_02_the_first_session_id_of_the_first_line_is_the_one_that_counts(self):
        successor = "handover: orchestrator #17 `session_p` hands to `session_o`\n\n" + METRICS + "\n"
        self.refused_orch(successor)

    def test_other_roles_never_read_the_state_comments(self):
        self.assertEqual(self.plan(state_text(row("session_a")))[0], 0)
        self.assertEqual(self.fake.gh, [])

    def test_a_comments_read_failure_refuses(self):
        class Down(Fake):
            def __call__(self, argv):
                return (1, "", "HTTP 502") if argv[0] == "gh" else super().__call__(argv)

        code, out, err = self.plan(state_text(row("session_o", role="orchestrator", tags=["batch:orchestrator"])), run=Down())
        self.assertEqual((code, out), (1, ""))
        self.assertIn("502", err)


if __name__ == "__main__":
    sys.exit(0 if unittest.main(exit=False).result.wasSuccessful() else 1)
