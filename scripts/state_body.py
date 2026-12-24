#!/usr/bin/env python3
"""State issue body (M1-77, owner decision 7076085601 item 2): validate its JSON block and render the summary above it.

The body is free prose (kept as is), a generated summary between the markers BEGIN and END, and exactly one fenced
```json block that holds the state: usage, sessions, branches, triggers, the owner queue and the next steps. The block
is the source; the summary is derived from it, so edit the block and run `render`. Standard library only.
A row may leave out its empty optional fields (M1-120); `load` fills them and `render` writes the canonical lean form.

Usage:
  scripts/state_body.py validate [--comments N] BODY   exit 1 with every problem on stderr; BODY is a file or - for stdin.
      A valid body also gets one `rotate:` line per rotation limit it has passed (exit 0): a body of BODY_LIMIT bytes or more,
      or N >= COMMENT_LIMIT comments (N from: gh api repos/{owner}/{repo}/issues/<state issue> --jq .comments; the state issue is the
      open issue labelled orchestrator-state, merge_ready.find_state_issues). Owner decision 7076313976:
      rotate then (or at milestone end) at the next handover boundary.
  scripts/state_body.py render BODY     print the body with the summary regenerated and the block in canonical form
  scripts/state_body.py apply --issue N [--repo O/N] [--dry-run] EDIT   the orchestrator's state write in one command (M1-158): fetch the
      issue body (gh api), apply EDIT (a JSON file or - for stdin, see below) to the block, render, validate with the issue's comment count
      and PATCH the body once; nothing is written when the edit or the result is invalid, the fetch is empty, or the body changed since
      the fetch (it is read again and compared right before the write). --dry-run prints the diff and the validate result only.
      EDIT is a JSON object laid over the block: an object field is merged (usage, updated, orchestrator, follow_ups), any other field is
      replaced (next, triggers, owner_queue, subscriptions, decisions, scalars). `sessions` and `branches` take a list of rows, each merged
      into the row with the same `id` / `name` (a new row is added; it must then carry its mandatory fields); `{"id": ID, "remove": true}`
      (a branch: `{"name": B, "remove": true}`) drops a row and a null clears a field that has
      no null value of its own (`"note": null`).
      A list in a row (tasks, in_review, tags) must keep every item the row has: an edit (a null too) that would drop one is refused (M1-250); add
      `"replace": true` to the row to replace the list (the flag is not stored). To add, send the old items and the new one.
      A claim is {"sessions": [{"id": ID, "tasks": ["M1-9"]}]}, a task in review {"branches": [{"name": B, "in_review": ["M1-9"]}]}.
      The one gap left is the instant between the second read and the PATCH: GitHub has no conditional write for an issue body.

  scripts/state_body.py claim|spawned|archived|merged|trigger add|trigger drop --issue N [--repo O/N] [--dry-run] ...   intent verbs (M1-264):
      each builds the EDIT for one state change from the fetched body, refuses a bad one up front naming the cause, and then goes through
      `apply` (so --dry-run, the validate and the one PATCH are the same). Use `apply` for the rest (next, updated, usage).
        claim --session ID --task T...        add tasks to the session's claim (refused: unknown session, a task another session holds)
        spawned --session ID --role R [--expects TEXT] [--tag TAG]... [--branch B] [--pr N] [--task T]... [--at TIME]
                                              add a running session row (refused: id known, task held, neither expects nor a branch row)
        archived --session ID --sweep-comment ID   drop the row once the sweep comment (gh api issues/comments/ID) holds the session's metrics:session row
                                              (refused: unknown session, no such comment, a trigger still fires into it)
        merged --pr N                         drop the branch row of PR N, and with it its in_review (refused: no such row, or a session
                                              left with neither expects nor a branch row: archive it first)
        trigger add --id ID --fires-into SESSION --purpose TEXT [--next-run TIME] | trigger drop --id ID

Read the body with: gh api repos/{owner}/{repo}/issues/<current state issue> --jq .body > state.md   (#15 until the first rotation, ORCHESTRATION.md 3.4)
scripts/tasks.py --state state.md reads the claimed and in-review task ids from the same block.
"""

from __future__ import annotations

import argparse
import copy
import difflib
import json
import re
import subprocess
import sys
from collections import Counter
from datetime import UTC, datetime
from collections.abc import Callable
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))  # python3 -I does not put the script's folder on the path
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above; the default repository comes from one place (M1-85)

BEGIN = "<!-- state:summary: generated by scripts/state_body.py render from the JSON block below; edit the block -->"
END = "<!-- /state:summary -->"
FENCE_OPEN, FENCE_CLOSE = "```json", "```"
SCHEMA = 1
OWNER = "bondo"  # the default repository must be this owner's (as merge_ready.py); --repo names another one explicitly
COMMENT_LIMIT, BODY_LIMIT = 500, 25000  # rotate at about 500 comments (7800520301) or a body of about 25 KB (UTF-8 bytes; 7862088239)

Check = Callable[[Any, str, list[str]], None]


class StateError(Exception):
    def __init__(self, errors: list[str]):
        super().__init__("\n".join(errors))
        self.errors = errors


def kind(ok: Callable[[Any], bool], what: str) -> Check:
    def check(v: Any, path: str, errs: list[str]) -> None:
        if not ok(v):
            errs.append(f"{path}: expected {what}, got {json.dumps(v)[:60]}")

    return check


