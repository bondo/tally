"""Tests for session_sweep.py plan, post and state (M1-262). Run: python3 -I scripts/test_session_sweep_post.py

Mode: archive of agents/prompts/session-sweep.md. The archive list, the session-row and round-row flags, the comment and the state edit
are code; the agent keeps the MCP calls and the saves. The sweep of #1088 (ack 7865839052) retyped and hand-edited saved replies, so
here every number of the comment is the output of a script run on a file the agent saved unchanged. The runner is injected: the tests
never call gh, and only one runs the real `agent_metrics.py session-row`.
"""

import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import session_sweep as ss  # noqa: E402  # justified: must follow the sys.path insert above

REPO = "bondo/tally"


def sess(sid, **kw):
    return {"id": sid, "date": "2026-12-19", "batch": "M1-1", "role": "implementer", "result": "done", **kw}


def spec(*sessions, **kw):
    return {"issue": 15, "repo": REPO, "sessions": list(sessions), **kw}


def reply(sid, bucket="completed"):
    return {"id": sid, "status_bucket": f"SESSION_STATUS_BUCKET_{bucket.upper()}"}


class Fake:
    """Stands in for every subprocess: a script is recognised by its file name, gh by its first word."""

    def __init__(self, comment_id=900, row_fail=None, round_fail=None, notes=None, gh_fail=False, state_fail=None):
        self.calls, self.comment_id, self.row_fail, self.round_fail = [], comment_id, row_fail or {}, round_fail or {}
        self.notes, self.gh_fail, self.state_fail = notes or {}, gh_fail, state_fail or {}

    def __call__(self, argv):
        self.calls.append(argv)
        if argv[0] == "gh":
            if self.gh_fail:
                return 1, "", "gh: HTTP 502"
            self.body = Path(argv[argv.index("-F") + 1].removeprefix("body=@")).read_text(encoding="utf-8")
            return 0, json.dumps({"id": self.comment_id}), ""
        script = Path(argv[2]).name
        if script == "agent_metrics.py":
            sid = Path(argv[4]).stem
            if sid in self.row_fail:
                return 1, "", self.row_fail[sid]
            return 0, f"# metrics:session\nheader\nrow,{sid}\n", self.notes.get(sid, "")
        if script == "round_rows.py":
            pr = argv[argv.index("--pr") + 1]
            if pr in self.round_fail:
                return 1, "", self.round_fail[pr]
            return 0, f"# metrics:round\nheader\nrow,{pr},{argv[argv.index('--round') + 1]}\n", ""
        sid = argv[argv.index("--session") + 1]
        if sid in self.state_fail:
            return 1, "", f"error: {self.state_fail[sid]}"
        return 0, f"state edited for {sid}\n", ""


class Case(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)

    def put(self, name, obj, raw=None):
        path = self.dir / name
        path.write_text(raw if raw is not None else json.dumps(obj), encoding="utf-8")
        return str(path)

    def save_replies(self, *ids, **buckets):
        for sid in ids:
            self.put(f"{sid}.json", reply(sid, buckets.get(sid, "completed")))

    def go(self, argv, run=None):
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = ss.main(argv, run=run or Fake())
        return code, out.getvalue(), err.getvalue()

    def plan(self, s=None, raw=None):
        return self.go(["plan", self.put("spec.json", s, raw)])

    def post(self, s, run, *extra):
        return self.go(["post", self.put("spec.json", s), "--dir", str(self.dir), *extra], run)

    def posted(self):
        return json.loads((self.dir / "posted.json").read_text(encoding="utf-8"))


