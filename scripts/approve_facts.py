#!/usr/bin/env python3
"""The approver's mechanical facts as PASS/FAIL lines, and the record line with a checked session id (M1-233; candidate 4 of
docs/proposals/scripts-over-agents.md). It reads and prints; it never merges, posts or edits anything.

Per PR (agents/prompts/approver.md): item 1 head, item 3 size and test-first order, item 5 required checks, item 6 closing keywords, item 7
a `veto #N` comment (its first line) on both state issues, and the shape facts of item 4 (the last round: its kind, its range, whether it covers the
head, findings above nit still open; each deferral: its issue, labels and `decision` comment). Items 2 (scope) and 4 (the quality of the
last round) stay with the approver: INFO lines are facts to read, not verdicts, and PASS on every line is not an approval.

Head, checks and closing keywords are merge_ready.py's own functions (imported, not copied). The size is counted with the CI diff guard's
pathspec (SIZE_EXCLUDES; a test compares it with scripts/guards.sh), over the PR files API (additions + deletions).

--low-risk (owner decision 7680868799 item 1, #884): the orchestrator's own record. Items 2 and 4 become PASS/FAIL facts too: every owner-only path is
low-risk (low_risk_path), no `risk:high` or security-rules, sync-merge or release label, the last round covers the head with nothing open above nit,
changed goldens carry the `golden-update` label and a state-issue note naming the PR and head, and each new `docs/tasks.toml` row is named in a review
round's comment (an edit of an existing row fails). Any FAIL or exit 2 sends the PR to the approver (item 2). A `big-pr` label lets the size pass.

Usage:
  python3 -I scripts/approve_facts.py --pr N --sha S [--pr M --sha T ...] [--state-issue N] [--low-risk] [--record SESSION_ID]
  --state-issue N  the current state issue named in the spawn message (default: merge_ready.py's pointer; both pointers are always searched)
  --record ID      also print `batch approval: #N@sha, ... (approver session ID)` listing the PRs with no FAIL. ID must be `session_<x>` and, when
                   CLAUDE_CODE_REMOTE_SESSION_ID is `cse_<x>`, the same <x> (the session's own id, never the implementer's); else nothing is printed.
                   With --low-risk the note is `(orchestrator session ID, low-risk approval, 7680868799, approve_facts.py PASS)`, the one low-risk
                   form merge_ready.py accepts.
Exit status: 0 no FAIL, 1 a FAIL line, 2 bad usage, a bad record id or an API problem (`PROBLEM: ...` on stderr).
"""

from __future__ import annotations

import argparse
import fnmatch
import os
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import findings  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above

SIZE_LIMIT = 500  # counted lines; the plan is about 400 and a PR above 500 is split before its first review round (REVIEW.md, implementer prompt)
SIZE_EXCLUDES = ("*.lock", "gradle/wrapper", "gradlew", "gradlew.bat", "gradle/verification-metadata.xml", "*package-lock.json", "*.png", "*.jar")
WIRING = ("scripts/verify.sh", ".github/workflows/")  # the failing test's wiring may sit in the test commit
TEST_SUFFIXES = ("Test.kt", "Tests.kt", "_test.py", "_test.go", ".test.ts", ".test.js")
TEST_DIRS = {"test", "tests", "androidTest"}
SESSION_RE = re.compile(r"session_[A-Za-z0-9]+")
ABOVE_NIT = ("blocker", "major", "minor")
PROTECTED = ("security-rules", "sync-merge", "release")  # FOLLOW-UPS 2: such a deferral carries `owner-ok` and `area:<area>`, a major one `owner-ok`
# 7680868799 item 1: app code, core/testing, docs, docs/tasks.toml and goldens; low_risk_path then drops gates, Kotest config and the owner-only docs
LOW_RISK_RE = re.compile(r"docs/.+|core/testing/src/.+\.kt|app/src/test/screenshots/[^/]+\.png|(?:app|core/[a-z][a-z0-9_-]*)/src/(?:main|test|androidTest)/kotlin/.+\.kt")
GOLDENS = "app/src/test/screenshots/"
NOT_LOW_RISK_LABELS = {"risk:high"} | {f"area:{a}" for a in PROTECTED}
LOW_RISK_NOTE = "orchestrator session {}, low-risk approval, 7680868799, approve_facts.py PASS"
TASK_KEEP_RE = re.compile(r"(?:status|pr)\s*=.*|\[\[task\]\]|")  # changed lines that edit no row's content


class RecordError(Exception):
    pass


def excluded(path):
    return any(fnmatch.fnmatchcase(path, p) if "*" in p else path == p or path.startswith(p + "/") for p in SIZE_EXCLUDES)


