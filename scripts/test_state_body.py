"""Tests for scripts/state_body.py (M1-77). Run: python3 -I scripts/test_state_body.py"""

import copy
import io
import json
import os
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import state_body  # noqa: E402  # justified: must follow the sys.path insert above

S1, S2, S0 = "session_01AbC", "session_01XyZ", "session_00Old"
STATE = {
    "schema": 1,
    "orchestrator": {"session": S1, "since": "2026-11-23T05:33Z", "predecessor": S0, "depth": 4},
    "updated": {"at": "2026-11-23T06:10Z", "after": "check-in"},
    "inbox_since": "2026-11-23T05:27:24Z",
    "tasks_ref": "main",
    "usage": {"state": "ok", "read_at": "2026-11-23T05:25Z"},
    "sessions": [
        {
            "id": S2,
            "role": "implementer",
            "tags": ["batch:M1-14", "pr:319"],
            "branch": "m1/auth-data-14",
            "pr": 319,
            "tasks": ["M1-14"],
            "spawned": "2026-11-23T01:00Z",
            "expects": "WORKER-RESULT + push",
            "status": "running",
            "note": "fixing the conflict",
        },
    ],
    "branches": [
        {
            "name": "tooling/ci-hardening-44",
            "holder": None,
            "pr": 331,
            "in_review": ["M1-44"],
            "reviewed_through": "3bb6976",
            "unreviewed_since": None,
            "disposition": "R2 next",
        },
    ],
    "triggers": [{"id": "trig_01Bak4xL", "fires_into": S1, "purpose": "45-minute check-in", "next_run": "2026-11-23T06:55Z"}],
    "subscriptions": [319],
    "owner_queue": [{"kind": "todo", "task": "M1-O5", "issue": 291, "text": "approve the privacy text", "then": "unblock testers"}],
    "follow_ups": {"open": 41, "blocker": 0, "major": 0, "minor": 29, "nit": 12},
    "next": ["#319 conflict fix, then a new owner approval", "#331 fix push, then R2"],
    "decisions": [{"comment": 7076085601, "what": "structured state body"}],
}
PROSE = "Living state for the Tally orchestrator. Process: docs/ORCHESTRATION.md.\n\n## Standing rules\n- keep me\n"


def body(data=STATE, prose=PROSE, after=""):
    return f"{prose}\n```json\n{json.dumps(data, indent=2)}\n```\n{after}"


def changed(path, value, data=STATE):
    """A deep copy of `data` with the dotted `path` set to `value` (or deleted when value is DELETE)."""
    out = copy.deepcopy(data)
    *parents, last = path.split(".")
    node = out
    for part in parents:
        node = node[int(part)] if part.isdigit() else node[part]
    if value is DELETE:
        del node[int(last) if last.isdigit() else last]
    elif last.isdigit():
        node[int(last)] = value
    else:
        node[last] = value
    return out


DELETE = object()


def errors(text):
    try:
        state_body.load(text)
    except state_body.StateError as e:
        return "\n".join(e.errors)
    return ""


def run_cli(*args, stdin=None):
    out, err = io.StringIO(), io.StringIO()
    old = sys.stdin
    try:
        if stdin is not None:
            sys.stdin = io.StringIO(stdin)
        with redirect_stdout(out), redirect_stderr(err):
            code = state_body.main(list(args))
    finally:
        sys.stdin = old
    return code, out.getvalue(), err.getvalue()


class ValidTest(unittest.TestCase):
    def test_prose_mirrors_the_template_first_line(self):  # M1-92: the fixture and docs/orchestrator-state.md say the same name
        template = (Path(__file__).resolve().parent.parent / "docs" / "orchestrator-state.md").read_text(encoding="utf-8")
        self.assertIn(PROSE.splitlines()[0], template)

    def test_sample_state_is_valid(self):
        self.assertEqual(errors(body()), "")
        self.assertEqual(state_body.load(body()), STATE)

    def test_nullable_fields_and_empty_lists(self):
        data = changed("orchestrator.predecessor", None)
        data = changed("sessions", [], data)
        data = changed("triggers", [], data)
        data = changed("owner_queue", [{"kind": "question", "task": None, "issue": None, "text": "rename the repo?", "then": "ask again in M2"}], data)
        self.assertEqual(errors(body(data)), "")

    def test_optional_note_may_be_missing(self):
        self.assertEqual(errors(body(changed("sessions.0.note", DELETE))), "")

    def test_unicode_line_separators_inside_a_text_value_are_not_line_ends(self):
        # CommonMark ends lines only at \n, \r\n and \r; ensure_ascii=False writes U+2028 and U+0085 raw (R1-01)
        for sep in ("\u2028", "\u0085", "\u2029"):
            with self.subTest(sep=repr(sep)):
                data = changed("next", [f"a{sep}b"])
                text = f"{PROSE}\n```json\n{json.dumps(data, indent=2, ensure_ascii=False)}\n```\n"
                self.assertIn(sep, text)
                self.assertEqual(state_body.load(text), data)

    def test_usage_states_from_the_template(self):
        for state in (
            "ok",
            "near limit (5-hour)",
            "near limit (5-hour, forecast)",
            "near limit (5-hour, rateLimitType unknown)",
            "near limit (7-day)",
            "near limit (overage)",
            "paused until 07:15 UTC",
        ):
            with self.subTest(state=state):
                self.assertEqual(errors(body(changed("usage.state", state))), "")

    def test_crlf_body_from_the_api_is_read(self):
        self.assertEqual(state_body.load(body().replace("\n", "\r\n")), STATE)


class BlockTest(unittest.TestCase):
    def test_no_block(self):
        self.assertIn("no ```json block", errors(PROSE))

    def test_two_blocks(self):
        self.assertIn("2 ```json blocks", errors(body(after="```json\n{}\n```\n")))

    def test_unterminated_block(self):
        self.assertIn("not closed", errors(f"{PROSE}\n```json\n{json.dumps(STATE)}\n"))

    def test_malformed_json(self):
        self.assertIn("malformed JSON", errors(f"```json\n{json.dumps(STATE)[:-1]}\n```\n"))

    def test_top_level_must_be_an_object(self):
        self.assertIn("must be a JSON object", errors("```json\n[1, 2]\n```\n"))

    def test_duplicate_keys_are_rejected(self):
        self.assertIn("duplicate key 'schema'", errors('```json\n{"schema": 1, "schema": 1}\n```\n'))


