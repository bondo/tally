#!/usr/bin/env python3
"""The `metrics:round` rows and the PR review table, from the findings comments of a PR (M1-231; candidate 2 of docs/proposals/scripts-over-agents.md).

ORCHESTRATION 6.2 asks for one round row per review round and 6.4 for the PR body's review table; both were written by hand, and the rows
mostly were not. This reads the PR's comments with the shared findings parser (scripts/findings.py, strict mode) and prints:

  default   one `# metrics:round` block per round, in the format of ORCHESTRATION 6.2, checked with agent_metrics.py's own parser
  --table   the markdown review table for the PR body: round, range, findings by severity, fixed, deferred (with its issue), verdict

How a round is counted:
* The findings of round N are those whose id carries N (R, S and D ids); a round that has a reviewer and a second reviewer comment is one row.
  A finding repeated in a later round's JSON is not counted again there, its latest status is used.
* disputed, withdrawn and deferred count the round's findings whose LATEST status says so (a later round overrides an earlier one). A finding
  also counts as deferred when a decision comment or the PR body's `### Deferred follow-ups` list links it to an issue and its status is not
  fixed, withdrawn or disputed (the round JSON stays `open` after a ready_deferred decision, FOLLOW-UPS 4).
* date: the first comment of the round (when the round began; M1-246 keeps it, ORCHESTRATION 6.2 gives the date no reviewer meaning).
  reviewer_session: the WORKER-RESULT `session:` line of the round's PRIMARY reviewer comment (empty when it has none; a `- session:` bullet
  line counts, #918 round 1; the JSON's own reviewer_session key is not read: the WORKER-RESULT line is the one source, M1-231); base and head: its
  reviewed_range. A primary comment carries an R<round> id, or, with no findings of its own, a WORKER-RESULT role of reviewer or
  recheck-reviewer (not one that carries S or D ids of the round). The row takes the LAST primary comment whose role is not second-reviewer or
  design-reviewer (#885: a re-post supersedes the earlier one, its verdict too, though an id it drops is still counted); a second reviewer (S ids) or
  design reviewer (D ids) never
  names a row that has one. A round with no primary comment (second or design review only)
  falls back to its first comment. verdict: changes_requested when any comment of the round that is not superseded
  says so, else the first such comment's verdict.
* A session value that is no session id is an empty field, like a missing line. The LAST round with a finding above nit still open (or
  disputed) and no deferral link leaves disputed, withdrawn and deferred empty (6.2: never guess; #858 R1-02): a later round, a decision or
  the fixes decide it. The owner's `accepted: all findings above nit deferred` comment sets the verdict of the latest round before it to
  ready_deferred (#858 R1-03); cap_reached has no comment and is not read.
* A round in progress is skipped, a comment of a non-owner is ignored, and a findings block that is malformed is an error naming the comment,
  never a zero row. No findings block at all is an error too.

Usage:
  python3 -I scripts/round_rows.py (--pr N | --offline DIR) [--batch NAME] [--table]
  --pr N         fetch the PR and its comments with `gh api` (REST only, paged; a failed or empty answer is an error)
  --offline DIR  saved JSON: DIR/pr.json (the PR) and DIR/comments.json (its comments)
  --batch NAME   the batch column of the rows (default empty)
  --round K      rows only: print round K only (a posted round is a duplicate for agent_metrics.py); --table prints every round
Exit status: 0 printed, 1 a problem (`PROBLEM: ...` on stderr, nothing on stdout), 2 bad usage.
"""

from __future__ import annotations

import argparse
import csv
import io
import json
import re
import sys
import tempfile
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import agent_metrics  # noqa: E402  # justified: must follow the sys.path insert above
import findings  # noqa: E402  # justified: must follow the sys.path insert above
import orch_wake  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above

