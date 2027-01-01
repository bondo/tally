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
import time
import unittest
from collections.abc import Callable, Sequence
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from typing import Any
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import agent_metrics  # noqa: E402  # justified: must follow the sys.path insert above
import session_sweep as ss  # noqa: E402  # justified: must follow the sys.path insert above

REPO = "bondo/tally"
Runner = Callable[[list[str]], tuple[int, str, str]]
Metrics = dict[int, tuple[str, list[Any]]]  # {number: (state, comments)}


def sess(sid: str, **kw: object) -> dict[str, Any]:
    return {"id": sid, "date": "2026-12-19", "batch": "M1-1", "role": "implementer", "result": "done", **kw}


def spec(*sessions: dict[str, Any], **kw: object) -> dict[str, Any]:
    return {"issue": 15, "repo": REPO, "sessions": list(sessions), **kw}


def reply(sid: str, bucket: str = "completed") -> dict[str, str]:
    return {"id": sid, "status_bucket": f"SESSION_STATUS_BUCKET_{bucket.upper()}"}


def session_block(sid: str, cost: str = "0.33", tokens: str = "10,20,30,40") -> str:
    """A valid `# metrics:session` block (the 6.1 columns) of one session."""
    row = f"2026-12-19,M2-79,1088,M2-79.1,reviewer,{sid},claude-sonnet-5-5,medium,normal,done,{cost},{tokens},0,0,0,,,,,"
    return f"# metrics:session\n{','.join(agent_metrics.SESSION_ROW_COLUMNS)}\n{row}\n"


def metrics_answer(argv: list[str], metrics: Metrics, list_fail: bool = False) -> tuple[int, str, str] | None:
    """gh's answer to a read of the metrics issues ({number: (state, comments)}): the labelled list or one issue's comments; else None."""
    path = argv[2]
    if "labels=orchestrator-metrics" in path:
        items = [
            {
                "number": n,
                "state": state,
                "closed_at": None if state == "open" else "2026-11-01T00:00:00Z",
                "user": {"login": "bondo"},
                "labels": [{"name": "orchestrator-metrics"}],
                "author_association": "OWNER",
            }
            for n, (state, _) in metrics.items()
        ]
        return (1, "", "gh: HTTP 500") if list_fail else (0, json.dumps(items if path.endswith("&page=1") else []), "")
    found = [c for n, (_, c) in metrics.items() if f"/issues/{n}/comments" in path and "-F" not in argv]
    return (0, json.dumps(found[0]), "") if found else None


class Fake:
    """Stands in for every subprocess: a script is recognised by its file name, gh by its first word (a gh without -F reads the
    state issue's comments: `comments`, or `read_fail`)."""

    def __init__(
        self,
        comment_id: int = 900,
        row_fail: dict[str, str] | None = None,
        round_fail: dict[str, str] | None = None,
        notes: dict[str, str] | None = None,
        gh_fail: bool = False,
        state_fail: dict[str, str] | None = None,
        comments: Sequence[dict[str, Any]] = (),
        read_fail: bool = False,
        rows: dict[str, str] | None = None,
        metrics: Metrics | None = None,
        list_fail: bool = False,
    ) -> None:
        self.metrics: Metrics = {50: ("open", [])} if metrics is None else metrics
        self.list_fail = list_fail
        self.calls: list[list[str]] = []
        self.comment_id, self.row_fail, self.round_fail = comment_id, row_fail or {}, round_fail or {}
        self.notes, self.gh_fail, self.state_fail = notes or {}, gh_fail, state_fail or {}
        self.comments, self.read_fail, self.rows = list(comments), read_fail, rows or {}

    def __call__(self, argv: list[str]) -> tuple[int, str, str]:
        self.calls.append(argv)
        if argv[0] == "gh":
            answered = metrics_answer(argv, self.metrics, self.list_fail)
            if answered:
                return answered
            if "-F" not in argv:
                return (1, "", "gh: HTTP 500") if self.read_fail else (0, json.dumps(self.comments), "")
            if self.gh_fail:
                return 1, "", "gh: HTTP 502"
            self.body = Path(argv[argv.index("-F") + 1].removeprefix("body=@")).read_text(encoding="utf-8")
            return 0, json.dumps({"id": self.comment_id}), ""
        script = Path(argv[2]).name
        if script == "state_body.py":
            sid = argv[argv.index("--session") + 1]
            if sid in self.state_fail:
                return 1, "", self.state_fail[sid]
            return 0, f"{sid}: row dropped\n", ""
        if script == "agent_metrics.py":
            sid = Path(argv[4]).stem
            if sid in self.row_fail:
                return 1, "", self.row_fail[sid]
            return 0, self.rows.get(sid) or session_block(sid), self.notes.get(sid, "")
        if script == "round_rows.py":
            pr = argv[argv.index("--pr") + 1]
            if pr in self.round_fail:
                return 1, "", self.round_fail[pr]
            return 0, f"# metrics:round\nheader\nrow,{pr},{argv[argv.index('--round') + 1]}\n", ""
        raise AssertionError(f"unexpected command {argv}")