class SchemaTest(unittest.TestCase):
    def assert_error(self, data, *needles):
        msg = errors(body(data))
        for needle in needles:
            self.assertIn(needle, msg)

    def test_unknown_fields_fail_at_every_level(self):
        self.assert_error(changed("extra", 1), "unknown field 'extra'")
        self.assert_error(changed("sessions.0.colour", "red"), "sessions[0]: unknown field 'colour'")
        self.assert_error(changed("usage.why", "x"), "usage: unknown field 'why'")

    def test_missing_required_fields_fail_at_every_level(self):
        self.assert_error(changed("next", DELETE), "missing field 'next'")
        self.assert_error(changed("branches.0.disposition", DELETE), "branches[0]: missing field 'disposition'")
        self.assert_error(changed("orchestrator.depth", DELETE), "orchestrator: missing field 'depth'")
        row = {k: v for k, v in session_row(1).items() if k != "expects"}
        self.assert_error(changed("sessions", [row]), "sessions[0]: needs 'expects' or a branch row for its branch or pr")

    def test_wrong_types(self):
        self.assert_error(changed("orchestrator.depth", "4"), "orchestrator.depth: expected a whole number")
        self.assert_error(changed("sessions.0.pr", True), "sessions[0].pr: expected a PR or issue number")
        self.assert_error(changed("sessions.0.tasks", "M1-14"), "sessions[0].tasks: expected a list")
        self.assert_error(changed("sessions.0.tags", "pr:319"), "sessions[0].tags: expected a list")
        self.assert_error(changed("subscriptions", [319.0]), "subscriptions[0]: expected a PR or issue number")
        self.assert_error(changed("next", "do it"), "next: expected a list")
        self.assert_error(changed("sessions", {}), "sessions: expected a list")
        self.assert_error(changed("sessions.0", "x"), "sessions[0]: expected an object")
        self.assert_error(changed("updated.after", "  "), "updated.after: expected a non-empty string")
        # a line break would let a text value end the summary or open a second ```json block when rendered
        self.assert_error(changed("next", ["a\n```json"]), "next[0]: expected a non-empty string on one line")

    def test_schema_version(self):
        self.assert_error(changed("schema", 2), "schema: expected 1")

    def test_formats(self):
        self.assert_error(changed("updated.at", "2026-11-23 06:10"), "updated.at: expected a UTC time")
        self.assert_error(changed("updated.at", "2026-13-45T99:99Z"), "updated.at: expected a UTC time")
        self.assert_error(changed("sessions.0.tags", ["pr 319"]), "sessions[0].tags[0]: expected a session tag")
        self.assert_error(changed("orchestrator.session", "sess_1"), "orchestrator.session: expected a session id")
        self.assert_error(changed("sessions.0.tasks", ["m1-14"]), "sessions[0].tasks[0]: expected a task id")
        self.assert_error(changed("branches.0.reviewed_through", "zzz"), "reviewed_through: expected a commit SHA")
        self.assert_error(changed("triggers.0.id", "t_1"), "triggers[0].id: expected a trigger id")
        self.assert_error(changed("usage.state", "fine"), "usage.state: expected one of")
        self.assert_error(changed("usage.state", "paused until 99:99 UTC"), "usage.state: expected one of")
        self.assert_error(changed("updated.at", "\u0662\u0660\u0662\u0666-11-23T05:33Z"), "updated.at: expected a UTC time")
        self.assert_error(changed("sessions.0.tasks", ["M\u0661-14"]), "sessions[0].tasks[0]: expected a task id")
        self.assert_error(changed("branches.0.reviewed_through", "\u0661" * 7), "reviewed_through: expected a commit SHA")
        self.assert_error(changed("sessions.0.status", "parked"), "sessions[0].status: expected one of")
        self.assert_error(changed("owner_queue.0.kind", "chore"), "owner_queue[0].kind: expected one of")
        self.assert_error(changed("sessions.0.role", "Implementer!"), "sessions[0].role: expected a role")

    def test_task_ids_take_two_or_three_digits(self):
        for ok in ("M1-99", "M1-100", "M1-999", "M1-O2", "M1-FU", "M0.5-100", "M1-184.1", "M1-184.12.3", "M0.5-03.1"):
            self.assertEqual(errors(body(changed("sessions.0.tasks", [ok]))), "", ok)
        for bad in (
            "M1-1",
            "M1-1000",
            "M1-0100",
            "M1-ABC",
            "M1-10x",
            "M1-\u0661\u0660\u0660",
            "M1-100\n",
            "M1-184.0",
            "M1-184.01",
            "M1-184.",
            "M1-O2.1",
            "M1-FU.1",
            "M1-1.1",
        ):
            self.assert_error(changed("sessions.0.tasks", [bad]), "sessions[0].tasks[0]: expected a task id")

    def test_next_holds_one_to_three_actions(self):
        self.assertEqual(errors(body(changed("next", ["a", "b", "c"]))), "")
        self.assert_error(changed("next", []), "next: expected 1 to 3 items")
        self.assert_error(changed("next", ["a", "b", "c", "d"]), "next: expected 1 to 3 items")

    def test_follow_up_counts_must_add_up(self):
        self.assert_error(changed("follow_ups.open", 40), "follow_ups.open: 40 is not the sum")

    def test_a_task_is_claimed_by_one_session_only(self):
        two = changed("sessions", STATE["sessions"] + [dict(STATE["sessions"][0], id=S0)])
        self.assert_error(two, "M1-14 is claimed by 2 sessions")

    def test_a_task_repeated_inside_one_row_is_named_as_such(self):
        msg = errors(body(changed("sessions.0.tasks", ["M1-14", "M1-14"])))
        self.assertIn("sessions[0]: M1-14 listed twice", msg)
        self.assertNotIn("claimed by", msg)
        msg = errors(body(changed("branches.0.in_review", ["M1-44", "M1-44"])))
        self.assertIn("branches[0]: M1-44 listed twice", msg)

    def test_duplicate_session_ids_and_branch_names(self):
        self.assert_error(changed("sessions", STATE["sessions"] * 2), f"duplicate session {S2}")
        self.assert_error(changed("branches", STATE["branches"] * 2), "duplicate branch tooling/ci-hardening-44")

    def test_an_ended_session_holds_no_claim(self):
        for status in ("archived", "failed"):
            self.assert_error(changed("sessions.0.status", status), f"sessions[0]: {status} but still claims M1-14")
        self.assertEqual(errors(body(changed("sessions.0.tasks", [], changed("sessions.0.status", "archived")))), "")

    def test_every_error_is_reported_not_just_the_first(self):
        data = changed("tasks_ref", "", changed("usage.read_at", "now"))
        msg = errors(body(data))
        self.assertIn("tasks_ref", msg)
        self.assertIn("usage.read_at", msg)


class RenderTest(unittest.TestCase):
    def test_summary_sits_above_the_block_and_prose_is_kept(self):
        out = state_body.render(body())
        self.assertTrue(out.startswith(PROSE.rstrip("\n")))
        self.assertLess(out.index(state_body.BEGIN), out.index(state_body.END))
        self.assertLess(out.index(state_body.END), out.index("```json"))
        self.assertIn("- keep me", out)

    def test_summary_is_short_and_readable(self):
        summary = state_body.summary(STATE)
        for line in (
            f"**Orchestrator:** `{S1}` since 2026-11-23T05:33Z · predecessor `{S0}` · lineage depth 4",
            "**Updated:** 2026-11-23T06:10Z, after check-in",
            "**Tasks ref:** `main`",
            "**Usage:** ok (read 2026-11-23T05:25Z)",
            "open follow-ups: 41 (blocker 0, major 0, minor 29, nit 12)",
            "1. #319 conflict fix, then a new owner approval",
            "2. #331 fix push, then R2",
        ):
            self.assertIn(line, summary)
        for part in ("M1-O5", "#291", "#331", "1 running", "1 implementer"):
            self.assertIn(part, summary)  # sessions and branches are counts, not rows (M1-248)
        self.assertNotIn("3bb6976", summary)
        self.assertNotIn(S2, summary)
        self.assertLessEqual(len(summary.splitlines()), 40)

    def test_render_round_trips_and_is_idempotent(self):
        once = state_body.render(body())
        self.assertEqual(state_body.load(once), STATE)
        self.assertEqual(state_body.render(once), once)

    def test_render_is_idempotent_when_the_body_ends_without_a_newline_and_with_blank_lines(self):
        for tail in ("", "\n", "\n\n\n"):
            with self.subTest(tail=repr(tail)):
                once = state_body.render(body(after=tail))
                self.assertEqual(state_body.render(once), once)
                self.assertTrue(once.endswith("```\n") and not once.endswith("\n\n"))

    def test_render_keeps_prose_after_the_block_and_is_idempotent(self):
        once = state_body.render(body(after="\n## Notes\n- after the block\n"))
        self.assertIn("## Notes\n- after the block\n", once)
        self.assertEqual(state_body.render(once), once)

    def test_render_handles_crlf_and_cr_line_ends(self):
        for eol in ("\r\n", "\r"):
            with self.subTest(eol=repr(eol)):
                once = state_body.render(body().replace("\n", eol))
                self.assertEqual(state_body.load(once), STATE)
                self.assertEqual(state_body.render(once), once)

    def test_render_refuses_a_summary_below_the_block(self):
        below = body(after=f"{state_body.BEGIN}\nold\n{state_body.END}\n")
        with self.assertRaises(state_body.StateError) as cm:
            state_body.render(below)
        self.assertIn("above the JSON block", "\n".join(cm.exception.errors))

    def test_render_replaces_a_stale_summary(self):
        once = state_body.render(body())
        stale = once.replace("lineage depth 4", "lineage depth 3")
        self.assertEqual(state_body.render(stale), once)

    def test_block_is_compact_one_list_item_per_line(self):
        block = state_body.dump(STATE)
        self.assertIn(f'    {{"id": "{S2}", "role": "implementer"', block)
        self.assertEqual(json.loads(block), state_body.lean(STATE))  # empty row fields are left out (M1-120)
        self.assertEqual(state_body.load(f"```json\n{block}\n```\n"), STATE)

    def test_render_refuses_an_invalid_body(self):
        with self.assertRaises(state_body.StateError):
            state_body.render(body(changed("extra", 1)))

    def test_one_marker_without_the_other_fails(self):
        once = state_body.render(body())
        self.assertIn("summary markers", errors(once.replace(state_body.END, "")))


def full(data):
    """The state with every optional row field spelled out (what a body had to carry before M1-120)."""
    out = copy.deepcopy(data)
    for row in out["sessions"]:
        for k, v in (("tags", []), ("branch", None), ("pr", None), ("tasks", [])):
            row.setdefault(k, v)
    for row in out["branches"]:
        for k, v in (("pr", None), ("in_review", []), ("reviewed_through", None), ("unreviewed_since", None)):
            row.setdefault(k, v)
    return out


def session_row(i, role="implementer", branch=None, **extra):
    return {
        "id": f"session_01{role[:3].title()}{i:02d}",
        "role": role,
        "spawned": "2026-11-24T15:47Z",
        "expects": "WR",
        "checked": "2026-11-24T18:04Z",
        "status": "running",
        **({"branch": branch} if branch else {}),
        **extra,
    }


def lean_state(sessions=15, branches=11):
    """About #399's shape: implementers on branches, a few reviewers, a merge agent; most optional fields empty."""
    data = copy.deepcopy(STATE)
    rows = [
        session_row(
            i, branch=f"m1/task-{i}", pr=300 + i, status="idle-with-result" if i % 4 == 0 else "running", **({"tasks": [f"M1-{40 + i}"]} if i % 3 == 0 else {})
        )
        for i in range(branches)
    ]
    rows += [session_row(i, "reviewer", f"m1/task-{i}", pr=300 + i) for i in range(sessions - branches - 1)]
    rows.append(session_row(0, "merge-agent"))
    data["sessions"] = rows
    data["branches"] = [
        {
            "name": f"m1/task-{i}",
            "pr": 300 + i,
            "disposition": f"R{i}; owner",
            **({"in_review": [f"M1-{40 + i}"], "reviewed_through": "abc1234"} if i % 2 else {}),
        }
        for i in range(branches)
    ]
    return data


