"""Tests for session_sweep.py plan and post (M1-262). Run: python3 -I scripts/test_session_sweep_post.py

Mode: archive of agents/prompts/session-sweep.md: the archive list, the row flags and the comment are code (the state edit is M1-262.1).
The sweep of #1088 (ack 7865839052) retyped saved replies, so every number of the comment is script output on a file saved unchanged.
The runner is injected, so no test calls gh; one runs the real `agent_metrics.py session-row`.
"""

import io
import json
import sys
import tempfile
import os
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest import mock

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

    def __init__(self, comment_id=900, row_fail=None, round_fail=None, notes=None, gh_fail=False):
        self.calls, self.comment_id, self.row_fail, self.round_fail = [], comment_id, row_fail or {}, round_fail or {}
        self.notes, self.gh_fail = notes or {}, gh_fail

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
        raise AssertionError(f"unexpected command {argv}")


class Case(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)

    def put(self, name, obj, raw=None):
        path = self.dir / name
        path.write_text(raw if raw is not None else json.dumps(obj), encoding="utf-8")
        return str(path)

    def go(self, argv, run=None):
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = ss.main(argv, run=run or Fake())
        return code, out.getvalue(), err.getvalue()

    def plan(self, s=None, raw=None):
        return self.go(["plan", self.put("spec.json", s, raw)])

    def post(self, *sessions, run=None, working=(), missing=(), repo=True):
        """Saves a reply for each session (not those in `missing`; a `working` one has that bucket) and runs post on a spec of them."""
        for s in sessions:
            if s["id"] not in missing:
                self.put(f"{s['id']}.json", reply(s["id"], "working" if s["id"] in working else "completed"))
        self.fake, s = run or Fake(), spec(*sessions)
        if not repo:
            del s["repo"]
        return self.go(["post", self.put("spec.json", s), "--dir", str(self.dir)], self.fake)

    def gh_calls(self):
        return [c for c in self.fake.calls if c[0] == "gh"]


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

    def test_a_round_needs_a_pr_and_a_reviewer_role(self):
        self.refused(spec(sess("session_a", role="reviewer", round=1)), "session_a", "pr")
        self.refused(spec(sess("session_a", role="implementer", pr="5", round=1)), "session_a", "reviewer")
        self.refused(spec(sess("session_a", role="reviewer", pr="5", round=0)), "round")
        self.assertEqual(self.plan(spec(sess("session_a", role="recheck-reviewer", pr="5", round=2)))[0], 0)

    def test_the_top_level_is_checked(self):
        self.refused(spec(), "sessions")
        self.refused({"sessions": [sess("session_a")]}, "issue")
        self.refused(spec(sess("session_a"), repo="not a slug"), "repo")

    def test_a_file_that_is_not_json_or_is_missing_is_an_error_naming_it(self):
        self.assertIn("spec.json", self.plan(raw="{nope")[2])
        self.assertIn("/nonexistent/spec.json", self.go(["plan", "/nonexistent/spec.json"])[2])