class PlanTests(Case):
    def test_prints_the_ids_to_fetch_in_order_one_per_line(self):
        self.assertEqual(self.plan(spec(sess("session_b"), sess("session_a"))), (0, "session_b\nsession_a\n", ""))

    def refused(self, s, *needles):
        code, out, err = self.plan(s)
        self.assertEqual((code, out), (1, ""))
        for needle in needles:
            self.assertIn(needle, err)

    def test_an_unknown_key_is_refused_naming_it_and_the_allowed_ones(self):
        self.refused(spec(sess("session_a", cost=3)), "session_a", "cost", "context_pct_handover")

    def test_a_missing_required_key_is_refused_naming_it(self):
        s = sess("session_a")
        del s["result"]
        self.refused(spec(s), "session_a", "result")

    def test_a_duplicate_id_is_refused(self):
        self.refused(spec(sess("session_a"), sess("session_a")), "session_a", "twice")

    def test_an_id_that_is_a_path_is_refused(self):
        self.refused(spec(sess("../etc/x")), "../etc/x")
        self.refused(spec(sess("")), "id")

    def test_a_round_needs_a_pr_and_a_reviewer_role(self):
        self.refused(spec(sess("session_a", role="reviewer", round=1)), "session_a", "pr")
        self.refused(spec(sess("session_a", role="implementer", pr="5", round=1)), "session_a", "reviewer")
        self.refused(spec(sess("session_a", role="reviewer", pr="5", round=0)), "round")
        self.assertEqual(self.plan(spec(sess("session_a", role="recheck-reviewer", pr="5", round=2)))[0], 0)

    def test_the_top_level_is_checked(self):
        self.refused(spec(), "sessions")
        self.refused({"sessions": [sess("session_a")]}, "issue")
        self.refused(spec(sess("session_a"), issue=True), "issue")
        self.refused(spec(sess("session_a"), repo="not a slug"), "repo")
        self.refused(spec(sess("session_a"), extra=1), "extra")
        self.refused([1], "object")

    def test_a_file_that_is_not_json_or_is_missing_is_an_error_naming_it(self):
        code, out, err = self.plan(raw="{nope")
        self.assertEqual((code, out), (1, ""))
        self.assertIn("spec.json", err)
        code, _, err = self.go(["plan", "/nonexistent/spec.json"])
        self.assertEqual(code, 1)
        self.assertIn("/nonexistent/spec.json", err)

    def test_every_problem_is_listed_not_only_the_first(self):
        self.refused(spec(sess("session_a", cost=1), sess("session_b", nope=2)), "session_a", "session_b")