class Case(unittest.TestCase):
    fake: Fake

    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)

    def put(self, name: str, obj: object, raw: str | None = None) -> str:
        path = self.dir / name
        path.write_text(raw if raw is not None else json.dumps(obj), encoding="utf-8")
        return str(path)

    def go(self, argv: list[str], run: Runner | None = None) -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = ss.main(argv, run=run or Fake())
        return code, out.getvalue(), err.getvalue()

    def plan(self, s: object = None, raw: str | None = None) -> tuple[int, str, str]:
        return self.go(["plan", self.put("spec.json", s, raw)])

    def post(
        self, *sessions: dict[str, Any], run: Any = None, working: Sequence[str] = (), missing: Sequence[str] = (), repo: bool = True
    ) -> tuple[int, str, str]:
        """Saves a reply for each session (not those in `missing`; a `working` one has that bucket) and runs post on a spec of them."""
        for s in sessions:
            if s["id"] not in missing:
                self.put(f"{s['id']}.json", reply(s["id"], "working" if s["id"] in working else "completed"))
        self.fake, s = run or Fake(), spec(*sessions)
        if not repo:
            del s["repo"]
        return self.go(["post", self.put("spec.json", s), "--dir", str(self.dir)], self.fake)

    def gh_calls(self) -> list[list[str]]:
        return [c for c in self.fake.calls if c[0] == "gh" and "labels=" not in c[2]]  # the metrics issue lookup is not a comment call


class SpecTests(Case):
    """The spec `plan --state` writes (test_session_sweep_plan.py) and `post` reads is checked by `post` before any command runs."""

    def refused(self, s: object, *needles: str) -> None:
        fake = Fake()
        code, out, err = self.go(["post", self.put("spec.json", s), "--dir", str(self.dir)], fake)
        self.assertEqual((code, out, fake.calls), (1, "", []))  # checked before any command runs
        for needle in needles:
            self.assertIn(needle, err)

    def test_a_bad_session_entry_is_refused_naming_it(self) -> None:
        short = sess("session_a")
        del short["result"]
        self.refused(spec(sess("session_a", cost=3)), "session_a", "cost", "context_pct_handover")  # an unknown key lists the allowed ones
        self.refused(spec(short), "session_a", "result")
        self.refused(spec(sess("session_a"), sess("session_a")), "session_a", "twice")
        self.refused(spec(sess("../etc/x")), "../etc/x")

    def test_a_round_needs_a_pr_and_a_reviewer_role(self) -> None:
        self.refused(spec(sess("session_a", role="reviewer", round=1)), "session_a", "pr")
        self.refused(spec(sess("session_a", role="implementer", pr="5", round=1)), "session_a", "reviewer")
        self.refused(spec(sess("session_a", role="reviewer", pr="5", round=0)), "round")

    def test_the_top_level_and_the_file_are_checked(self) -> None:
        self.refused(spec(), "sessions")
        self.refused({"sessions": [sess("session_a")]}, "issue")
        self.refused(spec(sess("session_a"), repo="not a slug"), "repo")
        code, _, err = self.go(["post", self.put("spec.json", None, raw="{nope"), "--dir", str(self.dir)])
        self.assertEqual(code, 1)
        self.assertIn("spec.json", err)  # not JSON
        self.assertIn("/nonexistent/spec.json", self.go(["post", "/nonexistent/spec.json", "--dir", str(self.dir)])[2])  # missing


