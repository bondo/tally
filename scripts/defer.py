#!/usr/bin/env python3
"""Defer one review finding to a follow-up issue by FOLLOW-UPS section 2 (M1-232; candidate 3 of docs/proposals/scripts-over-agents.md).

The decider (the orchestrator, or an implementer in a manual loop) applied section 2 and filed the issue by hand; a minor was once deferred
while a major was open (#781 R1-06). This applies the mechanical part and leaves the judgement to the three reasons, which it only requires:

* from the latest finding statuses (scripts/findings.py): refuses a finding that is not open, a blocker, and a minor or nit while a blocker or
  major is open or disputed on the PR (a finding named by a follow-up issue of the PR, a decision comment or the PR body list is deferred);
* sets area:* (security-rules, sync-merge, release only) and owner-ok (a major, a protected area, or a task with risk = "high");
* fills .github/ISSUE_TEMPLATE/follow-up.md, creates the issue with all labels in one call, re-reads it, and when a label is missing closes it
  and refuses (the finding stays open: fix it now, or ask the owner);
* prints the decision comment (a `decision: deferrals of #N` header line, which findings.pr_scoped reads to count the lines below it for PR N
  only, #917, then the defer line) and, when nothing above nit is left open and no commit follows the last reviewed range, the accepted: line.

Usage:
  python3 -I scripts/defer.py (--pr N | --offline DIR) --finding ID --target Mx --decider SESSION \\
      --not-small TEXT --criteria-independent TEXT --not-regression TEXT [--task ID] [--suggested-fix TEXT] [--repo OWNER/NAME]
      [--tasks FILE] [--dry-run]
  --offline DIR  saved JSON: DIR/pr.json, DIR/comments.json and DIR/issues.json (the follow-up issues; the issue calls still use gh)
  --task ID      the task of the PR (default: the id its title starts with); its risk comes from docs/tasks.toml (--tasks)
  --dry-run      decide and print; create nothing
Exit status: 0 deferred (or dry run allowed), 1 refused (`REFUSED: ...` on stderr, nothing on stdout), 2 bad usage.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import tempfile
from pathlib import Path
from typing import Any

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import findings  # noqa: E402  # justified: must follow the sys.path insert above
import orch_wake  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above
import round_rows  # noqa: E402  # justified: must follow the sys.path insert above
import tasks  # noqa: E402  # justified: must follow the sys.path insert above

PROTECTED_AREAS = ("security-rules", "sync-merge", "release")
OWNER_OK_DECISION = "owner decision 7325527346"
TARGET_RE = re.compile(r"M[0-9]+")  # M0.5 is design-only: code follow-ups never target it (FOLLOW-UPS 3)
TASK_RE = re.compile(r"(M[0-9]+(?:\.[0-9]+)*-[A-Za-z0-9.]+?):")
SOURCE_RE, FINDING_RE = re.compile(r"^\*\*Source:\*\* PR #(\d+)\b", re.M), re.compile(r"^\*\*Findings?:\*\*([^\n]*)", re.M)
FINDING_ID_RE = re.compile(rf"\b{findings.FINDING_ID_RE.pattern}\b")  # every id on the line: hand-filed issues name several (#858, #400)
ROOT = HERE.parent


class Refused(Exception):
    pass


def open_ids(history: list[findings.Round], links: dict[str, str]) -> dict[str, dict[str, Any]]:
    """Finding id -> latest record, for the findings still open above nit: open, or disputed until the reviewer withdraws it (FOLLOW-UPS 2)."""
    latest = findings.latest_findings(history)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    still: dict[str, dict[str, Any]] = findings.open_above_nit(latest, links)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    return still


def issue_links(issues: list[Any], number: Any) -> dict[str, str]:
    """Finding id -> issue, from the owner's follow-up issues whose Source is PR `number` (one closed as not planned defers nothing)."""
    keep = [
        i
        for i in issues
        if isinstance(i, dict)
        and i.get("author_association") == "OWNER"
        and i.get("state_reason") != "not_planned"
        and isinstance(i.get("body"), str)
        and (s := SOURCE_RE.search(i["body"]))
        and int(s.group(1)) == number
    ]
    return {f.group(0): str(i["number"]) for i in keep if (m := FINDING_RE.search(i["body"])) for f in FINDING_ID_RE.finditer(m.group(1))}