class PostTests(Case):
    def test_one_comment_holds_every_block_and_the_report_lists_what_to_archive(self):
        self.save_replies("session_a", "session_r")
        fake = Fake()
        code, out, err = self.post(spec(sess("session_a"), sess("session_r", role="reviewer", pr="7", batch="M1-9", round=2)), fake)
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(out.splitlines(), ["comment 900", "archive session_a", "archive session_r"])
        gh = [c for c in fake.calls if c[0] == "gh"]
        self.assertEqual(len(gh), 1)
        self.assertEqual(gh[0][:3], ["gh", "api", f"repos/{REPO}/issues/15/comments"])
        self.assertEqual((fake.body.count("# metrics:session"), fake.body.count("# metrics:round")), (2, 1))
        self.assertEqual(self.posted()["sessions"], ["session_a", "session_r"])
        self.assertEqual(self.posted()["comment"], 900)

    def test_the_flags_come_from_the_spec_and_a_round_asks_round_rows_for_that_round_only(self):
        self.save_replies("session_r")
        fake = Fake()
        s = sess("session_r", role="reviewer", pr="7", batch="M1-9", round=2, tasks=["M1-9", "M1-10"], env="tooling", handoffs=1,
                 context_pct_handover=41.5)
        self.post(spec(s), fake)
        row = next(c for c in fake.calls if len(c) > 3 and c[3] == "session-row")
        self.assertEqual(row[4], str(self.dir / "session_r.json"))
        flags = " ".join(row[5:])
        for part in ("--date 2026-12-19", "--batch M1-9", "--role reviewer", "--result done", "--pr 7", "--tasks M1-9 M1-10",
                     "--env tooling", "--handoffs 1", "--context-pct-handover 41.5"):
            self.assertIn(part, flags)
        self.assertNotIn("--round", flags)
        rounds = [c for c in fake.calls if c[2:3] and c[2].endswith("round_rows.py")]
        self.assertEqual([c[3:] for c in rounds], [["--pr", "7", "--batch", "M1-9", "--round", "2"]])

    def test_a_working_session_is_skipped_with_no_row_no_round_and_no_archive(self):
        self.save_replies("session_a", "session_w", session_w="working")
        fake = Fake()
        code, out, _ = self.post(spec(sess("session_a"), sess("session_w", role="reviewer", pr="7", round=1)), fake)
        self.assertEqual(code, 0)
        self.assertIn("session_w | skipped: working", out)
        self.assertNotIn("archive session_w", out)
        self.assertEqual((fake.body.count("# metrics:session"), fake.body.count("# metrics:round")), (1, 0))
        self.assertEqual(self.posted()["sessions"], ["session_a"])

    def test_a_session_row_failure_skips_that_session_with_the_message(self):
        self.save_replies("session_a", "session_b")
        fake = Fake(row_fail={"session_b": "no turns"})
        code, out, _ = self.post(spec(sess("session_a"), sess("session_b")), fake)
        self.assertEqual(code, 0)
        self.assertIn("session_b | skipped: no turns", out)
        self.assertNotIn("archive session_b", out)
        self.assertEqual(fake.body.count("# metrics:session"), 1)

    def test_a_round_rows_failure_posts_nothing_and_names_the_session(self):
        self.save_replies("session_a", "session_r")
        fake = Fake(round_fail={"7": "no findings block"})
        code, out, err = self.post(spec(sess("session_a"), sess("session_r", role="reviewer", pr="7", round=1)), fake)
        self.assertEqual((code, out), (1, ""))
        self.assertIn("session_r | round rows: no findings block", err)
        self.assertIn("do not post", err)
        self.assertFalse([c for c in fake.calls if c[0] == "gh"])
        self.assertFalse((self.dir / "posted.json").exists())

    def test_a_model_note_is_kept_for_the_final_report(self):
        self.save_replies("session_a")
        self.post(spec(sess("session_a")), Fake(notes={"session_a": "served by opus"}))
        self.assertEqual(self.posted()["notes"], {"session_a": ["served by opus"]})

    def test_a_missing_saved_reply_is_refused_before_any_command_runs(self):
        self.save_replies("session_a")
        fake = Fake()
        code, out, err = self.post(spec(sess("session_a"), sess("session_b")), fake)
        self.assertEqual((code, out, fake.calls), (1, "", []))
        self.assertIn(str(self.dir / "session_b.json"), err)
        self.assertNotIn("session_a.json", err)

    def test_a_failed_post_archives_nothing(self):
        self.save_replies("session_a")
        code, out, err = self.post(spec(sess("session_a")), Fake(gh_fail=True))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("HTTP 502", err)
        self.assertIn("archive nothing", err)
        self.assertFalse((self.dir / "posted.json").exists())

    def test_when_every_session_is_skipped_nothing_is_posted(self):
        self.save_replies("session_w", session_w="working")
        fake = Fake()
        code, out, _ = self.post(spec(sess("session_w")), fake)
        self.assertEqual(code, 0)
        self.assertIn("session_w | skipped: working", out)
        self.assertNotIn("comment", out)
        self.assertFalse([c for c in fake.calls if c[0] == "gh"])

    def test_dry_run_writes_the_comment_file_and_posts_nothing(self):
        self.save_replies("session_a")
        fake = Fake()
        code, out, _ = self.post(spec(sess("session_a")), fake, "--dry-run")
        self.assertEqual(code, 0)
        self.assertFalse([c for c in fake.calls if c[0] == "gh"])
        self.assertIn("# metrics:session", (self.dir / "comment.md").read_text(encoding="utf-8"))
        self.assertIn("dry run", out)
        self.assertFalse((self.dir / "posted.json").exists())

    def test_a_reply_that_is_not_json_is_an_error_naming_the_file(self):
        self.put("session_a.json", None, raw="{bad")
        code, out, err = self.post(spec(sess("session_a")), Fake())
        self.assertEqual((code, out), (1, ""))
        self.assertIn("session_a.json", err)

    def test_the_real_session_row_runs_on_the_saved_reply_unchanged(self):
        body = {"id": "session_real", "status_bucket": "SESSION_STATUS_BUCKET_COMPLETED", "configured_model": "sonnet",
                "session_context": {"effort_level": "medium"},
                "external_metadata": {"last_served_model": "claude-sonnet-5-5",
                                      "usage": {"cost_usd": 1.5, "input_tokens": 10, "output_tokens": 20, "cache_read_tokens": 0,
                                                "cache_write_tokens": 0}}}
        self.put("session_real.json", body)
        fake = Fake()

        def run(argv):
            return fake(argv) if argv[0] == "gh" else ss.run_cmd(argv)

        code, out, err = self.post(spec(sess("session_real")), run)
        self.assertEqual((code, err), (0, ""))
        self.assertIn("2026-12-19,M1-1,,,implementer,session_real,claude-sonnet-5-5,medium,,done,1.5,10,20,0,0", fake.body)


