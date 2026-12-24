"""Tests for scripts/handover_check.py (M1-236). Run: python3 -I scripts/test_handover_check.py"""

import copy
import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import handover_check  # noqa: E402  # justified: must follow the sys.path insert above
import test_state_body  # noqa: E402  # justified: must follow the sys.path insert above

S2 = test_state_body.S2
BRANCH = "tooling/ci-hardening-44"
SHA = "3bb6976"
FULL = SHA + "a" * 33
STATE = test_state_body.body()
METRICS = "first_checkin_pct=16 handover_pct=47.5 checkin_turns=8"
ROUND_ROW = "2026-12-01,M1-9,7,1,session_r1,bbbbbbb,1111111,0,0,1,0,0,0,0,changes_requested"
ACCEPTED = f"accepted: all findings above nit deferred (#9)\n\n```csv\n# metrics:round\n{handover_check.ROUND_HEADER}\n{ROUND_ROW}\n```\n"


def sweep(*lines):
    return "\n".join(lines) + f"\n{len(lines)} sessions, 0 working, 0 blocked or failed\n"


def line(sid=S2, role="implementer", status="running", bucket="working"):
    return f"{sid} | {role} | {status} | {bucket} | 12% | 1.50 | pushed | none"


def comment(cid, body, at="2026-12-01T10:00:00Z"):
    return {"id": cid, "body": body, "created_at": at}


def incoming(state=STATE, sweep_text=None, remote=None, prs=(), log=""):
    sweep_text = sweep(line()) if sweep_text is None else sweep_text
    remote = f"{FULL}\trefs/heads/{BRANCH}\n" if remote is None else remote
    return handover_check.incoming(state, sweep_text, remote, list(prs), log)


class Incoming(unittest.TestCase):
    def test_all_true_prints_nothing(self):
        self.assertEqual(incoming(), [])

    def test_a_moved_branch_is_a_mismatch(self):
        out = incoming(remote=f"{'f' * 40}\trefs/heads/{BRANCH}\n")
        self.assertEqual(len(out), 1)
        self.assertIn(BRANCH, out[0])
        self.assertIn(SHA, out[0])

    def test_a_branch_missing_on_the_remote_is_a_mismatch(self):
        out = incoming(remote=f"{FULL}\trefs/heads/other\n")
        self.assertEqual(len(out), 1)
        self.assertIn("not on the remote", out[0])

    def test_a_branch_with_no_recorded_sha_is_not_compared(self):
        data = json.loads(json.dumps(test_state_body.STATE))
        data["branches"][0]["reviewed_through"] = None
        self.assertEqual(incoming(state=test_state_body.body(data)), [])

    def test_a_session_row_missing_from_the_sweep(self):
        out = incoming(sweep_text=sweep())
        self.assertEqual(len(out), 1)
        self.assertIn(S2, out[0])
        self.assertIn("not in the sweep", out[0])

    def test_a_swept_session_with_no_row(self):
        out = incoming(sweep_text=sweep(line(), line("session_Zzz", "reviewer")))
        self.assertEqual(len(out), 1)
        self.assertIn("session_Zzz", out[0])
        self.assertIn("no session row", out[0])

    def test_a_status_that_differs(self):
        out = incoming(sweep_text=sweep(line(status="idle", bucket="review_ready")))
        self.assertEqual(len(out), 1)
        self.assertIn("running", out[0])
        self.assertIn("idle", out[0])

    def test_an_idle_row_matches_an_idle_session(self):
        data = copy.deepcopy(test_state_body.STATE)
        data["sessions"][0]["status"] = "idle-with-result"
        self.assertEqual(incoming(state=test_state_body.body(data), sweep_text=sweep(line(status="idle", bucket="review_ready"))), [])

    def test_an_archived_row_needs_no_sweep_line(self):
        data = copy.deepcopy(test_state_body.STATE)
        data["sessions"][0]["status"] = "archived"
        data["sessions"][0]["tasks"] = []
        self.assertEqual(incoming(state=test_state_body.body(data), sweep_text=sweep()), [])

    def test_an_accepted_round_row_not_in_the_log(self):
        out = incoming(prs=[comment(11, ACCEPTED)])
        self.assertEqual(len(out), 1)
        self.assertIn("11", out[0])
        self.assertIn("round row", out[0])

    def test_an_accepted_round_row_already_in_the_log(self):
        self.assertEqual(incoming(prs=[comment(11, ACCEPTED)], log=f"# metrics:round\n{ROUND_ROW}\n"), [])

    def test_a_comment_that_only_quotes_accepted_is_ignored(self):
        self.assertEqual(incoming(prs=[comment(11, "I think accepted: is wrong here\n# metrics:round\n" + ROUND_ROW)]), [])

    def test_unreviewed_commits_recorded_in_the_row_are_no_mismatch(self):
        data = copy.deepcopy(test_state_body.STATE)
        data["branches"][0]["unreviewed_since"] = "ccccccc"
        self.assertEqual(incoming(state=test_state_body.body(data), remote=f"{'c' * 40}\trefs/heads/{BRANCH}\n"), [])

    def test_unreviewed_since_with_a_head_still_at_reviewed_through_is_a_mismatch(self):
        data = copy.deepcopy(test_state_body.STATE)
        data["branches"][0]["unreviewed_since"] = "ccccccc"
        out = incoming(state=test_state_body.body(data))
        self.assertEqual(len(out), 1)
        self.assertIn("unreviewed", out[0])

    def test_an_archived_row_whose_session_is_running(self):
        data = copy.deepcopy(test_state_body.STATE)
        data["sessions"][0]["status"] = "archived"
        data["sessions"][0]["tasks"] = []
        out = incoming(state=test_state_body.body(data))
        self.assertEqual(len(out), 1)
        self.assertIn("archived", out[0])

    def test_an_interrupted_row_whose_session_is_working(self):
        data = copy.deepcopy(test_state_body.STATE)
        data["sessions"][0]["status"] = "interrupted (usage)"
        out = incoming(state=test_state_body.body(data))
        self.assertEqual(len(out), 1)
        self.assertIn("interrupted", out[0])

    def test_a_failed_row_whose_session_is_not_failed(self):
        data = copy.deepcopy(test_state_body.STATE)
        data["sessions"][0]["status"] = "failed"
        data["sessions"][0]["tasks"] = []
        self.assertEqual(len(incoming(state=test_state_body.body(data))), 1)
        self.assertEqual(incoming(state=test_state_body.body(data), sweep_text=sweep(line(status="failed", bucket="failed"))), [])

    def test_a_malformed_state_body_raises(self):
        with self.assertRaises(handover_check.HandoverError):
            incoming(state="no block here")

    def test_a_malformed_sweep_line_raises(self):
        with self.assertRaises(handover_check.HandoverError) as e:
            incoming(sweep_text="just words\n")
        self.assertIn("line 1", str(e.exception))