class PostTests(Case):
    def test_bad_usage_exits_nonzero(self) -> None:
        with redirect_stderr(io.StringIO()):
            self.assertTrue(all(ss.main(argv, run=Fake()) for argv in (["post"], ["post", "x.json"])))

    def test_one_comment_holds_every_block_and_the_report_lists_what_to_archive(self) -> None:
        code, out, err = self.post(sess("session_a"), sess("session_r", role="reviewer", pr="7", batch="M1-9", round=2))
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(out.splitlines(), ["comment 900", "archive session_a", "archive session_r"])
        self.assertEqual([c[:3] for c in self.gh_calls() if "-F" in c], [["gh", "api", f"repos/{REPO}/issues/50/comments"]])  # exactly one post
        self.assertEqual((self.fake.body.count("# metrics:session"), self.fake.body.count("# metrics:round")), (2, 1))

    def test_the_flags_come_from_the_spec_and_a_round_asks_round_rows_for_that_round_only(self) -> None:
        self.post(
            sess("session_r", role="reviewer", pr="7", batch="M1-9", round=2, tasks=["M1-9", "M1-10"], env="tooling", handoffs=1, context_pct_handover=41.5)
        )
        row = next(c for c in self.fake.calls if len(c) > 3 and c[3] == "session-row")
        self.assertEqual(row[4], str(self.dir / "session_r.json"))
        flags = " ".join(row[5:])
        for part in (
            "--date 2026-12-19",
            "--batch M1-9",
            "--role reviewer",
            "--result done",
            "--pr 7",
            "--tasks M1-9 M1-10",
            "--env tooling",
            "--handoffs 1",
            "--context-pct-handover 41.5",
        ):
            self.assertIn(part, flags)
        self.assertNotIn("--round", flags)
        rounds = [c for c in self.fake.calls if c[2:3] and c[2].endswith("round_rows.py")]
        self.assertEqual([c[3:] for c in rounds], [["--pr", "7", "--batch", "M1-9", "--round", "2"]])

    def test_a_working_session_is_skipped_with_no_row_no_round_and_no_archive(self) -> None:
        code, out, _ = self.post(sess("session_a"), sess("session_w", role="reviewer", pr="7", round=1), working=("session_w",))
        self.assertEqual(code, 0)
        self.assertIn("session_w | skipped: working", out)
        self.assertNotIn("archive session_w", out)
        self.assertEqual((self.fake.body.count("# metrics:session"), self.fake.body.count("# metrics:round")), (1, 0))

    def test_a_session_row_failure_skips_that_session_with_the_message(self) -> None:
        code, out, _ = self.post(sess("session_a"), sess("session_b"), run=Fake(row_fail={"session_b": "no turns"}))
        self.assertEqual(code, 0)
        self.assertIn("session_b | skipped: no turns", out)
        self.assertNotIn("archive session_b", out)
        self.assertEqual(self.fake.body.count("# metrics:session"), 1)

    def test_a_round_rows_failure_posts_nothing_and_names_the_session(self) -> None:
        code, out, err = self.post(sess("session_a"), sess("session_r", role="reviewer", pr="7", round=1), run=Fake(round_fail={"7": "no findings block"}))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("session_r | round rows: no findings block", err)
        self.assertIn("do not post", err)
        self.assertFalse(self.gh_calls())

    def test_a_model_note_is_printed_on_its_own_line_after_the_comment(self) -> None:
        _, out, _ = self.post(sess("session_a"), sess("session_b"), run=Fake(notes={"session_a": "served by opus"}))
        self.assertEqual(out.splitlines(), ["comment 900", "archive session_a", "archive session_b", "session_a | model note: served by opus"])

    def test_a_missing_saved_reply_is_refused_before_any_command_runs(self) -> None:
        code, out, err = self.post(sess("session_a"), sess("session_b"), missing=("session_b",))
        self.assertEqual((code, out, self.fake.calls), (1, "", []))
        self.assertIn(str(self.dir / "session_b.json"), err)

    def test_a_failed_post_archives_nothing(self) -> None:
        code, out, err = self.post(sess("session_a"), run=Fake(gh_fail=True))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("HTTP 502", err)
        self.assertIn("archive nothing", err)

    def test_when_every_session_is_skipped_nothing_is_posted(self) -> None:
        code, out, _ = self.post(sess("session_w"), working=("session_w",))
        self.assertEqual(code, 0)
        self.assertIn("session_w | skipped: working", out)
        self.assertNotIn("comment", out)
        self.assertFalse(self.gh_calls())

    def test_without_repo_in_the_spec_it_posts_to_this_checkouts_slug(self) -> None:
        with mock.patch.dict(os.environ, {"GITHUB_REPOSITORY": REPO}):
            self.assertEqual(self.post(sess("session_a"), repo=False)[0], 0)
        self.assertIn(f"repos/{REPO}/issues/50/comments", [c for c in self.gh_calls() if "-F" in c][0])

    def test_another_owners_repo_is_a_message_before_any_command_runs(self) -> None:
        with mock.patch.dict(os.environ, {"GITHUB_REPOSITORY": "someone/else"}):
            code, out, err = self.post(sess("session_a"), repo=False)
        self.assertEqual((code, out, self.fake.calls), (1, "", []))
        self.assertIn("someone/else", err)
        self.assertIn("give repo in the spec", err)
        self.assertNotIn("Traceback", err)

    def test_a_reply_saved_under_another_sessions_id_is_refused_before_any_command_runs(self) -> None:
        # a reply saved under the wrong name posted another session's row and printed `archive` for the planned id (7861872451)
        self.put("session_b.json", reply("session_a"))
        code, out, err = self.post(sess("session_a"), sess("session_b"), missing=("session_b",))
        self.assertEqual((code, out, self.fake.calls), (1, "", []))
        for needle in (str(self.dir / "session_b.json"), "session_a", "session_b"):
            self.assertIn(needle, err)
        self.assertFalse((self.dir / "posted.json").exists())

    def test_the_real_session_row_runs_on_the_saved_reply_unchanged(self) -> None:
        usage = {"cost_usd": 1.5, "input_tokens": 10, "output_tokens": 20, "cache_read_tokens": 0, "cache_write_tokens": 0}
        self.put(
            "session_real.json",
            {
                **reply("session_real"),
                "configured_model": "sonnet",
                "session_context": {"effort_level": "medium"},
                "external_metadata": {"last_served_model": "claude-sonnet-5-5", "usage": usage},
            },
        )
        fake = Fake()
        code, out, err = self.post(sess("session_real"), run=lambda argv: fake(argv) if argv[0] == "gh" else ss.run_cmd(argv), missing=("session_real",))
        self.assertEqual((code, err), (0, ""))
        self.assertIn("2026-12-19,M1-1,,,implementer,session_real,claude-sonnet-5-5,medium,,done,1.5,10,20,0,0", fake.body)