def decide(history: list[findings.Round], links: dict[str, str], fid: str, risk: str) -> tuple[dict[str, Any], bool]:
    """(record, owner_ok) of a finding that may be deferred by FOLLOW-UPS 2; a Refused naming the rule otherwise."""
    latest = findings.latest_findings(history)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    rec = latest.get(fid)
    if rec is None:
        raise Refused(f"{fid} is in no findings block of the PR")
    if findings.is_deferred(rec, fid, links):  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
        raise Refused(f"{fid} is already deferred" + (f" to #{links[fid]}" if fid in links else "") + ": there is nothing to defer")
    if rec["status"] != "open":
        raise Refused(f"{fid} is {rec['status']}, not open: there is nothing to defer")
    sev = rec["severity"]
    if sev == "blocker":
        raise Refused(f"{fid} is a blocker: a blocker is never deferred (FOLLOW-UPS 2)")
    if sev in ("minor", "nit"):
        blocking = sorted(i for i, f in open_ids(history, links).items() if f["severity"] in ("blocker", "major"))
        if blocking:
            raise Refused(
                f"{fid} is a {sev} and {', '.join(blocking)} (blocker or major) is still open or disputed: "
                f"a {sev} is deferred only once none is open (FOLLOW-UPS 2)"
            )
    area = rec.get("area", "general")
    return rec, sev == "major" or area in PROTECTED_AREAS or risk == "high"


def task_risk(task_id: str | None, title: str | None, tasks_file: str | Path) -> tuple[str, str]:
    tid = task_id
    if tid is None:
        m = TASK_RE.match(title or "")
        if not m:
            raise Refused(f"the PR title {title!r} does not start with a task id: pass --task ID (the risk of the task is never guessed)")
        tid = m.group(1)
    try:
        graph = tasks.parse(Path(tasks_file).read_text(encoding="utf-8"), burn_down=False)
    except (OSError, tasks.TaskFileError) as e:
        raise Refused(f"{tasks_file}: cannot read the tasks ({e})") from None
    if tid not in graph.by_id:
        raise Refused(f"task {tid} is not in {tasks_file}: pass --task ID (the risk of the task is never guessed)")
    return tid, graph.by_id[tid].risk


def labels_for(rec: dict[str, Any], owner_ok: bool, target: str) -> list[str]:
    area = rec.get("area", "general")
    out = ["follow-up", f"severity:{rec['severity']}", f"target:{target}"]
    return out + ([f"area:{area}"] if area in PROTECTED_AREAS else []) + (["owner-ok"] if owner_ok else [])


def issue_body(rec: dict[str, Any], number: Any, batch: str, why: list[str], fix: str, target: str, owner_ok: bool, decider: str) -> str:
    """The body of .github/ISSUE_TEMPLATE/follow-up.md, filled."""
    where = f"{rec['file']}:{rec['line']}" if rec.get("file") and rec.get("line") is not None else str(rec.get("file", "unknown"))
    problem = findings.one_line(f"{rec.get('title', '')}. {rec.get('detail', '')}") if rec.get("detail") else findings.one_line(rec.get("title", ""))  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    return (
        "\n".join(
            [
                f"**Finding:** {rec['id']} ({rec['severity']}, area: {rec.get('area', 'general')})",
                f"**Where:** `{where}`",
                f"**Source:** PR #{number}, review round {findings.round_of(rec['id'])}, batch {batch}",  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
                f"**Problem:** {problem}",
                f"**Why deferred:** not small: {why[0]}; acceptance criteria and tests do not depend on it: {why[1]}; not a regression of this PR: {why[2]}"
                + (f"; reviewer: {rec['recommend_reason']}" if rec.get("recommend_reason") else ""),
                f"**Suggested fix:** {fix}",
                f"**Burn down in:** {target} (the milestone's `{target}-FU` task must close this or re-defer it)",
                f"**Owner OK:** {OWNER_OK_DECISION if owner_ok else 'not required'}",
                f"**Decided by:** {decider}",
            ]
        )
        + "\n"
    )