def counted_lines(files):
    return sum(f.get("additions", 0) + f.get("deletions", 0) for f in files if not excluded(f["filename"]))


def kind_of(path):
    name, parts = path.rsplit("/", 1)[-1], path.split("/")[:-1]
    if name.startswith("test_") or name.endswith(TEST_SUFFIXES) or TEST_DIRS & set(parts):
        return "test"
    if path.startswith(("docs/", "handoff/")) or name.endswith(".md") or path == "docs/tasks.toml" or path.startswith(WIRING):
        return "doc"  # docs and the wiring of a test are neither the test nor the code
    return "code"


def low_risk_path(name):
    """Whether an owner-only path may sit under the orchestrator's own record (7680868799 item 1). Fail-closed: besides scripts, build, CI and process
    files, gate tests, Kotest config, merge_ready.py's owner-only docs (process and gate docs, docs/reviews/) and privacy, product and design docs
    (docs/DECISIONS.md RA1) are not."""
    n = name.casefold()
    if ".." in name.split("/") or not LOW_RISK_RE.fullmatch(name) or n.rsplit("/", 1)[-1] in merge_ready.OWNER_ONLY_BASENAMES:
        return False
    gate = n.replace(f"/{merge_ready.ROOT}/testing/", "/") if n.startswith("core/testing/") else n  # core/testing is listed; its gate tests are not
    return not (merge_ready.GENERAL_GATE_RE.search(gate) or n in merge_ready.OWNER_ONLY_FILES or n.startswith(merge_ready.OWNER_ONLY_PREFIXES))


def task_rows(patch):
    """(ids of added rows, other changed lines) of a docs/tasks.toml patch: a `+id = "X"` line adds row X (ids are never reused or moved) and the
    `+` lines right after it are that row; any other changed line but a status or pr line, a blank or `[[task]]` edits an existing row."""
    new, edits, in_row = [], [], False
    for ln in patch.splitlines():
        if not ln or ln[0] not in "+-":
            in_row = False
            continue
        body = ln[1:].strip()
        if ln[0] == "+" and (m := re.fullmatch(r'id\s*=\s*"([^"]+)"', body)):
            new.append(m.group(1))
            in_row = True
        elif not (ln[0] == "+" and in_row and body != "[[task]]"):  # the next `[[task]]` ends the new row
            in_row = False
            edits += [] if TASK_KEEP_RE.fullmatch(body) else [body]
    return new, edits


def low_risk_facts(pr, n, sha, files, comments, state_comments):
    """Item 2 as facts for the orchestrator's own record (7680868799): scope, labels, goldens and new task rows."""
    labels = {x.get("name") for x in pr.get("labels") or []}
    wide = sorted(f["filename"] for f in files if merge_ready.owner_only(f["filename"]) and not low_risk_path(f["filename"]))
    wide += sorted(f["filename"] + " (Kotest config or no patch)" for f in files if f["filename"].endswith(".kt") and (not f.get("patch") or any(
        merge_ready.KOTEST_CONFIG_RE.search(ln) for _, block in merge_ready._changed_lines(f["patch"]) for ln in block)))  # general's content check
    out = [("2", "low-risk scope", "FAIL" if wide else "PASS", f"owner-only paths that are not low-risk (the approver's): {', '.join(wide)}" if wide else
            "every owner-only path is app code, core/testing, a doc that is not a process file, docs/tasks.toml or a golden")]
    bad = sorted(labels & NOT_LOW_RISK_LABELS)
    out.append(("2", "low-risk labels", "FAIL" if bad else "PASS", f"labelled {', '.join(bad)} (the approver's)" if bad else "no risk:high or area label"))
    goldens = [f["filename"] for f in files if f["filename"].startswith(GOLDENS)]
    notes = [c.get("id") for c in state_comments if c.get("author_association") == "OWNER" and "golden-update" in (b := c.get("body") or "")
             and re.search(rf"#{n}\b", b) and sha[:7] in b and re.search(r"\bround\s*\d+|\bR\d+\b", b, re.I)]
    why = ([] if "golden-update" in labels else ["no `golden-update` label"]) + ([] if notes else [f"no golden-update note names #{n} at {sha[:7]}"])
    out.append(("2", "goldens", "FAIL" if goldens and why else "PASS", "; ".join(why) if goldens and why else
                f"{len(goldens)} goldens, label and note {notes[0]}" if goldens else "no golden changed"))
    tasks = next((f for f in files if f["filename"] == "docs/tasks.toml"), None)
    if tasks is None or "patch" not in tasks:
        out.append(("2", "task rows", "PASS" if tasks is None else "FAIL", "docs/tasks.toml unchanged" if tasks is None else "the docs/tasks.toml diff is unreadable"))
        return out
    new, edits = task_rows(tasks["patch"])
    rounds = [c.get("body") or "" for c in comments if c.get("author_association") == "OWNER" and '"reviewed_range"' in (c.get("body") or "")]
    unnamed = [i for i in new if not any(re.search(rf"(?<![\w.-]){re.escape(i)}(?!\w|\.\d)", b) for b in rounds)]
    why = ([f"edits an existing row: {edits[0][:60]}"] if edits else []) + ([f"new rows no review round names: {', '.join(unnamed)}"] if unnamed else [])
    out.append(("2", "task rows", "FAIL" if why else "PASS", "; ".join(why) or f"new rows named by a review round: {', '.join(new) or 'none'}"))
    return out