class ReArchivePostTests(Case):
    """M1-268.1: `post` reads the state issue's comments and flags a session that already has a posted row before it posts."""

    def posted(self, cid: int, *blocks: str, at: str = "2026-12-19T12:00:00Z") -> dict[str, Any]:
        return {"id": cid, "created_at": at, "body": "Archived.\n" + "".join(blocks)}

    def test_a_session_with_a_posted_row_is_flagged_as_superseding_that_comment(self) -> None:
        run = Fake(comments=[self.posted(7, session_block("session_a", "0.20"))], rows={"session_a": session_block("session_a", "0.58", "11,21,31,41")})
        code, out, err = self.post(sess("session_a"), sess("session_b"), run=run)
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(out.splitlines(), ["re-archive: session_a supersedes 7", "comment 900", "archive session_a", "archive session_b"])
        self.assertIn("comments?per_page=100&page=1", self.gh_calls()[0][2])  # the state issue's comments are read before the post
        self.assertEqual(self.gh_calls()[-1][:3], ["gh", "api", f"repos/{REPO}/issues/50/comments"])

    def test_the_same_figures_are_reported_as_identical_and_are_still_posted(self) -> None:
        out = self.post(sess("session_a"), run=Fake(comments=[self.posted(7, session_block("session_a"))]))[1]
        self.assertEqual(out.splitlines(), ["re-archive: session_a identical to 7", "comment 900", "archive session_a"])

    def test_a_lower_row_posts_nothing_and_names_the_session_and_the_comment(self) -> None:
        run = Fake(comments=[self.posted(7, session_block("session_a", "0.58"))])
        code, out, err = self.post(sess("session_a"), sess("session_b"), run=run)
        self.assertEqual((code, out), (1, ""))
        for needle in ("session_a", "comment 7", "do not post"):
            self.assertIn(needle, err)
        self.assertFalse([c for c in self.gh_calls() if "-F" in c])
        self.assertFalse((self.dir / "posted.json").exists())

    def test_comments_that_cannot_be_read_post_nothing(self) -> None:
        code, out, err = self.post(sess("session_a"), run=Fake(read_fail=True))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("HTTP 500", err)
        self.assertIn("archive nothing", err)
        self.assertFalse([c for c in self.gh_calls() if "-F" in c])

    def test_no_posted_row_prints_no_re_archive_line_and_a_comment_without_blocks_is_ignored(self) -> None:
        run = Fake(comments=[self.posted(7, session_block("session_z")), {"id": 8, "created_at": "2026-12-19T13:00:00Z", "body": "no blocks"}])
        self.assertNotIn("re-archive", self.post(sess("session_a"), run=run)[1])

    def test_nothing_is_read_when_every_session_is_skipped(self) -> None:
        self.post(sess("session_w"), working=("session_w",))
        self.assertFalse(self.gh_calls())


