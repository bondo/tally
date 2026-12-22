#!/usr/bin/env python3
"""The approver's mechanical facts as PASS/FAIL lines, and the record line with a checked session id (M1-233; candidate 4 of
docs/proposals/scripts-over-agents.md). It reads and prints; it never merges, posts or edits anything.

`big-pr` with its owner record lets the size pass in either mode (7710221310); a compile stub in the failing-test commit counts as
test-first (7688187519 item 1);
a deferral matches only a follow-up whose `**Source:** PR #N` line names this PR (M1-247).

Per PR (agents/prompts/approver.md): item 1 head, item 3 size and test-first order, item 5 required checks, item 6
a `veto #N` comment (its first line) on both state issues, and the shape facts of item 4 (the last round: its kind, its range, whether it covers the
head, findings above nit still open; each deferral: its issue, labels and `decision` comment). Items 2 (scope) and 4 (the quality of the
last round) stay with the approver: INFO lines are facts to read, not verdicts, and PASS on every line is not an approval.

Head and checks are merge_ready.py's own functions (imported, not copied). The size is counted with the CI diff guard's
pathspec (SIZE_EXCLUDES is pr_size.EXCLUDES, which guards.sh runs), over the PR files API (additions + deletions).

--low-risk (owner decision 7680868799 item 1, #884): the orchestrator's own record. Items 2 and 4 become PASS/FAIL facts too: every owner-only path is
low-risk and passes general's content checks, no risk:high or area label, the last round covers the head with nothing above nit open, goldens have
their label and note, and each new task row is named by a round (an existing row may only flip an agent task todo to done).
A FAIL or exit 2 sends the PR to the approver.

Usage:
  python3 -I scripts/approve_facts.py --pr N --sha S [--pr M --sha T ...] [--state-issue N] [--low-risk] [--record SESSION_ID]
  --state-issue N  the current state issue named in the spawn message (default: merge_ready.py's pointer; both pointers are always searched)
  --record ID      also print `batch approval: #N@sha, ... (approver session ID)` listing the PRs with no FAIL. ID must be `session_<x>` and, when
                   CLAUDE_CODE_REMOTE_SESSION_ID is `cse_<x>`, the same <x> (the session's own id, never the implementer's); else nothing is printed.
                   --low-risk: `(orchestrator session ID, low-risk approval, 7680868799, approve_facts.py PASS)`, the low-risk form merge_ready accepts.
Exit status: 0 no FAIL, 1 a FAIL line, 2 bad usage, a bad record id or an API problem (`PROBLEM: ...` on stderr).
"""

from __future__ import annotations

import argparse
import base64
import fnmatch
import os
import re
import sys
import tomllib
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Any, TextIO

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import defer  # noqa: E402  # justified: must follow the sys.path insert above
import findings  # noqa: E402  # justified: must follow the sys.path insert above
import gh_pages  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import pr_size  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above

SIZE_LIMIT = 500  # counted lines; the plan is about 400 and a PR above 500 is split before its first review round (REVIEW.md, implementer prompt)
SIZE_EXCLUDES = pr_size.EXCLUDES  # one pathspec: scripts/pr_size.py, which guards.sh runs (M1-237)
WIRING = ("scripts/verify.sh", ".github/workflows/")  # the failing test's wiring may sit in the test commit
TEST_SUFFIXES = ("Test.kt", "Tests.kt", "_test.py", "_test.go", ".test.ts", ".test.js")
TEST_DIRS = {"test", "tests", "androidTest"}
SESSION_RE = re.compile(r"session_[A-Za-z0-9]+")
PROTECTED = ("security-rules", "sync-merge", "release")  # FOLLOW-UPS 2: such a deferral carries `owner-ok` and `area:<area>`, a major one `owner-ok`
WORKERS = 8  # concurrent commit lookups of one PR
LOW_RISK_NOTE = "orchestrator session {}, low-risk approval, 7680868799, approve_facts.py PASS"


Fact = tuple[str, str, str, str]  # (item, label, PASS|FAIL|INFO, text)


class RecordError(Exception):
    pass