def pattern(rx: str, what: str) -> Check:
    return kind(lambda v: isinstance(v, str) and re.fullmatch(rx, v, re.ASCII) is not None, what)


def one_of(*values: str) -> Check:
    return kind(lambda v: v in values, "one of " + ", ".join(values))


def nullable(inner: Check) -> Check:
    def check(v: Any, path: str, errs: list[str]) -> None:
        if v is not None:
            inner(v, path, errs)

    return check


def list_of(inner: Check, lo: int = 0, hi: int | None = None) -> Check:
    def check(v: Any, path: str, errs: list[str]) -> None:
        if not isinstance(v, list):
            errs.append(f"{path}: expected a list, got {json.dumps(v)[:60]}")
            return
        if len(v) < lo or (hi is not None and len(v) > hi):
            errs.append(f"{path}: expected {lo} to {hi if hi is not None else 'any number of'} items, got {len(v)}")
        for i, item in enumerate(v):
            inner(item, f"{path}[{i}]", errs)

    return check


def obj(fields: dict[str, Check], optional: frozenset[str] = frozenset()) -> Check:
    def check(v: Any, path: str, errs: list[str]) -> None:
        where = f"{path}: " if path else ""
        if not isinstance(v, dict):
            errs.append(f"{where}expected an object, got {json.dumps(v)[:60]}")
            return
        errs.extend(f"{where}unknown field {k!r}" for k in v if k not in fields)
        errs.extend(f"{where}missing field {k!r}" for k in fields if k not in v and k not in optional)
        for k, c in fields.items():
            if k in v:
                c(v[k], f"{path}.{k}" if path else k, errs)

    return check


TEXT = kind(lambda v: isinstance(v, str) and v.strip() != "" and not set(v) & {"\n", "\r"}, "a non-empty string on one line")
COUNT = kind(lambda v: type(v) is int and v >= 0, "a whole number >= 0")
NUMBER = kind(lambda v: type(v) is int and v > 0, "a PR or issue number")


def is_time(v: Any) -> bool:
    if not isinstance(v, str) or not re.fullmatch(r"\d{4}-\d\d-\d\dT\d\d:\d\d(:\d\d)?Z", v, re.ASCII):
        return False
    try:
        datetime.strptime(v, "%Y-%m-%dT%H:%M:%SZ" if v.count(":") == 2 else "%Y-%m-%dT%H:%MZ")
    except ValueError:
        return False
    return True


TIME = kind(is_time, "a UTC time like 2026-11-23T05:33Z")
TASK_RX = r"M\d+(\.\d+)?-(\d{2,3}(\.[1-9]\d*)*|O\d+|FU)"  # M1-184.1: derived (tasks.py, M1-184)
SESSION = pattern(r"session_[A-Za-z0-9]+", "a session id")
TASK = pattern(TASK_RX, "a task id")
SHA = pattern(r"[0-9a-f]{7,40}", "a commit SHA")
ROLE = pattern(r"[a-z][a-z-]*", "a role (lower case, e.g. implementer)")
USAGE_RX = r"ok|near limit \((5-hour(, forecast|, rateLimitType unknown)?|7-day|overage)\)|paused until (?P<hhmm>\d\d:\d\d) UTC"


def is_usage(v: Any) -> bool:
    m = re.fullmatch(USAGE_RX, v, re.ASCII) if isinstance(v, str) else None
    if m is None:
        return False
    try:
        return m["hhmm"] is None or bool(datetime.strptime(m["hhmm"], "%H:%M"))
    except ValueError:
        return False


USAGE = kind(is_usage, "one of the ORCHESTRATION.md 3.1 usage states")
ARCHIVE_RX = re.compile(r"archive(?![\w-])", re.IGNORECASE)  # `expects` starting with this word marks a session for the sweep (M1-262.2)
PARKED_RX = re.compile(r"\b(parked|superseded)\b", re.I)  # a branch with no live work: counted apart in the summary (M1-248)
NEXT_CHARS = 200  # the summary copies the block, so a long Next step is cut there (M1-248)
STATUSES = ("running", "idle-with-result", "idle-no-result", "failed", "archived", "interrupted (usage)")

TAG = pattern(r"[a-z][a-z-]*:\S+", "a session tag like pr:319 (ORCHESTRATION.md 2.1)")