# trace: M1-275
class PreviousIssuePostTests(Case):
    """#1160 (M1-275): after a state-issue rotation the posted row of a re-archived session is on the previous issue."""

    def posted(self, cid: int, cost: str, at: str) -> dict[str, Any]:
        return {"id": cid, "created_at": at, "body": "Archived.\n" + session_block("session_a", cost)}

    def two_issues(self, previous: Sequence[dict[str, Any]] = (), current: Sequence[dict[str, Any]] = (), previous_down: bool = False) -> tuple[Fake, Runner]:
        fake = Fake()

        def run(argv: list[str]) -> tuple[int, str, str]:
            if argv[0] == "gh" and "-F" not in argv and "labels=" not in argv[2]:
                fake.calls.append(argv)
                if "/issues/9/" in argv[2]:
                    return (1, "", "gh: HTTP 500") if previous_down else (0, json.dumps(list(previous)), "")
                return 0, json.dumps(list(current)), ""
            return fake(argv)

        return fake, run

    def go_previous(self, run: tuple[Fake, Runner], previous: int = 9, **rows: dict[str, str]) -> tuple[int, str, str]:
        self.put("session_a.json", reply("session_a"))
        run_fake, runner = run
        run_fake.rows = rows.get("rows", {})
        s = spec(sess("session_a"), previous_issue=previous)
        self.fake = run_fake
        return self.go(["post", self.put("spec.json", s), "--dir", str(self.dir)], runner)

    def test_a_row_on_the_previous_issue_is_flagged_and_the_post_goes_to_the_current_one(self) -> None:
        run = self.two_issues(previous=[self.posted(3, "0.20", "2026-12-18T12:00:00Z")])
        code, out, err = self.go_previous(run, rows={"session_a": session_block("session_a", "0.58")})
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(out.splitlines(), ["re-archive: session_a supersedes 3", "comment 900", "archive session_a"])
        self.assertEqual(self.gh_calls()[-1][:3], ["gh", "api", f"repos/{REPO}/issues/50/comments"])

    def test_a_row_lower_than_the_previous_issues_row_posts_nothing(self) -> None:
        run = self.two_issues(previous=[self.posted(3, "0.58", "2026-12-18T12:00:00Z")])
        code, out, err = self.go_previous(run)
        self.assertEqual((code, out), (1, ""))
        self.assertIn("comment 3", err)
        self.assertFalse([c for c in self.gh_calls() if "-F" in c])

    def test_an_unread_previous_issue_posts_nothing(self) -> None:
        code, out, err = self.go_previous(self.two_issues(previous_down=True))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("state issue 9", err)
        self.assertIn("archive nothing", err)
        self.assertFalse([c for c in self.gh_calls() if "-F" in c])

    def test_the_later_row_wins_across_the_two_issues(self) -> None:
        run = self.two_issues(previous=[self.posted(3, "0.20", "2026-12-18T12:00:00Z")], current=[self.posted(7, "0.30", "2026-12-19T12:00:00Z")])
        out = self.go_previous(run, rows={"session_a": session_block("session_a", "0.58")})[1]
        self.assertIn("re-archive: session_a supersedes 7", out)

    def test_a_previous_issue_that_is_not_an_issue_number_is_refused(self) -> None:
        for bad in (0, "9", True):
            with self.subTest(bad=bad):
                fake = Fake()
                code, out, err = self.go(["post", self.put("spec.json", spec(sess("session_a"), previous_issue=bad)), "--dir", str(self.dir)], fake)
                self.assertEqual((code, out, fake.calls), (1, "", []))
                self.assertIn("previous_issue", err)