class StateTests(Case):
    def posted_dir(self, *ids, notes=None):
        self.save_replies(*ids)
        self.post(spec(*(sess(i) for i in ids)), Fake(notes=notes))

    def state(self, fake, *ids):
        return self.go(["state", "--dir", str(self.dir), "--archived", *ids], fake)

    def test_each_archived_session_has_its_row_dropped_through_state_body_and_is_reported(self):
        self.posted_dir("session_a", "session_b", notes={"session_b": ["served by opus"]})
        fake = Fake()
        code, out, err = self.state(fake, "session_a", "session_b")
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(out.splitlines(), ["session_a | row posted | archived",
                                            "session_b | row posted | archived | model note: served by opus", "comment 900"])
        edits = [c for c in fake.calls if c[2].endswith("state_body.py")]
        self.assertEqual([c[3:] for c in edits], [
            ["archived", "--session", "session_a", "--sweep-comment", "900", "--issue", "15", "--repo", REPO],
            ["archived", "--session", "session_b", "--sweep-comment", "900", "--issue", "15", "--repo", REPO]])

    def test_a_session_whose_archive_failed_keeps_its_row_in_the_state(self):
        self.posted_dir("session_a", "session_b")
        fake = Fake()
        code, out, _ = self.state(fake, "session_a")
        self.assertEqual(code, 0)
        self.assertIn("session_b | row posted | not archived", out)
        self.assertEqual(len([c for c in fake.calls if c[2].endswith("state_body.py")]), 1)

    def test_an_id_that_has_no_posted_row_is_refused_before_any_edit(self):
        self.posted_dir("session_a")
        fake = Fake()
        code, out, err = self.state(fake, "session_a", "session_z")
        self.assertEqual((code, out, fake.calls), (1, "", []))
        self.assertIn("session_z", err)

    def test_a_state_body_refusal_is_reported_on_the_line_and_the_exit_is_1(self):
        self.posted_dir("session_a", "session_b")
        code, out, _ = self.state(Fake(state_fail={"session_a": "no session session_a"}), "session_a", "session_b")
        self.assertEqual(code, 1)
        self.assertIn("session_a | row posted | archived | state: error: no session session_a", out)
        self.assertIn("session_b | row posted | archived\n", out)

    def test_without_a_posted_file_it_is_an_error(self):
        code, out, err = self.state(Fake(), "session_a")
        self.assertEqual((code, out), (1, ""))
        self.assertIn("posted.json", err)


class CommandLineTests(unittest.TestCase):
    def test_bad_usage_exits_nonzero(self):
        for argv in (["plan"], ["post"], ["post", "x.json"], ["state"], ["state", "--dir", "d"]):
            with self.subTest(argv=argv), redirect_stderr(io.StringIO()):
                self.assertNotEqual(ss.main(argv, run=Fake()), 0)


if __name__ == "__main__":
    sys.exit(0 if unittest.main(exit=False).result.wasSuccessful() else 1)
