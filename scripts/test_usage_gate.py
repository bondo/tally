"""Tests for scripts/usage_gate.py (M1-239). Run: python3 -I scripts/test_usage_gate.py"""

import io
import json
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from typing import Any, cast

sys.path.insert(0, str(Path(__file__).resolve().parent))
import state_body  # noqa: E402  # justified: must follow the sys.path insert above
import test_state_body  # noqa: E402  # justified: must follow the sys.path insert above
import usage_gate  # noqa: E402  # justified: must follow the sys.path insert above

NOW = "2026-12-16T10:00:00Z"
NOW_EPOCH = 1797415200  # date -u -d 2026-12-16T10:00:00Z +%s
FUTURE = NOW_EPOCH + 7200  # 12:00:00Z, so the reminder is 12:05
PAST = NOW_EPOCH - 60


def info(status: str | None = "allowed", typ: str | None = "five_hour", overage: bool = False, resets: object = FUTURE, **extra: object) -> dict[str, object]:
    d = {"status": status, "rateLimitType": typ, "isUsingOverage": overage, "resetsAt": resets}
    d = {k: v for k, v in d.items() if v is not None}
    d.update(extra)
    return d


def decide(data: object, state: str | None = None, now: str = NOW, extra: tuple[str, ...] = ()) -> tuple[int, str, str]:
    with tempfile.TemporaryDirectory() as t:
        args = []
        if data is not usage_gate:
            p = Path(t, "rl.json")
            p.write_text(data if isinstance(data, str) else json.dumps(data))
            args.append(str(p))
        if state is not None:
            s = Path(t, "state.md")
            s.write_text(state)
            args += ["--state", str(s)]
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = usage_gate.main(args + ["--now", now, *extra])
        return code, out.getvalue(), err.getvalue()


def fields(out: str) -> dict[str, str]:
    return dict(line.split(": ", 1) for line in out.splitlines())


def run(data: object, state: str | None = None, extra: tuple[str, ...] = ()) -> dict[str, Any]:
    code, out, err = decide(data, state=state, extra=extra)
    assert code == 0, err
    f: dict[str, Any] = dict(fields(out))
    f["edit"] = json.loads(f["edit"])
    return f


def state_with(usage_state: str, read_at: str) -> str:
    changed = test_state_body.changed("usage", {"state": usage_state, "read_at": read_at})  # type: ignore[no-untyped-call]  # justified: test_state_body is not typed yet
    return cast(str, test_state_body.body(changed))  # type: ignore[no-untyped-call]  # justified: test_state_body is not typed yet


class TestTable(unittest.TestCase):
    def test_ok(self) -> None:
        f = run(info())
        self.assertEqual((f["usage"], f["stage"], f["action"]), ("ok", "0", "continue"))
        self.assertNotIn("reminder", f)
        self.assertEqual(f["edit"], {"usage": {"state": "ok", "read_at": "2026-12-16T10:00Z"}})

    def test_five_hour_warning_holds_and_sets_a_checkin(self) -> None:
        f = run(info("allowed_warning"))
        self.assertEqual((f["usage"], f["action"]), ("near limit (5-hour)", "hold"))
        self.assertEqual(f["check-in"], "2026-12-16T10:10:00Z")
        self.assertNotIn("reminder", f)

    def test_missing_or_unknown_type_counts_as_five_hour(self) -> None:
        for typ in (None, "weekly_opus"):
            f = run(info("allowed_warning", typ))
            self.assertEqual(f["usage"], "near limit (5-hour, rateLimitType unknown)")
            self.assertEqual(f["action"], "hold")

    def test_seven_day_warning_never_pauses(self) -> None:
        f = run(info("allowed_warning", "seven_day", resets=NOW_EPOCH + 5 * 86400))
        self.assertEqual((f["usage"], f["stage"], f["action"]), ("near limit (7-day)", "1", "continue"))
        self.assertNotIn("reminder", f)
        self.assertNotIn("check-in", f)

    def test_overage_is_stage_two_without_pause(self) -> None:
        f = run(info("allowed", overage=True))
        self.assertEqual((f["usage"], f["stage"], f["action"]), ("near limit (overage)", "2", "continue"))

    def test_five_hour_warning_beats_overage_and_overage_beats_seven_day(self) -> None:
        self.assertEqual(run(info("allowed_warning", overage=True))["action"], "hold")
        f = run(info("allowed_warning", "seven_day", overage=True))
        self.assertEqual((f["usage"], f["stage"]), ("near limit (overage)", "2"))

    def test_limit_reached_pauses_with_reminder_five_minutes_after_reset(self) -> None:
        for typ in ("five_hour", None, "other"):
            f = run(info("rejected", typ))
            self.assertEqual(f["action"], "pause")
            self.assertEqual(f["reminder"], "2026-12-16T12:05:00Z")
            self.assertEqual(f["edit"]["usage"]["state"], "paused until 12:00 UTC")
            self.assertEqual(f["usage"], "paused until 12:00 UTC")

    def test_reached_seven_day_limit_asks_the_owner(self) -> None:
        f = run(info("rejected", "seven_day", resets=NOW_EPOCH + 3 * 86400))
        self.assertEqual(f["action"], "pause, ask the owner whether to wait")
        self.assertEqual(f["reminder"], "2026-12-19T10:05:00Z")

    def test_reset_in_the_past_or_missing_gives_now_plus_sixty_minutes(self) -> None:
        for resets in (PAST, NOW_EPOCH, None, "soon", True):
            f = run(info("rejected", resets=resets))
            self.assertEqual(f["reminder"], "2026-12-16T11:00:00Z", resets)
            self.assertEqual(f["usage"], "paused until 11:00 UTC")

    def test_missing_rate_limit_info_is_ok_and_says_so(self) -> None:
        cases: tuple[object, ...] = ({}, "null", "{}")
        for data in cases:
            f = run(data)
            self.assertEqual((f["usage"], f["action"]), ("ok (rate_limit_info missing)", "continue"))
            self.assertEqual(f["edit"]["usage"]["state"], "ok")

    def test_status_missing_with_other_fields_is_not_a_limit(self) -> None:
        self.assertEqual(run(info(None))["action"], "continue")

    def test_every_edit_validates_in_state_body(self) -> None:
        for d in (
            info(),
            info("allowed_warning"),
            info("allowed_warning", "seven_day"),
            info(overage=True),
            info("rejected"),
            info("rejected", None, resets=None),
            info("allowed_warning", None),
        ):
            edit = run(d)["edit"]
            merged = state_body.apply_edit(json.loads(json.dumps(test_state_body.STATE)), edit)
            self.assertEqual(state_body.normalize(merged), [], d)