# trace: M1-289
class MetricsIssuePostTests(Case):
    """#1026: the rows go to the issue labelled orchestrator-metrics; with none yet, to the state issue as before."""

    def posted(self, cid: int, cost: str, at: str = "2026-12-18T12:00:00Z") -> dict[str, Any]:
        return {"id": cid, "created_at": at, "body": "Archived.\n" + session_block("session_a", cost)}

    def post_to(self, **fake: Any) -> tuple[int, str, str, list[str]]:
        code, out, err = self.post(sess("session_a"), run=Fake(**fake))
        return code, out, err, [c[2] for c in self.gh_calls() if "-F" in c]

    def test_the_comment_goes_to_the_metrics_issue_and_the_state_step_keeps_the_state_issue(self) -> None:
        code, out, err, writes = self.post_to(metrics={50: ("open", [])})
        self.assertEqual((code, err, out.splitlines()), (0, "", ["comment 900", "archive session_a"]))
        self.assertEqual(writes, [f"repos/{REPO}/issues/50/comments"])
        saved = json.loads((self.dir / "posted.json").read_text(encoding="utf-8"))
        self.assertEqual((saved["issue"], saved["comment"]), (15, 900))

    def test_with_no_metrics_issue_it_posts_on_the_state_issue_and_says_so(self) -> None:
        none_open: tuple[Metrics, ...] = ({}, {40: ("closed", [])})
        for metrics in none_open:
            with self.subTest(metrics=metrics):
                code, out, err, writes = self.post_to(metrics=metrics)
                self.assertEqual((code, err, writes), (0, "", [f"repos/{REPO}/issues/15/comments"]))
                self.assertIn("no open issue labelled `orchestrator-metrics`", out.splitlines()[0])

    def test_two_open_metrics_issues_or_an_unread_list_post_nothing(self) -> None:
        for fake, said in (({"metrics": {50: ("open", []), 51: ("open", [])}}, "#50, #51"), ({"list_fail": True}, "orchestrator-metrics")):
            with self.subTest(said=said):
                code, out, err, writes = self.post_to(**fake)
                self.assertEqual((code, out, writes), (1, "", []))
                self.assertIn(said, err)
                self.assertIn("post nothing, archive nothing", err)

    def test_a_lower_row_than_one_on_a_metrics_issue_open_or_closed_posts_nothing(self) -> None:
        for state in ("open", "closed"):
            with self.subTest(state=state):
                code, _, err, writes = self.post_to(metrics={50: (state, [self.posted(3, "0.58")])})
                self.assertEqual((code, writes), (1, []))
                self.assertIn("comment 3", err)

    def test_a_row_on_the_state_issue_and_the_metrics_issue_is_one_row(self) -> None:
        code, out, err, _ = self.post_to(comments=[self.posted(3, "0.33")], metrics={50: ("open", [self.posted(4, "0.33")])})
        self.assertEqual((code, err), (0, ""))
        self.assertEqual([x for x in out.splitlines() if x.startswith("re-archive")], ["re-archive: session_a identical to 3"])