# M1-120 (owner decision 7140391316 item 3): a row may leave out its empty fields, so the body stays small. Required are the fields that
# carry meaning: who (id, role), when (spawned, checked), what is expected, status; a branch's name and disposition. `load` fills the rest
# with the defaults below; `render` writes them out again only when they are not the default (the canonical lean form).
SESSION_DEFAULTS: dict[str, Any] = {"tags": [], "branch": None, "pr": None, "tasks": []}
BRANCH_DEFAULTS: dict[str, Any] = {"holder": None, "pr": None, "in_review": [], "reviewed_through": None, "unreviewed_since": None}
SESSION_ORDER = ("id", "role", "tags", "branch", "pr", "tasks", "spawned", "expects", "checked", "status", "note")
BRANCH_ORDER = ("name", "holder", "pr", "in_review", "reviewed_through", "unreviewed_since", "disposition")
SESSION_ROW = obj(
    {
        "id": SESSION,
        "role": ROLE,
        "tags": list_of(TAG),
        "branch": nullable(TEXT),
        "pr": nullable(NUMBER),
        "tasks": list_of(TASK),
        "spawned": TIME,
        "expects": TEXT,
        "checked": TIME,
        "status": one_of(*STATUSES),
        "note": TEXT,
    },
    optional=frozenset({"note", "expects", "checked", *SESSION_DEFAULTS}),
)  # M1-248: expects needs a branch or a pr; checked is legacy
BRANCH_ROW = obj(
    {
        "name": TEXT,
        "holder": nullable(SESSION),
        "pr": nullable(NUMBER),
        "in_review": list_of(TASK),
        "reviewed_through": nullable(SHA),
        "unreviewed_since": nullable(SHA),
        "disposition": TEXT,
    },
    optional=frozenset(BRANCH_DEFAULTS),
)
STATE = obj(
    {
        "schema": kind(lambda v: type(v) is int and v == SCHEMA, str(SCHEMA)),
        "orchestrator": obj({"session": SESSION, "since": TIME, "predecessor": nullable(SESSION), "depth": COUNT}),
        "updated": obj({"at": TIME, "after": TEXT}),
        "inbox_since": TIME,
        "tasks_ref": TEXT,
        "usage": obj({"state": USAGE, "read_at": TIME}),
        "sessions": list_of(SESSION_ROW),
        "branches": list_of(BRANCH_ROW),
        "triggers": list_of(obj({"id": pattern(r"trig_[A-Za-z0-9]+", "a trigger id"), "fires_into": SESSION, "purpose": TEXT, "next_run": nullable(TIME)})),
        "subscriptions": list_of(NUMBER),
        "owner_queue": list_of(
            obj({"kind": one_of("todo", "question", "approval"), "task": nullable(TASK), "issue": nullable(NUMBER), "text": TEXT, "then": TEXT})
        ),
        "follow_ups": obj({k: COUNT for k in ("open", "blocker", "major", "minor", "nit")}),
        "next": list_of(TEXT, 1, 3),
        "decisions": list_of(obj({"comment": NUMBER, "what": TEXT})),
    }
)


def implementers(data: dict[str, Any], branch: str) -> list[str]:
    """Ids of the implementer sessions on `branch`: the holder of a branch row that names none."""
    return [s["id"] for s in data["sessions"] if s["role"] == "implementer" and s.get("branch") == branch]


def covered(data: dict[str, Any], session: dict[str, Any]) -> bool:
    """Whether a branch row carries the session's expected output: one named like its branch or holding its PR (M1-248)."""
    branch, pr = session.get("branch"), session.get("pr")
    return any(b["name"] == branch or (pr is not None and b.get("pr") == pr) for b in data["branches"])


def normalize(data: dict[str, Any]) -> list[str]:
    """Fill the omitted row fields in place (an omitted holder is the one implementer on the branch); the errors it cannot fill."""
    errs = []
    for row in data["sessions"]:
        for k, v in SESSION_DEFAULTS.items():
            row.setdefault(k, copy.copy(v))
    for i, row in enumerate(data["branches"]):
        if "holder" not in row:
            found = implementers(data, row["name"])
            if len(found) > 1:
                errs.append(f"branches[{i}].holder: {len(found)} implementer sessions on {row['name']}; name the holder")
            row["holder"] = found[0] if len(found) == 1 else None
        for k, v in BRANCH_DEFAULTS.items():
            row.setdefault(k, copy.copy(v))
    return errs


def cross_checks(data: dict[str, Any]) -> list[str]:
    """Rules across rows; only called once the shape is valid."""
    errs = normalize(data)
    for i, row in enumerate(data["sessions"]):
        if "expects" not in row and not covered(data, row):
            errs.append(f"sessions[{i}]: needs 'expects' or a branch row for its branch or pr (the branch row's disposition carries it)")
    for key, label, name in (("sessions", "session", "id"), ("branches", "branch", "name")):
        seen = [row[name] for row in data[key]]
        errs += [f"duplicate {label} {x}" for x in sorted({x for x in seen if seen.count(x) > 1})]
    for key, ids in (("sessions", "tasks"), ("branches", "in_review")):
        for i, row in enumerate(data[key]):
            errs += [f"{key}[{i}]: {t} listed twice" for t in sorted({t for t in row[ids] if row[ids].count(t) > 1})]
    claims = [t for row in data["sessions"] for t in set(row["tasks"])]
    errs += [f"{t} is claimed by {claims.count(t)} sessions" for t in sorted({t for t in claims if claims.count(t) > 1})]
    for i, row in enumerate(data["sessions"]):
        if row["status"] in ("archived", "failed") and row["tasks"]:
            errs.append(f"sessions[{i}]: {row['status']} but still claims {', '.join(row['tasks'])} (release the claim)")
    fu = data["follow_ups"]
    total = sum(fu[k] for k in ("blocker", "major", "minor", "nit"))
    if fu["open"] != total:
        errs.append(f"follow_ups.open: {fu['open']} is not the sum of the severities ({total})")
    return errs