def all_pages(api: Any, path: str, expected: int | None = None) -> list[Any]:
    """Every item of a list endpoint through the shared page loop; `expected` is the API's own count (M1-253), a mismatch a PageError."""
    return gh_pages.fetch(api._gh, path, expected=expected)  # noqa: SLF001  # justified: the one raw gh call GhApi offers


def excluded(path: str) -> bool:
    return any(fnmatch.fnmatchcase(path, p) if "*" in p else path == p or path.startswith(p + "/") for p in SIZE_EXCLUDES)


def counted_lines(files: list[dict[str, Any]]) -> int:
    gone = pr_size.whole_deletions([(f.get("status") == "removed", f["filename"]) for f in files])  # as pr_size.count leaves them out (M2-144)
    return sum(f.get("additions", 0) + f.get("deletions", 0) for f in files if not excluded(f["filename"]) and f["filename"] not in gone)


def kind_of(path: str) -> str:
    name, parts = path.rsplit("/", 1)[-1], path.split("/")[:-1]
    if name.startswith("test_") or name.endswith(TEST_SUFFIXES) or TEST_DIRS & set(parts):
        return "test"
    if path.startswith(("docs/", "handoff/")) or name.endswith(".md") or path == "docs/tasks.toml" or path.startswith(WIRING):
        return "doc"  # docs and the wiring of a test are neither the test nor the code
    return "code"


def task_rows(api: Any, repo: str, base: str, sha: str) -> tuple[list[str], list[str]]:
    """(new ids, problems): docs/tasks.toml at the merge base and the head, read as merge_ready.tasks_problems reads them; an existing row may only
    change its pr line and flip an agent task from todo to done (R1-02 of #894)."""
    try:
        a, b = (
            {
                t["id"]: t
                for t in tomllib.loads(base64.b64decode(api.get(f"repos/{repo}/contents/docs/tasks.toml?ref={ref}")["content"]).decode()).get("task", [])
            }
            for ref in (base, sha)
        )
    except (merge_ready.ApiError, KeyError, ValueError, TypeError) as e:
        return [], [f"docs/tasks.toml unreadable at the merge base or the head ({type(e).__name__})"]

    def edited(i: str) -> bool:
        x, y = a[i], b.get(i)
        keep = ("status", "pr")
        return (
            y is None
            or {k: v for k, v in x.items() if k not in keep} != {k: v for k, v in y.items() if k not in keep}
            or x != y
            and (x.get("assignee") == "owner" or x.get("status") != y.get("status") and (x.get("status"), y.get("status")) != ("todo", "done"))
        )

    bad = [i for i in a if edited(i)]
    return sorted(b.keys() - a.keys()), [f"changes existing rows beyond a todo-to-done flip of an agent task: {', '.join(bad)}"] if bad else []