def test_first(api, repo, commits, files):
    """(status, text): the first commit that changes code comes after a commit that changes a test (update-branch merges skipped)."""
    if not any(kind_of(f["filename"]) == "code" for f in files):
        return "PASS", "no code file in the PR"
    seen_test = False
    for c in commits:
        if len(c.get("parents", [])) > 1:
            continue
        names = [f["filename"] for f in api.get(f"repos/{repo}/commits/{c['sha']}").get("files", [])]
        kinds = {kind_of(n) for n in names}
        if "code" in kinds:
            code = next(n for n in names if kind_of(n) == "code")
            return ("PASS", f"a test commit comes before the first code commit {c['sha'][:7]}") if seen_test else \
                   ("FAIL", f"commit {c['sha'][:7]} changes code ({code}) with no earlier commit that changes a test")
        seen_test = seen_test or "test" in kinds
    return "FAIL", "no commit changes code or tests the files list shows"


def veto_facts(api, repo, n, state_issue):
    """(status, text, comments of each searched issue)."""
    try:
        issues = set(merge_ready.state_issues()) | ({state_issue} if state_issue else set())
    except ValueError as e:
        return "FAIL", str(e), []
    pattern, hits, texts = re.compile(r"[\W_]*veto\W*((?:#\d+(?:\s*(?:,|and|&)\s*)?)+)", re.I), [], []  # a veto comment: first line `veto #A, #B`
    for issue in sorted(issues, reverse=True):
        for c in api.pages(f"repos/{repo}/issues/{issue}/comments"):
            texts.append(c)
            if (m := pattern.match(((c.get("body") or "").strip() + "\n").splitlines()[0])) and str(n) in re.findall(r"#(\d+)", m.group(1)):
                hits.append(f"#{issue} comment {c.get('id')}")
    where = ", ".join(f"#{i}" for i in sorted(issues, reverse=True))
    return ("FAIL", f"veto #{n} at {', '.join(hits)}", texts) if hits else ("PASS", f"no veto #{n} on {where}", texts)


def deferral_facts(api, repo, pr, history, owner_comments):
    latest = findings.latest_findings(history)
    links = findings.deferral_links(pr, owner_comments)
    out = []
    for fid in sorted(latest):
        if not findings.is_deferred(latest[fid], fid, links):
            continue
        label, sev, area = f"deferral {fid}", latest[fid].get("severity"), str(latest[fid].get("area") or "").lower()
        if sev == "blocker":
            out.append(("4", label, "FAIL", "a blocker is never deferred (FOLLOW-UPS 2)"))
            continue
        if fid not in links:
            out.append(("4", label, "FAIL", "deferred but no follow-up issue is linked (PR body list or decision comment)"))
            continue
        issue = links[fid]
        decision = [c.get("id") for c in owner_comments
                    if re.search(r"\bdecision\b", c.get("body") or "", re.I)
                    and any(m.group(1) == fid and m.group(2) == issue for m in findings.DEFER_RE.finditer(c["body"]))]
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


def round_facts(api, repo, pr, sha, comments, state_comments, low_risk=False):
    owner_comments = [c for c in comments + state_comments if isinstance(c, dict) and c.get("author_association") == "OWNER"]
    try:
        history = findings.rounds(comments, strict=True)
    except findings.FindingsError as e:
        return [("4", "round", "FAIL", f"a findings block is malformed: {e}")]
    if not history:
        return [("4", "round", "FAIL" if low_risk else "INFO", "no finished findings round in the PR comments")]
    last = [r for r in history if r.round == history[-1].round][-1]
    try:
        merge_base = api.get(f"repos/{repo}/compare/{pr['base']['ref']}...{sha}")["merge_base_commit"]["sha"]
        kind = "whole-diff" if merge_base.startswith(last.base or "-") else "delta"
    except (merge_ready.ApiError, KeyError, TypeError):
        kind = "kind unknown (merge base unreadable)"
    covers = "covers head" if sha.startswith(last.head or "-") else f"does not cover head (reviewed up to {last.head})"
    latest, links = findings.latest_findings(history), findings.deferral_links(pr, owner_comments)
    above = sorted(f for f, r in latest.items() if r.get("severity") in ABOVE_NIT and r.get("status") == "open" and not findings.is_deferred(r, f, links))
    text = f"last round {last.round} ({kind}), range {last.base}..{last.head}, {covers}; verdict {last.verdict}; open above nit: {', '.join(above) or 'none'}"
    ok = sha.startswith(last.head or "-") and not above and not kind.startswith("kind unknown")  # 7680868799: reviewed through the head
    return [("4", "round", ("PASS" if ok else "FAIL") if low_risk else "INFO", text)] + deferral_facts(api, repo, pr, history, owner_comments)