class LeanTest(unittest.TestCase):
    """M1-120 (owner decision 7140391316 item 3): a leaner body at the same 15000-byte limit."""

    def test_optional_row_fields_may_be_omitted_and_load_fills_them(self):
        s, b = session_row(1), {"name": "m1/x", "disposition": "implementing"}
        data = changed("branches", [b], changed("sessions", [s]))
        self.assertEqual(errors(body(data)), "")
        got = state_body.load(body(data))
        self.assertEqual({k: got["sessions"][0][k] for k in ("tags", "branch", "pr", "tasks")}, {"tags": [], "branch": None, "pr": None, "tasks": []})
        self.assertEqual(
            {k: got["branches"][0][k] for k in ("pr", "in_review", "reviewed_through", "unreviewed_since")},
            {"pr": None, "in_review": [], "reviewed_through": None, "unreviewed_since": None},
        )

    def test_the_meaning_stays_required(self):
        for key in ("id", "role", "spawned", "status"):
            with self.subTest(key=key):
                self.assertIn(f"sessions[0]: missing field '{key}'", errors(body(changed("sessions", [{k: v for k, v in session_row(1).items() if k != key}]))))
        for key in ("name", "disposition"):
            with self.subTest(key=key):
                row = {k: v for k, v in {"name": "m1/x", "disposition": "d"}.items() if k != key}
                self.assertIn(f"branches[0]: missing field '{key}'", errors(body(changed("branches", [row]))))

    def test_an_omitted_field_with_a_bad_value_still_fails_when_present(self):
        self.assertIn("sessions[0].tasks: expected a list", errors(body(changed("sessions", [session_row(1, tasks="M1-14")]))))
        self.assertIn(
            "branches[0].in_review[0]: expected a task id", errors(body(changed("branches", [{"name": "b", "disposition": "d", "in_review": ["x"]}])))
        )
        self.assertIn("unknown field 'holders'", errors(body(changed("branches", [{"name": "b", "disposition": "d", "holders": 1}]))))

    def test_an_omitted_holder_is_the_one_implementer_on_the_branch(self):
        data = changed(
            "branches", [{"name": "m1/x", "disposition": "d"}], changed("sessions", [session_row(1, branch="m1/x"), session_row(2, "reviewer", "m1/x")])
        )
        self.assertEqual(state_body.load(body(data))["branches"][0]["holder"], session_row(1)["id"])

    def test_an_omitted_holder_with_no_or_two_implementers(self):
        none = changed("branches", [{"name": "m1/x", "disposition": "d"}], changed("sessions", [session_row(2, "reviewer", "m1/x")]))
        self.assertIsNone(state_body.load(body(none))["branches"][0]["holder"])
        two = changed("branches", [{"name": "m1/x", "disposition": "d"}], changed("sessions", [session_row(1, branch="m1/x"), session_row(2, branch="m1/x")]))
        self.assertIn("branches[0].holder: 2 implementer sessions on m1/x; name the holder", errors(body(two)))

    def test_an_explicit_holder_or_null_wins_over_the_derived_one(self):
        sessions = [session_row(1, branch="m1/x"), session_row(2, branch="m1/x")]
        named = changed("branches", [{"name": "m1/x", "holder": session_row(2)["id"], "disposition": "d"}], changed("sessions", sessions))
        self.assertEqual(state_body.load(body(named))["branches"][0]["holder"], session_row(2)["id"])
        null = changed("branches", [{"name": "m1/x", "holder": None, "disposition": "d"}], changed("sessions", sessions[:1]))
        self.assertIsNone(state_body.load(body(null))["branches"][0]["holder"])

    def test_render_keeps_a_named_holder_when_two_implementers_sit_on_the_branch(self):  # R1-01
        sessions = [session_row(1, branch="m1/x"), session_row(2, branch="m1/x")]
        data = changed("branches", [{"name": "m1/x", "holder": session_row(1)["id"], "disposition": "d"}], changed("sessions", sessions))
        out = state_body.render(body(data))
        self.assertIn(f'"holder": "{session_row(1)["id"]}"', out)
        self.assertEqual(state_body.load(out)["branches"][0]["holder"], session_row(1)["id"])

    def test_the_next_scheduled_run_is_the_earliest_time_whatever_the_precision(self):  # R1-02
        trig = {"id": "trig_01Bak4xL", "fires_into": S1, "purpose": "x"}
        data = changed("triggers", [dict(trig, next_run="2026-11-23T06:55:30Z"), dict(trig, id="trig_02", next_run="2026-11-23T06:55Z")])
        self.assertIn("**Scheduled tasks:** 2, next 2026-11-23T06:55Z\n", state_body.summary(data) + "\n")

    def test_render_writes_the_canonical_lean_block(self):
        data = full(lean_state())
        for b in data["branches"]:
            b["holder"] = f"session_01Imp{int(b['name'].split('-')[1]):02d}"
        out = state_body.render(body(data))
        block = out[out.index("```json") :]
        for gone in (
            '"tags": []',
            '"branch": null',
            '"pr": null',
            '"tasks": []',
            '"in_review": []',
            '"reviewed_through": null',
            '"unreviewed_since": null',
            '"holder"',
        ):
            self.assertNotIn(gone, block)
        want = state_body.load(body(data))
        for row in want["sessions"]:
            row.pop("checked")  # render drops the legacy field (M1-248)
            if state_body.covered(want, row):
                row.pop("expects")  # and the expects a branch row covers
        self.assertEqual(state_body.load(out), want)
        self.assertEqual(state_body.render(out), out)

    def test_render_keeps_an_explicit_null_holder_when_one_would_be_derived(self):
        data = changed("branches", [{"name": "m1/x", "holder": None, "disposition": "d"}], changed("sessions", [session_row(1, branch="m1/x")]))
        out = state_body.render(body(data))
        self.assertIn('"holder": null', out)
        self.assertIsNone(state_body.load(out)["branches"][0]["holder"])

    def test_the_summary_counts_sessions_by_role_and_status_and_lists_no_row(self):
        summary = state_body.summary(state_body.load(body(lean_state())))
        self.assertIn("**Sessions** (15): 11 implementer, 3 reviewer, 1 merge-agent; 12 running, 3 idle-with-result", summary)
        for sid in ("session_01Imp00", "session_01Imp04", "session_01Imp01", "session_01Rev00", "session_01Mer00"):
            self.assertNotIn(sid, summary)

    def test_the_summary_counts_branches_by_kind_and_names_the_open_prs(self):
        data = lean_state()
        data["branches"][0]["disposition"] = "superseded; keep"
        data["branches"][1]["disposition"] = "bug parked (owner 1)"
        data["branches"][2].pop("pr")
        summary = state_body.summary(state_body.load(body(data)))
        self.assertIn("**Branches** (11): 8 with PR, 1 without PR, 2 parked/superseded", summary)
        self.assertIn("**PRs in flight:** #303, #304, #305, #306, #307, #308, #309, #310", summary)
        self.assertEqual([ln for ln in summary.splitlines() if ln.startswith("- `m1/task-")], [])

    def test_the_summary_keeps_the_owner_queue_and_counts_triggers_and_decisions(self):
        summary = state_body.summary(STATE)
        self.assertIn("M1-O5 #291: approve the privacy text; then unblock testers", summary)
        self.assertIn("**Scheduled tasks:** 1, next 2026-11-23T06:55Z", summary)
        self.assertIn("**In-flight owner decisions:** 1 (comment ids in the block; the standing rules are docs/DECISIONS.md)", summary)

    def test_a_body_with_a_live_load_stays_well_under_the_limit(self):
        data = lean_state()
        lean = len(state_body.render(body(data)).encode("utf-8"))
        old = len(state_body.render(body(full(data))).encode("utf-8"))
        self.assertEqual(lean, old, "render is canonical: a spelled-out body renders to the same bytes")
        self.assertLess(lean, 7000)  # the same shape was about 13 KB before M1-120 (the PR body has the numbers)


LIVE = Path(__file__).resolve().parent / "testdata" / "state_body_live.md"