# trace: M1-275
class OldReplyPostTests(Case):
    """#1020: `plan` checks the age when it copies; `post` can run later, so it checks too."""

    def post_aged(self, age: float) -> tuple[int, str, str]:
        fake = Fake()
        path = self.put("session_a.json", reply("session_a"))
        then = time.time() - age
        os.utime(path, (then, then))
        self.fake = fake
        return self.go(["post", self.put("spec.json", spec(sess("session_a"))), "--dir", str(self.dir)], fake)

    def test_a_reply_older_than_twenty_minutes_posts_nothing_and_asks_for_a_new_one(self) -> None:
        code, out, err = self.post_aged(1205)
        self.assertEqual((code, out, self.fake.calls), (1, "", []))
        self.assertIn("session_a.json", err)
        self.assertIn("get_session", err)

    def test_a_reply_within_twenty_minutes_is_posted(self) -> None:
        self.assertEqual(self.post_aged(900)[0], 0)


class PostedFileTests(Case):
    def test_post_saves_the_comment_id_issue_repo_ids_and_notes_for_the_state_step(self) -> None:
        self.post(
            sess("session_a"), sess("session_b"), sess("session_w"), working=("session_w",), run=Fake(comment_id=77, notes={"session_a": "served by opus"})
        )
        saved = json.loads((self.dir / "posted.json").read_text(encoding="utf-8"))
        self.assertEqual(
            saved, {"comment": 77, "issue": 15, "repo": REPO, "ids": ["session_a", "session_b"], "notes": {"session_a": ["served by opus"], "session_b": []}}
        )

    def test_no_posted_file_when_nothing_was_posted(self) -> None:
        self.post(sess("session_w"), working=("session_w",))
        self.assertFalse((self.dir / "posted.json").exists())
        self.post(sess("session_a"), run=Fake(gh_fail=True))
        self.assertFalse((self.dir / "posted.json").exists())