def low_risk_facts(
    api: Any, repo: str, pr: dict[str, Any], n: int, sha: str, files: list[dict[str, Any]], comments: list[Any], state_comments: list[Any]
) -> list[Fact]:
    """Item 2 as facts for the orchestrator's own record (7680868799): scope and labels (merge_ready.low_risk_scope), goldens and task rows."""
    labels = {x.get("name") for x in pr.get("labels") or []}
    wide = [p for p in merge_ready.low_risk_scope(files, labels) if not p.startswith("labelled")]  # type: ignore[no-untyped-call]  # justified: merge_ready is not typed yet
    try:
        wide += merge_ready.general_content_problems(api, repo, pr["base"]["ref"], sha, files)  # type: ignore[no-untyped-call]  # justified: merge_ready is not typed yet
    except merge_ready.ApiError as e:
        wide.append(f"general's content checks unreadable: {e}")
    bad = merge_ready.low_risk_scope((), labels)  # type: ignore[no-untyped-call]  # justified: merge_ready is not typed yet
    out = [
        (
            "2",
            "low-risk scope",
            "FAIL" if wide else "PASS",
            f"{wide[0]} (the approver's)"
            if wide
            else "every owner-only path is app code, core/testing, a doc that is not a process file, docs/tasks.toml or a golden",
        )
    ]
    out.append(("2", "low-risk labels", "FAIL" if bad else "PASS", f"{bad[0]} (the approver's)" if bad else "no risk:high or area label"))
    goldens = [f["filename"] for f in files if f["filename"].startswith(merge_ready.GOLDENS)]
    notes = [
        c.get("id")
        for c in state_comments
        if c.get("author_association") == "OWNER"
        and "golden-update" in (b := c.get("body") or "")
        and re.search(rf"#{n}\b", b)
        and sha[:7] in b
        and re.search(r"\bround\s*\d+|\bR\d+\b", b, re.I)
    ]
    why = ([] if "golden-update" in labels else ["no `golden-update` label"]) + ([] if notes else [f"no golden-update note names #{n} at {sha[:7]}"])
    out.append(
        (
            "2",
            "goldens",
            "FAIL" if goldens and why else "PASS",
            "; ".join(why) if goldens and why else f"{len(goldens)} goldens, label and note {notes[0]}" if goldens else "no golden changed",
        )
    )
    if not any(f["filename"] == "docs/tasks.toml" for f in files):
        return out + [("2", "task rows", "PASS", "docs/tasks.toml unchanged")]
    try:
        new, edits = task_rows(api, repo, api.get(f"repos/{repo}/compare/{pr['base']['ref']}...{sha}")["merge_base_commit"]["sha"], sha)
    except (merge_ready.ApiError, KeyError, TypeError) as e:
        new, edits = [], [f"the merge base is unreadable ({type(e).__name__})"]
    rounds = [c.get("body") or "" for c in comments if c.get("author_association") == "OWNER" and '"reviewed_range"' in (c.get("body") or "")]
    unnamed = [i for i in new if not any(re.search(rf"(?<![\w.-]){re.escape(i)}(?!\w|\.\d)", b) for b in rounds)]
    why = edits + ([f"new rows no review round names: {', '.join(unnamed)}"] if unnamed else [])
    out.append(("2", "task rows", "FAIL" if why else "PASS", "; ".join(why) or f"new rows named by a review round: {', '.join(new) or 'none'}"))
    return out


def test_first(api: Any, repo: str, commits: list[dict[str, Any]], files: list[dict[str, Any]]) -> tuple[str, str]:
    """(status, text): the first commit that changes code comes after a commit that changes a test (update-branch merges skipped). Owner decision
    7688187519 item 1 on #910: a failing-test commit may also add a compile stub, so a commit that changes tests and code counts when a later commit
    changes code again (the real code follows); a code-only commit, or a test-and-code commit with no later code commit, still fails."""
    if not any(kind_of(f["filename"]) == "code" for f in files):
        return "PASS", "no code file in the PR"
    own = [c for c in commits if len(c.get("parents", [])) <= 1]
    with ThreadPoolExecutor(max_workers=min(WORKERS, len(own) or 1)) as pool:  # #1021: one GET per commit, side by side, in commit order
        names = list(pool.map(lambda c: [f["filename"] for f in api.get(f"repos/{repo}/commits/{c['sha']}").get("files", [])], own))
    kinds = [{kind_of(n) for n in ns} for ns in names]
    seen_test = False
    for i, c in enumerate(own):
        if "code" in kinds[i]:
            code = next(n for n in names[i] if kind_of(n) == "code")
            if seen_test:
                return "PASS", f"a test commit comes before the first code commit {c['sha'][:7]}"
            if "test" in kinds[i] and any("code" in k for k in kinds[i + 1 :]):
                return "PASS", (
                    f"commit {c['sha'][:7]} changes tests and a compile stub ({code}); the real code follows in a later commit "
                    "(7688187519 item 1: read it as a stub)"
                )
            return "FAIL", f"commit {c['sha'][:7]} changes code ({code}) with no earlier commit that changes a test"
        seen_test = seen_test or "test" in kinds[i]
    return "FAIL", "no commit changes code or tests the files list shows"