def no_duplicate_keys(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    keys = [k for k, _ in pairs]
    dup = sorted({k for k in keys if keys.count(k) > 1})
    if dup:
        raise ValueError(f"duplicate key {dup[0]!r}")
    return dict(pairs)


def find_block(lines: list[str]) -> tuple[int, int]:
    """Line indexes of the opening and closing fence of the one ```json block."""
    opens = [i for i, ln in enumerate(lines) if ln.rstrip(" \t") == FENCE_OPEN]
    if not opens:
        raise StateError([f"no {FENCE_OPEN} block in the body"])
    if len(opens) > 1:
        raise StateError([f"{len(opens)} {FENCE_OPEN} blocks in the body; exactly one holds the state"])
    close = next((i for i in range(opens[0] + 1, len(lines)) if lines[i].rstrip(" \t") == FENCE_CLOSE), None)
    if close is None:
        raise StateError([f"the {FENCE_OPEN} block is not closed with {FENCE_CLOSE}"])
    return opens[0], close


def parse(text: str) -> tuple[list[str], int, int, dict[str, Any]]:
    if not text.strip():
        raise StateError(["the body is empty (a failed gh call?); refusing to read it as no state"])
    lines = re.split(r"\r\n|\r|\n", text)  # CommonMark line ends only, not str.splitlines()' U+2028, U+0085 (R1-01)
    while lines[-1] == "":
        lines.pop()  # the final line end opens no further line and trailing blank lines are noise; render() adds one newline
    start, end = find_block(lines)
    marks = [ln.strip() for ln in lines if ln.strip() in (BEGIN, END)]
    if marks not in ([], [BEGIN, END]):
        raise StateError(["summary markers: need both, once each, in order, or neither"])
    try:
        data = json.loads("\n".join(lines[start + 1 : end]), object_pairs_hook=no_duplicate_keys)
    except ValueError as e:
        raise StateError([f"malformed JSON in the state block: {e}"]) from None
    if not isinstance(data, dict):
        raise StateError(["the state block must be a JSON object"])
    errs: list[str] = []
    STATE(data, "", errs)
    if errs:
        raise StateError(errs)
    errs = cross_checks(data)
    if errs:
        raise StateError(errs)
    return lines, start, end, data


def load(text: str) -> dict[str, Any]:
    """The validated state; raises StateError with every problem found."""
    return parse(text)[3]


def lean(data: dict[str, Any]) -> dict[str, Any]:
    """The canonical lean form: row fields at their default (and a holder the sessions already imply) are left out."""

    def row(r: dict[str, Any], order: tuple[str, ...], defaults: dict[str, Any]) -> dict[str, Any]:
        return {k: r[k] for k in order if k in r and k != "checked" and (k not in defaults or r[k] != defaults[k])}

    out = dict(data)
    out["sessions"] = [row(r, SESSION_ORDER, SESSION_DEFAULTS) for r in data["sessions"]]
    for r, lean_row in zip(data["sessions"], out["sessions"], strict=True):
        if covered(data, r) and not ARCHIVE_RX.match(r.get("expects", "")):
            lean_row.pop("expects", None)  # the branch row's disposition carries it (M1-248); an archive marker stays (R1-01 of #1151)
    branches = []
    for r in data["branches"]:
        found = implementers(data, r["name"])
        implied = found[0] if len(found) == 1 else None  # two implementers imply nothing: the holder must stay named
        lean_row = row(r, BRANCH_ORDER, BRANCH_DEFAULTS)
        if r["holder"] is None and not found or r["holder"] is not None and r["holder"] == implied:
            lean_row.pop("holder", None)
        elif r["holder"] is None:
            lean_row["holder"] = None  # an explicit null: no holder although an implementer sits on the branch
        branches.append(lean_row)
    out["branches"] = branches
    return out


def dump(data: dict[str, Any]) -> str:
    """Canonical block content: one top-level key per line, one list item per line, empty row fields left out."""
    rows = []
    for k, v in lean(data).items():
        if isinstance(v, list) and v:
            items = ",\n".join("    " + json.dumps(x, ensure_ascii=False) for x in v)
            rows.append(f"  {json.dumps(k)}: [\n{items}\n  ]")
        else:
            rows.append(f"  {json.dumps(k)}: {json.dumps(v, ensure_ascii=False)}")
    return "{\n" + ",\n".join(rows) + "\n}"


def short(text: str) -> str:
    """A Next step as the summary shows it: cut at a word end after NEXT_CHARS characters (the block keeps the full text)."""
    if len(text) <= NEXT_CHARS:
        return text
    return text[:NEXT_CHARS].rsplit(" ", 1)[0].rstrip(".,;:") + " … (full text in the block)"


def summary(d: dict[str, Any]) -> str:
    o, fu = d["orchestrator"], d["follow_ups"]
    pred = f"`{o['predecessor']}`" if o["predecessor"] else "none"
    out = [
        f"**Orchestrator:** `{o['session']}` since {o['since']} · predecessor {pred} · lineage depth {o['depth']}",
        f"**Updated:** {d['updated']['at']}, after {d['updated']['after']}",
        f"**Inbox since:** {d['inbox_since']} · **Tasks ref:** `{d['tasks_ref']}`",
        f"**Usage:** {d['usage']['state']} (read {d['usage']['read_at']})",
        f"**Follow-ups:** open follow-ups: {fu['open']} (blocker {fu['blocker']}, major {fu['major']}, minor {fu['minor']}, nit {fu['nit']})",
        "",
        "**Next**",
        *(f"{i}. {short(step)}" for i, step in enumerate(d["next"], 1)),
        "",
        f"**Owner queue** ({len(d['owner_queue'])})",
    ]
    for q in d["owner_queue"]:
        ref = " ".join(x for x in (q["task"], f"#{q['issue']}" if q["issue"] else None) if x)
        out.append(f"- {q['kind']}{' ' + ref if ref else ''}: {q['text']}; then {q['then']}")
    sessions = d["sessions"]
    roles, states = Counter(s["role"] for s in sessions), Counter(s["status"] for s in sessions)
    out.append(
        f"\n**Sessions** ({len(sessions)}): "
        + (", ".join(f"{n} {r}" for r, n in roles.most_common()) or "none")
        + "; "
        + (", ".join(f"{states[st]} {st}" for st in STATUSES if states[st]) or "none")
    )
    parked = [b for b in d["branches"] if PARKED_RX.search(b["disposition"])]
    live = [b for b in d["branches"] if b not in parked]
    with_pr = [b for b in live if b["pr"]]
    kinds = [f"{len(with_pr)} with PR", f"{len(live) - len(with_pr)} without PR", f"{len(parked)} parked/superseded"]
    out.append(f"**Branches** ({len(d['branches'])}): " + ", ".join(kinds))
    out.append("**PRs in flight:** " + (", ".join(f"#{n}" for n in sorted({b["pr"] for b in with_pr})) or "none"))
    times = [t["next_run"] for t in d["triggers"] if t["next_run"]]
    first = min(times, key=lambda t: t if t.count(":") == 2 else t[:-1] + ":00Z") if times else None  # HH:MMZ and HH:MM:SSZ both occur
    out.append("\n**Scheduled tasks:** " + (f"{len(d['triggers'])}" + (f", next {first}" if first else "") if d["triggers"] else "none"))
    out.append("**PR subscriptions:** " + (", ".join(f"#{n}" for n in d["subscriptions"]) or "none"))
    in_flight = f"{len(d['decisions'])} (comment ids in the block; the standing rules are docs/DECISIONS.md)" if d["decisions"] else "none"
    out.append("**In-flight owner decisions:** " + in_flight)
    return "\n".join(out)


def render(text: str) -> str:
    """The body with the summary regenerated above the block and the block in canonical form."""
    lines, start, end, data = parse(text)
    region = [BEGIN, summary(data), END, ""]
    block = [FENCE_OPEN, dump(data), FENCE_CLOSE]
    stripped = [ln.strip() for ln in lines]
    if BEGIN in stripped:
        b, e = stripped.index(BEGIN), stripped.index(END)
        if not b < e < start:
            raise StateError(["summary markers: the summary must sit above the JSON block"])
        head, middle = lines[:b], lines[e + 1 : start]
        while middle and not middle[0].strip():
            middle = middle[1:]
    else:
        head, middle = lines[:start], []
    return "\n".join(head + region + middle + block + lines[end + 1 :]) + "\n"


def read(path: str) -> str:
    """The body as bytes decoded, line ends untouched (newline translation would drop the CR of a CRLF body and undercount its size)."""
    try:
        if path == "-":
            raw = getattr(sys.stdin, "buffer", None)
            return raw.read().decode("utf-8") if raw is not None else sys.stdin.read()
        return Path(path).read_bytes().decode("utf-8")
    except OSError as e:
        raise StateError([f"cannot read {path}: {e.strerror}"]) from None
    except UnicodeDecodeError:
        raise StateError([f"cannot read {path}: not UTF-8"]) from None


def rotation(text: str, comments: int | None) -> list[str]:
    """One line per rotation limit the state issue has passed (none: no rotation due on these limits)."""
    size = len(text.encode("utf-8"))
    out = [f"the body is {size} bytes (limit {BODY_LIMIT})"] if size >= BODY_LIMIT else []
    out += [f"the issue has {comments} comments (limit {COMMENT_LIMIT})"] if comments is not None and comments >= COMMENT_LIMIT else []
    return [f"rotate: {x}; rotate at the next handover boundary (owner decision 7076313976)" for x in out]


ROW_KEYS = {"sessions": "id", "branches": "name"}
Gh = Callable[..., str]


NULLABLE_ROW_FIELDS = frozenset({"branch", "pr", "holder", "reviewed_through", "unreviewed_since"})  # a null is a value for these


def merge_rows(rows: Any, patches: Any, field: str) -> list[Any]:
    """`rows` with each patch row merged into the row of the same key (added when there is none; {key: K, remove: true} drops it).
    A null clears a field that has no null value of its own (a session's note); on a required field the check then reports it missing."""
    key = ROW_KEYS[field]
    if not isinstance(rows, list):
        raise StateError([f"{field}: expected a list in the fetched block, got {json.dumps(rows)[:60]}"])
    for i, r in enumerate(rows):
        if not isinstance(r, dict) or key not in r:
            raise StateError([f"{field}[{i}]: " + ("expected an object" if not isinstance(r, dict) else f"has no {key!r}") + " in the fetched block"])
    if not isinstance(patches, list) or not all(isinstance(p, dict) for p in patches):
        raise StateError([f"{field}: expected a list of rows (objects), got {json.dumps(patches)[:60]}"])
    out = [dict(r) for r in rows]
    seen: list[str] = []
    for i, p in enumerate(patches):
        if key not in p:
            raise StateError([f"{field}[{i}]: needs the key {key!r}"])
        if p[key] in seen:
            raise StateError([f"{field}: {p[key]} twice in the edit"])
        seen.append(p[key])
        row = next((r for r in out if r[key] == p[key]), None)
        if p.get("remove") is True:
            if len(p) > 2:
                raise StateError([f"{field}[{i}]: remove: true takes no other field"])
            if row is None:
                raise StateError([f"{field}[{i}]: no such {field[:-1]} {p[key]} to remove"])
            out.remove(row)
            continue
        replace = p.get("replace")
        if "replace" in p and (replace is not True or row is None):
            raise StateError([f"{field}[{i}]: replace: true goes with an existing row to edit (got {json.dumps(replace)})"])
        if row is None:
            row = {}
            out.append(row)
        for k, v in p.items():
            if k == "replace":
                continue
            if (isinstance(v, list) or v is None) and isinstance(row.get(k), list) and not replace:
                dropped = [x for x in row[k] if x not in (v or [])]
                if dropped:
                    raise StateError(
                        [
                            f"{field}[{i}]: {k} would drop {', '.join(map(str, dropped))} from {p[key]}; send the whole list "
                            "with them kept, or add replace: true to replace it"
                        ]
                    )
            if v is None and k not in NULLABLE_ROW_FIELDS:
                row.pop(k, None)
            else:
                row[k] = v
    return out


def apply_edit(raw: dict[str, Any], edit: Any) -> dict[str, Any]:
    """The block `raw` (as written, before `load` fills anything) with `edit` laid over it; the input stays unchanged."""
    if not isinstance(edit, dict):
        raise StateError([f"the edit must be a JSON object, got {json.dumps(edit)[:60]}"])
    out = copy.deepcopy(raw)
    for field, value in edit.items():
        if field in ROW_KEYS and field in out:
            out[field] = merge_rows(out[field], value, field)
        elif isinstance(value, dict) and isinstance(out.get(field), dict):
            out[field] = {**out[field], **value}
        elif isinstance(value, dict) and field in out:
            raise StateError([f"{field}: a field that is not an object cannot take an object edit"])
        else:
            out[field] = value
    return out


def with_block(text: str, edit: Any) -> str:
    """The body `text` with its JSON block replaced by the block after `edit` (unrendered, unvalidated)."""
    lines = re.split(r"\r\n|\r|\n", text)
    while lines and lines[-1] == "":
        lines.pop()
    start, end = find_block(lines)
    try:
        raw = json.loads("\n".join(lines[start + 1 : end]), object_pairs_hook=no_duplicate_keys)
    except ValueError as e:
        raise StateError([f"malformed JSON in the state block: {e}"]) from None
    if not isinstance(raw, dict):
        raise StateError(["the state block must be a JSON object"])
    block = json.dumps(apply_edit(raw, edit), ensure_ascii=False, indent=1)
    return "\n".join(lines[: start + 1] + [block] + lines[end:]) + "\n"


def run_gh(args: list[str], stdin: str | None = None) -> str:
    try:
        p = subprocess.run(["gh", *args], input=stdin, capture_output=True, text=True, timeout=120)
    except (OSError, subprocess.TimeoutExpired) as e:
        raise StateError([f"gh {args[0]}: {e}"]) from None
    if p.returncode != 0:
        raise StateError([f"gh {' '.join(args)} failed ({p.returncode}): {p.stderr.strip()[:300]}"])
    return p.stdout


def fetch(gh: Gh, path: str) -> tuple[str, int]:
    """The issue's body and its comment count; an empty or missing body is an error, never 'no state'."""
    try:
        issue = json.loads(gh(["api", path]))
        body, comments = issue["body"], issue["comments"]
    except (ValueError, KeyError, TypeError):
        raise StateError([f"gh api {path}: not an issue reply (body and comments expected)"]) from None
    if not isinstance(body, str) or not body.strip() or type(comments) is not int:
        raise StateError([f"issue {path}: the fetched body is empty (a failed gh call?); refusing to write over it"])
    return body, comments


def report(text: str, comments: int | None) -> list[str]:
    """The lines `validate` prints for a valid body; raises StateError for an invalid one."""
    d = load(text)
    claimed = sum(len(s["tasks"]) for s in d["sessions"])
    in_review = sum(len(b["in_review"]) for b in d["branches"])
    return [f"ok: {len(d['sessions'])} sessions, {len(d['branches'])} branches, {claimed} claimed, {in_review} in review", *rotation(text, comments)]


def apply(gh: Gh, repo: str, issue: int, edit: Any, dry_run: bool) -> list[str]:
    """Fetch, edit, render, validate, write (one PATCH, only when the body is unchanged since the fetch). Returns the lines to print."""
    path = f"repos/{repo}/issues/{issue}"
    old, comments = fetch(gh, path)
    new = render(with_block(old, edit(old) if callable(edit) else edit))  # a verb builds its edit from this very fetch
    out = report(new, comments)
    if new == old:
        return [*out, "no change: the body already is the edited one; nothing written"]
    if dry_run:
        diff = difflib.unified_diff(old.splitlines(), new.splitlines(), "issue body", "after the edit", lineterm="")
        return [*diff, *out, "dry run: nothing written"]
    again, _ = fetch(gh, path)
    if again != old:
        raise StateError([f"issue {issue}: the body changed since the fetch; nothing written (read it again and redo the edit)"])
    gh(["api", "-X", "PATCH", path, "--input", "-"], json.dumps({"body": new}))
    return [*out, f"written: issue {issue}"]


Verb = Callable[[dict[str, Any], argparse.Namespace, Callable[[int], str]], dict[str, Any]]


def sessions_of(d: dict[str, Any]) -> str:
    return ", ".join(s["id"] for s in d["sessions"]) or "none"


def session_row(d: dict[str, Any], sid: str) -> dict[str, Any]:
    row: dict[str, Any] | None = next((s for s in d["sessions"] if s["id"] == sid), None)
    if row is None:
        raise StateError([f"no session {sid}; the sessions are: {sessions_of(d)}"])
    return row


def claimable(d: dict[str, Any], tasks: list[str], me: str) -> None:
    errs = [f"{t}: not a task id" for t in tasks if not re.fullmatch(TASK_RX, t, re.ASCII)]
    for t in tasks:
        holder = next((s["id"] for s in d["sessions"] if t in s["tasks"] and s["id"] != me), None)
        errs += [f"{t} is already claimed by {holder}"] if holder else []
    if errs:
        raise StateError(errs)


def claim(d: dict[str, Any], a: argparse.Namespace, _: Callable[[int], str]) -> dict[str, Any]:
    row = session_row(d, a.session)
    claimable(d, a.task, a.session)
    return {"sessions": [{"id": a.session, "tasks": [*row["tasks"], *(t for t in dict.fromkeys(a.task) if t not in row["tasks"])]}]}


def spawned(d: dict[str, Any], a: argparse.Namespace, _: Callable[[int], str]) -> dict[str, Any]:
    if any(s["id"] == a.session for s in d["sessions"]):
        raise StateError([f"session {a.session} is already in the state (sessions: {sessions_of(d)})"])
    claimable(d, a.task, a.session)
    row: dict[str, Any] = {"id": a.session, "role": a.role, "spawned": a.at or datetime.now(UTC).strftime("%Y-%m-%dT%H:%MZ"), "status": "running"}
    row.update({k: v for k, v in (("tags", a.tag), ("branch", a.branch), ("pr", a.pr), ("tasks", a.task), ("expects", a.expects)) if v})
    if "expects" not in row and not covered(d, row):
        raise StateError([f"{a.session}: needs --expects, or a branch row for its --branch or --pr (the row's disposition carries it)"])
    return {"sessions": [row]}


def has_metrics_row(comment: str, sid: str) -> bool:
    """Whether the comment holds a row of a `# metrics:session` block with `sid` as a whole CSV field (not as a prefix or elsewhere)."""
    in_block = False
    for line in comment.splitlines():
        if line.startswith("#"):
            in_block = line.strip() == "# metrics:session"
        elif in_block and sid in (f.strip() for f in line.split(",")):
            return True
    return False


def archived(d: dict[str, Any], a: argparse.Namespace, comment: Callable[[int], str]) -> dict[str, Any]:
    session_row(d, a.session)
    firing = [t["id"] for t in d["triggers"] if t["fires_into"] == a.session]
    if firing:
        raise StateError([f"{', '.join(firing)} still fires into {a.session}; run `trigger drop` first"])
    if not has_metrics_row(comment(a.sweep_comment), a.session):
        raise StateError([f"sweep comment {a.sweep_comment} has no metrics:session row for {a.session}; post the row first (session sweep)"])
    held = [{"name": b["name"], "holder": None} for b in d["branches"] if b["holder"] == a.session]
    return {"sessions": [{"id": a.session, "remove": True}], **({"branches": held} if held else {})}


def merged(d: dict[str, Any], a: argparse.Namespace, _: Callable[[int], str]) -> dict[str, Any]:
    gone = [b for b in d["branches"] if b["pr"] == a.pr]
    if not gone:
        raise StateError([f"no branch row has PR #{a.pr}; PRs with a branch row: " + (", ".join(f"#{b['pr']}" for b in d["branches"] if b["pr"]) or "none")])
    rest = {**d, "branches": [b for b in d["branches"] if b not in gone]}
    bare = [s["id"] for s in d["sessions"] if "expects" not in s and covered(d, s) and not covered(rest, s)]
    if bare:
        raise StateError(
            [
                f"{', '.join(bare)} would have neither 'expects' nor a branch row once PR #{a.pr}'s row is gone; "
                "archive it first (`archived`) or give it expects (`apply`)"
            ]
        )
    return {"branches": [{"name": b["name"], "remove": True} for b in gone]}


def trigger_add(d: dict[str, Any], a: argparse.Namespace, _: Callable[[int], str]) -> dict[str, Any]:
    if any(t["id"] == a.id for t in d["triggers"]):
        raise StateError([f"trigger {a.id} is already in the state"])
    known = [d["orchestrator"]["session"], *(s["id"] for s in d["sessions"])]
    if a.fires_into not in known:
        raise StateError([f"no session {a.fires_into} to fire into; the sessions are: {', '.join(known)}"])
    return {"triggers": [*d["triggers"], {"id": a.id, "fires_into": a.fires_into, "purpose": a.purpose, "next_run": a.next_run}]}


def trigger_drop(d: dict[str, Any], a: argparse.Namespace, _: Callable[[int], str]) -> dict[str, Any]:
    if not any(t["id"] == a.id for t in d["triggers"]):
        raise StateError([f"no trigger {a.id}; the triggers are: " + (", ".join(t["id"] for t in d["triggers"]) or "none")])
    return {"triggers": [t for t in d["triggers"] if t["id"] != a.id]}


VERBS: dict[str, Verb] = {"claim": claim, "spawned": spawned, "archived": archived, "merged": merged, "trigger add": trigger_add, "trigger drop": trigger_drop}


def sweep_comment(gh: Gh, repo: str) -> Callable[[int], str]:
    """The body of an issue comment of `repo`; a missing one is an error, never an empty body."""

    def get(cid: int) -> str:
        try:
            body = json.loads(gh(["api", f"repos/{repo}/issues/comments/{cid}"]))["body"]
        except StateError as e:
            raise StateError([f"sweep comment {cid} not found in {repo} ({e.errors[0][:100]})"]) from None
        except (ValueError, KeyError, TypeError):
            raise StateError([f"sweep comment {cid}: not a comment reply (body expected)"]) from None
        return body if isinstance(body, str) else ""

    return get


def count(v: str) -> int:
    if not re.fullmatch(r"[0-9]+", v, re.ASCII):
        raise argparse.ArgumentTypeError(f"not a whole number >= 0: {v!r}")
    return int(v)


def number(v: str) -> int:
    n = count(v)
    if n == 0:
        raise argparse.ArgumentTypeError("an issue number is 1 or more")
    return n


def slug(v: str) -> str:
    if not repo_slug.valid(v):
        raise argparse.ArgumentTypeError(f"not OWNER/NAME: {v!r}")
    return v


def main(argv: list[str] | None = None, gh: Gh = run_gh) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = ap.add_subparsers(dest="command", required=True)
    for name in ("validate", "render"):
        cmd = sub.add_parser(name)
        if name == "validate":
            cmd.add_argument("--comments", type=count, help="the state issue's comment count, to report the rotation limit")
        cmd.add_argument("body", help="the state issue body (a file, or - for stdin)")
    common = argparse.ArgumentParser(add_help=False)
    common.add_argument("--issue", type=number, required=True, help="the current state issue (ORCHESTRATION.md 3.4)")
    common.add_argument("--repo", type=slug, help="OWNER/NAME (default: this checkout's, scripts/repo_slug.py)")
    common.add_argument("--dry-run", action="store_true", help="print the diff and the validate result; write nothing")
    cmd = sub.add_parser("apply", parents=[common], help="fetch the state issue body, apply an edit to the block, render, validate, write once")
    cmd.add_argument("edit", help="the edit, a JSON object (a file, or - for stdin); see the module help")
    cmd = sub.add_parser("claim", parents=[common], help="add tasks to a session's claim")
    cmd.add_argument("--session", required=True)
    cmd.add_argument("--task", action="append", required=True)
    cmd = sub.add_parser("spawned", parents=[common], help="add a running session row")
    cmd.add_argument("--session", required=True)
    cmd.add_argument("--role", required=True)
    cmd.add_argument("--expects")
    cmd.add_argument("--tag", action="append", default=[])
    cmd.add_argument("--task", action="append", default=[])
    cmd.add_argument("--branch")
    cmd.add_argument("--pr", type=number)
    cmd.add_argument("--at", help="the spawn time, UTC like 2026-11-23T05:33Z (default: now)")
    cmd = sub.add_parser("archived", parents=[common], help="drop a session row once its sweep comment exists")
    cmd.add_argument("--session", required=True)
    cmd.add_argument("--sweep-comment", type=number, required=True, help="id of the comment that holds the session's metrics:session row")
    cmd = sub.add_parser("merged", parents=[common], help="drop the branch row of a merged PR (and its in_review)")
    cmd.add_argument("--pr", type=number, required=True)
    trig = sub.add_parser("trigger", help="add or drop a scheduled-task row").add_subparsers(dest="trigger_command", required=True)
    cmd = trig.add_parser("add", parents=[common])
    cmd.add_argument("--id", required=True)
    cmd.add_argument("--fires-into", required=True)
    cmd.add_argument("--purpose", required=True)
    cmd.add_argument("--next-run")
    trig.add_parser("drop", parents=[common]).add_argument("--id", required=True)
    a = ap.parse_args(argv)
    name = f"trigger {a.trigger_command}" if a.command == "trigger" else a.command
    try:
        if a.command == "apply" or name in VERBS:
            edit: Any
            if a.command == "apply":
                try:
                    edit = json.loads(read(a.edit), object_pairs_hook=no_duplicate_keys)
                except ValueError as e:
                    raise StateError([f"the edit is not valid JSON: {e}"]) from None
            repo = a.repo or repo_slug.resolve(owner=OWNER)
            if a.command != "apply":
                edit = lambda text: VERBS[name](load(text), a, sweep_comment(gh, repo))  # noqa: E731  # justified: one-line closure over the verb
            for line in apply(gh, repo, a.issue, edit, a.dry_run):
                print(line)
            return 0
        text = read(a.body)
        if a.command == "render":
            sys.stdout.write(render(text))
            return 0
        for line in report(text, a.comments):
            print(line)
    except (StateError, repo_slug.RepoSlugError) as e:
        for msg in getattr(e, "errors", [str(e)]):
            print(f"error: {msg}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