class StateTests(Case):
    def posted(self, ids: Sequence[str] = ("session_a", "session_b"), notes: dict[str, list[str]] | None = None) -> None:
        self.put("posted.json", {"comment": 900, "issue": 15, "repo": REPO, "ids": list(ids), "notes": notes or {}})

    def state(self, *archived: str, run: Fake | None = None, dir_flag: bool = True) -> tuple[int, str, str]:
        self.fake = run or Fake()
        argv = ["state", *(["--dir", str(self.dir)] if dir_flag else []), "--archived", *archived]
        return self.go(argv, self.fake)

    def state_calls(self) -> list[list[str]]:
        return [c for c in self.fake.calls if Path(c[2]).name == "state_body.py"]

    def test_each_archived_id_runs_state_body_archived_with_the_posted_comment_issue_and_repo(self) -> None:
        self.posted()
        code, out, err = self.state("session_a", "session_b")
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(out.splitlines(), ["session_a | row posted | archived", "session_b | row posted | archived"])
        self.assertEqual(
            [c[3:] for c in self.state_calls()],
            [["archived", "--session", sid, "--sweep-comment", "900", "--issue", "15", "--repo", REPO] for sid in ("session_a", "session_b")],
        )

    def test_a_posted_id_archive_session_failed_on_is_reported_and_gets_no_state_edit(self) -> None:
        self.posted()
        code, out, _ = self.state("session_a")
        self.assertEqual((code, out), (0, "session_a | row posted | archived\nsession_b | row posted | not archived\n"))
        self.assertEqual([c[5] for c in self.state_calls()], ["session_a"])

    def test_an_id_with_no_posted_row_is_refused_before_any_edit(self) -> None:
        self.posted(ids=("session_a",))
        code, out, err = self.state("session_a", "session_x")
        self.assertEqual((code, out, self.fake.calls), (1, "", []))
        self.assertIn("session_x", err)
        self.assertIn("no posted row", err)

    def test_a_state_body_refusal_is_shown_on_its_line_and_the_exit_is_1_but_the_others_still_run(self) -> None:
        self.posted()
        fail = {"session_a": "error: t1 still fires into session_a\nrun `trigger drop` first"}
        code, out, _ = self.state("session_a", "session_b", run=Fake(state_fail=fail))
        self.assertEqual(code, 1)
        self.assertEqual(
            out.splitlines(),
            ["session_a | row posted | refused: error: t1 still fires into session_a / run `trigger drop` first", "session_b | row posted | archived"],
        )

    def test_model_notes_of_every_posted_id_follow_the_lines(self) -> None:
        self.posted(notes={"session_a": ["served by opus"], "session_b": ["served by haiku"]})
        _, out, _ = self.state("session_a")
        self.assertEqual(
            out.splitlines(),
            [
                "session_a | row posted | archived",
                "session_b | row posted | not archived",
                "session_a | model note: served by opus",
                "session_b | model note: served by haiku",
            ],
        )

    def test_no_id_archived_reports_every_posted_id_as_not_archived_and_edits_nothing(self) -> None:
        # archive_session failed on every printed id: step 5 runs `state --archived` with no ids (R1-01)
        self.posted(notes={"session_a": ["served by opus"]})
        code, out, err = self.state()
        self.assertEqual((code, err, self.state_calls()), (0, "", []))
        self.assertEqual(
            out.splitlines(),
            ["session_a | row posted | not archived", "session_b | row posted | not archived", "session_a | model note: served by opus"],
        )

    def test_bad_usage_and_a_bad_posted_file_are_messages_with_no_command_run(self) -> None:
        for argv in (["state"], ["state", "--dir", str(self.dir)], ["state", "--archived", "session_a"], ["state", "--archived", "--dir", str(self.dir)]):
            code, out, err = self.go(argv)
            self.assertEqual((code, out), (1, ""))
            self.assertIn("usage: state --dir DIR --archived ID...", err)
        code, out, err = self.state("session_a")  # no posted.json at all
        self.assertEqual((code, out, self.fake.calls), (1, "", []))
        self.assertIn("posted.json", err)
        self.put("posted.json", None, raw="{not json")
        self.assertEqual(self.state("session_a")[0], 1)
        self.put("posted.json", {"comment": "x", "issue": 15, "repo": REPO, "ids": ["session_a"]})
        code, _, err = self.state("session_a")
        self.assertEqual((code, self.fake.calls), (1, []))
        self.assertIn("posted.json", err)

    def test_a_bad_id_is_refused_before_any_edit(self) -> None:
        self.posted(ids=("../etc/x",))
        code, out, err = self.state("../etc/x")
        self.assertEqual((code, out, self.fake.calls), (1, "", []))
        self.assertIn("posted.json", err)


if __name__ == "__main__":
    sys.exit(0 if unittest.main(exit=False).result.wasSuccessful() else 1)