def file_issue(run: Any, slug: str, title: str, body: str, labels: list[str]) -> int:
    """Create the issue with every label in one call, re-read it, and close it when a label is missing. Returns the issue number."""
    with tempfile.TemporaryDirectory(prefix="defer-") as tmp:
        payload = Path(tmp) / "issue.json"
        payload.write_text(json.dumps({"title": title, "body": body, "labels": labels}), encoding="utf-8")
        made = _json(run, ["gh", "api", f"repos/{slug}/issues", "-X", "POST", "--input", str(payload)])
    number = made.get("number")
    if isinstance(number, bool) or not isinstance(number, int):
        raise Refused("the created issue has no number in the answer")
    got = _json(run, ["gh", "api", f"repos/{slug}/issues/{number}"])
    have = {x.get("name") for x in got.get("labels", []) if isinstance(x, dict)}
    missing = [n for n in labels if n not in have]
    if missing:
        close = run(["gh", "api", f"repos/{slug}/issues/{number}", "-X", "PATCH", "-f", "state=closed", "-f", "state_reason=not_planned"])
        shut = "closed it" if close.returncode == 0 else f"and CLOSING IT FAILED ({(close.stderr or '').strip()[:100]}): close #{number} by hand"
        raise Refused(f"issue #{number} lacks the label(s) {', '.join(missing)}; {shut}. The finding stays open: fix it now, or ask the owner")
    return number


def _json(run: Any, argv: list[str]) -> dict[str, Any]:
    try:
        text = orch_wake._need(run, argv)  # type: ignore[no-untyped-call]  # justified: orch_wake is not typed yet
        data = json.loads(text)
    except (findings.FetchError, json.JSONDecodeError) as e:
        raise Refused(f"{' '.join(argv[:4])}: {e}") from None
    if not isinstance(data, dict):
        raise Refused(f"{' '.join(argv[:4])}: the answer is not an object")
    return data


def accepted_line(history: list[findings.Round], links: dict[str, str], fid: str, pr: dict[str, Any], issue: int | str) -> str:
    """The accepted: line, or a one-line reason there is none (FOLLOW-UPS 4 step 3)."""
    latest = findings.latest_findings(history)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    still = sorted(i for i, f in open_ids(history, links).items() if i != fid and f["severity"] != "nit")
    if still:
        return f"not accepted yet: {', '.join(still)} above nit still open"
    last_head = max(history, key=lambda r: r.round).head
    head = (pr.get("head") or {}).get("sha", "")
    if not last_head or not isinstance(head, str) or not head.startswith(last_head):
        return "not accepted yet: a commit follows the reviewed range (or the PR head is unknown): the next round runs as usual"
    nums = {
        i: links.get(i) or (issue if i == fid else None)
        for i, f in latest.items()
        if f["severity"] != "nit" and (i == fid or findings.is_deferred(f, i, links))  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    }
    if not nums or None in nums.values():
        unknown = ", ".join(sorted(i for i, n in nums.items() if n is None))
        return f"not accepted yet: no follow-up issue names {unknown}" if unknown else "no accepted line: nothing above nit was deferred"
    above = sorted(nums.values(), key=lambda n: int(str(n)) if str(n).isdigit() else 10**9)
    return "accepted: all findings above nit deferred (" + ", ".join(f"#{n}" for n in above) + ")"