HEADER = agent_metrics.ROUND_REQ
UNDER_REVIEW = ("changes_requested",)
OTHER_ROLES = ("second-reviewer", "design-reviewer")
ACCEPTED_RE = re.compile(r"\s*`?accepted:[ \t]*all findings above nit deferred\b", re.I)  # the decider's comment (FOLLOW-UPS 4 step 3)


def accepted_rounds(history: list[Any], comments: list[Any]) -> set[int]:
    """The rounds the owner's `accepted: all findings above nit deferred` comment decides: for each such comment, the latest round whose
    findings comment comes before it in the list (#858 R1-03; the round JSON itself never says ready_deferred)."""
    place = {c.get("id"): i for i, c in enumerate(comments) if isinstance(c, dict)}
    done: set[int] = set()
    for i, c in enumerate(comments):
        if isinstance(c, dict) and c.get("author_association") == "OWNER" and isinstance(c.get("body"), str) and ACCEPTED_RE.match(c["body"]):
            before = [r.round for r in history if place.get(r.cid, len(comments)) < i]
            if before:
                done.add(max(before))
    return done


def collect(pr: dict[str, Any], comments: list[Any]) -> list[dict[str, Any]]:
    """One dict per round (ascending), counted as the module text says."""
    history = findings.rounds(comments, strict=True)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    if not history:
        raise findings.FindingsError("no findings blocks in the comments (a PR with no finished review round has no round rows)")
    latest = findings.latest_findings(history)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    links = findings.deferral_links(pr, comments)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    open_now = findings.open_above_nit(latest, links)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    accepted = accepted_rounds(history, comments)
    last = max(r.round for r in history)
    out = []
    for n in sorted({r.round for r in history}):
        entries = [r for r in history if r.round == n]
        own = {f["id"]: f for e in entries for f in e.findings if findings.round_of(f["id"]) == n}  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
        status = {fid: latest[fid]["status"] for fid in own}
        primary = [e for e in entries if findings.is_primary(e, n)]  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
        own_primary = [e for e in primary if e.role not in OTHER_ROLES]  # a second reviewer that restates R ids is not the primary (#885)
        named = (own_primary or primary or entries[:1])[-1 if own_primary else 0]
        verdicts = [e.verdict for e in entries if e not in own_primary[:-1]]  # an earlier comment of the primary is superseded
        # undecided (6.2: leave empty, never guess): the last round with a finding above nit still open and no decision on it
        undecided = n == last and any(fid in open_now for fid in own)
        out.append(
            {
                "round": n,
                "date": entries[0].created_at,
                "session": named.session,
                "base": named.base,
                "head": named.head,
                "verdict": "ready_deferred" if n in accepted else next((v for v in verdicts if v in UNDER_REVIEW), verdicts[0]),
                "counts": {sev: sum(f["severity"] == sev for f in own.values()) for sev in findings.SEVERITIES},
                "disputed": None if undecided else sum(s == "disputed" for s in status.values()),
                "withdrawn": None if undecided else sum(s == "withdrawn" for s in status.values()),
                "fixed": sum(s == "fixed" for s in status.values()),
                "deferred": None if undecided else [fid for fid in own if findings.is_deferred(latest[fid], fid, links)],  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
                "links": links,
            }
        )
    return out


def rows_text(rounds: list[dict[str, Any]], number: int, batch: str) -> str:
    """The `# metrics:round` blocks, each checked with the parser that reads them back (a problem is a FindingsError)."""
    blocks = []
    for r in rounds:
        buf = io.StringIO()
        writer = csv.writer(buf, lineterminator="\n")
        writer.writerow(HEADER)
        writer.writerow(
            [
                r["date"],
                batch,
                number,
                r["round"],
                r["session"],
                r["base"],
                r["head"],
                *r["counts"].values(),
                *("" if v is None else v for v in (r["disputed"], r["withdrawn"], None if r["deferred"] is None else len(r["deferred"]))),
                r["verdict"],
            ]
        )
        blocks.append("# metrics:round\n" + buf.getvalue())
    text = "\n".join(blocks)
    _, problems = agent_metrics.build([text], ["rows"])  # type: ignore[no-untyped-call]  # justified: agent_metrics is not typed yet
    if problems:
        raise findings.FindingsError("; ".join(re.sub(r"^rows:\d+: ", "", p) for p in problems))
    return text


