#!/usr/bin/env python3
"""The ORCHESTRATION 7.7.1 usage decision from a saved rate_limit_info (M1-239). Standard library only.

Usage: scripts/usage_gate.py RATE_LIMIT_JSON [--reply SESSION_ID] [--state FILE] [--now T]
  RATE_LIMIT_JSON  file with external_metadata.rate_limit_info ({} or null counts as missing: ok); - is stdin.
  --reply ID       the file is instead the saved get_session reply of session ID, the orchestrator's own (M1-287): it also prints a
                   `limit: TYPE, status S, resets T` line and a `context: USED/MAX (N%)` line (`unknown` when used_tokens is 0 or
                   missing). Another session's reply, or one without external_metadata, exits 1.
  --state FILE     the state issue body: tells a second look (a 5-hour warning first seen 10 or more minutes ago and
                   still there pauses) and a paused state (stay paused, or resume at once, 7.7.2 step 6).
  --resume-wake    this wake is the resume reminder (7.7.4 step 1): a limit still showing re-pauses with a new reminder.
  --now T          UTC time like 2026-12-16T10:00:00Z (default: now).
Prints one `name: value` line each: usage (the Usage: line), stage (7.7.6 throttle stage), action, check-in (the extra
check-in, 10 minutes out, only on the first sighting of a 5-hour warning), reminder (the resume send_later time: resetsAt +
5 minutes, or now + 60 minutes when resetsAt is missing or past; only on a pause) and edit (a state_body.py apply edit).
The send_later, interrupt and comment calls stay with the orchestrator. Exit 1 on bad input, nothing on stdout.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))  # -I leaves the script's own folder off sys.path (R1-02)
import agent_metrics  # noqa: E402  # justified: must follow the sys.path insert above
import state_body  # noqa: E402  # justified: must follow the sys.path insert above

OK_STATUSES = ("allowed", "allowed_warning")
SECOND_LOOK = timedelta(minutes=10)
FIVE = "near limit (5-hour"  # also "near limit (5-hour, rateLimitType unknown)"; the forecast one is no sighting


def parse_now(text: str) -> datetime:
    if not re.fullmatch(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ", text, re.ASCII):
        raise ValueError(f"--now is not a UTC time like 2026-12-16T10:00:00Z: {text!r}")
    return datetime.strptime(text, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=UTC)


def stamp(t: datetime) -> str:
    return t.strftime("%Y-%m-%dT%H:%M:%SZ")


def resets_at(info: dict[str, Any], now: datetime) -> datetime | None:
    v = info.get("resetsAt")
    if isinstance(v, bool) or not isinstance(v, int | float):
        return None
    try:
        t = datetime.fromtimestamp(v, UTC)
    except (OverflowError, OSError, ValueError):
        return None
    return t if t > now else None


def classify(info: dict[str, Any]) -> tuple[str, str]:
    """The 7.7.1 state (first match wins: limit reached, 5-hour, overage, 7-day, ok) and the rateLimitType it saw."""
    typ = info.get("rateLimitType")
    status = info.get("status")
    if status is not None and status not in OK_STATUSES:
        return "limit reached", str(typ)
    if status == "allowed_warning" and typ != "seven_day":
        return ("near limit (5-hour)" if typ == "five_hour" else "near limit (5-hour, rateLimitType unknown)"), str(typ)
    if info.get("isUsingOverage") is True:
        return "near limit (overage)", str(typ)
    if status == "allowed_warning":
        return "near limit (7-day)", str(typ)
    return "ok", str(typ)


def seen(state: str) -> bool:
    return state.startswith(FIVE) and not state.endswith("forecast)")


def previous(path: str | None) -> tuple[str, datetime | None]:
    if path is None:
        return "ok", None
    usage = state_body.load(state_body.read(path))["usage"]
    return usage["state"], datetime.strptime(usage["read_at"], "%Y-%m-%dT%H:%MZ").replace(tzinfo=UTC)


def decide(info: dict[str, Any], now: datetime, prev: tuple[str, datetime | None], resume_wake: bool = False) -> dict[str, Any]:
    missing = not info
    state, typ = ("ok", "") if missing else classify(info)
    out: dict[str, Any] = {}
    read_at = now.strftime("%Y-%m-%dT%H:%MZ")
    prev_state, prev_at = prev
    warned = state.startswith(FIVE)
    limited = state == "limit reached"
    was_paused = prev_state.startswith("paused")
    if was_paused and (limited or warned) and not resume_wake:
        return {"usage": prev_state, "stage": "-", "action": "stay paused", "edit": {}}  # 7.7.2 step 6
    if was_paused and not (limited or warned):
        out["action"] = "resume (ORCHESTRATION 7.7.4)"
    elif limited or (was_paused and warned) or (warned and seen(prev_state) and prev_at is not None and now - prev_at >= SECOND_LOOK):
        reset = resets_at(info, now)
        remind = reset + timedelta(minutes=5) if reset else now + timedelta(minutes=60)
        state = f"paused until {(reset or remind):%H:%M} UTC"
        out["action"] = (
            "re-pause (ORCHESTRATION 7.7.4 step 1)" if was_paused else "pause, ask the owner whether to wait" if limited and typ == "seven_day" else "pause"
        )
        out["reminder"] = stamp(remind)
    elif warned:
        out["action"] = "hold"
        if seen(prev_state) and prev_at is not None:
            read_at = prev_at.strftime("%Y-%m-%dT%H:%MZ")  # the first sighting stays, the second look is measured from it
        else:
            out["check-in"] = stamp(now + SECOND_LOOK)
    else:
        out["action"] = "continue"
    stage = {"near limit (7-day)": "1", "near limit (overage)": "2"}.get(state, "0")
    out["stage"] = "-" if "reminder" in out else stage
    out["usage"] = state + (" (rate_limit_info missing)" if missing else "")
    out["edit"] = {"usage": {"state": state, "read_at": read_at}}
    return out


def limit_line(info: dict[str, Any]) -> str:
    """rateLimitType, status and resetsAt (past or not), for the reminder, the Usage: line and the PAUSED comment."""
    typ, status = (v if isinstance(v, str) and v else "unknown" for v in (info.get("rateLimitType"), info.get("status")))
    reset = resets_at(info, datetime.min.replace(tzinfo=UTC))
    return f"{typ}, status {status}, resets {stamp(reset) if reset else 'unknown'}"


def from_reply(data: Any, sid: str) -> tuple[Any, str]:
    """rate_limit_info and the context figure of session `sid`'s get_session reply; ValueError if it is not that reply."""
    body = data.get("ccr", data) if isinstance(data, dict) else None
    if not isinstance(body, dict) or body.get("id") != sid:
        raise ValueError(f"the file is not the get_session reply of {sid}")
    meta = body.get("external_metadata")
    if not isinstance(meta, dict):
        raise ValueError("the reply has no external_metadata object: was it saved whole?")
    usage = meta.get("context_usage")
    used, most = (usage.get("used_tokens"), usage.get("max_tokens")) if isinstance(usage, dict) else (None, None)
    context = "unknown"
    if type(used) is int and type(most) is int and used > 0 and most > 0:
        context = f"{used}/{most} ({(200 * used + most) // (2 * most)}%)"  # half up, as in the sweep
    return meta.get("rate_limit_info"), context


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("rate_limit_json", metavar="RATE_LIMIT_JSON")
    ap.add_argument("--reply", metavar="SESSION_ID")
    ap.add_argument("--state")
    ap.add_argument("--now")
    ap.add_argument("--resume-wake", action="store_true")
    args = ap.parse_args(argv)
    try:
        now = parse_now(args.now) if args.now else datetime.now(UTC).replace(microsecond=0)
        if args.rate_limit_json == "-":
            text = sys.stdin.read()
        else:
            with open(args.rate_limit_json, encoding="utf-8") as f:
                text = f.read()
        try:
            info = json.loads(agent_metrics.reply_json_text(text) if args.reply is not None else text)  # type: ignore[no-untyped-call]  # justified: agent_metrics is not strict yet
        except ValueError as e:
            raise ValueError(f"RATE_LIMIT_JSON is not JSON: {e}") from e
        context = None
        if args.reply is not None:
            info, context = from_reply(info, args.reply)
        if info is not None and not isinstance(info, dict):
            raise ValueError("RATE_LIMIT_JSON must be a JSON object or null")
        result = decide(info or {}, now, previous(args.state), args.resume_wake)
    except (OSError, ValueError, state_body.StateError) as e:
        print(f"usage_gate: {e}", file=sys.stderr)
        return 1
    if context is not None:
        result["limit"], result["context"] = limit_line(info or {}), context
    for name in ("usage", "stage", "action", "check-in", "reminder", "limit", "context", "edit"):
        if name in result:
            print(f"{name}: {json.dumps(result[name], separators=(',', ':')) if name == 'edit' else result[name]}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
