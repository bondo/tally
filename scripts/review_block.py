#!/usr/bin/env python3
"""A reviewer's check of its findings comment before it posts it (M1-245; owner decision 7695898772 item 2 on #910).

approve_facts.py item 4 reads the findings blocks with findings.rounds(strict=True) and FAILs on a block it cannot read, which costs the PR a
round. This runs the same parser (imported, not copied) on the reviewer's own comment text, then the REVIEW.md "Findings format" fields the
approver needs on every finding, restated in full on a re-check too, the reviewer's verdicts and a real session id in the WORKER-RESULT.

Usage: python3 -I scripts/review_block.py check FILE
Exit status: 0 valid (prints OK), 1 problems (one per line on stdout), 2 bad usage or an unreadable file.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from datetime import date
from pathlib import Path
from typing import Any, TextIO

sys.path.insert(0, str(Path(__file__).resolve().parent))
import findings  # noqa: E402  # justified: must follow the sys.path insert above

AREAS = ("security-rules", "sync-merge", "release", "process", "general")
VERDICTS = ("changes_requested", "ready_nits_only")  # ready_deferred and cap_reached belong to the decider (REVIEW.md)
TEXT_FIELDS = ("file", "title", "detail", "recommendation")
SIZE_LIMIT = 500  # counted lines; a PR above it is split before approval (M1-260, scripts/pr_size.py WARN_ABOVE)
RESULT_SESSION = re.compile(r"session_[A-Za-z0-9]+")


def finding_problems(f: dict[str, Any]) -> list[str]:
    fid, out = f.get("id", "?"), []
    for k in TEXT_FIELDS:
        if not isinstance(f.get(k), str) or not f[k].strip():
            out.append(f"{fid}: `{k}` is missing or empty (restate every REVIEW.md field of a finding, a re-check too)")
    if f.get("severity") not in findings.SEVERITIES:
        out.append(f"{fid}: `severity` is {f.get('severity')!r}, not one of {', '.join(findings.SEVERITIES)}")
    if f.get("status") not in findings.STATUSES:
        out.append(f"{fid}: `status` is {f.get('status')!r}, not one of {', '.join(findings.STATUSES)}")
    line = f.get("line")
    if isinstance(line, bool) or not isinstance(line, int) or line < 1:
        out.append(f"{fid}: `line` is {line!r}, not a whole number from 1")
    if f.get("area") not in AREAS:
        out.append(f"{fid}: `area` is {f.get('area')!r}, not one of {', '.join(AREAS)}")
    rec = f.get("recommend")
    if rec not in ("fix-now", "defer"):
        out.append(f"{fid}: `recommend` is {rec!r}, not fix-now or defer")
    if rec == "defer":
        if f.get("severity") in ("blocker", "major"):
            out.append(f"{fid}: a {f['severity']} is never `defer` (always fix-now)")
        if not isinstance(f.get("recommend_reason"), str) or not f["recommend_reason"].strip():
            out.append(f"{fid}: `recommend_reason` is required for defer")
    if f.get("severity") in ("blocker", "major") and f.get("verified") not in ("confirmed", "not reproduced"):
        out.append(f"{fid}: `verified` is {f.get('verified')!r}, not confirmed or not reproduced (required for a blocker or major)")
    return out


def is_primary(data: dict[str, Any], text: str) -> bool:
    """The primary reviewer's block: finding ids with an S or D prefix mean no; else its WORKER-RESULT role when it has one; else yes."""
    listed = data.get("findings")
    ids = [f["id"] for f in (listed if isinstance(listed, list) else []) if isinstance(f, dict) and isinstance(f.get("id"), str)]
    if any(i[:1] in ("S", "D") for i in ids):
        return False
    role = findings.result_fields(text).get("role")  # type: ignore[no-untyped-call]  # justified: findings.py is not strict yet, drop when it is
    return not role or role in findings.PRIMARY_ROLES