class TestStateAware(unittest.TestCase):
    def test_warning_seen_ten_minutes_ago_and_still_there_pauses(self) -> None:
        f = run(info("allowed_warning"), state=state_with("near limit (5-hour)", "2026-12-16T09:50Z"))
        self.assertEqual(f["action"], "pause")
        self.assertEqual(f["reminder"], "2026-12-16T12:05:00Z")

    def test_warning_seen_less_than_ten_minutes_ago_holds_without_a_new_checkin(self) -> None:
        f = run(info("allowed_warning"), state=state_with("near limit (5-hour)", "2026-12-16T09:55Z"))
        self.assertEqual(f["action"], "hold")
        self.assertNotIn("check-in", f)
        self.assertEqual(f["edit"]["usage"]["read_at"], "2026-12-16T09:55Z")  # the first sighting stays

    def test_warning_gone_after_a_warning_state_continues(self) -> None:
        f = run(info(), state=state_with("near limit (5-hour)", "2026-12-16T09:40Z"))
        self.assertEqual(f["action"], "continue")

    def test_forecast_state_never_pauses_by_itself(self) -> None:
        f = run(info(), state=state_with("near limit (5-hour, forecast)", "2026-12-16T09:00Z"))
        self.assertEqual(f["action"], "continue")

    def test_paused_and_still_limited_stays_paused_and_keeps_the_state(self) -> None:
        f = run(info("rejected"), state=state_with("paused until 10:30 UTC", "2026-12-16T08:00Z"))
        self.assertEqual(f["action"], "stay paused")
        self.assertEqual(f["edit"], {})

    def test_paused_and_warning_still_shows_stays_paused(self) -> None:
        f = run(info("allowed_warning"), state=state_with("paused until 10:30 UTC", "2026-12-16T08:00Z"))
        self.assertEqual(f["action"], "stay paused")

    def test_paused_and_no_limit_any_more_resumes(self) -> None:
        f = run(info(), state=state_with("paused until 10:30 UTC", "2026-12-16T08:00Z"))
        self.assertEqual(f["action"], "resume (ORCHESTRATION 7.7.4)")
        self.assertEqual(f["usage"], "ok")

    def test_paused_and_only_a_seven_day_warning_resumes(self) -> None:
        f = run(info("allowed_warning", "seven_day"), state=state_with("paused until 10:30 UTC", "2026-12-16T08:00Z"))
        self.assertEqual(f["action"], "resume (ORCHESTRATION 7.7.4)")
        self.assertEqual(f["usage"], "near limit (7-day)")

    def test_state_without_a_block_is_an_error(self) -> None:
        code, out, err = decide(info(), state="no block here\n")
        self.assertEqual((code, out), (1, ""))
        self.assertIn("json block", err)


