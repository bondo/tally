"""Tests for scripts/usage_gate.py (M1-239). Run: python3 -I scripts/test_usage_gate.py"""

import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import state_body  # noqa: E402  # justified: must follow the sys.path insert above
import test_state_body  # noqa: E402  # justified: must follow the sys.path insert above
import usage_gate  # noqa: E402  # justified: must follow the sys.path insert above

NOW = "2026-12-16T10:00:00Z"
NOW_EPOCH = 1797415200  # date -u -d 2026-12-16T10:00:00Z +%s
FUTURE = NOW_EPOCH + 7200  # 12:00:00Z, so the reminder is 12:05
PAST = NOW_EPOCH - 60


def info(status="allowed", typ="five_hour", overage=False, resets=FUTURE, **extra):
    d = {"status": status, "rateLimitType": typ, "isUsingOverage": overage, "resetsAt": resets}
    d = {k: v for k, v in d.items() if v is not None}
    d.update(extra)
    return d


def decide(data, state=None, now=NOW):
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
            code = usage_gate.main(args + ["--now", now])
        return code, out.getvalue(), err.getvalue()


def fields(out):
    return dict(line.split(": ", 1) for line in out.splitlines())


def run(data, **kw):
    code, out, err = decide(data, **kw)
    assert code == 0, err
    f = fields(out)
    f["edit"] = json.loads(f["edit"])
    return f


def state_with(usage_state, read_at):
    return test_state_body.body(test_state_body.changed("usage", {"state": usage_state, "read_at": read_at}))


class TestTable(unittest.TestCase):
    def test_ok(self):
        f = run(info())
        self.assertEqual((f["usage"], f["stage"], f["action"]), ("ok", "0", "continue"))
        self.assertNotIn("reminder", f)
        self.assertEqual(f["edit"], {"usage": {"state": "ok", "read_at": "2026-12-16T10:00Z"}})

    def test_five_hour_warning_holds_and_sets_a_checkin(self):
        f = run(info("allowed_warning"))
        self.assertEqual((f["usage"], f["action"]), ("near limit (5-hour)", "hold"))
        self.assertEqual(f["check-in"], "2026-12-16T10:10:00Z")
        self.assertNotIn("reminder", f)

    def test_missing_or_unknown_type_counts_as_five_hour(self):
        for typ in (None, "weekly_opus"):
            f = run(info("allowed_warning", typ))
            self.assertEqual(f["usage"], "near limit (5-hour, rateLimitType unknown)")
            self.assertEqual(f["action"], "hold")

    def test_seven_day_warning_never_pauses(self):
        f = run(info("allowed_warning", "seven_day", resets=NOW_EPOCH + 5 * 86400))
        self.assertEqual((f["usage"], f["stage"], f["action"]), ("near limit (7-day)", "1", "continue"))
        self.assertNotIn("reminder", f)
        self.assertNotIn("check-in", f)

    def test_overage_is_stage_two_without_pause(self):
        f = run(info("allowed", overage=True))
        self.assertEqual((f["usage"], f["stage"], f["action"]), ("near limit (overage)", "2", "continue"))

    def test_five_hour_warning_beats_overage_and_overage_beats_seven_day(self):
        self.assertEqual(run(info("allowed_warning", overage=True))["action"], "hold")
        f = run(info("allowed_warning", "seven_day", overage=True))
        self.assertEqual((f["usage"], f["stage"]), ("near limit (overage)", "2"))

    def test_limit_reached_pauses_with_reminder_five_minutes_after_reset(self):
        for typ in ("five_hour", None, "other"):
            f = run(info("rejected", typ))
            self.assertEqual(f["action"], "pause")
            self.assertEqual(f["reminder"], "2026-12-16T12:05:00Z")
            self.assertEqual(f["edit"]["usage"]["state"], "paused until 12:00 UTC")
            self.assertEqual(f["usage"], "paused until 12:00 UTC")

    def test_reached_seven_day_limit_asks_the_owner(self):
        f = run(info("rejected", "seven_day", resets=NOW_EPOCH + 3 * 86400))
        self.assertEqual(f["action"], "pause, ask the owner whether to wait")
        self.assertEqual(f["reminder"], "2026-12-19T10:05:00Z")

    def test_reset_in_the_past_or_missing_gives_now_plus_sixty_minutes(self):
        for resets in (PAST, NOW_EPOCH, None, "soon", True):
            f = run(info("rejected", resets=resets))
            self.assertEqual(f["reminder"], "2026-12-16T11:00:00Z", resets)
            self.assertEqual(f["usage"], "paused until 11:00 UTC")

    def test_missing_rate_limit_info_is_ok_and_says_so(self):
        for data in ({}, "null", "{}"):
            f = run(data)
            self.assertEqual((f["usage"], f["action"]), ("ok (rate_limit_info missing)", "continue"))
            self.assertEqual(f["edit"]["usage"]["state"], "ok")

    def test_status_missing_with_other_fields_is_not_a_limit(self):
        self.assertEqual(run(info(None))["action"], "continue")

    def test_every_edit_validates_in_state_body(self):
        for d in (info(), info("allowed_warning"), info("allowed_warning", "seven_day"), info(overage=True),
                  info("rejected"), info("rejected", None, resets=None), info("allowed_warning", None)):
            edit = run(d)["edit"]
            merged = state_body.apply_edit(json.loads(json.dumps(test_state_body.STATE)), edit)
            self.assertEqual(state_body.normalize(merged), [], d)


