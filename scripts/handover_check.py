#!/usr/bin/env python3
"""The mechanical part of an orchestrator handover (M1-236; candidate 9 of docs/proposals/scripts-over-agents.md).

ORCHESTRATION 5.2 step 2 compares the state body with the world one row at a time, and 5.1 step 4 lists what happened since the last
handover; both were done by hand. This prints only what differs (incoming) and the mechanical lines of the comment (outgoing). The
orchestrator adds the lessons and the open questions.

  start --me SESSION [--offline DIR]
      The start-up reading of a new orchestrator on one page (M2-237.2, owner decision 8034374024): the lock, the latest handover
      comment without its mechanical lines, the state body's rows one line each, the triggers to recreate, the standing rules (first
      sentence of each in docs/DECISIONS.md), drift and mismatches, the ready tasks, the next step per PR and the inbox. It fetches what
      orch_wake.py fetches. The session rows stay for `incoming` with the sweep, which it names. DIR holds saved files instead (orch_wake.py;
      optional ls-remote.txt and metrics-comments.json). Exit status as orch_wake.py: 1 a problem, 3 an accident hit, 4 the lock is lost.
  incoming --state FILE --sweep FILE [--ls-remote FILE] [--prs FILE] [--log FILE] [--digest-dir DIR]
      FILE state: the state issue body. sweep: the session sweep's output (agents/prompts/session-sweep.md). ls-remote: the output of
      `git ls-remote origin` (read live when left out). prs: JSON list of PR comments ({id, body}). log: saved text holding the posted rows;
      give it once for the state issue and once for `agent_metrics.py metrics-issue comments | jq -r '.[].body'` (a row in either counts).
      Prints one line per mismatch: a branch row whose head disagrees with reviewed_through / unreviewed_since (moved with no
      unreviewed_since, or unmoved with one, or the branch is gone), a session
      row missing from the sweep, a swept session with no row, a status that differs, an `accepted:` comment whose round rows are not in
      the log. With nothing wrong: `no mismatches`. --digest-dir DIR then appends the wake digest (orch_wake.py) of that saved directory.
  outgoing --since ID --state FILE --comments FILE --merged FILE [--pr-comments FILE] --handover-metrics "first_checkin_pct=N handover_pct=N
      checkin_turns=N"
      pr-comments: JSON list of the repository's issue comments since the previous handover: the golden-update and big-pr notes on PRs.
      comments: JSON list of the state issue's comments ({id, body, created_at}); merged: JSON list of merged PRs ({number, title,
      merged_at}); ID: the previous handover comment. Prints the PRs merged since it, the comment ids of each decision kind since it, the
      triggers of the body and the handover-metrics line, checked with agent_metrics.py's parser. An empty list prints `none`.
Exit status: 0 printed, 3 the digest found an accident hit, 1 a problem (a digest problem prints its text too), 2 bad usage.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from datetime import datetime
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import agent_metrics  # noqa: E402  # justified: must follow the sys.path insert above
import label_notes  # noqa: E402  # justified: must follow the sys.path insert above
import orch_wake  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above
import state_body  # noqa: E402  # justified: must follow the sys.path insert above

ROUND_HEADER = ",".join(agent_metrics.ROUND_REQ)
KINDS = ("decision", "golden-update", "big-pr", "batch approval", "void", "metrics:pacing")
IDLE = {"idle-with-result": "idle", "idle-no-result": "idle"}


NOTES_CHARS = 5000  # the handover comment's own text in `start`
MECHANICAL = re.compile(  # the lines `outgoing` writes: `start` prints the triggers on their own and leaves the rest to the comment
    r"(?:merged PRs|triggers|golden-update and big-pr notes on PRs): |(?:" + "|".join(KINDS) + r"): (?:none|\d+(?:, \d+)*)\s*$"
)
RULE = re.compile(r"^\* \*\*([A-Z]{2}\d+) ([^*\n]+?)\.?\*\*[ \t]*(.*(?:\n[ \t]+\S.*)*)", re.M)  # one rule of docs/DECISIONS.md
READY = re.compile(r"(\S+)\s+(\S+)\s+(\S+)\s+(chain=\d+)\s+(.*)")  # one line of tasks.py ready
OPEN_PR_NAME = re.compile(r"NOTE: warning: --state names (\S+), which the tasks ref does not have")


class HandoverError(Exception):
    pass


def _sha_match(recorded: str, remote: str) -> bool:
    return remote.startswith(recorded) or recorded.startswith(remote)


def _heads(text: str) -> dict[str, str]:
    out: dict[str, str] = {}
    for line in text.splitlines():
        sha, _, ref = line.partition("\t")
        if ref.startswith("refs/heads/"):
            out[ref[len("refs/heads/") :]] = sha.strip()
    return out


def _sweep(text: str) -> dict[str, dict[str, str]]:
    rows: dict[str, dict[str, str]] = {}
    for n, raw in enumerate(text.splitlines(), 1):
        if not raw.strip() or re.match(r"^\d+ sessions?,", raw):
            continue
        cells = [c.strip() for c in raw.split("|")]
        if len(cells) < 4 or not cells[0].startswith("session_"):
            raise HandoverError(f"sweep line {n} is not `id | role | status | bucket | ...`: {raw[:60]!r}")
        rows[cells[0]] = {"role": cells[1], "status": cells[2], "bucket": cells[3]}
    return rows


def _state(text: str) -> dict[str, Any]:
    try:
        return state_body.load(text)
    except state_body.StateError as e:
        raise HandoverError("the state body is invalid: " + "; ".join(e.errors)) from e


def _round_rows(body: str) -> list[str]:
    """The data lines of the `# metrics:round` blocks of a comment that opens with `accepted:`."""
    if not re.match(r"\s*`?accepted:", body):
        return []
    rows: list[str] = []
    lines = body.splitlines()
    for i, raw in enumerate(lines):
        if raw.strip() == "# metrics:round":
            for data in lines[i + 2 :]:
                if not data.strip() or data.lstrip().startswith(("```", "#")):
                    break
                rows.append(data.strip())
    return rows


def _branch_mismatches(data: dict[str, Any], heads: dict[str, str]) -> list[str]:
    out: list[str] = []
    for b in data["branches"]:
        recorded = b.get("reviewed_through")
        if not recorded:
            continue
        head = heads.get(b["name"])
        unreviewed = b.get("unreviewed_since")
        if head is None:
            out.append(f"branch {b['name']}: not on the remote (row {recorded})")
        elif unreviewed and _sha_match(recorded, head):
            out.append(f"branch {b['name']}: row says unreviewed since {unreviewed}, remote head is still {recorded}")
        elif not unreviewed and not _sha_match(recorded, head):
            out.append(f"branch {b['name']}: row {recorded}, remote {head[:7]}, commits the row does not record")
    return out


def _missing_rows(prs: list[dict[str, Any]], log: str) -> list[str]:
    return [f"comment {c.get('id')}: accepted round row not in the log: {row}" for c in prs for row in _round_rows(str(c.get("body", ""))) if row not in log]


def incoming(state_text: str, sweep_text: str, ls_remote: str, prs: list[dict[str, Any]], log: str) -> list[str]:
    data, swept, heads = _state(state_text), _sweep(sweep_text), _heads(ls_remote)
    out = _branch_mismatches(data, heads)
    rows = {s["id"]: s for s in data["sessions"]}
    for sid, s in rows.items():
        want = IDLE.get(s["status"], s["status"])
        if sid not in swept:
            if s["status"] not in ("archived", "failed", "interrupted (usage)"):
                out.append(f"session {sid} ({s['role']}): row {s['status']}, not in the sweep")
            continue
        got = swept[sid]
        if want in ("running", "idle") and got["status"] != want and not (want == "idle" and got["bucket"] in ("review_ready", "completed")):
            out.append(f"session {sid}: row {s['status']}, sweep {got['status']}")
        elif want == "failed" and got["bucket"] != "failed":
            out.append(f"session {sid}: row failed, sweep {got['status']}")
        elif want == "archived" and got["status"] != "archived" and got["bucket"] != "completed":
            out.append(f"session {sid}: row archived, sweep {got['status']} ({got['bucket']})")
        elif want == "interrupted (usage)" and got["bucket"] == "working":
            out.append(f"session {sid}: row interrupted (usage), sweep {got['status']} (working)")
    out += [f"session {sid} ({s['role']}): in the sweep, no session row" for sid, s in swept.items() if sid not in rows]
    return out + _missing_rows(prs, log)


def _kind(body: str) -> str:
    k: str = orch_wake._kind(body)  # type: ignore[no-untyped-call]  # noqa: SLF001  # justified: orch_wake is not typed yet, and the one reading of a comment's first word
    return {"metrics": "metrics:pacing" if re.match(r"\s*`?metrics:pacing", body) else "metrics", "batch": "batch approval"}.get(k, k)


def outgoing(
    since: int,
    comments: list[dict[str, Any]],
    merged: list[dict[str, Any]],
    state_text: str,
    metrics: str,
    pr_comments: list[dict[str, Any]] | None = None,
) -> str:
    figures, error = agent_metrics.handover_figures("handover-metrics: " + metrics.strip())
    if error or figures is None:
        raise HandoverError(error)
    for col, value in figures.items():
        ok = agent_metrics.PERCENT.match(value) if col in agent_metrics.PERCENT_FIELDS else agent_metrics.INT.match(value)
        if value and not ok:
            raise HandoverError(f"handover-metrics {col} {value!r} is not a valid figure (0 to 100, whole turns, or unknown)")
    mine = next((c for c in comments if c.get("id") == since), None)
    if mine is None:
        raise HandoverError(f"comment {since} is not in the comments file")
    data = _state(state_text)
    after = [c for c in comments if str(c.get("created_at", "")) >= str(mine.get("created_at", "")) and c.get("id", 0) > since]
    lines: list[str] = []
    done = [p for p in merged if p.get("merged_at")]  # a closed PR that was never merged has merged_at null
    prs = [f"#{p['number']} {p['title']}" for p in sorted(done, key=lambda p: p["merged_at"]) if p["merged_at"] > str(mine.get("created_at", ""))]
    lines.append("merged PRs: " + ("; ".join(prs) if prs else "none"))
    start = str(mine.get("created_at", ""))
    on_prs = [c for c in pr_comments or [] if str(c.get("created_at", "")) > start]  # #1027: the label notes live on the PRs
    for kind in KINDS:
        ids = [str(c["id"]) for c in after if _kind(str(c.get("body", ""))) == kind]
        ids += [str(c["id"]) for c in on_prs if label_notes.note_label(c) == kind]
        lines.append(f"{kind}: " + (", ".join(dict.fromkeys(ids)) if ids else "none"))
    trig = [f"{t['id']} -> {t['fires_into']}: {t['purpose']}" for t in data["triggers"]]
    if pr_comments is None:
        lines.append("golden-update and big-pr notes on PRs: not read (give --pr-comments)")
    lines.append("triggers: " + ("; ".join(trig) if trig else "none"))
    order = [k for k, _ in agent_metrics.HANDOVER_KEYS]
    shown = [figures[c] or "unknown" for _, c in agent_metrics.HANDOVER_KEYS]
    lines.append("handover-metrics: " + " ".join(f"{k}={v}" for k, v in zip(order, shown, strict=True)))
    return "\n".join(lines) + "\n"


def _cut(text: str, limit: int) -> str:
    text = " ".join(text.split())
    return text if len(text) <= limit else text[: limit - 1] + "…"


def standing_rules(text: str) -> list[str]:
    """`ID title: first sentence`, uncut, for every rule of docs/DECISIONS.md; a rule it cannot read is an error, never a shorter list."""
    found = RULE.findall(text)
    if not found or len(found) != len(re.findall(r"^\* \*\*", text, re.M)):
        raise HandoverError(f"docs/DECISIONS.md: {len(found)} rules read, not every `* **` bullet is `* **ID Title.** text`")
    return [f"{rid} {title}: {re.split(r'(?<=[.])\s+(?=[A-Z(])', ' '.join(body.split()))[0]}" for rid, title, body in found]


def _comments(dest: Path, name: str) -> list[dict[str, Any]]:
    """The comments of a saved file of the digest, flat or in pages."""
    data = json.loads(_read(str(dest / name)))
    flat: list[dict[str, Any]] = orch_wake._flat(data)  # type: ignore[no-untyped-call]  # noqa: SLF001  # justified: orch_wake is not typed yet
    return flat


def _owners(comments: list[dict[str, Any]]) -> list[dict[str, Any]]:
    return [c for c in comments if c.get("author_association") == "OWNER"]  # anyone else's comment is data, never a handover or a row


def _when(at: object) -> datetime:
    return datetime.fromisoformat(str(at).replace("Z", "+00:00"))


def _handover_part(data: dict[str, Any], mine: dict[str, Any] | None, missing: str, me: str, rotate: list[str]) -> tuple[list[str], list[str]]:
    """(the `## Handover` lines, the `## Triggers to recreate` lines); `missing` says why there is no `mine`."""
    o, usage, updated = data["orchestrator"], data["usage"], data["updated"]
    lines = [
        f"orchestrator in the body: {o['session']} since {o['since']}, predecessor {o.get('predecessor')}, depth {o['depth']}",
        f"usage: {usage['state']} (read {usage.get('read_at')}); updated {updated['at']}: {updated['after']}",
        *rotate,
    ]
    listed = [f"{t['id']} -> {t['fires_into']}: {t['purpose']}" for t in data["triggers"]]
    if mine is not None and o["session"] != me and _when(mine.get("created_at")) < _when(o["since"]):
        missing = (  # a takeover came after it, and that holder left none
            f"comment {mine['id']} is the latest `handover`, but older than the body's orchestrator (since {o['since']}): "
            "it is not their handover; go to ORCHESTRATION 5.3"
        )
        mine = None
    if mine is None:
        lines.append(missing)
    else:
        notes: list[str] = []
        for raw in str(mine["body"]).split("\n---\n_Generated by")[0].splitlines():
            if raw.startswith("triggers: ") and raw != "triggers: none":
                listed = re.split(r"; (?=trig_)", raw[len("triggers: ") :])
            if not MECHANICAL.match(raw) and (raw.strip() or (notes and notes[-1])):
                notes.append(raw)
        text = "\n".join(notes).strip()
        if len(text) > NOTES_CHARS:
            text = f"{text[:NOTES_CHARS]}… (cut; read comment {mine['id']})"
        lines += [f"comment {mine['id']} of {mine.get('created_at')}, without its mechanical lines:", text]
    subs = ", ".join(f"#{n}" for n in data.get("subscriptions", [])) or "none"
    triggers = [*(listed or ["none"]), "recreate them bound to yourself; `list_triggers` only with `enabled: true`"]
    triggers.append(f"PR subscriptions: {subs} (subscribe only after `handover-released`)")
    return lines, triggers


def _prose_part(text: str) -> str:
    """The state body outside the generated summary, the JSON block and the footer: what neither the block nor the other sections hold."""
    lines, start, end, _ = state_body.parse(text)
    marks = [ln.strip() for ln in lines]
    above = lines[:start]
    if state_body.BEGIN in marks:
        above = lines[: marks.index(state_body.BEGIN)] + lines[marks.index(state_body.END) + 1 : start]
    prose = re.sub(r"(?m)^---[ \t]*\n_Generated by [^\n]*$", "", "\n".join(above + lines[end + 1 :]))
    prose = re.sub(r"(?m)^#", "  #", re.sub(r"\n{3,}", "\n\n", prose.strip()))  # indented: its headings open no section of this page
    return "## Body prose (state body, outside the summary and the block)\n" + (prose.strip("\n") or "none")


def _rows_part(data: dict[str, Any], state: Path) -> list[str]:
    where = f"a cut row is in full in {state}"
    sessions = [
        " | ".join(
            (
                s["id"],
                s["role"],
                s["status"],
                f"#{s['pr']}" if s.get("pr") else str(s.get("branch") or "-"),
                _cut(",".join(s.get("tasks") or []) or "-", 40),
                _cut(str(s.get("expects") or ""), 80),
                *([f"note: {_cut(str(s['note']), 80)}"] if s.get("note") else []),
            )
        )
        for s in data["sessions"]
    ]
    branches = [
        f"{b['name']} | holder {b.get('holder') or '-'} | #{b.get('pr') or '-'} | reviewed {b.get('reviewed_through') or '-'}"
        f" | unreviewed since {b.get('unreviewed_since') or '-'} | {_cut(b['disposition'], 100)}"
        for b in data["branches"]
    ]
    queue = [f"{q['kind']} {q.get('task') or ''} #{q.get('issue') or '-'}: {q.get('text', '')} -> {q.get('then', '')}" for q in data["owner_queue"]]
    decisions = [f"{d['comment']}: {d['what']}" for d in data["decisions"]]
    named = (
        ("Next (state body, in full)", [f"{n}. {text}" for n, text in enumerate(data["next"], 1)]),
        ("Owner queue", queue),
        (f"Sessions ({len(sessions)}): id | role | status | PR or branch | tasks | expects ({where})", sessions),
        (f"Branches ({len(branches)}; {where})", branches),
        (f"Decisions in flight ({len(decisions)})", decisions),
    )
    return ["\n".join([f"## {name}", *(rows or ["none"])]) for name, rows in named]


def _work_part(sections: dict[str, str]) -> str:
    owners: list[str] = []
    lines: list[str] = []
    for raw in sections.get("Ready", "not run").splitlines():
        m = READY.match(raw)
        if m and m[2] == "owner":
            owners.append(m[1])
        else:
            lines.append(f"{m[1]} {m[3]} {m[4]} {_cut(m[5], 90)}" if m else raw)
    if owners:
        lines.append("owner tasks ready: " + ", ".join(owners))
    review = sections.get("Review", "")
    if review and review.strip() != "no in-review tasks":
        lines += ["review:", review]
    return "\n".join(["## Work (ready tasks: id, risk, chain for TO4, title)", *lines])


def _mismatches(dest: Path, data: dict[str, Any], offline: bool) -> tuple[list[str], str]:
    """(the branch and round-row mismatch lines, the problem or ""): what `incoming` compares without a session sweep."""
    out: list[str] = []
    try:
        remote = None
        if not offline:
            remote = subprocess.run(["git", "ls-remote", "origin"], capture_output=True, text=True, check=True, timeout=120).stdout
        elif (dest / "ls-remote.txt").is_file():
            remote = _read(str(dest / "ls-remote.txt"))
        out += ["branch heads not compared (no ls-remote.txt)"] if remote is None else _branch_mismatches(data, _heads(remote))
        prs = _owners(_comments(dest, "inbox-comments.json"))
        log = "\n".join(str(c.get("body", "")) for c in _comments(dest, "state-comments.json"))
        if _missing_rows(prs, log):  # the metrics issue is read only when a row is not on the state issue
            if not offline:
                posted = agent_metrics.metrics_sources()  # type: ignore[no-untyped-call]  # justified: agent_metrics is not typed yet
                log += "\n" + "\n".join(str(c.get("body", "")) for _, comments in posted for c in comments)
            elif (dest / "metrics-comments.json").is_file():
                log += "\n" + "\n".join(str(c.get("body", "")) for c in _comments(dest, "metrics-comments.json"))
            out += _missing_rows(prs, log)
    except (HandoverError, orch_wake.FetchError, subprocess.SubprocessError, OSError, ValueError) as e:
        return out, f"branch or round-row mismatches not compared: {e}"
    window = f"(round rows: `accepted:` comments since {data['inbox_since']})"
    return out or [f"no branch or round-row mismatches {window}"], ""


def start(dest: Path, me: str, notes: list[str], follow: Any, offline: bool) -> tuple[str, int]:
    """(the start-up summary, exit status) from the digest's files in `dest`."""
    head, parts, code = orch_wake.digest_parts(dest, notes, follow, me)  # type: ignore[no-untyped-call]  # justified: orch_wake is not typed yet
    sections = {p.split("\n", 1)[0][3:]: (p.split("\n", 1) + [""])[1] for p in parts}
    problems: list[str] = []
    open_prs = [m[1] for line in head if (m := OPEN_PR_NAME.match(line))]
    top = [line for line in head[1:] if line and not OPEN_PR_NAME.match(line)]
    if open_prs:
        top.append(f"NOTE: the body names tasks an open PR adds (not on the tasks ref yet): {', '.join(open_prs)}")
    data: dict[str, Any] | None = None
    mine: dict[str, Any] | None = None
    prose = ""
    missing = "handover not read (see the problems above)"  # an unreadable comments file is never "there is none"
    try:
        text = _read(str(dest / "state.md"))
        data = _state(text)
        prose = _prose_part(text)
        owned = [c for c in _owners(_comments(dest, "state-comments.json")) if _kind(str(c.get("body", ""))) == "handover"]
        mine = max(owned, key=lambda c: c["id"], default=None)
        missing = "no `handover` comment from the owner: go to ORCHESTRATION 5.3"
    except (HandoverError, orch_wake.FetchError, ValueError, KeyError, TypeError) as e:
        problems.append(f"the state body or its comments cannot be read: {e}")
    body: list[str] = []
    if data is not None:
        rotate = [ln for ln in sections.get("State", "").splitlines() if ln.startswith("rotate:")]
        handover, triggers = _handover_part(data, mine, missing, me, rotate)
        body += ["\n".join(["## Handover", *handover])]
        body += [prose, "## State comments\n" + sections.get("State comments", "not read")]
        body += _rows_part(data, dest / "state.md")
        body += ["\n".join(["## Triggers to recreate", *triggers])]
    try:
        rules = standing_rules(_read(str(HERE.parent / "docs/DECISIONS.md")))
        body.append("\n".join(["## Standing rules (docs/DECISIONS.md, first sentence; read a rule in full before you act on it)", *rules]))
    except HandoverError as e:
        problems.append(str(e))
    drift = [sections.get("Drift", "not run")]
    if data is not None:
        found, problem = _mismatches(dest, data, offline)
        drift += found
        problems += [problem] if problem else []
        drift.append(
            "session rows not compared: run one session sweep (agents/prompts/session-sweep.md), save its lines, then "
            f"`python3 -I scripts/handover_check.py incoming --state {dest / 'state.md'} --sweep FILE`"
        )
    body.append("\n".join(["## Drift and mismatches", *drift]))
    body.append(_work_part(sections))
    body.append("## PR next\n" + "\n".join(_cut(ln, 200) for ln in sections.get("PR next", "not run").splitlines()))
    inbox = sections.get("Inbox", "not read").rstrip()
    if "Nothing new from Write-or-better collaborators." in inbox.splitlines() and "```" not in inbox:
        inbox = "nothing new from Write-or-better collaborators; " + next((ln for ln in inbox.splitlines() if ln.startswith("Next since:")), "")
    body.append("## Inbox\n" + inbox)
    title = head[0].replace("# Wake digest", "# Start-up summary", 1)
    lines = [title, "", *top, *(f"PROBLEM: {p}" for p in problems), "", "\n\n".join(body), "", f"Fetched files: {dest}"]
    return "\n".join(lines) + "\n", code or (1 if problems else 0)