def facts(api, repo, n, sha, state_issue, low_risk=False):
    """[(item, label, PASS|FAIL|INFO, text)] for PR n at the head sha the approver (or, with low_risk, the orchestrator) was given."""
    pr = api.get(f"repos/{repo}/pulls/{n}")
    head = pr["head"]["sha"]
    moved = f", not the {sha[:7]} you were given: a later commit needs a new approval"
    out = [("1", "head", "PASS" if head == sha else "FAIL", f"head is {head[:7]}" + ("" if head == sha else moved))]
    commits, files = api.pages(f"repos/{repo}/pulls/{n}/commits"), api.pages(f"repos/{repo}/pulls/{n}/files")
    listed = (("commits", commits, "commits"), ("files", files, "changed_files"))
    short = [f"{what} {len(got)} of {pr.get(key)}" for what, got, key in listed if len(got) != pr.get(key)]
    veto, veto_text, state_comments = veto_facts(api, repo, n, state_issue)
    count = counted_lines(files)
    big = low_risk and any(x.get("name") == "big-pr" for x in pr.get("labels") or []) and any(  # the label and its record (§1.1); the approver reads it
        c.get("author_association") == "OWNER" and "big-pr" in (b := c.get("body") or "") and re.search(rf"#{n}\b", b) for c in state_comments)
    out.append(("3", "size", "FAIL" if short or count > SIZE_LIMIT and not big else "PASS", f"list truncated ({', '.join(short)})" if short else
                f"{count} counted lines (the CI guard's pathspec; limit {SIZE_LIMIT}, plan 400{', above it with the `big-pr` label and record' if count > SIZE_LIMIT and big else ''})"))
    status, text = test_first(api, repo, commits, files)
    out.append(("3", "test-first", status, text))
    try:
        problems = merge_ready.check_problems(api, repo, pr["base"]["ref"], sha)
    except merge_ready.ApiError as e:
        problems = [f"checks of {sha[:7]} unreadable: {e}"]
    out.append(("5", "checks", "FAIL" if problems else "PASS", "; ".join(problems) or "every required check succeeded on the head"))
    texts = {"title": pr.get("title") or "", "body": pr.get("body") or ""}
    texts.update({f"commit {i + 1}": c["commit"]["message"] for i, c in enumerate(commits)})
    hits = [f"{where}: {m.group(0)!r}" for where, t in texts.items() if (m := merge_ready.CLOSING_RE.search(t))]
    out.append(("6", "closing", "FAIL" if hits else "PASS", "; ".join(hits) or "no closing keyword in the title, body or commits"))
    out.append(("7", "veto", veto, veto_text))
    comments = api.pages(f"repos/{repo}/issues/{n}/comments")
    rounds = round_facts(api, repo, pr, sha, comments, state_comments, low_risk)
    return out + (low_risk_facts(pr, n, sha, files, comments, state_comments) if low_risk else []) + rounds


def record_line(entries, session, env_session, low_risk=False):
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


def main(argv=None, api=None, repo=None, env_session=None, out=None, err=None):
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
        results = [(n, sha, facts(api, repo, n, sha, a.state_issue, a.low_risk)) for n, sha in zip(a.pr, a.sha, strict=True)]
    except (merge_ready.ApiError, findings.FetchError, KeyError, ValueError) as e:
        print(f"PROBLEM: {type(e).__name__}: {e}", file=err)
        return 2
    for n, sha, fs in results:
        print(f"PR #{n} @ {sha}", file=out)
        for item, label, status, text in fs:
            print(f"  {item} {label}: {status} {text}", file=out)
    clean = [(n, sha) for n, sha, fs in results if not any(f[2] == "FAIL" for f in fs)]
    if a.record is not None and clean:
        print(record_line(clean, a.record, env, a.low_risk), file=out)
        print("(every low-risk fact passed: this line is the record's first line, 7680868799)" if a.low_risk else
              "(mechanical facts only: items 2 and 4 are yours to read before you post it)", file=out)
    return 0 if len(clean) == len(results) else 1


if __name__ == "__main__":
    sys.exit(main())