def table_text(rounds: list[dict[str, Any]]) -> str:
    lines = ["| Round | Range | Blocker | Major | Minor | Nit | Fixed | Deferred | Verdict |", "|---|---|---|---|---|---|---|---|---|"]
    for r in rounds:
        deferred = ", ".join(f"{fid} -> #{r['links'][fid]}" if fid in r["links"] else fid for fid in r["deferred"] or ()) or "none"
        c = r["counts"]
        lines.append(
            f"| {r['round']} | {r['base']}..{r['head']} | {c['blocker']} | {c['major']} | {c['minor']} | {c['nit']} | "
            f"{r['fixed']} | {deferred} | {r['verdict']} |"
        )
    return "\n".join(lines) + "\n"


def fetch(dest: str, run: Any, slug: str, number: int) -> None:
    """pr.json and comments.json into dest with REST calls only."""
    call = ["gh", "api", f"repos/{slug}/pulls/{number}"]
    pr_text = orch_wake._need(run, call)  # type: ignore[no-untyped-call]  # justified: orch_wake is not typed yet
    comments = findings.fetch_list(run, f"repos/{slug}/issues/{number}/comments")  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    (Path(dest) / "pr.json").write_text(pr_text, encoding="utf-8")
    (Path(dest) / "comments.json").write_text(json.dumps(comments), encoding="utf-8")


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="Print the metrics:round rows (or the review table) of a PR from its findings comments.")
    ap.add_argument("--pr", type=int)
    ap.add_argument("--offline", metavar="DIR")
    ap.add_argument("--batch", default="")
    ap.add_argument("--table", action="store_true")
    ap.add_argument("--round", type=int, metavar="K", help="rows: print only round K (the sweep prints one round per archived reviewer)")
    a = ap.parse_args(argv)
    if (a.pr is None) == (a.offline is None):
        ap.error("exactly one of --pr and --offline is required")
    try:
        if a.offline is not None:
            dest = Path(a.offline)
            if not dest.is_dir():
                ap.error(f"--offline {a.offline}: not a directory")
            text = run_on(dest, a)
        else:
            with tempfile.TemporaryDirectory(prefix="round-rows-") as tmp:
                try:
                    runner = orch_wake.make_runner()  # type: ignore[no-untyped-call]  # justified: orch_wake is not typed yet
                    fetch(tmp, runner, repo_slug.resolve(), a.pr)
                except (repo_slug.RepoSlugError, findings.FetchError) as e:
                    raise findings.FindingsError(f"FETCH FAILED: {e}") from None
                text = run_on(Path(tmp), a)
    except findings.FindingsError as e:
        print(f"PROBLEM: {e}", file=sys.stderr)
        return 1
    sys.stdout.write(text)
    return 0


def run_on(dest: Path, a: argparse.Namespace) -> str:
    pr = findings.read_json(dest, "pr.json")  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    number = pr.get("number")
    if isinstance(number, bool) or not isinstance(number, int):
        raise findings.FindingsError("pr.json: number missing or not an integer (the PR data is incomplete)")
    comments = findings.read_json(dest, "comments.json", need_list=True)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    rounds = collect(pr, comments)
    if a.table:
        return table_text(rounds)
    if a.round is not None:
        rounds = [r for r in rounds if r["round"] == a.round]
        if not rounds:
            raise findings.FindingsError(f"round {a.round}: the PR has no finished findings comment for it")
    return rows_text(rounds, number, a.batch)


if __name__ == "__main__":
    sys.exit(main())