def main(argv: list[str] | None = None, run: Any = None) -> int:
    ap = argparse.ArgumentParser(description="Defer a review finding to a follow-up issue by FOLLOW-UPS section 2.")
    ap.add_argument("--pr", type=int)
    ap.add_argument("--offline", metavar="DIR")
    ap.add_argument("--finding", required=True)
    ap.add_argument("--target", required=True, help="the milestone whose burn-down clears it, e.g. M1")
    ap.add_argument("--decider", required=True, help="the deciding session id")
    ap.add_argument("--not-small", required=True, help="why the fix is not small (more than about 30 lines, or outside the PR's scope)")
    ap.add_argument("--criteria-independent", required=True, help="why the PR's acceptance criteria and tests do not depend on the fix")
    ap.add_argument("--not-regression", required=True, help="why the finding is not a regression this PR introduced")
    ap.add_argument("--task")
    ap.add_argument("--tasks", default=str(ROOT / "docs" / "tasks.toml"))
    ap.add_argument("--suggested-fix", default="As the finding's detail says; the reviewer's recommendation is in the findings comment.")
    ap.add_argument("--repo")
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args(argv)
    if (a.pr is None) == (a.offline is None):
        ap.error("exactly one of --pr and --offline is required")
    run = run or orch_wake.make_runner()  # type: ignore[no-untyped-call]  # justified: orch_wake is not typed yet
    try:
        with tempfile.TemporaryDirectory(prefix="defer-read-") as tmp:
            dest = Path(a.offline) if a.offline is not None else Path(tmp)
            if a.offline is not None and not dest.is_dir():
                ap.error(f"--offline {a.offline}: not a directory")
            slug = a.repo or repo_slug.resolve()
            if a.offline is None:
                round_rows.fetch(tmp, run, slug, a.pr)
                issues = findings.fetch_list(run, f"repos/{slug}/issues?labels=follow-up&state=all")  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
                (dest / "issues.json").write_text(json.dumps(issues), encoding="utf-8")
            return _run(a, dest, slug, run)
    except (Refused, findings.FindingsError, repo_slug.RepoSlugError, findings.FetchError) as e:
        print(f"REFUSED: {e}", file=sys.stderr)
        return 1


def _run(a: argparse.Namespace, dest: Path, slug: str, run: Any) -> int:
    pr = findings.read_json(dest, "pr.json")  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    comments = findings.read_json(dest, "comments.json", need_list=True)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    history = findings.rounds(comments, strict=True)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    if not history:
        raise Refused("no findings blocks in the comments")
    number = pr.get("number")
    links = {**findings.deferral_links(pr, comments), **issue_links(findings.read_json(dest, "issues.json", need_list=True), number)}  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    reasons = [("--not-small", a.not_small), ("--criteria-independent", a.criteria_independent), ("--not-regression", a.not_regression)]
    for flag, text in reasons:
        if not text.strip():
            raise Refused(f"{flag} is blank: the judgement is in the three reasons, and the script requires them")
    if not TARGET_RE.fullmatch(a.target):
        raise Refused(f"--target {a.target!r} is not a milestone like M1 (M0.5 is design-only; the burn-down task is not a target)")
    if not findings.SESSION_RE.fullmatch(a.decider):
        raise Refused(f"--decider {a.decider!r} is not a session id")
    task, risk = task_risk(a.task, pr.get("title"), a.tasks)
    rec, owner_ok = decide(history, links, a.finding, risk)
    labels = labels_for(rec, owner_ok, a.target)
    body = issue_body(rec, number, task, [findings.one_line(t) for _, t in reasons], findings.one_line(a.suggested_fix), a.target, owner_ok, a.decider)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    title = f"Follow-up from PR #{number}: {findings.one_line(rec.get('title', a.finding))}"  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    issue = "?" if a.dry_run else file_issue(run, slug, title, body, labels)
    out = [
        f"decision: deferrals of #{number}",  # the header findings.pr_scoped reads: the line below counts for this PR only (#917, R1-03 of #1103)
        f"decision: defer {a.finding} -> #{issue}, owner-ok label: {'yes' if owner_ok else 'no'}",
        accepted_line(history, links, a.finding, pr, issue),
    ]
    if a.dry_run:
        out = ["dry run: nothing was filed", f"title: {title}", f"labels: {', '.join(labels)}", body, *out]
    sys.stdout.write("\n".join(out) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