def veto_facts(api: Any, repo: str, n: int, state_issue: int | None, cache: dict[int, list[Any]] | None = None) -> tuple[str, str, list[Any]]:
    """(status, text, comments of each searched issue). `cache` (a dict kept for the run, #1021) holds each state issue's comments once read."""
    cache = {} if cache is None else cache
    try:
        issues = set(merge_ready.state_issues()) | ({state_issue} if state_issue else set())  # type: ignore[no-untyped-call]  # justified: merge_ready is not typed yet
    except ValueError as e:
        return "FAIL", str(e), []
    pattern, hits, texts = re.compile(r"[\W_]*veto\W*((?:#\d+(?:\s*(?:,|and|&)\s*)?)+)", re.I), [], []  # a veto comment: first line `veto #A, #B`
    for issue in sorted(issues, reverse=True):
        if issue not in cache:
            cache[issue] = all_pages(api, f"repos/{repo}/issues/{issue}/comments", api.get(f"repos/{repo}/issues/{issue}")["comments"])
        for c in cache[issue]:
            texts.append(c)
            if (m := pattern.match(((c.get("body") or "").strip() + "\n").splitlines()[0])) and str(n) in re.findall(r"#(\d+)", m.group(1)):
                hits.append(f"#{issue} comment {c.get('id')}")
    where = ", ".join(f"#{i}" for i in sorted(issues, reverse=True))
    return ("FAIL", f"veto #{n} at {', '.join(hits)}", texts) if hits else ("PASS", f"no veto #{n} on {where}", texts)


def own_links(api: Any, repo: str, n: int, pr: dict[str, Any], owner_comments: list[Any]) -> dict[str, str]:
    """findings.deferral_links, keeping only follow-ups whose `**Source:** PR #n` line names this PR (the follow-up template, defer.SOURCE_RE):
    finding ids repeat across PRs (R1-02 of #919 matched #908, which is PR #904's R1-02). The pairs are filtered before the last one per id wins
    (R1-02 of #929). An unreadable issue stays linked, so deferral_facts reports it. A decision comment's `deferrals of #N` header for another
    PR drops its lines before that (#917: the state issue's `deferrals of #894` lines matched #913's R1-01)."""
    seen: dict[str, bool] = {}

    def names_this_pr(_fid: str, issue: str) -> bool:
        if issue not in seen:
            try:
                m = defer.SOURCE_RE.search(api.get(f"repos/{repo}/issues/{issue}").get("body") or "")
                seen[issue] = m is not None and int(m.group(1)) == n
            except merge_ready.ApiError:
                seen[issue] = True
        return seen[issue]

    return findings.deferral_links(pr, owner_comments, names_this_pr, number=n)  # type: ignore[no-untyped-call, no-any-return]  # justified: findings is not typed yet


def deferral_facts(api: Any, repo: str, n: int, pr: dict[str, Any], history: list[Any], owner_comments: list[Any], links: dict[str, str]) -> list[Fact]:
    latest = findings.latest_findings(history)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    out: list[Fact] = []
    for fid in sorted(latest):
        if not findings.is_deferred(latest[fid], fid, links):  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
            continue
        label, sev, area = f"deferral {fid}", latest[fid].get("severity"), str(latest[fid].get("area") or "").lower()
        if sev == "blocker":
            out.append(("4", label, "FAIL", "a blocker is never deferred (FOLLOW-UPS 2)"))
            continue
        if fid not in links:
            out.append(
                (
                    "4",
                    label,
                    "FAIL",
                    f"deferred but no follow-up issue that names PR #{n} is linked (PR body list or decision comment; its Source line says `PR #{n}`)",
                )
            )
            continue
        issue = links[fid]
        decision = [
            c.get("id")
            for c in owner_comments
            if re.search(r"\bdecision\b", c.get("body") or "", re.I)
            and any(m.group(1) == fid and m.group(2) == issue for m in findings.DEFER_RE.finditer(c["body"]))
        ]
        try:
            names = [x["name"] for x in api.get(f"repos/{repo}/issues/{issue}").get("labels", [])]
        except merge_ready.ApiError as e:
            out.append(("4", label, "FAIL", f"issue #{issue}: {e}"))
            continue
        needed = ["follow-up", f"severity:{sev}", "target:"] + (["owner-ok", f"area:{area}"] if area in PROTECTED else ["owner-ok"] if sev == "major" else [])
        missing = [n for n in needed if not any(x == n or n.endswith(":") and x.startswith(n) for x in names)]
        why = ([f"issue #{issue} lacks label {', '.join(missing)}"] if missing else []) + ([] if decision else ["no `decision` comment names it"])
        out.append(("4", label, "FAIL" if why else "PASS", "; ".join(why) or f"-> #{issue}, labels {', '.join(names)}, decision comment {decision[0]}"))
    return out