def size_problems(data: dict[str, Any], verdict: Any, text: str = "") -> list[str]:
    """M1-260: the primary reviewer's round 1 reports `counted_lines` (scripts/pr_size.py); other blocks may restate it. Above 500 the verdict
    cannot be ready unless `big_pr` is true (the `big-pr` label with its record, as approve_facts.py item 3 allows)."""
    out = []
    big = data.get("big_pr")
    if "big_pr" in data and not isinstance(big, bool):
        out.append(f"`big_pr` is {big!r}, not true or false")
    if "counted_lines" not in data:
        if data.get("round") == 1 and is_primary(data, text):
            out.append("round 1 must report `counted_lines`: the number `python3 -I scripts/pr_size.py --head <head sha>` prints (M1-260)")
        return out
    n = data["counted_lines"]
    if isinstance(n, bool) or not isinstance(n, int) or n < 0:
        return out + [f"`counted_lines` is {n!r}, not a whole number from 0"]
    if n > SIZE_LIMIT and verdict == "ready_nits_only" and big is not True:
        out.append(
            f"`counted_lines` is {n}, above {SIZE_LIMIT}: the verdict is changes_requested and the PR is split before approval "
            "(`big_pr: true` only for a PR with the `big-pr` label and its record)"
        )
    return out


def raw_block(text: str) -> dict[str, Any] | None:
    """The first findings block as a dict (None when there is none or it is no JSON), read without the strict checks so every problem is listed."""
    for m in findings.JSON_BLOCK_RE.finditer(text):
        try:
            data = json.loads(m.group(1))
        except json.JSONDecodeError:
            continue
        if isinstance(data, dict) and any(k in data for k in ("round", "reviewed_range", "findings")):
            return data
    return None


def check_text(text: str) -> list[str]:
    """[problem] for one findings comment; [] when valid. The approver's parser runs first; the field checks then run on the raw block."""
    comment = {"id": "FILE", "author_association": "OWNER", "body": text, "created_at": date.today().isoformat()}
    out = []
    try:
        history = findings.rounds([comment], strict=True)  # type: ignore[no-untyped-call]  # justified: findings.py is not strict yet, drop when it is
    except findings.FindingsError as e:
        out.append(f"approve_facts.py would FAIL: {str(e).replace('comment FILE: ', '')}")
        history = None
    data = raw_block(text)
    if data is None and not out:
        return ["no findings block: a fenced ```json block with round, reviewed_range, findings and verdict (a text starting ROUND IN PROGRESS is skipped)"]
    if data is None:
        return out
    verdict = data.get("verdict")
    if verdict not in VERDICTS:
        out.append(f"verdict {verdict!r} is not one of {', '.join(VERDICTS)}")
    out += size_problems(data, verdict, text)
    seen = set()
    listed = data.get("findings")
    for f in listed if isinstance(listed, list) else []:
        if not isinstance(f, dict) or not isinstance(f.get("id"), str) or not findings.FINDING_ID_RE.fullmatch(f["id"]):
            out.append(f"a finding has no id of the form R1-01: {str(f)[:80]}")
            continue
        if f["id"] in seen:
            out.append(f"{f['id']} appears twice")
        seen.add(f["id"])
        out += finding_problems(f)
    if text.lstrip().startswith("ROUND IN PROGRESS"):
        out.append("the comment starts ROUND IN PROGRESS, so the approver skips it: drop that line when the round is finished")
    elif history == []:
        role = findings.result_fields(text).get("role")  # type: ignore[no-untyped-call]  # justified: findings.py is not strict yet, drop when it is
        out.append(
            f"WORKER-RESULT role {role or '(none)'!r} is not one of {', '.join(findings.ROUND_ROLES)}, "
            "so the approver does not count this round (a `role:` line at the line start, ORCHESTRATION 7.3)"
        )
    session = findings.result_lines(text).get("session")  # type: ignore[no-untyped-call]  # justified: findings.py is not strict yet, drop when it is
    if session is None:
        out.append("no WORKER-RESULT block with a `session:` line (append it to the findings comment, ORCHESTRATION 7.3)")
    elif not RESULT_SESSION.fullmatch(session):
        out.append(f"WORKER-RESULT session {session!r} is not your session id of the form session_<x> (get_session with no id)")
    return out


def main(argv: list[str] | None = None, out: TextIO | None = None, err: TextIO | None = None) -> int:
    out, err = out or sys.stdout, err or sys.stderr
    ap = argparse.ArgumentParser(description="check a findings comment before posting it")
    ap.add_argument("command", choices=["check"])
    ap.add_argument("file")
    try:
        a = ap.parse_args(argv)
    except SystemExit:
        return 2
    try:
        text = Path(a.file).read_text()
    except OSError as e:
        print(f"PROBLEM: {e}", file=err)
        return 2
    found = check_text(text)
    for p in found:
        print(p, file=out)
    if not found:
        print("OK: the findings block is valid", file=out)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