class PostTests(Case):
    def test_one_comment_holds_every_block_and_the_report_lists_what_to_archive(self):
        code, out, err = self.post(sess("session_a"), sess("session_r", role="reviewer", pr="7", batch="M1-9", round=2))
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(out.splitlines(), ["comment 900", "archive session_a", "archive session_r"])
        self.assertEqual(len(self.gh_calls()), 1)
        self.assertEqual(self.gh_calls()[0][:3], ["gh", "api", f"repos/{REPO}/issues/15/comments"])
        self.assertEqual((self.fake.body.count("# metrics:session"), self.fake.body.count("# metrics:round")), (2, 1))

    def test_the_flags_come_from_the_spec_and_a_round_asks_round_rows_for_that_round_only(self):
        self.post(sess("session_r", role="reviewer", pr="7", batch="M1-9", round=2, tasks=["M1-9", "M1-10"], env="tooling", handoffs=1,
                       context_pct_handover=41.5))
        row = next(c for c in self.fake.calls if len(c) > 3 and c[3] == "session-row")
        self.assertEqual(row[4], str(self.dir / "session_r.json"))
        flags = " ".join(row[5:])
        for part in ("--date 2026-12-19", "--batch M1-9", "--role reviewer", "--result done", "--pr 7", "--tasks M1-9 M1-10",
                     "--env tooling", "--handoffs 1", "--context-pct-handover 41.5"):
            self.assertIn(part, flags)
        self.assertNotIn("--round", flags)
        rounds = [c for c in self.fake.calls if c[2:3] and c[2].endswith("round_rows.py")]
        self.assertEqual([c[3:] for c in rounds], [["--pr", "7", "--batch", "M1-9", "--round", "2"]])

    def test_a_working_session_is_skipped_with_no_row_no_round_and_no_archive(self):
        code, out, _ = self.post(sess("session_a"), sess("session_w", role="reviewer", pr="7", round=1), working=("session_w",))
        self.assertEqual(code, 0)
        self.assertIn("session_w | skipped: working", out)
        self.assertNotIn("archive session_w", out)
        self.assertEqual((self.fake.body.count("# metrics:session"), self.fake.body.count("# metrics:round")), (1, 0))

    def test_a_session_row_failure_skips_that_session_with_the_message(self):
        code, out, _ = self.post(sess("session_a"), sess("session_b"), run=Fake(row_fail={"session_b": "no turns"}))
        self.assertEqual(code, 0)
        self.assertIn("session_b | skipped: no turns", out)
        self.assertNotIn("archive session_b", out)
        self.assertEqual(self.fake.body.count("# metrics:session"), 1)

    def test_a_round_rows_failure_posts_nothing_and_names_the_session(self):
        code, out, err = self.post(sess("session_a"), sess("session_r", role="reviewer", pr="7", round=1),
                                   run=Fake(round_fail={"7": "no findings block"}))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("session_r | round rows: no findings block", err)
        self.assertIn("do not post", err)
        self.assertFalse(self.gh_calls())

    def test_a_model_note_is_printed_on_its_own_line_after_the_comment(self):
        _, out, _ = self.post(sess("session_a"), sess("session_b"), run=Fake(notes={"session_a": "served by opus"}))
        self.assertEqual(out.splitlines(), ["comment 900", "archive session_a", "archive session_b", "session_a | model note: served by opus"])

    def test_a_missing_saved_reply_is_refused_before_any_command_runs(self):
        code, out, err = self.post(sess("session_a"), sess("session_b"), missing=("session_b",))
        self.assertEqual((code, out, self.fake.calls), (1, "", []))
        self.assertIn(str(self.dir / "session_b.json"), err)

    def test_a_failed_post_archives_nothing(self):
        code, out, err = self.post(sess("session_a"), run=Fake(gh_fail=True))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("HTTP 502", err)
        self.assertIn("archive nothing", err)

    def test_when_every_session_is_skipped_nothing_is_posted(self):
        code, out, _ = self.post(sess("session_w"), working=("session_w",))
        self.assertEqual(code, 0)
        self.assertIn("session_w | skipped: working", out)
        self.assertNotIn("comment", out)
        self.assertFalse(self.gh_calls())

    def test_without_repo_in_the_spec_it_posts_to_this_checkouts_slug(self):
        with mock.patch.dict(os.environ, {"GITHUB_REPOSITORY": REPO}):
            self.assertEqual(self.post(sess("session_a"), repo=False)[0], 0)
        self.assertIn(f"repos/{REPO}/issues/15/comments", self.gh_calls()[0])

    def test_another_owners_repo_is_a_message_before_any_command_runs(self):
        with mock.patch.dict(os.environ, {"GITHUB_REPOSITORY": "someone/else"}):
            code, out, err = self.post(sess("session_a"), repo=False)
        self.assertEqual((code, out, self.fake.calls), (1, "", []))
        self.assertIn("someone/else", err)
        self.assertIn("give repo in the spec", err)
        self.assertNotIn("Traceback", err)

    def test_the_real_session_row_runs_on_the_saved_reply_unchanged(self):
        usage = {"cost_usd": 1.5, "input_tokens": 10, "output_tokens": 20, "cache_read_tokens": 0, "cache_write_tokens": 0}
        self.put("session_real.json", {**reply("session_real"), "configured_model": "sonnet", "session_context": {"effort_level": "medium"},
                                       "external_metadata": {"last_served_model": "claude-sonnet-5-5", "usage": usage}})
        fake = Fake()
        code, out, err = self.post(sess("session_real"), run=lambda argv: fake(argv) if argv[0] == "gh" else ss.run_cmd(argv),
                                   missing=("session_real",))
        self.assertEqual((code, err), (0, ""))
        self.assertIn("2026-12-19,M1-1,,,implementer,session_real,claude-sonnet-5-5,medium,,done,1.5,10,20,0,0", fake.body)


class CommandLineTests(unittest.TestCase):
    def test_bad_usage_exits_nonzero(self):
        with redirect_stderr(io.StringIO()):
            self.assertTrue(all(ss.main(argv, run=Fake()) for argv in (["plan"], ["post"], ["post", "x.json"])))


if __name__ == "__main__":
    sys.exit(0 if unittest.main(exit=False).result.wasSuccessful() else 1)