def round_facts(
    api: Any, repo: str, n: int, pr: dict[str, Any], sha: str, comments: list[Any], state_comments: list[Any], low_risk: bool = False
) -> list[Fact]:
    owner_comments = [c for c in comments + state_comments if isinstance(c, dict) and c.get("author_association") == "OWNER"]
    try:
        history = findings.rounds(comments, strict=True)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    except findings.FindingsError as e:
        return [("4", "round", "FAIL", f"a findings block is malformed: {e}")]
    if not history:
        return [("4", "round", "FAIL" if low_risk else "INFO", "no finished findings round in the PR comments")]
    in_last = [r for r in history if r.round == history[-1].round]
    # head coverage is the primary reviewer's (7680868799, #937 M2)
    primary = [r for r in in_last if findings.is_primary(r, r.round)]  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    primary = primary or [r for r in in_last if r.role == "design-reviewer"]  # a design PR's delta round has no R id of its own (#246)
    if not primary:
        roles = ", ".join(sorted({r.role for r in in_last}))
        return [("4", "round", "FAIL" if low_risk else "INFO", f"round {in_last[-1].round} has no primary reviewer comment (only {roles})")]
    last = primary[-1]
    try:
        merge_base = api.get(f"repos/{repo}/compare/{pr['base']['ref']}...{sha}")["merge_base_commit"]["sha"]
        kind = "whole-diff" if merge_base.startswith(last.base or "-") else "delta"
    except (merge_ready.ApiError, KeyError, TypeError):
        kind = "kind unknown (merge base unreadable)"
    covers = "covers head" if sha.startswith(last.head or "-") else f"does not cover head (reviewed up to {last.head})"
    latest, links = findings.latest_findings(history), own_links(api, repo, n, pr, owner_comments)  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    above = sorted(findings.open_above_nit(latest, links))  # type: ignore[no-untyped-call]  # justified: findings is not typed yet
    text = f"last round {last.round} ({kind}), range {last.base}..{last.head}, {covers}; verdict {last.verdict}; open above nit: {', '.join(above) or 'none'}"
    ok = sha.startswith(last.head or "-") and not above and not kind.startswith("kind unknown")  # 7680868799: reviewed through the head
    return [("4", "round", ("PASS" if ok else "FAIL") if low_risk else "INFO", text)] + deferral_facts(api, repo, n, pr, history, owner_comments, links)


def facts(api: Any, repo: str, n: int, sha: str, state_issue: int | None, low_risk: bool = False, cache: dict[int, list[Any]] | None = None) -> list[Fact]:
    """[(item, label, PASS|FAIL|INFO, text)] for PR n at the head sha the approver (or, with low_risk, the orchestrator) was given."""
    pr = api.get(f"repos/{repo}/pulls/{n}")
    head = pr["head"]["sha"]
    moved = f", not the {sha[:7]} you were given: a later commit needs a new approval"
    out = [("1", "head", "PASS" if head == sha else "FAIL", f"head is {head[:7]}" + ("" if head == sha else moved))]
    commits = all_pages(api, f"repos/{repo}/pulls/{n}/commits", pr["commits"])
    files = all_pages(api, f"repos/{repo}/pulls/{n}/files", pr["changed_files"])
    veto, veto_text, state_comments = veto_facts(api, repo, n, state_issue, cache)
    count = counted_lines(files)
    big = any(x.get("name") == "big-pr" for x in pr.get("labels") or []) and any(  # the label and its record (§1.1), read by the approver too (7710221310)
        c.get("author_association") == "OWNER" and "big-pr" in (b := c.get("body") or "") and re.search(rf"#{n}\b", b) for c in state_comments
    )
    out.append(
        (
            "3",
            "size",
            "FAIL" if count > SIZE_LIMIT and not big else "PASS",
            f"{count} counted lines (the CI guard's pathspec; limit {SIZE_LIMIT}, plan 400"
            f"{', above it with the `big-pr` label and record' if count > SIZE_LIMIT and big else ''})",
        )
    )
    status, text = test_first(api, repo, commits, files)
    out.append(("3", "test-first", status, text))
    try:
        problems = merge_ready.check_problems(api, repo, pr["base"]["ref"], sha)  # type: ignore[no-untyped-call]  # justified: merge_ready is not typed yet
    except merge_ready.ApiError as e:
        problems = [f"checks of {sha[:7]} unreadable: {e}"]
    out.append(("5", "checks", "FAIL" if problems else "PASS", "; ".join(problems) or "every required check succeeded on the head"))
    out.append(("6", "veto", veto, veto_text))
    comments = all_pages(api, f"repos/{repo}/issues/{n}/comments", pr["comments"])
    rounds = round_facts(api, repo, n, pr, sha, comments, state_comments, low_risk)
    return out + (low_risk_facts(api, repo, pr, n, sha, files, comments, state_comments) if low_risk else []) + rounds