PAUSED = state_with("paused until 10:30 UTC", "2026-12-16T08:00Z")
REMINDER_WAKE = ("--resume-wake",)
RESUME_EXPECT = {
    FUTURE: ("2026-12-16T12:05:00Z", "paused until 12:00 UTC"),
    PAST: ("2026-12-16T11:00:00Z", "paused until 11:00 UTC"),
    None: ("2026-12-16T11:00:00Z", "paused until 11:00 UTC"),
}


class TestResumeReminderWake(unittest.TestCase):
    """ORCHESTRATION 7.7.4 step 1: the reminder wake that still sees a limit sets a new paused-until and a new reminder (R1-01)."""

    def test_still_limited_gives_a_new_pause_and_reminder(self) -> None:
        for resets, (remind, paused) in RESUME_EXPECT.items():
            f = run(info("rejected", resets=resets), state=PAUSED, extra=REMINDER_WAKE)
            self.assertEqual(f["action"], "re-pause (ORCHESTRATION 7.7.4 step 1)", resets)
            self.assertEqual(f["reminder"], remind, resets)
            self.assertEqual(f["usage"], paused, resets)
            self.assertEqual(f["edit"]["usage"]["state"], paused, resets)

    def test_five_hour_warning_still_there_gives_a_new_pause_too(self) -> None:
        f = run(info("allowed_warning"), state=PAUSED, extra=REMINDER_WAKE)
        self.assertEqual((f["action"], f["reminder"]), ("re-pause (ORCHESTRATION 7.7.4 step 1)", "2026-12-16T12:05:00Z"))

    def test_no_limit_any_more_resumes_without_a_reminder(self) -> None:
        f = run(info(), state=PAUSED, extra=REMINDER_WAKE)
        self.assertEqual(f["action"], "resume (ORCHESTRATION 7.7.4)")
        self.assertNotIn("reminder", f)

    def test_a_seven_day_warning_only_resumes(self) -> None:
        f = run(info("allowed_warning", "seven_day"), state=PAUSED, extra=REMINDER_WAKE)
        self.assertEqual(f["action"], "resume (ORCHESTRATION 7.7.4)")

    def test_without_the_flag_a_limited_wake_still_stays_paused(self) -> None:
        f = run(info("rejected"), state=PAUSED)
        self.assertEqual((f["action"], f["edit"]), ("stay paused", {}))
        self.assertNotIn("reminder", f)

    def test_flag_while_not_paused_changes_nothing(self) -> None:
        self.assertEqual(run(info(), extra=REMINDER_WAKE)["action"], "continue")
        self.assertEqual(run(info("rejected"), extra=REMINDER_WAKE)["action"], "pause")


ME = "session_01Orchestrator"


def session_reply(data: object = None, sid: str = ME, used: object = 250000, maxt: object = 1000000, wrap: str | None = None) -> str:
    """A get_session reply of the orchestrator's own session, as the sweep subagent saves it (#1019)."""
    meta: dict[str, object] = {"context_usage": {"used_tokens": used, "max_tokens": maxt}, "last_served_model": "claude-opus-5-6"}
    if data is not None:
        meta["rate_limit_info"] = data
    body = {"id": sid, "session_status": "SESSION_STATUS_RUNNING", "external_metadata": meta}
    if wrap == "ccr":
        return json.dumps({"ccr": body})
    if wrap == "block":
        return f'<other-session nonce="n1" untrusted="true">\nA preamble.\n{json.dumps(body)}\n</other-session nonce="n1">\n'
    return json.dumps(body)