class SlimTest(unittest.TestCase):
    """M1-248 (owner decision 7714596259 on #910): a slimmer body, the 15000-byte limit kept."""

    def test_the_live_body_validates_and_renders_idempotently(self):
        text = LIVE.read_text(encoding="utf-8")
        self.assertEqual(errors(text), "")
        out = state_body.render(text)
        self.assertEqual(state_body.render(out), out)
        self.assertEqual(errors(out), "")

    def test_the_live_body_renders_at_least_3_kb_smaller(self):
        text = LIVE.read_text(encoding="utf-8")
        before, after = len(text.encode("utf-8")), len(state_body.render(text).encode("utf-8"))
        self.assertGreaterEqual(before - after, 3000, f"{before} -> {after}")

    def test_the_live_summary_is_counts_and_one_pr_line(self):
        summary = state_body.summary(state_body.load(LIVE.read_text(encoding="utf-8")))
        self.assertIn("**Sessions** (17):", summary)
        self.assertIn("**Branches** (14):", summary)
        self.assertIn("**PRs in flight:**", summary)
        self.assertNotIn("session_013srDQh8khJHCGELhjyFaHE", summary)
        self.assertNotIn("(checked", summary)
        self.assertIn("**Owner queue** (1)", summary)
        self.assertIn("**Next**", summary)

    def test_the_summary_cuts_a_long_next_step_and_the_block_keeps_it(self):
        long = "step " * 100
        data = changed("next", [long.strip()])
        summary = state_body.summary(state_body.load(body(data)))
        self.assertIn("… (full text in the block)", summary)
        self.assertLess(len(summary), 1200)
        self.assertIn(long.strip(), state_body.render(body(data)))
        self.assertEqual(state_body.load(body(data))["next"], [long.strip()])

    def test_a_session_with_a_branch_or_a_pr_may_leave_out_expects_and_checked(self):
        lean_rows = [
            {"id": "session_01A", "role": "implementer", "branch": "m1/x", "spawned": "2026-11-24T15:47Z", "status": "running"},
            {"id": "session_01B", "role": "approver", "pr": 5, "spawned": "2026-11-24T15:47Z", "status": "running"},
        ]
        branches = [{"name": "m1/x", "disposition": "d"}, {"name": "m1/y", "pr": 5, "disposition": "d"}]
        self.assertEqual(errors(body(changed("branches", branches, changed("sessions", lean_rows)))), "")

    def test_a_session_with_neither_branch_pr_nor_expects_is_invalid(self):
        row = {"id": "session_01A", "role": "implementer", "spawned": "2026-11-24T15:47Z", "status": "running"}
        self.assertIn("sessions[0]: needs 'expects' or a branch row for its branch or pr", errors(body(changed("sessions", [row]))))
        self.assertIn("needs 'expects'", errors(body(changed("sessions", [dict(row, tasks=["M1-99"])]))))

    def test_an_old_row_with_expects_and_checked_still_validates(self):
        self.assertEqual(errors(body(changed("sessions", [session_row(1), session_row(2, branch="m1/x", pr=3)]))), "")

    def test_a_mandatory_field_still_fails_and_a_bad_checked_still_fails(self):
        row = {"id": "session_01A", "role": "implementer", "branch": "m1/x", "spawned": "2026-11-24T15:47Z", "status": "running"}
        for key in ("id", "role", "spawned", "status"):
            self.assertIn(f"missing field '{key}'", errors(body(changed("sessions", [{k: v for k, v in row.items() if k != key}]))))
        self.assertIn("sessions[0].checked: expected a UTC time", errors(body(changed("sessions", [dict(row, checked="soon")]))))

    def test_render_drops_checked_and_the_expects_a_branch_row_covers(self):
        covered = session_row(1, branch="m1/x", pr=3)
        by_pr = session_row(2, "reviewer", pr=3)
        bare = session_row(3, "orchestrator")
        data = changed("branches", [{"name": "m1/x", "pr": 3, "disposition": "R1 next"}], changed("sessions", [covered, by_pr, bare]))
        out = state_body.render(body(data))
        rows = [ln for ln in out[out.index("```json") :].splitlines() if ln.strip().startswith('{"id": "session_')]
        self.assertEqual(len(rows), 3, rows)
        for row in rows[:2]:
            self.assertNotIn('"expects"', row)
            self.assertNotIn('"checked"', row)
        self.assertIn('"expects": "WR"', rows[2])  # no branch or pr: keeps it
        self.assertEqual(state_body.render(out), out)
        self.assertEqual(errors(out), "")

    def test_render_keeps_an_expects_that_starts_with_archive_on_a_covered_row(self):  # R1-01 of #1151 (M1-262.2)
        mark = session_row(1, branch="m1/x", pr=3, expects="archive: result read")
        loud = session_row(2, "reviewer", pr=3, expects="Archive")
        other = session_row(3, "reviewer", pr=3, expects="do not archive yet")
        data = changed("branches", [{"name": "m1/x", "pr": 3, "disposition": "R1 next"}], changed("sessions", [mark, loud, other]))
        out = state_body.render(body(data))
        rows = [ln for ln in out[out.index("```json") :].splitlines() if ln.strip().startswith('{"id": "session_')]
        self.assertIn('"expects": "archive: result read"', rows[0])
        self.assertIn('"expects": "Archive"', rows[1])
        self.assertNotIn('"expects"', rows[2])  # only a marker that starts with the word survives; the branch row carries the rest
        self.assertEqual(state_body.render(out), out)
        self.assertEqual(errors(out), "")

    def test_apply_marking_a_covered_row_for_archive_is_a_change_that_gets_written(self):  # R1-01 of #1151: it said "no change"
        data = changed("branches", [{"name": "m1/x", "pr": 3, "disposition": "R1 next"}], changed("sessions", [session_row(1, "reviewer", pr=3)]))
        text = state_body.render(body(data))
        edit = {"sessions": [{"id": "session_01Rev01", "expects": "archive: round 1 posted"}]}
        out = state_body.render(state_body.with_block(text, edit))
        self.assertNotEqual(out, text)
        self.assertEqual(state_body.load(out)["sessions"][0]["expects"], "archive: round 1 posted")

    def test_render_keeps_expects_when_no_branch_row_covers_the_session(self):
        data = changed("branches", [{"name": "m1/y", "pr": 4, "disposition": "d"}], changed("sessions", [session_row(1, branch="m1/x", pr=3)]))
        out = state_body.render(body(data))
        self.assertIn('"expects": "WR"', out)
        self.assertEqual(errors(out), "")

    def test_a_row_without_expects_needs_a_branch_row_that_names_its_branch_or_pr(self):  # R1-02
        row = {"id": "session_01A", "role": "reviewer", "pr": 999, "spawned": "2026-11-24T15:47Z", "status": "running"}
        other = [{"name": "m1/y", "pr": 331, "disposition": "d"}]
        msg = errors(body(changed("branches", other, changed("sessions", [row]))))
        self.assertIn("sessions[0]: needs 'expects' or a branch row for its branch or pr", msg)
        by_branch = dict(row, branch="m1/y")
        by_branch.pop("pr")
        self.assertIn("needs 'expects'", errors(body(changed("branches", [{"name": "m1/z", "disposition": "d"}], changed("sessions", [by_branch])))))
        for sess, branch in ((dict(row, pr=331), other), (by_branch, other)):
            self.assertEqual(errors(body(changed("branches", branch, changed("sessions", [sess])))), "")