def record_line(entries: list[tuple[int, str]], session: str | None, env_session: str | None, low_risk: bool = False) -> str:
    """`batch approval: #N@sha, ... (approver session ID)`; the id must be session_<x> and, with a cse_<x> environment id, the same x."""
    if not entries:
        raise RecordError("no PR without a FAIL line: no record line")
    if not SESSION_RE.fullmatch(session or ""):
        raise RecordError(f"{session!r} is not a session id of the form session_<x> (the approver's own, not the implementer's)")
    own = re.fullmatch(r"cse_([A-Za-z0-9]+)", env_session or "")
    if own and session != f"session_{own.group(1)}":
        raise RecordError(f"{session} is not this session (CLAUDE_CODE_REMOTE_SESSION_ID says session_{own.group(1)}): a record naming another session is void")
    note = LOW_RISK_NOTE.format(session) if low_risk else f"approver session {session}"
    return f"batch approval: {', '.join(f'#{n}@{sha}' for n, sha in entries)} ({note})"


def main(
    argv: list[str] | None = None,
    api: Any = None,
    repo: str | None = None,
    env_session: str | None = None,
    out: TextIO | None = None,
    err: TextIO | None = None,
) -> int:
    out, err = out or sys.stdout, err or sys.stderr
    ap = argparse.ArgumentParser(description="the approver's mechanical facts")
    ap.add_argument("--pr", type=int, action="append", default=[])
    ap.add_argument("--sha", action="append", default=[])
    ap.add_argument("--state-issue", type=int)
    ap.add_argument("--record", metavar="SESSION_ID")
    ap.add_argument("--low-risk", action="store_true", help="the orchestrator's own record (owner decision 7680868799)")
    a = ap.parse_args(argv)
    if not a.pr or len(a.pr) != len(a.sha) or not all(re.fullmatch(r"[0-9a-f]{40}", s) for s in a.sha):
        ap.error("give each --pr N its --sha S (the full 40-character head SHA)")
    env = os.environ.get("CLAUDE_CODE_REMOTE_SESSION_ID") if env_session is None else env_session
    try:
        record_line([(1, "0" * 40)], a.record, env) if a.record is not None else None  # the id is checked before any API call
    except RecordError as e:
        print(f"PROBLEM: {e}", file=err)
        return 2
    try:
        api, repo = api or merge_ready.GhApi(), repo or repo_slug.resolve()
        cache: dict[int, list[Any]] = {}  # the state issues' comments, read once for the whole run (#1021)
        results = [(n, sha, facts(api, repo, n, sha, a.state_issue, a.low_risk, cache)) for n, sha in zip(a.pr, a.sha, strict=True)]
    except (merge_ready.ApiError, gh_pages.PageError, findings.FetchError, KeyError, ValueError) as e:
        print(f"PROBLEM: {type(e).__name__}: {e}", file=err)
        return 2
    for n, sha, fs in results:
        print(f"PR #{n} @ {sha}", file=out)
        for item, label, status, text in fs:
            print(f"  {item} {label}: {status} {text}", file=out)
    clean = [(n, sha) for n, sha, fs in results if not any(f[2] == "FAIL" for f in fs)]
    if a.record is not None and clean:
        print(record_line(clean, a.record, env, a.low_risk), file=out)
        print(
            "(every low-risk fact passed: this line is the record's first line, 7680868799)"
            if a.low_risk
            else "(mechanical facts only: items 2 and 4 are yours to read before you post it)",
            file=out,
        )
    return 0 if len(clean) == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