class TestStateAware(unittest.TestCase):
    def test_warning_seen_ten_minutes_ago_and_still_there_pauses(self):
        f = run(info("allowed_warning"), state=state_with("near limit (5-hour)", "2026-12-16T09:50Z"))
        self.assertEqual(f["action"], "pause")
        self.assertEqual(f["reminder"], "2026-12-16T12:05:00Z")

    def test_warning_seen_less_than_ten_minutes_ago_holds_without_a_new_checkin(self):
        f = run(info("allowed_warning"), state=state_with("near limit (5-hour)", "2026-12-16T09:55Z"))
        self.assertEqual(f["action"], "hold")
        self.assertNotIn("check-in", f)
        self.assertEqual(f["edit"]["usage"]["read_at"], "2026-12-16T09:55Z")  # the first sighting stays

    def test_warning_gone_after_a_warning_state_continues(self):
        f = run(info(), state=state_with("near limit (5-hour)", "2026-12-16T09:40Z"))
        self.assertEqual(f["action"], "continue")

    def test_forecast_state_never_pauses_by_itself(self):
        f = run(info(), state=state_with("near limit (5-hour, forecast)", "2026-12-16T09:00Z"))
        self.assertEqual(f["action"], "continue")

    def test_paused_and_still_limited_stays_paused_and_keeps_the_state(self):
        f = run(info("rejected"), state=state_with("paused until 10:30 UTC", "2026-12-16T08:00Z"))
        self.assertEqual(f["action"], "stay paused")
        self.assertEqual(f["edit"], {})

    def test_paused_and_warning_still_shows_stays_paused(self):
        f = run(info("allowed_warning"), state=state_with("paused until 10:30 UTC", "2026-12-16T08:00Z"))
        self.assertEqual(f["action"], "stay paused")

    def test_paused_and_no_limit_any_more_resumes(self):
        f = run(info(), state=state_with("paused until 10:30 UTC", "2026-12-16T08:00Z"))
        self.assertEqual(f["action"], "resume (ORCHESTRATION 7.7.4)")
        self.assertEqual(f["usage"], "ok")

    def test_paused_and_only_a_seven_day_warning_resumes(self):
        f = run(info("allowed_warning", "seven_day"), state=state_with("paused until 10:30 UTC", "2026-12-16T08:00Z"))
        self.assertEqual(f["action"], "resume (ORCHESTRATION 7.7.4)")
        self.assertEqual(f["usage"], "near limit (7-day)")

    def test_state_without_a_block_is_an_error(self):
        code, out, err = decide(info(), state="no block here\n")
        self.assertEqual((code, out), (1, ""))
        self.assertIn("json block", err)


class TestBadInput(unittest.TestCase):
    def test_not_json(self):
        code, out, err = decide("{nope")
        self.assertEqual((code, out), (1, ""))
        self.assertIn("RATE_LIMIT_JSON", err)

    def test_not_an_object(self):
        for text in ("[1]", '"x"', "3"):
            self.assertEqual(decide(text)[0], 1, text)

    def test_bad_now_and_missing_file(self):
        self.assertEqual(decide(info(), now="yesterday")[0], 1)
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            self.assertEqual(usage_gate.main(["/nonexistent/rl.json", "--now", NOW]), 1)
        self.assertEqual(out.getvalue(), "")


if __name__ == "__main__":
    unittest.main()
