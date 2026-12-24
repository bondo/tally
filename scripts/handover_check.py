#!/usr/bin/env python3
"""The mechanical part of an orchestrator handover (M1-236; candidate 9 of docs/proposals/scripts-over-agents.md).

ORCHESTRATION 5.2 step 2 compares the state body with the world one row at a time, and 5.1 step 4 lists what happened since the last
handover; both were done by hand. This prints only what differs (incoming) and the mechanical lines of the comment (outgoing). The
orchestrator adds the lessons and the open questions.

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
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import agent_metrics  # noqa: E402  # justified: must follow the sys.path insert above
import label_notes  # noqa: E402  # justified: must follow the sys.path insert above
import orch_wake  # noqa: E402  # justified: must follow the sys.path insert above
import state_body  # noqa: E402  # justified: must follow the sys.path insert above

ROUND_HEADER = ",".join(agent_metrics.ROUND_REQ)
KINDS = ("decision", "golden-update", "big-pr", "batch approval", "void", "metrics:pacing")
IDLE = {"idle-with-result": "idle", "idle-no-result": "idle"}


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


def incoming(state_text: str, sweep_text: str, ls_remote: str, prs: list[dict[str, Any]], log: str) -> list[str]:
    data, swept, heads = _state(state_text), _sweep(sweep_text), _heads(ls_remote)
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
    for c in prs:
        for row in _round_rows(str(c.get("body", ""))):
            if row not in log:
                out.append(f"comment {c.get('id')}: accepted round row not in the log: {row}")
    return out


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