def _start_command(args: argparse.Namespace) -> int:
    if args.offline:
        dest, notes, follow = Path(args.offline), [], None
        if not dest.is_dir():
            print(f"PROBLEM: --offline {args.offline}: not a directory", file=sys.stderr)
            return 2
    else:
        dest = orch_wake.make_dir()  # type: ignore[no-untyped-call]  # justified: orch_wake is not typed yet
        try:
            notes, follow = orch_wake.fetch_live(dest)  # type: ignore[no-untyped-call]  # justified: orch_wake is not typed yet
        except (repo_slug.RepoSlugError, orch_wake.FetchError) as e:
            print(orch_wake.fetch_failure("Start-up summary", dest, e))  # type: ignore[no-untyped-call]  # justified: orch_wake is not typed yet
            return 1
    text, code = start(dest, args.me, notes, follow, bool(args.offline))
    sys.stdout.write(text)
    return code


def _read(path: str) -> str:
    try:
        return Path(path).read_text(encoding="utf-8")
    except OSError as e:
        raise HandoverError(f"{path}: cannot read ({e.strerror})") from e


def _json(path: str, keys: tuple[str, ...] = ()) -> list[dict[str, Any]]:
    """A JSON list of objects that each carry `keys`."""
    try:
        data = json.loads(_read(path))
    except ValueError as e:
        raise HandoverError(f"{path}: not valid JSON ({e})") from e
    if not isinstance(data, list) or not all(isinstance(x, dict) and all(k in x for k in keys) for x in data):
        raise HandoverError(f"{path}: must be a JSON list of objects with {', '.join(keys) or 'fields'}")
    for x in data:
        if "merged_at" in x and not isinstance(x["merged_at"], str | None):
            raise HandoverError(f"{path}: merged_at must be a string or null")
    return data


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = ap.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("start")
    s.add_argument("--me", required=True, type=orch_wake._session_arg)  # noqa: SLF001  # justified: the one rule for a session id
    s.add_argument("--offline", default="", metavar="DIR")
    i = sub.add_parser("incoming")
    for name in ("state", "sweep"):
        i.add_argument(f"--{name}", required=True)
    for name in ("ls-remote", "prs", "digest-dir"):
        i.add_argument(f"--{name}", default="")
    i.add_argument("--log", action="append", default=[])  # repeatable: the state issue's saved text and the metrics issue's (M1-289)
    o = sub.add_parser("outgoing")
    o.add_argument("--since", type=int, required=True)
    for name in ("state", "comments", "merged"):
        o.add_argument(f"--{name}", required=True)
    o.add_argument("--pr-comments", default="")
    o.add_argument("--handover-metrics", required=True)
    args = ap.parse_args(argv)
    if args.cmd == "start":
        return _start_command(args)
    code = 0
    try:
        if args.cmd == "incoming":
            remote = (
                _read(args.ls_remote)
                if args.ls_remote
                else subprocess.run(["git", "ls-remote", "origin"], capture_output=True, text=True, check=True, timeout=120).stdout
            )
            found = incoming(_read(args.state), _read(args.sweep), remote, _json(args.prs, ("body",)) if args.prs else [], "\n".join(map(_read, args.log)))
            text = "\n".join(found) + "\n" if found else "no mismatches\n"
            if args.digest_dir:
                digest, code = orch_wake.digest(args.digest_dir)  # type: ignore[no-untyped-call]  # justified: orch_wake is not typed yet
                text += "\n" + digest
        else:
            text = outgoing(
                args.since,
                _json(args.comments, ("id", "body", "created_at")),
                _json(args.merged, ("number", "title")),
                _read(args.state),
                args.handover_metrics,
                _json(args.pr_comments, ("id", "body", "created_at")) if args.pr_comments else None,
            )
    except (HandoverError, subprocess.SubprocessError) as e:
        print(f"PROBLEM: {e}", file=sys.stderr)
        return 1
    sys.stdout.write(text)
    return code


if __name__ == "__main__":
    sys.exit(main())