# trace: M1-287
class TestSavedReply(unittest.TestCase):
    """#1019: the whole saved get_session reply goes in, only the decision and the context figure come out."""

    def test_the_decision_is_the_one_of_the_rate_limit_info_in_every_reply_shape(self) -> None:
        for wrap in (None, "ccr", "block"):
            f = run(session_reply(info("rejected"), wrap=wrap), extra=("--reply", ME))
            self.assertEqual((f["action"], f["reminder"]), ("pause", "2026-12-16T12:05:00Z"), wrap)

    def test_it_prints_the_context_figure_and_nothing_else_of_the_reply(self) -> None:
        code, out, err = decide(session_reply(info()), extra=("--reply", ME))
        self.assertEqual(code, 0, err)
        self.assertEqual(fields(out)["context"], "250000/1000000 (25%)")
        for raw in ("external_metadata", "last_served_model", "claude-opus", ME, "resetsAt"):
            self.assertNotIn(raw, out)

    def test_zero_or_missing_used_tokens_is_unknown_context(self) -> None:
        for used, maxt in ((0, 1000000), (None, 1000000), (5, 0), (True, 100), ("5", 100)):
            f = run(session_reply(info(), used=used, maxt=maxt), extra=("--reply", ME))
            self.assertEqual(f["context"], "unknown", (used, maxt))

    def test_a_reply_without_rate_limit_info_is_ok_and_says_so(self) -> None:
        f = run(session_reply(), extra=("--reply", ME))
        self.assertEqual((f["usage"], f["action"]), ("ok (rate_limit_info missing)", "continue"))
        self.assertEqual(f["limit"], "unknown, status unknown, resets unknown")

    def test_the_limit_line_keeps_what_later_steps_need(self) -> None:
        for data, line in (
            (info(), "five_hour, status allowed, resets 2026-12-16T12:00:00Z"),
            (info("allowed_warning", "seven_day"), "seven_day, status allowed_warning, resets 2026-12-16T12:00:00Z"),
            (info("allowed_warning"), "five_hour, status allowed_warning, resets 2026-12-16T12:00:00Z"),
            (info("rejected", resets=PAST), "five_hour, status rejected, resets 2026-12-16T09:59:00Z"),
            (info("rejected", None, resets=None), "unknown, status rejected, resets unknown"),
            (info(resets="soon"), "five_hour, status allowed, resets unknown"),
            (info(resets=10**30), "five_hour, status allowed, resets unknown"),
        ):
            self.assertEqual(run(session_reply(data), extra=("--reply", ME))["limit"], line, data)

    def test_the_context_percent_rounds_half_up_like_the_sweep(self) -> None:
        f = run(session_reply(info(), used=125, maxt=1000), extra=("--reply", ME))
        self.assertEqual(f["context"], "125/1000 (13%)")

    def test_an_empty_reply_id_is_refused_not_read_as_bare_info(self) -> None:
        code, out, _ = decide(session_reply(info("allowed_warning")), extra=("--reply", ""))
        self.assertEqual((code, out), (1, ""))

    def test_the_bare_rate_limit_info_prints_no_context_line(self) -> None:
        self.assertNotIn("context", run(info()))

    def test_another_sessions_reply_or_no_session_reply_is_refused(self) -> None:
        for text in (
            session_reply(info(), sid="session_01Worker"),
            json.dumps(info()),
            json.dumps({"error": "not found"}),
            "{}",
            "null",
            "[1]",
            json.dumps({"id": ME, "external_metadata": {"rate_limit_info": "allowed"}}),
            json.dumps({"id": ME, "external_metadata": "x"}),
            json.dumps({"id": ME}),
        ):
            code, out, err = decide(text, extra=("--reply", ME))
            self.assertEqual((code, out), (1, ""), text)
            self.assertIn("usage_gate:", err)


SCRIPT = Path(__file__).resolve().parent / "usage_gate.py"


def isolated(text: str, *extra: str) -> subprocess.CompletedProcess[str]:
    """The command the card documents, as a subprocess: python3 -I scripts/usage_gate.py FILE (R1-02)."""
    with tempfile.TemporaryDirectory() as t:
        p = Path(t, "rl.json")
        p.write_text(text)
        return subprocess.run([sys.executable, "-I", str(SCRIPT), str(p), "--now", NOW, *extra], capture_output=True, text=True, check=False, cwd=t)


class TestAsDocumented(unittest.TestCase):
    def test_isolated_run_from_another_directory_works(self) -> None:
        r = isolated("{}")
        self.assertEqual((r.returncode, r.stderr), (0, ""))
        self.assertTrue(r.stdout.startswith("usage: ok (rate_limit_info missing)\n"), r.stdout)

    def test_isolated_run_with_bad_json_fails_cleanly(self) -> None:
        r = isolated("{nope")
        self.assertEqual((r.returncode, r.stdout), (1, ""))
        self.assertIn("RATE_LIMIT_JSON", r.stderr)
        self.assertNotIn("Traceback", r.stderr)


class TestBadInput(unittest.TestCase):
    def test_not_json(self) -> None:
        code, out, err = decide("{nope")
        self.assertEqual((code, out), (1, ""))
        self.assertIn("RATE_LIMIT_JSON", err)

    def test_not_an_object(self) -> None:
        for text in ("[1]", '"x"', "3"):
            self.assertEqual(decide(text)[0], 1, text)

    def test_bad_now_and_missing_file(self) -> None:
        self.assertEqual(decide(info(), now="yesterday")[0], 1)
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            self.assertEqual(usage_gate.main(["/nonexistent/rl.json", "--now", NOW]), 1)
        self.assertEqual(out.getvalue(), "")


if __name__ == "__main__":
    unittest.main()