class CliTest(unittest.TestCase):
    def write(self, text):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        path = Path(d.name, "state.md")
        path.write_text(text, encoding="utf-8")
        return str(path)

    def test_validate_ok_and_counts(self):
        code, out, _ = run_cli("validate", self.write(body()))
        self.assertEqual((code, out.strip()), (0, "ok: 1 sessions, 1 branches, 1 claimed, 1 in review"))

    def test_validate_failure_exits_1_with_errors_on_stderr(self):
        code, out, err = run_cli("validate", self.write(body(changed("extra", 1))))
        self.assertEqual((code, out), (1, ""))
        self.assertIn("error: unknown field 'extra'", err)

    def test_validate_from_stdin(self):
        self.assertEqual(run_cli("validate", "-", stdin=body())[0], 0)
        code, out, err = run_cli("validate", "-", stdin=PROSE)
        self.assertEqual((code, out), (1, ""))
        self.assertIn("no ```json block", err)

    def test_render_from_stdin(self):
        code, out, _ = run_cli("render", "-", stdin=body())
        self.assertEqual(code, 0)
        self.assertEqual(out, state_body.render(body()))

    def test_render_failure_prints_nothing_on_stdout(self):
        code, out, err = run_cli("render", "-", stdin=PROSE)
        self.assertEqual((code, out), (1, ""))
        self.assertIn("no ```json block", err)

    def test_missing_file_exits_1(self):
        code, _, err = run_cli("validate", "/nonexistent/state.md")
        self.assertEqual(code, 1)
        self.assertIn("cannot read", err)

    def test_a_body_that_is_not_utf8_is_an_error_not_a_traceback(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        path = Path(d.name, "state.md")
        path.write_bytes(b"\xff\xfe```json\n")
        code, _, err = run_cli("validate", str(path))
        self.assertEqual(code, 1)
        self.assertIn(f"error: cannot read {path}: not UTF-8", err)

    def test_empty_input_is_an_error_not_an_empty_state(self):
        code, _, err = run_cli("validate", "-", stdin="")
        self.assertEqual(code, 1)
        self.assertIn("empty", err)


class RotationTest(unittest.TestCase):
    """M1-78, owner decision #15 7076313976: validate reports when the state issue passes about 500 comments or a body of about 15 KB, so the
    orchestrator rotates at the next handover boundary. A report is not an error: the body stays valid (exit 0)."""

    def validate(self, text, *flags):
        return run_cli("validate", *flags, "-", stdin=text)

    def padded(self, size):
        """A valid body of exactly `size` UTF-8 bytes (multi-byte prose, so bytes and characters differ)."""
        short = body()
        pad = size - len(short.encode("utf-8"))
        self.assertGreaterEqual(pad, 0)
        text = body(prose=PROSE + "æ" * (pad // 2) + "x" * (pad % 2))  # æ is two bytes in UTF-8
        self.assertEqual(len(text.encode("utf-8")), size)
        return text

    def test_below_both_limits_prints_no_rotation_line(self):
        code, out, err = self.validate(self.padded(state_body.BODY_LIMIT - 1), "--comments", str(state_body.COMMENT_LIMIT - 1))
        self.assertEqual((code, err), (0, ""))
        self.assertNotIn("rotate", out)

    def test_the_body_limit_is_counted_in_utf8_bytes(self):
        self.assertEqual(state_body.BODY_LIMIT, 25000)  # M1-266, owner decision 7862088239 on #1088
        code, out, _ = self.validate(self.padded(state_body.BODY_LIMIT))
        self.assertEqual(code, 0)
        self.assertIn(f"rotate: the body is {state_body.BODY_LIMIT} bytes (limit {state_body.BODY_LIMIT})", out)
        self.assertIn("at the next handover boundary", out)
        self.assertLess(len(self.padded(state_body.BODY_LIMIT)), state_body.BODY_LIMIT, "the multi-byte prose must count as bytes, not characters")

    def test_the_body_limit_boundary_is_25000_bytes(self):
        """M1-266: 24999 bytes prints no rotate line, 25000 prints one (literal numbers, not the constant)."""
        self.assertNotIn("rotate", self.validate(self.padded(24999))[1])
        self.assertIn("rotate: the body is 25000 bytes (limit 25000)", self.validate(self.padded(25000))[1])
        self.assertNotIn("rotate", self.validate(self.padded(15000))[1])

    def test_the_comment_limit(self):
        self.assertEqual(state_body.COMMENT_LIMIT, 500)
        code, out, _ = self.validate(body(), "--comments", "500")
        self.assertEqual(code, 0)
        self.assertIn("rotate: the issue has 500 comments (limit 500)", out)
        self.assertNotIn("rotate", self.validate(body(), "--comments", "499")[1])

    def test_both_limits_passed_gives_two_lines_after_the_ok_line(self):
        code, out, _ = self.validate(self.padded(state_body.BODY_LIMIT + 1), "--comments", "570")
        lines = out.splitlines()
        self.assertEqual(code, 0)
        self.assertTrue(lines[0].startswith("ok: "), out)
        self.assertEqual([ln.split(":")[0] for ln in lines[1:]], ["rotate", "rotate"], out)

    def test_without_comments_only_the_body_is_checked(self):
        code, out, _ = self.validate(body())
        self.assertEqual((code, out.strip()), (0, "ok: 1 sessions, 1 branches, 1 claimed, 1 in review"))

    def test_a_bad_comment_count_is_a_usage_error(self):
        for bad in ("-1", "x", "", "2.5", "1e3", "\u0663"):  # \u0663 is an Arabic-Indic digit, which int() would read as 3
            with self.subTest(bad=bad), self.assertRaises(SystemExit) as cm, redirect_stderr(io.StringIO()):
                state_body.main(["validate", "--comments", bad, "-"])
            self.assertEqual(cm.exception.code, 2)

    def test_an_invalid_body_reports_its_errors_and_no_rotation(self):
        code, out, err = self.validate(body(changed("extra", 1)), "--comments", "999")
        self.assertEqual((code, out), (1, ""))
        self.assertIn("unknown field", err)

    def test_crlf_line_ends_count_as_two_bytes_from_a_file_and_from_stdin(self):  # bodies saved in the web UI carry CRLF; reading must not drop the CR
        text = self.padded(state_body.BODY_LIMIT - 1).replace("\n", "\r\n")
        size = len(text.encode("utf-8"))
        self.assertGreaterEqual(size, state_body.BODY_LIMIT, "the CRLF form must pass the limit for this test to mean anything")
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        path = Path(d.name, "state.md")
        path.write_bytes(text.encode("utf-8"))
        code, out, _ = run_cli("validate", str(path))
        self.assertEqual(code, 0)
        self.assertIn(f"rotate: the body is {size} bytes", out)
        old = sys.stdin
        try:
            sys.stdin = io.TextIOWrapper(io.BytesIO(text.encode("utf-8")), encoding="utf-8")  # the real stdin translates newlines too
            out = io.StringIO()
            with redirect_stdout(out), redirect_stderr(io.StringIO()):
                self.assertEqual(state_body.main(["validate", "-"]), 0)
        finally:
            sys.stdin = old
        self.assertIn(f"rotate: the body is {size} bytes", out.getvalue())

    def test_render_takes_no_comment_count(self):
        with self.assertRaises(SystemExit) as cm, redirect_stderr(io.StringIO()):
            state_body.main(["render", "--comments", "3", "-"])
        self.assertEqual(cm.exception.code, 2)


class FakeGh:
    """A stand-in for `gh api` on one issue: reads return {"body", "comments"}; a PATCH replaces the body (M1-158)."""

    def __init__(self, text, comments=3, concurrent=None, fail=None, repo="o/r"):
        self.text, self.comments, self.concurrent, self.fail, self.repo = text, comments, concurrent, fail, repo
        self.reads, self.patches, self.calls = 0, [], []

    def __call__(self, args, stdin=None):
        self.calls.append(list(args))
        if self.fail:
            raise state_body.StateError([self.fail])
        self.assert_issue(args)
        if "PATCH" in args:
            self.text = json.loads(stdin)["body"]
            self.patches.append(self.text)
            return json.dumps({"number": 7})
        self.reads += 1
        snapshot = self.text
        if self.reads == 1 and self.concurrent is not None:
            self.text = self.concurrent  # somebody else writes right after our first read
        return json.dumps({"body": snapshot, "comments": self.comments})

    def assert_issue(self, args):
        assert args[0] == "api" and f"repos/{self.repo}/issues/7" in args, args


def apply_cli(gh, edit, *flags, stdin=None):
    """Run `apply` on issue 7 of o/r with `edit` (a dict or a raw string) given as a file; (code, stdout, stderr)."""
    d = tempfile.TemporaryDirectory()
    path = Path(d.name, "edit.json")
    path.write_text(edit if isinstance(edit, str) else json.dumps(edit), encoding="utf-8")
    out, err = io.StringIO(), io.StringIO()
    try:
        with redirect_stdout(out), redirect_stderr(err):
            code = state_body.main(["apply", "--repo", "o/r", "--issue", "7", *flags, str(path)], gh=gh)
    finally:
        d.cleanup()
    return code, out.getvalue(), err.getvalue()


class ApplyEdit(unittest.TestCase):
    def test_objects_merge_and_lists_are_replaced(self):
        raw = copy.deepcopy(STATE)
        out = state_body.apply_edit(raw, {"updated": {"after": "x"}, "next": ["a"], "usage": {"state": "ok"}})
        self.assertEqual(out["updated"], {"at": STATE["updated"]["at"], "after": "x"})
        self.assertEqual(out["next"], ["a"])
        self.assertEqual(raw, STATE, "the input is not changed")

    def test_session_and_branch_rows_merge_by_key_and_new_rows_are_added(self):
        out = state_body.apply_edit(
            copy.deepcopy(STATE),
            {
                "sessions": [{"id": S2, "tasks": [], "status": "archived", "replace": True}, {"id": "session_New1", "role": "reviewer"}],
                "branches": [{"name": "tooling/ci-hardening-44", "in_review": [], "replace": True}],
            },
        )
        self.assertEqual(out["sessions"][0]["tasks"], [])
        self.assertEqual(out["sessions"][0]["branch"], "m1/auth-data-14", "fields the edit leaves out stay")
        self.assertEqual(out["sessions"][1], {"id": "session_New1", "role": "reviewer"})
        self.assertEqual(out["branches"][0]["in_review"], [])
        self.assertEqual(out["branches"][0]["pr"], 331)

    def test_a_row_is_removed_by_remove_true(self):
        out = state_body.apply_edit(copy.deepcopy(STATE), {"sessions": [{"id": S2, "remove": True}]})
        self.assertEqual(out["sessions"], [])

    def test_a_branch_row_is_removed_by_name(self):
        out = state_body.apply_edit(copy.deepcopy(STATE), {"branches": [{"name": "tooling/ci-hardening-44", "remove": True}]})
        self.assertEqual(out["branches"], [])
        with self.assertRaises(state_body.StateError) as cm:
            state_body.apply_edit(copy.deepcopy(STATE), {"branches": [{"id": "x", "remove": True}]})
        self.assertIn("branches[0]: needs the key 'name'", "\n".join(cm.exception.errors))

    def test_null_clears_an_optional_field_but_keeps_a_nullable_one_null(self):  # R1-01
        out = state_body.apply_edit(
            copy.deepcopy(STATE),
            {"sessions": [{"id": S2, "note": None, "pr": None, "branch": None}], "branches": [{"name": "tooling/ci-hardening-44", "holder": None, "pr": None}]},
        )
        self.assertNotIn("note", out["sessions"][0])
        self.assertIsNone(out["sessions"][0]["pr"])
        self.assertIsNone(out["sessions"][0]["branch"])
        self.assertIsNone(out["branches"][0]["holder"])
        self.assertIsNone(out["branches"][0]["pr"])

    def test_malformed_rows_are_errors_not_tracebacks(self):  # R1-03
        for what, raw, edit, fragment in (
            ("existing row without its key", {"sessions": [{"role": "x"}]}, {"sessions": [{"id": S2, "tasks": []}]}, "sessions[0]: has no 'id'"),
            ("existing row not an object", {"sessions": ["x"]}, {"sessions": [{"id": S2, "tasks": []}]}, "sessions[0]: expected an object"),
            ("existing rows not a list", {"sessions": {"id": S2}}, {"sessions": [{"id": S2, "tasks": []}]}, "sessions: expected a list"),
        ):
            with self.subTest(what), self.assertRaises(state_body.StateError) as cm:
                state_body.apply_edit(raw, edit)
            self.assertIn(fragment, "\n".join(cm.exception.errors))

    def test_bad_edits_are_errors(self):
        for what, edit, fragment in (
            ("not an object", ["x"], "edit must be a JSON object"),
            ("row without its key", {"sessions": [{"role": "reviewer"}]}, "sessions[0]: needs the key 'id'"),
            ("rows not a list", {"sessions": {"id": S2}}, "sessions: expected a list of rows"),
            ("remove of a row that is not there", {"sessions": [{"id": "session_Gone", "remove": True}]}, "no such session"),
            ("remove with other fields", {"sessions": [{"id": S2, "remove": True, "tasks": []}]}, "remove: true takes no other field"),
            ("the same row twice", {"sessions": [{"id": S2, "note": "y"}, {"id": S2, "note": "x"}]}, "sessions: session_01XyZ twice"),
            ("object edit on a scalar", {"tasks_ref": {"a": 1}}, "tasks_ref"),
        ):
            with self.subTest(what), self.assertRaises(state_body.StateError) as cm:
                state_body.apply_edit(copy.deepcopy(STATE), edit)
            self.assertIn(fragment, "\n".join(cm.exception.errors))


class ClaimSafe(unittest.TestCase):  # M1-250: a list edit on a row never drops earlier items unless it says replace: true
    def row(self, rows, key, val):
        return next(r for r in rows if r[key] == val)

    def edit(self, patch, field="sessions"):
        return state_body.apply_edit(copy.deepcopy(STATE), {field: [patch]})

    def test_a_list_that_keeps_every_earlier_item_adds(self):
        old = self.row(STATE["sessions"], "id", S2)["tasks"]
        out = self.edit({"id": S2, "tasks": [*old, "M1-250"]})
        self.assertEqual(self.row(out["sessions"], "id", S2)["tasks"], [*old, "M1-250"])

    def test_a_list_that_drops_an_item_is_refused(self):
        old = self.row(STATE["sessions"], "id", S2)["tasks"]
        self.assertTrue(old, "fixture: the session claims something")
        for patch, field in (
            ({"id": S2, "tasks": ["M1-250"]}, "sessions"),
            ({"id": S2, "tasks": []}, "sessions"),
            ({"name": "tooling/ci-hardening-44", "in_review": ["M1-250"]}, "branches"),
        ):
            with self.subTest(patch), self.assertRaises(state_body.StateError) as cm:
                self.edit(patch, field)
            msg = "\n".join(cm.exception.errors)
            self.assertIn("would drop", msg)
            self.assertIn("replace: true", msg)

    def test_a_null_on_a_row_list_is_a_drop_too(self):  # R1-01
        for patch, field in (({"id": S2, "tasks": None}, "sessions"), ({"name": "tooling/ci-hardening-44", "in_review": None}, "branches")):
            with self.subTest(patch), self.assertRaises(state_body.StateError) as cm:
                self.edit(patch, field)
            self.assertIn("would drop", "\n".join(cm.exception.errors))

    def test_a_null_with_replace_true_still_clears_and_a_null_on_an_empty_list_is_no_drop(self):
        out = self.edit({"id": S2, "tasks": None, "replace": True})
        self.assertNotIn("tasks", self.row(out["sessions"], "id", S2))
        emptied = self.edit({"id": S2, "tasks": [], "replace": True})
        out = state_body.apply_edit(emptied, {"sessions": [{"id": S2, "tasks": None}]})  # nothing left to drop
        self.assertNotIn("tasks", self.row(out["sessions"], "id", S2))

    def test_replace_true_replaces_and_is_not_stored(self):
        out = self.edit({"id": S2, "tasks": ["M1-250"], "replace": True})
        row = self.row(out["sessions"], "id", S2)
        self.assertEqual(row["tasks"], ["M1-250"])
        self.assertNotIn("replace", row)

    def test_replace_must_be_true_and_stands_with_a_row_to_edit(self):
        for what, patch in (
            ("false value", {"id": S2, "tasks": [], "replace": False}),
            ("string", {"id": S2, "replace": "yes"}),
            ("remove", {"id": S2, "remove": True, "replace": True}),
            ("new row", {"id": "session_New1", "role": "reviewer", "replace": True}),
        ):
            with self.subTest(what), self.assertRaises(state_body.StateError):
                self.edit(patch)

    def test_a_new_row_and_the_same_list_are_not_a_drop(self):
        out = self.edit({"id": "session_New1", "role": "reviewer", "tasks": ["M1-250"]})
        self.assertEqual(self.row(out["sessions"], "id", "session_New1")["tasks"], ["M1-250"])
        old = self.row(STATE["sessions"], "id", S2)["tasks"]
        self.assertEqual(self.row(self.edit({"id": S2, "tasks": old})["sessions"], "id", S2)["tasks"], old)

    def test_top_level_lists_still_replace(self):
        self.assertEqual(self.edit_top(), ["a"])

    def edit_top(self):
        return state_body.apply_edit(copy.deepcopy(STATE), {"next": ["a"]})["next"]


class Apply(unittest.TestCase):
    def setUp(self):
        self.gh = FakeGh(body())

    def test_a_good_edit_is_validated_and_written_once(self):
        code, out, err = apply_cli(self.gh, {"sessions": [{"id": S2, "tasks": ["M1-14", "M1-99"]}], "next": ["one"], "updated": {"after": "claim"}})
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(len(self.gh.patches), 1)
        written = self.gh.patches[0]
        self.assertEqual(errors(written), "")
        self.assertEqual(state_body.load(written)["sessions"][0]["tasks"], ["M1-14", "M1-99"])
        self.assertEqual(state_body.render(written), written, "what is written is already rendered")
        self.assertIn(state_body.BEGIN, written)
        self.assertTrue(written.startswith(PROSE), "the prose stays")
        self.assertIn("ok: 1 sessions", out)
        patch = next(c for c in self.gh.calls if "PATCH" in c)
        self.assertEqual(patch[:2], ["api", "-X"])
        self.assertIn("repos/o/r/issues/7", patch)

    def test_in_review_and_a_new_row_in_one_edit(self):
        edit = {
            "branches": [{"name": "m1/x", "disposition": "R1", "in_review": ["M1-50"]}],
            "sessions": [
                {
                    "id": "session_Rev1",
                    "role": "reviewer",
                    "spawned": "2026-11-23T06:20Z",
                    "expects": "WORKER-RESULT",
                    "checked": "2026-11-23T06:20Z",
                    "status": "running",
                }
            ],
        }
        code, out, err = apply_cli(self.gh, edit)
        self.assertEqual((code, err), (0, ""))
        d = state_body.load(self.gh.patches[0])
        self.assertEqual([b["name"] for b in d["branches"]], ["tooling/ci-hardening-44", "m1/x"])
        self.assertEqual(d["branches"][1]["in_review"], ["M1-50"])
        self.assertIn("claimed", out)

    def test_an_edit_that_fails_validate_writes_nothing(self):
        for what, edit, fragment in (
            ("bad task id", {"sessions": [{"id": S2, "tasks": ["M1-14", "not-a-task"]}]}, "a task id"),
            (
                "claimed twice",
                {
                    "sessions": [
                        {
                            "id": "session_Two",
                            "role": "reviewer",
                            "tasks": ["M1-14"],
                            "spawned": "2026-11-23T06:20Z",
                            "expects": "x",
                            "checked": "2026-11-23T06:20Z",
                            "status": "running",
                        }
                    ]
                },
                "M1-14 is claimed by 2",
            ),
            ("archived keeps its claim", {"sessions": [{"id": S2, "status": "archived"}]}, "release the claim"),
            ("unknown top-level field", {"nope": 1}, "unknown field 'nope'"),
            ("new row without its meaning fields", {"branches": [{"name": "m1/y"}]}, "missing field 'disposition'"),
            ("next empty", {"next": []}, "expected 1 to 3"),
        ):
            with self.subTest(what):
                gh = FakeGh(body())
                code, out, err = apply_cli(gh, edit)
                self.assertEqual(code, 1)
                self.assertIn(fragment, err)
                self.assertEqual(gh.patches, [])
                self.assertNotIn("ok:", out)

    def test_a_note_is_cleared_with_null_and_a_required_field_cannot_be_(self):  # R1-01
        gh = FakeGh(body())
        code, _, err = apply_cli(gh, {"sessions": [{"id": S2, "note": None}]})
        self.assertEqual((code, err), (0, ""))
        self.assertNotIn("note", state_body.load(gh.patches[0])["sessions"][0])
        for field in ("status", "spawned", "role"):
            with self.subTest(field):
                gh = FakeGh(body())
                code, _, err = apply_cli(gh, {"sessions": [{"id": S2, field: None}]})
                self.assertEqual(code, 1)
                self.assertIn(f"missing field '{field}'", err)
                self.assertEqual(gh.patches, [])

    def test_a_fetched_block_with_a_malformed_row_is_an_error_line(self):  # R1-03
        for what, data in (("row without id", changed("sessions.0", {"role": "implementer"})), ("sessions an object", changed("sessions", {"a": 1}))):
            with self.subTest(what):
                gh = FakeGh(body(data))
                code, _, err = apply_cli(gh, {"sessions": [{"id": S2, "tasks": []}]})
                self.assertEqual(code, 1)
                self.assertTrue(err.startswith("error:"), err)
                self.assertNotIn("Traceback", err)
                self.assertEqual(gh.patches, [])

    def test_the_default_repository_is_this_owners_and_another_owner_is_refused(self):  # R1-04
        def run(env):
            old, gh = os.environ.get("GITHUB_REPOSITORY"), FakeGh(body(), repo="bondo/x")
            os.environ["GITHUB_REPOSITORY"] = env
            d = tempfile.TemporaryDirectory()
            try:
                edit = Path(d.name, "e.json")
                edit.write_text('{"next": ["a"]}', encoding="utf-8")
                out, err = io.StringIO(), io.StringIO()
                with redirect_stdout(out), redirect_stderr(err):
                    code = state_body.main(["apply", "--issue", "7", str(edit)], gh=gh)
            finally:
                d.cleanup()
                os.environ.pop("GITHUB_REPOSITORY") if old is None else os.environ.__setitem__("GITHUB_REPOSITORY", old)
            return code, err.getvalue(), gh

        code, err, gh = run("bondo/x")
        self.assertEqual((code, err), (0, ""))
        self.assertIn(["api", "-X", "PATCH", "repos/bondo/x/issues/7", "--input", "-"], gh.calls)
        code, err, gh = run("other/x")
        self.assertEqual(code, 1)
        self.assertIn("another owner", err)
        self.assertEqual(gh.calls, [], "no gh call for a repository of another owner")

    def test_an_unreadable_edit_writes_nothing(self):
        for what, edit in (("not JSON", "{oops"), ("duplicate key", '{"next": ["a"], "next": ["b"]}'), ("empty", "")):
            with self.subTest(what):
                gh = FakeGh(body())
                code, _, err = apply_cli(gh, edit)
                self.assertEqual(code, 1)
                self.assertIn("error:", err)
                self.assertEqual((gh.patches, gh.reads), ([], 0), "a bad edit is refused before anything is fetched")

    def test_an_empty_or_failed_fetch_is_an_error_and_writes_nothing(self):
        for what, gh in (
            ("empty body", FakeGh("")),
            ("whitespace body", FakeGh(" \n")),
            ("gh failed", FakeGh(body(), fail="gh: HTTP 502")),
            ("no state block", FakeGh("only prose\n")),
        ):
            with self.subTest(what):
                code, out, err = apply_cli(gh, {"next": ["a"]})
                self.assertEqual(code, 1)
                self.assertIn("error:", err)
                self.assertEqual(gh.patches, [])
        self.assertIn("empty", apply_cli(FakeGh(""), {"next": ["a"]})[2])

    def test_a_null_body_is_an_empty_fetch(self):
        class NullBody(FakeGh):
            def __call__(self, args, stdin=None):
                return json.dumps({"body": None, "comments": 0})

        gh = NullBody("")
        code, _, err = apply_cli(gh, {"next": ["a"]})
        self.assertEqual(code, 1)
        self.assertIn("empty", err)

    def test_a_malformed_fetch_reply_is_an_error(self):
        class Garbage(FakeGh):
            def __call__(self, args, stdin=None):
                return "<html>"

        self.assertEqual(apply_cli(Garbage(""), {"next": ["a"]})[0], 1)

    def test_a_concurrent_change_is_refused(self):
        gh = FakeGh(body(), concurrent=body(changed("next", ["someone else"])))
        code, out, err = apply_cli(gh, {"next": ["mine"]})
        self.assertEqual(code, 1)
        self.assertIn("changed since", err)
        self.assertEqual(gh.patches, [])
        self.assertEqual(gh.reads, 2, "the body is read again before the write")
        self.assertEqual(state_body.load(gh.text)["next"], ["someone else"])

    def test_dry_run_prints_the_diff_and_writes_nothing(self):
        code, out, err = apply_cli(self.gh, {"next": ["only step"]}, "--dry-run")
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(self.gh.patches, [])
        self.assertIn('-    "#319 conflict fix', out)
        self.assertIn('+    "only step"', out)
        self.assertIn("ok:", out)

    def test_dry_run_of_a_failing_edit_still_fails(self):
        code, _, err = apply_cli(self.gh, {"sessions": [{"id": S2, "tasks": ["M1-14", "bad"]}]}, "--dry-run")
        self.assertEqual(code, 1)
        self.assertIn("a task id", err)

    def test_an_edit_that_changes_nothing_writes_nothing_and_a_second_run_is_idempotent(self):
        edit = {"next": ["a"]}
        self.assertEqual(apply_cli(self.gh, edit)[0], 0)
        self.assertEqual(len(self.gh.patches), 1)
        code, out, _ = apply_cli(self.gh, edit)
        self.assertEqual(code, 0)
        self.assertIn("no change", out)
        self.assertEqual(len(self.gh.patches), 1)

    def test_rotation_lines_use_the_comment_count_and_the_new_body(self):
        gh = FakeGh(body(), comments=state_body.COMMENT_LIMIT)
        code, out, _ = apply_cli(gh, {"next": ["a"]})
        self.assertEqual(code, 0)
        self.assertIn(f"rotate: the issue has {state_body.COMMENT_LIMIT} comments", out)
        self.assertEqual(len(gh.patches), 1, "a rotation line is advice, not a refusal")

    def test_a_body_that_was_invalid_before_the_edit_is_not_written(self):
        gh = FakeGh(body(changed("next", [])))
        code, _, err = apply_cli(gh, {"updated": {"after": "x"}})
        self.assertEqual(code, 1)
        self.assertIn("expected 1 to 3", err)
        self.assertEqual(gh.patches, [])

    def test_the_edit_can_come_from_stdin(self):
        out, err, old = io.StringIO(), io.StringIO(), sys.stdin
        try:
            sys.stdin = io.StringIO('{"next": ["from stdin"]}')
            with redirect_stdout(out), redirect_stderr(err):
                code = state_body.main(["apply", "--repo", "o/r", "--issue", "7", "-"], gh=self.gh)
        finally:
            sys.stdin = old
        self.assertEqual((code, err.getvalue()), (0, ""))
        self.assertEqual(state_body.load(self.gh.patches[0])["next"], ["from stdin"])

    def test_the_script_runs_isolated_with_its_sibling_import(self):  # verify.sh and the card call it as python3 -I scripts/state_body.py
        p = subprocess.run([sys.executable, "-I", str(Path(state_body.__file__)), "apply", "--issue", "7"], capture_output=True, text=True)
        self.assertEqual(p.returncode, 2)
        self.assertIn("the following arguments are required: edit", p.stderr)

    def test_issue_is_required_and_a_bad_repo_is_refused(self):
        for args in (["apply", "e.json"], ["apply", "--issue", "0", "e.json"], ["apply", "--issue", "7", "--repo", "nope", "e.json"]):
            with self.subTest(args), self.assertRaises(SystemExit) as cm, redirect_stderr(io.StringIO()):
                state_body.main(args, gh=self.gh)
            self.assertEqual(cm.exception.code, 2)

    def test_the_real_gh_is_called_with_api_get_and_a_patch_with_the_body_on_stdin(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        log, reply = Path(d.name, "log"), Path(d.name, "reply.json")
        reply.write_text(json.dumps({"body": body(), "comments": 1}), encoding="utf-8")
        gh = Path(d.name, "gh")
        gh.write_text(f'#!/bin/sh\necho "$@" >> {log}\nif [ "$2" = -X ]; then cat > {log}.stdin; echo \'{{}}\'; else cat {reply}; fi\n')
        gh.chmod(0o755)
        edit = Path(d.name, "edit.json")
        edit.write_text('{"next": ["real"]}', encoding="utf-8")
        old = os.environ["PATH"]
        os.environ["PATH"] = d.name + os.pathsep + old
        try:
            with redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                code = state_body.main(["apply", "--repo", "o/r", "--issue", "7", str(edit)])
        finally:
            os.environ["PATH"] = old
        self.assertEqual(code, 0)
        lines = log.read_text().splitlines()
        self.assertEqual(lines[0], "api repos/o/r/issues/7")
        self.assertEqual(lines[-1], "api -X PATCH repos/o/r/issues/7 --input -")
        self.assertEqual(json.loads(Path(f"{log}.stdin").read_text())["body"].count("```json"), 1)


class CommentGh(FakeGh):
    """FakeGh that also serves issue comments (`comments`: id -> body; a missing id is a 404, as gh reports it)."""

    def __init__(self, text, comments_by_id=None, **kw):
        super().__init__(text, **kw)
        self.comments_by_id = comments_by_id or {}

    def __call__(self, args, stdin=None):
        if len(args) == 2 and "/issues/comments/" in args[1]:
            self.calls.append(list(args))
            cid = int(args[1].rsplit("/", 1)[1])
            if cid not in self.comments_by_id:
                raise state_body.StateError([f"gh {' '.join(args)} failed (1): Not Found (HTTP 404)"])
            return json.dumps({"id": cid, "body": self.comments_by_id[cid]})
        return super().__call__(args, stdin)


def verb(gh, *args):
    """Run an intent verb on issue 7 of o/r; (code, stdout, stderr)."""
    out, err = io.StringIO(), io.StringIO()
    with redirect_stdout(out), redirect_stderr(err):
        n = 2 if args[0] == "trigger" else 1  # the options follow the sub-command
        code = state_body.main([*args[:n], "--repo", "o/r", "--issue", "7", *args[n:]], gh=gh)
    return code, out.getvalue(), err.getvalue()


def metrics(*ids):
    """A comment as the session sweep posts it: one `# metrics:session` CSV block, a row per session."""
    return "# metrics:session\ndate,role,session_id,result\n" + "".join(f"2026-12-19,reviewer,{i},done\n" for i in ids)


def second_session(**over):
    row = {
        "id": "session_Two",
        "role": "implementer",
        "branch": "m1/two",
        "tasks": ["M1-77"],
        "spawned": "2026-11-23T06:20Z",
        "expects": "WORKER-RESULT",
        "status": "running",
    }
    return changed("sessions", [*STATE["sessions"], {**row, **over}])["sessions"]


class Verbs(unittest.TestCase):  # M1-264: intent verbs build the edit and refuse a bad one up front, naming the cause
    def written(self, gh):
        self.assertEqual(len(gh.patches), 1, "one write")
        text = gh.patches[0]
        self.assertEqual((errors(text), state_body.render(text) == text), ("", True))
        return state_body.load(text)

    def refused(self, gh, args, *fragments):
        code, out, err = verb(gh, *args)
        self.assertEqual((code, gh.patches, out), (1, [], ""), err)
        for f in fragments:
            self.assertIn(f, err)

    def test_claim_adds_the_task_and_keeps_the_earlier_ones(self):
        gh = FakeGh(body())
        code, out, err = verb(gh, "claim", "--session", S2, "--task", "M1-99", "--task", "M1-98")
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(self.written(gh)["sessions"][0]["tasks"], ["M1-14", "M1-99", "M1-98"])
        self.assertIn("written: issue 7", out)

    def test_claim_dry_run_writes_nothing_and_a_repeat_changes_nothing(self):
        gh = FakeGh(state_body.render(body()))
        code, out, _ = verb(gh, "claim", "--session", S2, "--task", "M1-99", "--dry-run")
        self.assertEqual((code, gh.patches), (0, []))
        self.assertIn("+", out)
        code, out, _ = verb(gh, "claim", "--session", S2, "--task", "M1-14")
        self.assertEqual((code, gh.patches), (0, []))
        self.assertIn("no change", out)

    def test_claim_of_a_task_another_session_holds_names_the_holder(self):
        gh = FakeGh(body(changed("sessions", second_session())))
        self.refused(gh, ("claim", "--session", S2, "--task", "M1-77"), "M1-77", "session_Two")

    def test_claim_by_an_unknown_session_lists_the_ids(self):
        gh = FakeGh(body(changed("sessions", second_session())))
        self.refused(gh, ("claim", "--session", "session_Nope", "--task", "M1-99"), "session_Nope", S2, "session_Two")

    def test_claim_of_a_malformed_task_id_is_refused(self):
        self.refused(FakeGh(body()), ("claim", "--session", S2, "--task", "not-a-task"), "not-a-task")

    def test_spawned_adds_a_running_row(self):
        gh = FakeGh(body())
        code, _, err = verb(
            gh,
            "spawned",
            "--session",
            "session_Rev1",
            "--role",
            "reviewer",
            "--expects",
            "WORKER-RESULT",
            "--tag",
            "pr:331",
            "--pr",
            "331",
            "--task",
            "M1-44",
            "--at",
            "2026-11-23T06:20Z",
        )
        self.assertEqual((code, err), (0, ""))
        row = next(s for s in self.written(gh)["sessions"] if s["id"] == "session_Rev1")
        self.assertEqual((row["status"], row["spawned"], row["tags"], row["pr"], row["tasks"]), ("running", "2026-11-23T06:20Z", ["pr:331"], 331, ["M1-44"]))

    def test_spawned_defaults_the_time_to_now_in_utc(self):
        gh = FakeGh(body())
        self.assertEqual(verb(gh, "spawned", "--session", "session_Rev1", "--role", "reviewer", "--expects", "x")[0], 0)
        self.assertRegex(self.written(gh)["sessions"][1]["spawned"], r"^\d{4}-\d\d-\d\dT\d\d:\d\dZ$")

    def test_spawned_needs_expects_unless_a_branch_row_covers_it(self):
        gh = FakeGh(body())
        self.refused(gh, ("spawned", "--session", "session_New", "--role", "implementer", "--branch", "m1/new"), "session_New", "expects", "branch row")
        code, _, err = verb(gh, "spawned", "--session", "session_New", "--role", "implementer", "--branch", "tooling/ci-hardening-44")
        self.assertEqual((code, err), (0, ""), "the branch row's disposition carries the expectation")

    def test_spawned_refuses_a_known_id_and_a_task_held_elsewhere(self):
        gh = FakeGh(body())
        self.refused(gh, ("spawned", "--session", S2, "--role", "reviewer", "--expects", "x"), S2, "already")
        self.refused(gh, ("spawned", "--session", "session_New", "--role", "reviewer", "--expects", "x", "--task", "M1-14"), "M1-14", S2)

    def test_archived_drops_the_row_and_the_holder_that_named_it(self):
        branch = {
            "name": "m1/auth-data-14",
            "holder": S2,
            "pr": 319,
            "in_review": [],
            "reviewed_through": None,
            "unreviewed_since": None,
            "disposition": "merged",
        }
        data = changed("branches", [*STATE["branches"], branch])
        gh = CommentGh(body(data), {55: metrics("session_Other", S2)})
        code, _, err = verb(gh, "archived", "--session", S2, "--sweep-comment", "55")
        self.assertEqual((code, err), (0, ""))
        d = self.written(gh)
        self.assertEqual(([s["id"] for s in d["sessions"]], d["branches"][1]["holder"]), ([], None))

    def test_archived_needs_the_sweep_comment_to_exist_and_name_the_session(self):
        with self.assertRaises(SystemExit), redirect_stderr(io.StringIO()):
            verb(CommentGh(body()), "archived", "--session", S2)
        gh = CommentGh(
            body(),
            {
                55: metrics("session_Other"),
                57: f"WORKER-RESULT session: {S2} status: done",
                58: metrics(S2 + "x"),
                59: f"{S2}\n# metrics:session\ndate,session_id\n",
            },
        )
        for cid in (55, 57, 58, 59):  # another session's row, no metrics block, a longer id with the same prefix, the id outside the block
            self.refused(gh, ("archived", "--session", S2, "--sweep-comment", str(cid)), str(cid), S2, "metrics:session")
        self.refused(gh, ("archived", "--session", S2, "--sweep-comment", "56"), "56", "not found")

    def test_archived_of_an_unknown_session_lists_the_ids_and_a_firing_trigger_blocks_it(self):
        gh = CommentGh(body(), {55: metrics(S2, "session_Nope")})
        self.refused(gh, ("archived", "--session", "session_Nope", "--sweep-comment", "55"), "session_Nope", S2)
        data = changed("triggers.0.fires_into", S2)
        gh = CommentGh(body(data), {55: metrics("session_Other", S2)})
        self.refused(gh, ("archived", "--session", S2, "--sweep-comment", "55"), "trig_01Bak4xL", "trigger drop")

    def test_merged_drops_the_branch_row_and_with_it_in_review(self):
        gh = FakeGh(body())
        code, _, err = verb(gh, "merged", "--pr", "331")
        self.assertEqual((code, err), (0, ""))
        self.assertEqual(self.written(gh)["branches"], [])

    def test_merged_of_an_unknown_pr_lists_the_branch_prs(self):
        self.refused(FakeGh(body()), ("merged", "--pr", "999"), "999", "331")

    def test_merged_does_not_leave_a_session_without_expects_or_branch_row(self):
        data = changed("sessions.0", {k: v for k, v in STATE["sessions"][0].items() if k != "expects"})
        branch = {"name": "m1/auth-data-14", "pr": 319, "disposition": "R2 next"}
        data = changed("branches", [*STATE["branches"], branch], data)
        gh = FakeGh(body(data))
        self.refused(gh, ("merged", "--pr", "319"), S2, "expects", "archived")

    def test_trigger_add_and_drop(self):
        gh = FakeGh(body())
        args = ("trigger", "add", "--id", "trig_02New", "--fires-into", S1, "--purpose", "3-hour check-in")
        self.assertEqual(verb(gh, *args, "--next-run", "2026-11-23T09:55Z")[0], 0)
        self.assertEqual([t["id"] for t in self.written(gh)["triggers"]], ["trig_01Bak4xL", "trig_02New"])
        gh = FakeGh(body())
        self.assertEqual(verb(gh, "trigger", "drop", "--id", "trig_01Bak4xL")[0], 0)
        self.assertEqual(self.written(gh)["triggers"], [])

    def test_trigger_refusals(self):
        gh = FakeGh(body())
        base = ("trigger", "add", "--purpose", "p")
        self.refused(gh, (*base, "--id", "trig_01Bak4xL", "--fires-into", S1), "trig_01Bak4xL", "already")
        self.refused(gh, (*base, "--id", "trig_02New", "--fires-into", "session_Nope"), "session_Nope", S1, S2)
        self.refused(gh, ("trigger", "drop", "--id", "trig_Nope"), "trig_Nope", "trig_01Bak4xL")
        self.refused(gh, (*base, "--id", "bad id", "--fires-into", S1), "bad id")


if __name__ == "__main__":
    unittest.main(verbosity=1)