def outgoing(since=100, comments=(), merged=(), state=STATE, metrics=METRICS):
    return handover_check.outgoing(since, list(comments), list(merged), state, metrics)


class Outgoing(unittest.TestCase):
    HAND = comment(100, "handover\nold", "2026-12-01T10:00:00Z")

    def test_an_empty_window_prints_none_never_a_guess(self):
        out = outgoing(comments=[self.HAND])
        self.assertIn("merged PRs: none", out)
        for kind in ("decision", "golden-update", "big-pr", "batch approval", "void", "metrics:pacing"):
            self.assertIn(f"{kind}: none", out)

    def test_merged_prs_after_the_handover_with_titles(self):
        merged = [
            {"number": 5, "title": "M1-5: five", "merged_at": "2026-12-01T11:00:00Z"},
            {"number": 4, "title": "M1-4: four", "merged_at": "2026-12-01T09:00:00Z"},
        ]
        out = outgoing(comments=[self.HAND], merged=merged)
        self.assertIn("#5 M1-5: five", out)
        self.assertNotIn("M1-4: four", out)

    def test_comment_ids_by_kind_since_the_handover(self):
        comments = [
            comment(90, "decision (owner): old"),
            self.HAND,
            comment(101, "decision (orchestrator): a"),
            comment(102, "golden-update: #5 abc R1"),
            comment(103, "big-pr: #6 abc R1"),
            comment(104, "batch approval: #5@abc"),
            comment(105, "void: #7"),
            comment(106, "metrics:pacing\n..."),
            comment(107, "decision: b"),
        ]
        out = outgoing(comments=comments)
        self.assertIn("decision: 101, 107", out)
        self.assertIn("golden-update: 102", out)
        self.assertIn("big-pr: 103", out)
        self.assertIn("batch approval: 104", out)
        self.assertIn("void: 105", out)
        self.assertIn("metrics:pacing: 106", out)
        self.assertNotIn("90", out)

    def test_label_notes_on_the_prs_are_listed_too(self):  # trace: M1-291 (#1027)
        def on_pr(cid, body, association="OWNER", when="2026-12-01T11:00:00Z"):
            return {**comment(cid, body, when), "updated_at": when, "author_association": association}

        notes = [
            on_pr(201, "golden-update: #5 at abcdef0, round 1"),
            on_pr(202, "big-pr: #6, one concern"),
            on_pr(203, "big-pr: #6, one concern", "NONE"),
            on_pr(204, "see the big-pr label on #6"),
            on_pr(99, "big-pr: #6, one concern", when="2026-12-01T09:00:00Z"),
        ]
        out = handover_check.outgoing(100, [self.HAND, comment(102, "golden-update: #4 abc R1")], [], STATE, METRICS, notes)
        self.assertIn("golden-update: 102, 201", out)
        self.assertIn("big-pr: 202\n", out)
        self.assertNotIn("not read", out)
        self.assertIn("notes on PRs: not read", outgoing(comments=[self.HAND]))  # never a silent `none`

    def test_triggers_from_the_body(self):
        out = outgoing(comments=[self.HAND])
        self.assertIn("trig_01Bak4xL", out)
        self.assertIn("45-minute check-in", out)

    def test_a_body_without_triggers_prints_none(self):
        data = copy.deepcopy(test_state_body.STATE)
        data["triggers"] = []
        self.assertIn("triggers: none", outgoing(comments=[self.HAND], state=test_state_body.body(data)))

    def test_the_metrics_line_is_printed_checked(self):
        out = outgoing(comments=[self.HAND])
        self.assertIn(f"\nhandover-metrics: {METRICS}\n", "\n" + out)

    def test_unknown_figures_are_accepted(self):
        self.assertIn(
            "handover-metrics: first_checkin_pct=unknown handover_pct=40 checkin_turns=3",
            outgoing(comments=[self.HAND], metrics="first_checkin_pct=unknown handover_pct=40 checkin_turns=3"),
        )

    def test_a_malformed_metrics_line_refuses(self):
        for bad in (
            "",
            "first_checkin_pct=16 handover_pct=47",
            "handover_pct=1 first_checkin_pct=2 checkin_turns=3",
            "first_checkin_pct=16 handover_pct=150 checkin_turns=8",
            "first_checkin_pct=x handover_pct=1 checkin_turns=2",
        ):
            with self.subTest(bad=bad), self.assertRaises(handover_check.HandoverError):
                outgoing(comments=[self.HAND], metrics=bad)

    def test_a_pr_that_was_closed_not_merged_is_not_listed(self):
        merged = [{"number": 7, "title": "closed", "merged_at": None}, {"number": 8, "title": "M1-8: eight", "merged_at": "2026-12-02T00:00:00Z"}]
        out = outgoing(comments=[self.HAND], merged=merged)
        self.assertIn("#8 M1-8: eight", out)
        self.assertNotIn("closed", out)

    def test_merged_only_unmerged_prs_prints_none(self):
        self.assertIn("merged PRs: none", outgoing(comments=[self.HAND], merged=[{"number": 7, "title": "x", "merged_at": None}]))

    def test_an_unknown_since_id_refuses(self):
        with self.assertRaises(handover_check.HandoverError) as e:
            outgoing(since=555, comments=[self.HAND])
        self.assertIn("555", str(e.exception))


class Cli(unittest.TestCase):
    def run_main(self, argv):
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = handover_check.main(argv)
        return code, out.getvalue(), err.getvalue()

    def files(self, d, **named):
        for name, text in named.items():
            (Path(d) / name).write_text(text if isinstance(text, str) else json.dumps(text), encoding="utf-8")
        return d

    def test_incoming_prints_only_mismatches_and_exits_0(self):
        with tempfile.TemporaryDirectory() as d:
            self.files(d, state=STATE, sweep=sweep(), remote=f"{FULL}\trefs/heads/{BRANCH}\n", prs="[]", log="")
            args = ["incoming", "--state", f"{d}/state", "--sweep", f"{d}/sweep", "--ls-remote", f"{d}/remote", "--prs", f"{d}/prs", "--log", f"{d}/log"]
            code, out, err = self.run_main(args)
        self.assertEqual((code, err), (0, ""))
        self.assertIn("not in the sweep", out)
        self.assertNotIn("OK", out)

    # trace: M1-289
    def test_log_is_repeatable_so_a_row_on_the_metrics_issue_counts(self):
        with tempfile.TemporaryDirectory() as d:
            self.files(
                d,
                state=STATE,
                sweep=sweep(line()),
                remote=f"{FULL}\trefs/heads/{BRANCH}\n",
                prs=[comment(11, ACCEPTED)],
                metrics=f"# metrics:round\n{ROUND_ROW}\n",
                log="",
            )
            args = ["incoming", *[x for name in ("state", "sweep", "prs") for x in (f"--{name}", f"{d}/{name}")], "--ls-remote", f"{d}/remote"]
            for logs in (["metrics", "log"], ["log", "metrics"]):
                with self.subTest(order=logs):
                    code, out, _ = self.run_main([*args, *[x for name in logs for x in ("--log", f"{d}/{name}")]])
                    self.assertEqual((code, out), (0, "no mismatches\n"))

    def test_incoming_with_nothing_wrong_says_so_on_one_line(self):
        with tempfile.TemporaryDirectory() as d:
            self.files(d, state=STATE, sweep=sweep(line()), remote=f"{FULL}\trefs/heads/{BRANCH}\n", prs="[]", log="")
            code, out, _ = self.run_main(
                ["incoming", "--state", f"{d}/state", "--sweep", f"{d}/sweep", "--ls-remote", f"{d}/remote", "--prs", f"{d}/prs", "--log", f"{d}/log"]
            )
        self.assertEqual((code, out), (0, "no mismatches\n"))

    def test_outgoing_refuses_a_bad_metrics_line_with_exit_1(self):
        with tempfile.TemporaryDirectory() as d:
            self.files(d, state=STATE, comments=[Outgoing.HAND], merged=[])
            code, out, err = self.run_main(
                ["outgoing", "--since", "100", "--state", f"{d}/state", "--comments", f"{d}/comments", "--merged", f"{d}/merged", "--handover-metrics", "oops"]
            )
        self.assertEqual(code, 1)
        self.assertEqual(out, "")
        self.assertIn("PROBLEM", err)

    def test_a_json_input_that_is_not_a_list_is_a_problem(self):
        for name, files in (
            ("merged", {"comments": [Outgoing.HAND], "merged": {"a": 1}}),
            ("comments", {"comments": {"a": 1}, "merged": []}),
            ("entry", {"comments": [Outgoing.HAND], "merged": [{"title": "no number", "merged_at": "2026-12-02T00:00:00Z"}]}),
        ):
            with self.subTest(name), tempfile.TemporaryDirectory() as d:
                self.files(d, state=STATE, **files)
                code, out, err = self.run_main(
                    [
                        "outgoing",
                        "--since",
                        "100",
                        "--state",
                        f"{d}/state",
                        "--comments",
                        f"{d}/comments",
                        "--merged",
                        f"{d}/merged",
                        "--handover-metrics",
                        METRICS,
                    ]
                )
                self.assertEqual((code, out), (1, ""))
                self.assertIn("PROBLEM", err)

    def digest_args(self, d, digest_dir):
        self.files(d, state=STATE, sweep=sweep(line()), remote=f"{FULL}\trefs/heads/{BRANCH}\n")
        return ["incoming", "--state", f"{d}/state", "--sweep", f"{d}/sweep", "--ls-remote", f"{d}/remote", "--digest-dir", digest_dir]

    def test_a_digest_dir_with_missing_inputs_exits_1_with_the_problems(self):
        with tempfile.TemporaryDirectory() as d, tempfile.TemporaryDirectory() as empty:
            code, out, _ = self.run_main(self.digest_args(d, empty))
        self.assertEqual(code, 1)
        self.assertTrue(out.startswith("no mismatches\n"))
        self.assertIn("PROBLEM", out)

    def test_a_digest_exit_code_is_passed_on(self):
        with mock.patch.object(handover_check.orch_wake, "digest", return_value=("## State\nfine\n", 3)) as digest, tempfile.TemporaryDirectory() as d:
            code, out, _ = self.run_main(self.digest_args(d, "/some/dir"))
        digest.assert_called_once_with("/some/dir")
        self.assertEqual(code, 3)
        self.assertIn("## State", out)

    def test_a_clean_digest_exits_0(self):
        with mock.patch.object(handover_check.orch_wake, "digest", return_value=("## State\nfine\n", 0)), tempfile.TemporaryDirectory() as d:
            code, _, _ = self.run_main(self.digest_args(d, "/some/dir"))
        self.assertEqual(code, 0)

    def test_missing_file_is_a_problem_not_a_traceback(self):
        code, out, err = self.run_main(["incoming", "--state", "/nonexistent/x", "--sweep", "/nonexistent/y", "--ls-remote", "/nonexistent/z"])
        self.assertEqual((code, out), (1, ""))
        self.assertIn("PROBLEM", err)


if __name__ == "__main__":
    unittest.main()
