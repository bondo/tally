#!/usr/bin/env python3
"""One wake digest for the orchestrator (M1-156 and M1-157, owner decision 7269669470 group 2 on #431).

Prints one digest of what ORCHESTRATION.md 4.3 (ready query), 7.6 item 1 (inbox) and 7.6 item 2 (accident check) read: the state
body check (state_body.py validate), the ready, review and drift lists (tasks.py), the collaborator inbox with `Next since:`
(collab_inbox.py), per open PR its draft or ready state, head SHA, check-run conclusions and mergeable state, and the light
accident check (a) to (e) (accident_check.py), and a `## PR next` section: one `#N NEXT: <step>` line per open PR from pr_next.py
(M1-263.1; files and the reviewed..head compare come from the `follow` api: unknown offline, so a ready PR is
then a full reviewer; so is whether a batch approval of an older head stands).
It calls those scripts and copies none of their logic. It only reports: no revert, no label or branch change.
A NEXT line knows the last review round of its PR (M2-292): for an open PR with no round comment since `Inbox since:`, all of that PR's
comments are read (`## PR results` stays with the comments since the cursor). An accident hit prints first, as `ACCIDENT:` lines, and the exit status is 3.

The Drift section also lists, one line per issue, each open follow-up that a PR merged since `Inbox since:` names for closing (M1-271: `Closes #N` and the like,
or `see #N` on a line of its own): merge_ready.py closes those at the merge, so a line means the close was skipped or failed.

Usage:
  python3 -I scripts/orch_wake.py                fetch with gh and git (REST only) into a temp dir, then print the digest
  python3 -I scripts/orch_wake.py --offline DIR  read saved JSON from DIR, no network (tests)
  --me SESSION   also print, first, the 5.3 lock verdict for SESSION and the 1.1 check-in cadence (M1-235): `LOCK: held`,
                 `LOCK: lost to <session> (comment <id>)` (exit 4) or `LOCK: not named ...`, a `LOCK: holder <session> presumed dead if
                 not working (Updated <age>)` line for a stale holder, and `CHECK-IN: 45 min` (a running row) or `3 h`. It reads state.md
                 and state-comments.json; the get_session status of a stale holder stays an agent call.
                 The lock lines print before an ACCIDENT hit, and exit 4 takes precedence over exit 3. A claim is `handover-ack: session_X` or
                 `takeover: session_X` (the claimant: the first session id on the first line, within 40 characters of the colon);
                 a `LOCK: claimed (waiting for handover-released)` ack is not yet the lock.

The state issue is found by its label (merge_ready.find_state_issues; the numbers are saved as state-issues.json);
the tasks ref (tasks.toml and tasks.py are read from it, as in 4.3) and the
`Inbox since:` come from the state body's JSON block. The fetch writes every file below; an empty answer or a failed call
is a fetch error naming the call (`PROBLEM: FETCH FAILED: ...`, exit 1), never no items. The one exception: a collaborators
list the proxy refuses (HTTP 403) is a `NOTE:` while the repo is user-owned (7.6 item 1: the inbox is then filtered by
author_association).
Files in DIR: state.md, tasks.toml, tasks-done/ (the finished rows' files, if any), issues.json, prs.json, followups.json
(search results, `gh api --paginate --slurp`; prs.json past the
search cap of 1000 results is read in `merged:A..B` date windows, each counted, #948),
inbox-issues.json, inbox-comments.json, inbox-review-comments.json, inbox-reviews.json (lists of REST pages, read one page per call with
gh_pages.fetch, #949), pr-history.json ({PR number: every comment of it} for each open PR with no round comment in inbox-comments.json; a PR
it should cover and does not is a PROBLEM and its NEXT line `not read`, never round 1), and the seven files
accident_check.py reads (its docstring; `_accident_files` says how each is fetched; merges and closes are those since `Inbox since:`; the agent
branches of item 2(e) are the `branches` rows of state.md);
state-issues.json (a PROBLEM without it: the digest cannot name the state issue);
optional: tasks.py (default: this checkout's), comments.txt (comment count, for `rotate:`), collaborators.json, fetched-at.txt.

A missing, empty or unparsable file, and an API error body, is a problem, never "no items". Every problem prints
first, as `PROBLEM: ...`, and the exit status is 1; a part whose inputs are unusable is not run, the others still are.
A state id that exists only on a PR branch makes tasks.py --state print `warning: ...` and ignore it (M1-163); the digest shows
each such stderr line of tasks.py as a `NOTE:` line (exit 0). An empty or unreadable tasks.py, and a tasks.py that prints
nothing, is a problem (it always prints at least one line).
Exit status: 0 clean, 1 a problem, 2 bad usage, 3 an accident hit (also when there are problems),
4 with --me: the lock is lost (it takes precedence over 3).
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from collections.abc import Callable, Iterable, Sequence
from concurrent.futures import ThreadPoolExecutor
from datetime import UTC, date, datetime, timedelta
from pathlib import Path
from types import SimpleNamespace
from typing import Any
from urllib.parse import quote

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import accident_check  # noqa: E402  # justified: must follow the sys.path insert above
import collab_inbox  # noqa: E402  # justified: must follow the sys.path insert above
import gh_pages  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import pr_next  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above
import state_body  # noqa: E402  # justified: must follow the sys.path insert above

STATE_ISSUES = "state-issues.json"  # [current] or [current, previous], found by label (M2-138)
SEARCH_FILES = ("issues.json", "prs.json", "followups.json")
INBOX_FILES = ("inbox-issues.json", "inbox-comments.json", "inbox-review-comments.json", "inbox-reviews.json")
ACCIDENT_FILES = (
    "open-prs.json",
    "merged-prs.json",
    "closed-issues.json",
    "state-comments.json",
    "pr-notes.json",
    "pr-checks.json",
    "pr-commits.json",
    "pr-branches.json",
)
HISTORY_FILE = "pr-history.json"  # M2-292: {PR number: all its comments}, for the open PRs with no round comment in the inbox window
JSON_FILES = SEARCH_FILES + INBOX_FILES + ACCIDENT_FILES + (HISTORY_FILE,)
REQUIRED = ("state.md", "tasks.toml") + JSON_FILES
REF_RE = re.compile(r"[A-Za-z0-9_][A-Za-z0-9._/-]*")
PAGED = ["-X", "GET", "--paginate", "--slurp", "-f", "per_page=100"]  # flags of a paged read (gh api, REST only)
CALL_TIMEOUT = 300  # seconds for one gh or git call
WORKERS = 8  # concurrent gh calls (#1018); the results keep the order of the input


Run = Callable[[list[str]], subprocess.CompletedProcess[str]]  # one gh or git call
Follow = dict[str, Any]  # the `follow` api of the accident check and PR next (fetch_live)


class FetchError(Exception):
    pass


class HistoryError(ValueError):
    """pr-history.json holds no comments for a PR whose rounds are not in the window."""


def _each[T, R](fn: Callable[[T], R], items: Iterable[T]) -> list[R]:
    """[fn(x) for x in items], the calls running side by side (#1018). The results keep the order of `items`, and the first failure in that
    order is the one raised, so the output and the error do not depend on which call finishes first."""
    items = list(items)
    if len(items) < 2:
        return [fn(x) for x in items]
    with ThreadPoolExecutor(max_workers=min(WORKERS, len(items))) as pool:
        return list(pool.map(fn, items))


def make_runner() -> Run:
    """The real runner: argv -> CompletedProcess (text), run in the checkout; a missing tool or a timeout is a failed call."""

    def run(argv: list[str]) -> subprocess.CompletedProcess[str]:
        try:
            return subprocess.run(argv, capture_output=True, text=True, cwd=HERE.parent, timeout=CALL_TIMEOUT, check=False)
        except (OSError, subprocess.TimeoutExpired) as e:
            return subprocess.CompletedProcess(argv, 127, "", f"{type(e).__name__}: {e}")

    return run


def make_dir() -> Path:
    return Path(tempfile.mkdtemp(prefix="orch-wake-", dir=os.environ.get("TMPDIR") or None))


def _need(run: Run, argv: list[str]) -> str:
    """stdout of a call that must succeed and answer something; an empty answer is a failed fetch."""
    return _checked(run(argv), argv)


def _checked(p: subprocess.CompletedProcess[str], argv: list[str]) -> str:
    call = " ".join(argv)
    if p.returncode != 0:
        why = (p.stderr or "").strip().splitlines()
        raise FetchError(f"{call} failed ({why[0][:200] if why else 'exit ' + str(p.returncode)})")
    if not p.stdout.strip():
        raise FetchError(f"{call} answered nothing (empty); not read as no items")
    return p.stdout


def _pages(text: str, call: str) -> Any:
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        raise FetchError(f"{call}: the answer is not JSON") from None


def _block(text: str) -> dict[str, Any]:
    """The state block's JSON object when it can be read at all (for the fields the fetch needs), else {}."""
    m = re.search(r"^```json[ \t]*\n(.*?)^```[ \t]*$", text, re.S | re.M)
    try:
        data = json.loads(m.group(1)) if m else {}
    except json.JSONDecodeError:
        return {}
    return data if isinstance(data, dict) else {}


def _collaborators(dest: Path, run: Run, slug: str, paged: list[str]) -> list[str]:
    """Write collaborators.json; the NOTE lines to show. The proxy of a cloud session refuses the list (HTTP 403): while the repo is
    owned by a user, that is a NOTE and collab_inbox.py filters by author_association (7.6 item 1); every other failure is an error."""
    call = [*paged, f"repos/{slug}/collaborators"]
    p = run(call)
    why = (p.stderr or "").strip().splitlines()
    refused = p.returncode != 0 and bool(why) and "HTTP 403" in why[0]
    if not refused:
        people = _pages(_checked(p, call), "collaborators")
        flat = _flat(people)
        (dest / "collaborators.json").write_text(json.dumps(flat), encoding="utf-8")
        return []
    repo = _pages(_need(run, ["gh", "api", f"repos/{slug}"]), f"repos/{slug}")
    owner = repo.get("owner") if isinstance(repo, dict) else None
    if not isinstance(owner, dict) or owner.get("type") != "User":
        raise FetchError(f"{' '.join(call)} failed ({why[0][:200]}) and the repository is not owned by a user: required (7.6 item 1)")
    return [f"NOTE: collaborators not fetched ({why[0][:120]}); the inbox is filtered by author_association (7.6 item 1)"]


def _state_issues(run: Run, slug: str) -> list[int]:
    """[current] or [current, previous] by label (merge_ready.find_state_issues), through this digest's own runner; FetchError when it cannot be told."""

    def get(path: str) -> Any:
        return _pages(_need(run, ["gh", "api", path]), path)

    try:
        return list(merge_ready.find_state_issues(SimpleNamespace(get=get), slug))
    except merge_ready.StateIssueError as e:
        raise FetchError(str(e)) from None


def saved_state_issue(path: str | Path) -> int:
    """The current state issue of a saved STATE_ISSUES file; ValueError when the file is missing or is not one or two issue numbers."""
    try:
        numbers = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        raise ValueError(f"{STATE_ISSUES} cannot be read ({type(e).__name__})") from None
    if not (isinstance(numbers, list) and len(numbers) in (1, 2) and all(type(n) is int and n > 0 for n in numbers)):
        raise ValueError(f"{STATE_ISSUES} is not a list of one or two issue numbers")
    return int(numbers[0])


def fetch(dest: str | Path, run: Run, slug: str) -> list[str]:
    """Write every input file of the digest into dest and return its NOTE lines. Raises FetchError on the first failed or empty call."""
    dest = Path(dest)
    began = datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")
    (dest / "fetched-at.txt").write_text(began + "\n", encoding="utf-8")  # before the first request
    gh = ["gh", "api"]
    issues = _state_issues(run, slug)
    (dest / STATE_ISSUES).write_text(json.dumps(issues), encoding="utf-8")
    issue_call = [*gh, f"repos/{slug}/issues/{issues[0]}"]
    issue = _pages(_need(run, issue_call), " ".join(issue_call))
    body = issue.get("body") if isinstance(issue, dict) else None
    if not isinstance(body, str) or not body.strip():
        raise FetchError(f"{' '.join(issue_call)}: the state issue body is empty (a failed fetch?)")
    (dest / "state.md").write_text(body, encoding="utf-8")
    (dest / "comments.txt").write_text(f"{issue.get('comments')}\n", encoding="utf-8")
    block = _block(body)

    named = block.get("tasks_ref")
    ref = named if isinstance(named, str) else "main"
    if not REF_RE.fullmatch(ref):
        raise FetchError(f"the state block's tasks_ref {ref[:60]!r} is not a branch name")
    p = run(["git", "fetch", "-q", "origin", ref])
    if p.returncode != 0:
        raise FetchError(f"git fetch -q origin {ref} failed ({(p.stderr or '').strip()[:200]})")
    for src, name in (("docs/tasks.toml", "tasks.toml"), ("scripts/tasks.py", "tasks.py")):
        (dest / name).write_text(_need(run, ["git", "show", f"origin/{ref}:{src}"]), encoding="utf-8")
    listing = ["git", "ls-tree", "--full-tree", "--name-only", f"origin/{ref}", "--", merge_ready.TASKS_DONE]
    listed = run(listing)
    if listed.returncode != 0:  # an empty answer is no moved rows yet
        raise FetchError(f"{' '.join(listing)} failed ({(listed.stderr or '').strip()[:200]})")
    shutil.rmtree(dest / "tasks-done", ignore_errors=True)  # an earlier fetch's files would be rows twice
    (dest / "tasks-done").mkdir()
    for src in listed.stdout.split():
        (dest / "tasks-done" / Path(src).name).write_text(_need(run, ["git", "show", f"origin/{ref}:{src}"]), encoding="utf-8")

    since: Any = block.get("inbox_since")
    try:
        collab_inbox.parse_ts(since, "inbox_since")
        since_day = min(since[:10], began[:10])  # #1018: merges before the cursor were seen by an earlier wake (tasks.py drift reads recent merges)
    except ValueError:
        since_day = None  # an unreadable cursor: every merged PR, as before
    search = [*gh, "-X", "GET", "search/issues", "--paginate", "--slurp", "-f", "per_page=100", "-f"]
    for name, q in (
        ("issues.json", f"repo:{slug} is:issue -label:follow-up"),
        ("prs.json", None),
        ("followups.json", f"repo:{slug} is:issue is:open label:follow-up"),
    ):
        if q is None:
            text = _merged_prs_text(run, gh, slug, began[:10], since_day)
        else:
            text = _need(run, [*search, f"q={q}"])
            _gp(gh_pages.from_slurp, text, key="items")
        (dest / name).write_text(text, encoding="utf-8")

    if since_day is None:
        return []  # an unreadable cursor: the state body is reported invalid by the digest, the inbox is not guessed
    paged = [*gh, "-X", "GET", "--paginate", "--slurp", "-f", "per_page=100"]
    since_q = f"since={quote(since, safe=':')}"
    for name, path in (
        ("inbox-issues.json", f"issues?state=all&{since_q}"),
        ("inbox-comments.json", f"issues/comments?{since_q}"),
        ("inbox-review-comments.json", f"pulls/comments?{since_q}"),
    ):
        (dest / name).write_text(json.dumps([_listed(run, f"repos/{slug}/{path}")]), encoding="utf-8")
    numbers = [pr["number"] for pr in _listed(run, f"repos/{slug}/pulls?state=open")]
    reviews = _each(lambda number: _listed(run, f"repos/{slug}/pulls/{number}/reviews"), numbers)
    (dest / "inbox-reviews.json").write_text(json.dumps(reviews), encoding="utf-8")
    _accident_files(dest, run, slug, since, numbers, paged, accident_check.listed_branches(block), issues)
    _history_file(dest, run, slug)
    return _collaborators(dest, run, slug, paged)


SEARCH_CAP = 1000  # the search API answers no more than 1000 results for one query
FIRST_MERGE_DAY = "2020-01-01"  # before any merge of this repository


def _listed(run: Run, path: str, expected: int | None = None) -> list[Any]:
    """Every item of a REST list, one page per call (gh_pages.fetch: per_page and page, never `--paginate`); a count differing from `expected`,
    an error body or a failed page is a FetchError (#949)."""
    return _gp(gh_pages.fetch, lambda args: _need(run, ["gh", "api", *args]), path, expected=expected)


def _merged_prs_text(run: Run, gh: list[str], slug: str, today: str, since_day: str | None = None) -> str:
    """prs.json: the search results of every merged PR as a list of pages (`--paginate --slurp` shape). One paged read while the count is within
    the search cap; beyond it the date windows `merged:A..B` that split the count in halves until each is within the cap, each checked against its
    own total_count (#948). A single day over the cap is a FetchError (never a silent 1000). With `since_day` (#1018) only the merges from that
    day on are read, always as `merged:A..B` windows; no merge since then is one empty page.
    The wake's ready and drift lists therefore miss an owner task whose PR merged before that day and whose status is still todo
    (R1-02 of #1193). No automatic check reports it since the CI gate of #92 was removed (M2-136); `drift` run by hand with every merged
    PR does. A closed [owner] issue is still listed."""
    search = [*gh, "-X", "GET", "search/issues"]
    query = f"repo:{slug} is:pr is:merged"

    def q_of(window: tuple[str, str] | None) -> str:
        return f"q={query} merged:{window[0]}..{window[1]}" if window else f"q={query}"

    def total(window: tuple[str, str] | None) -> int:
        call = [*search, "-f", "per_page=1", "-f", q_of(window)]
        page = _pages(_need(run, call), " ".join(call))
        count = page.get("total_count") if isinstance(page, dict) else None
        if isinstance(count, bool) or not isinstance(count, int) or count < 0:
            raise FetchError(f"{' '.join(call)}: no total_count in the answer (an error body?)")
        return count

    def read(window: tuple[str, str] | None) -> Any:
        text = _need(run, [*search, "--paginate", "--slurp", "-f", "per_page=100", "-f", q_of(window)])
        _gp(gh_pages.from_slurp, text, key="items")
        return json.loads(text)

    def windows(lo: str, hi: str) -> list[tuple[str, str]]:  # ISO dates, inclusive: the windows whose count is within the cap
        count = total((lo, hi))
        if count <= SEARCH_CAP:
            return [(lo, hi)] if count else []
        if lo == hi:
            raise FetchError(f"{count} PRs merged on {lo}: more than the search cap of {SEARCH_CAP} for one day; not read")
        a, b = date.fromisoformat(lo), date.fromisoformat(hi)
        mid = a + (b - a) // 2
        return windows(lo, mid.isoformat()) + windows((mid + timedelta(days=1)).isoformat(), hi)

    if since_day is None and total(None) <= SEARCH_CAP:
        return json.dumps(read(None))
    end = (date.fromisoformat(today) + timedelta(days=1)).isoformat()
    pages = [page for w in windows(since_day or FIRST_MERGE_DAY, end) for page in read(w)]
    return json.dumps(pages or [{"total_count": 0, "incomplete_results": False, "items": []}])


def _gp[R](fn: Callable[..., R], *args: Any, **kw: Any) -> R:
    """A gh_pages call (M1-253) whose PageError is a FetchError."""
    try:
        return fn(*args, **kw)
    except gh_pages.PageError as e:
        raise FetchError(str(e)) from None


def _flat(pages: Any) -> list[Any]:
    return _gp(gh_pages.flatten, pages)


def _at_or_after(value: Any, cutoff: datetime) -> bool:
    try:
        return collab_inbox.parse_ts(value) >= cutoff
    except ValueError:
        return False


def _readable_before(value: Any, cutoff: datetime) -> bool:
    try:
        return collab_inbox.parse_ts(value) < cutoff
    except ValueError:
        return False


def _branch_status(run: Run, repo: str | None, ref: str) -> int:
    """200 when the head branch exists, 404 when it is gone (or its repository is); any other failure is a fetch error."""
    if repo is None:
        return 404
    call = ["gh", "api", f"repos/{repo}/branches/{quote(ref, safe='/')}"]
    p = run(call)
    if p.returncode != 0 and "HTTP 404" in (p.stderr or ""):
        return 404
    _checked(p, call)
    return 200


def _accident_files(dest: Path, run: Run, slug: str, since: str, numbers: list[int], paged: list[str], agent_branches: list[str], issues: list[int]) -> None:
    """Write the files accident_check.py reads (its docstring): whole PR and issue objects, never the list forms, which lack merged_by,
    closed_by and mergeable_state. The commit list is fetched for the PRs whose head branch the state body lists (7.6 item 2(e))."""

    def get(path: str, *extra: str) -> Any:
        call = ["gh", "api", *extra, path]
        return _pages(_need(run, call), " ".join(call))

    def save(name: str, data: object) -> None:
        (dest / name).write_text(json.dumps(data), encoding="utf-8")

    cutoff = collab_inbox.parse_ts(since)
    closed = get(f"repos/{slug}/pulls", "-X", "GET", "-f", "per_page=100", "-f", "state=closed", "-f", "sort=updated", "-f", "direction=desc")
    if len(closed) >= 100 and not _readable_before(closed[-1].get("updated_at"), cutoff):  # a full page that may continue past the cursor
        raise FetchError(f"a full page of {len(closed)} closed PRs may reach past {since} (or its last updated_at is unreadable): merges cannot all be read")
    save("merged-prs.json", _each(lambda p: get(f"repos/{slug}/pulls/{p['number']}"), [p for p in closed if _at_or_after(p.get("merged_at"), cutoff)]))
    listed = _flat(json.loads((dest / "inbox-issues.json").read_text(encoding="utf-8")))
    save(
        "closed-issues.json",
        [
            get(f"repos/{slug}/issues/{i['number']}")
            for i in listed
            if i.get("state") == "closed"
            and str(i.get("title", "")).lower().startswith(accident_check.OWNER_TITLE)
            and _at_or_after(i.get("closed_at"), cutoff)
        ],
    )
    # 7.6 item 2(c): a label is recorded on the state issue current then, so a rotation must not hide it (merge_ready.py reads approvals alike)
    state = []
    for number in issues:  # #949: each issue's comments counted against its own comments field
        state += _listed(run, f"repos/{slug}/issues/{number}/comments", get(f"repos/{slug}/issues/{number}").get("comments"))
    save("state-comments.json", state)
    prs = _each(lambda n: get(f"repos/{slug}/pulls/{n}"), numbers)  # #1018: the calls of one list run side by side, the results in list order
    save("open-prs.json", prs)

    def per_pr(pr: dict[str, Any]) -> tuple[list[Any], list[Any] | None, int]:
        n, head = pr["number"], pr["head"]
        pages = get(f"repos/{slug}/commits/{head['sha']}/check-runs", *PAGED)
        try:
            checked = gh_pages.flatten(pages, "check_runs")
            gh_pages.check_count(checked, pages[-1].get("total_count") if pages else 0, f"PR {n} check-runs")
        except (gh_pages.PageError, AttributeError) as e:
            raise FetchError(f"PR {n} check-runs: {e}") from None
        listed = None
        if accident_check.agent_pr(pr, agent_branches):
            listed = _gp(gh_pages.check_count, _flat(get(f"repos/{slug}/pulls/{n}/commits", *PAGED)), pr.get("commits"), f"PR {n} commits")
        return checked, listed, _branch_status(run, (head.get("repo") or {}).get("full_name"), head["ref"])

    merged = json.loads((dest / "merged-prs.json").read_text(encoding="utf-8"))
    labelled = [p for p in [*prs, *merged] if any(m.get("name") in accident_check.STEERING_LABELS for m in p.get("labels") or [])]
    notes = _each(lambda p: _listed(run, f"repos/{slug}/issues/{p['number']}/comments", p.get("comments")), labelled)  # #1027: the label notes
    save("pr-notes.json", {str(p["number"]): found for p, found in zip(labelled, notes, strict=True)})

    checks, commits, branches = {}, {}, {}
    for pr, (checked, own, status) in zip(prs, _each(per_pr, prs), strict=True):
        n = str(pr["number"])
        checks[n], branches[n] = checked, status
        if own is not None:
            commits[n] = own
    golden = [
        p
        for p in [*merged, *(p for p in prs if str(p["number"]) not in commits)]  # M1-228, #886: a golden-update note may name an earlier head
        if any(m.get("name") == "golden-update" for m in p.get("labels") or [])
    ]
    for p, listed in zip(
        golden,
        _each(
            lambda p: _gp(gh_pages.check_count, _flat(get(f"repos/{slug}/pulls/{p['number']}/commits", *PAGED)), p.get("commits"), f"PR {p['number']} commits"),
            golden,
        ),
        strict=True,
    ):
        commits[str(p["number"])] = listed
    save("pr-checks.json", checks)
    save("pr-commits.json", commits)
    save("pr-branches.json", branches)


def _history_file(dest: Path, run: Run, slug: str) -> None:
    """Write pr-history.json: every comment of each open PR with no round comment in the inbox window (M2-292), one list per PR number."""
    got = _pr_inputs({n: (dest / n).read_text(encoding="utf-8") for n in ("open-prs.json", "inbox-comments.json")})
    if got is None:
        raise FetchError("the open PRs or the inbox comments just read are unusable: the older review rounds are not read")
    prs, mine = got
    old = [p for p in prs if results_parts(p, [c for c in mine if _issue_number(c) == p["number"]])[1]["round"] is None]

    def comments_of(pr: dict[str, Any]) -> list[Any]:
        found = _listed(run, f"repos/{slug}/issues/{pr['number']}/comments")
        if len(found) < (pr.get("comments") or 0):  # more is a comment posted since the PR was read; fewer is a truncated read
            raise FetchError(f"PR {pr['number']} comments: read {len(found)} of {pr['comments']} (a truncated read is not used)")
        return found

    found = _each(comments_of, old)
    (dest / HISTORY_FILE).write_text(json.dumps({str(p["number"]): c for p, c in zip(old, found, strict=True)}), encoding="utf-8")


def _json_problem(name: str, text: str) -> str | None:
    """Why a saved API answer is unusable, or None."""
    try:
        data = json.loads(text)
    except json.JSONDecodeError as e:
        return f"{name} is not JSON ({e.msg}, line {e.lineno})"
    for page in [data, *(data if isinstance(data, list) else [])]:
        if isinstance(page, dict) and "message" in page and "items" not in page:
            return f"{name} holds an API error body ({str(page['message'])[:100]}), not data"
    if name == HISTORY_FILE and not isinstance(data, dict):
        return f"{name} is not a map of PR number to comments"
    return None


def read_inputs(dest: str | Path) -> tuple[dict[str, str], list[str]]:
    """({name: text} of the usable required files, [problems])."""
    texts, problems = {}, []
    for name in REQUIRED:
        path = Path(dest, name)
        try:
            text = path.read_text(encoding="utf-8")
        except FileNotFoundError:
            problems.append(f"{name} is missing (a fetch that never ran?)")
            continue
        except (OSError, UnicodeDecodeError) as e:
            problems.append(f"{name} cannot be read ({e})")
            continue
        if not text.strip():
            problems.append(f"{name} is empty (a failed fetch?); never read as no items")
            continue
        why = _json_problem(name, text) if name in JSON_FILES else None
        if why:
            problems.append(why)
            continue
        texts[name] = text
    return texts, problems


def run_script(args: Sequence[object]) -> tuple[int, str, str]:
    p = subprocess.run([sys.executable, "-I", *map(str, args)], capture_output=True, text=True, cwd=HERE.parent, check=False)
    return p.returncode, p.stdout.rstrip("\n"), p.stderr.strip()


def _why(err: str, code: int) -> str:
    """The line of stderr that names a failure: the first `error:` line, else the last line (a traceback ends in its error)."""
    lines = [ln for ln in err.splitlines() if ln.strip()]
    return next((ln for ln in lines if ln.startswith("error:")), lines[-1] if lines else f"exit {code}")


def tasks_script(dest: str | Path) -> tuple[Path | None, str | None]:
    """(path, problem): the saved tasks.py of the tasks ref when there is one, else this checkout's."""
    saved = Path(dest, "tasks.py")
    if not saved.is_file():
        return HERE / "tasks.py", None
    try:
        text = saved.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError) as e:
        return None, f"tasks.py cannot be read ({e})"
    return (saved, None) if text.strip() else (None, "tasks.py is empty (a failed fetch?); an empty script prints no lists")


def run_tasks(dest: str | Path, script: Path | None, command: str, notes: set[str]) -> tuple[str | None, str | None]:
    """(output, problem) for tasks.py ready, review or drift (drift reads no state body). Its `warning:` lines (stderr, exit 0) become NOTEs."""
    args = [script, "--file", Path(dest, "tasks.toml")]
    for flag, name in (("--issues", "issues.json"), ("--prs", "prs.json"), ("--followups", "followups.json")):
        args += [flag, Path(dest, name)]
    if command != "drift":
        args += ["--state", Path(dest, "state.md")]
    code, out, err = run_script([*args, command])
    if code != 0:
        return None, f"tasks.py {command} failed: {_why(err, code)}"
    if not out.strip():
        return None, f"tasks.py {command} answered nothing (it always prints a line); never read as no tasks"
    notes.update(f"NOTE: {ln}" for ln in err.splitlines() if ln.startswith("warning:"))
    return out, None


def missed_closes(texts: dict[str, str], since: str | None) -> list[str]:
    """The drift lines of M1-271: one per open follow-up issue (followups.json) that a PR merged at or after the cursor `since` (merged-prs.json) names for
    closing (merge_ready.named_issues: `Closes #N` and the like, or `see #N` on a line of its own). merge_ready.py closes those at the merge, so a line here
    means the close was skipped or failed. An unusable input gives no line: its own problem is reported already, and nothing is guessed."""
    if since is None or "followups.json" not in texts or "merged-prs.json" not in texts:
        return []
    try:
        cutoff = collab_inbox.parse_ts(since)
        items = gh_pages.flatten(json.loads(texts["followups.json"]), "items")
        merged = json.loads(texts["merged-prs.json"])
        open_ = {i["number"] for i in items if i.get("state") == "open" and "follow-up" in {x.get("name") for x in i.get("labels") or []}}
        named: dict[int, list[tuple[int, str]]] = {}
        for pr in sorted(merged, key=lambda p: p["number"]):
            if pr.get("merged_at") and _at_or_after(pr["merged_at"], cutoff):
                for num in merge_ready.named_issues(pr.get("body") or "", pr["number"]):
                    if num in open_:
                        named.setdefault(num, []).append((pr["number"], pr["merged_at"]))
    except (ValueError, KeyError, TypeError, AttributeError, gh_pages.PageError):
        return []
    return [
        f"#{num}: open follow-up named by merged PR {', '.join(f'#{n}' for n, _ in prs)} (merged {prs[0][1]}): close it as completed (FOLLOW-UPS.md section 7)"
        for num, prs in sorted(named.items())
    ]


def accident_part(texts: dict[str, str], since: str | None, problems: list[str], sections: list[str], state: Any, follow: Follow | None = None) -> list[str]:
    """The 7.6 item 2 accident check and the open PRs' states of the usable files in `texts` and the agent branches the state body
    `state` lists (item 2(e)): the hits; problems and sections are added to.
    A part whose input is unusable is not run (its file is a problem already), the others are."""
    if since is None:
        problems.append("accident check not run: the state body has no usable `Inbox since:`")
        sections.append("## Open PRs\nnot read (see the problems above)\n\n## Accident check\nnot run (see the problems above)")
        return []
    raw = {n[:-5]: json.loads(texts[n]) for n in ACCIDENT_FILES if n in texts}
    raw["agent-branches"] = accident_check.listed_branches(state)
    inputs, shape = accident_check.usable(raw)
    hits, found = accident_check.check(inputs, since, **(follow or {}))
    lines, state_problems = accident_check.states(inputs)
    problems += shape + found + state_problems
    sections.append("## Open PRs\n" + ("\n".join(lines) if lines else "none" if "open-prs" in inputs else "not read (see the problems above)"))
    whole = len(inputs) == len(accident_check.SHAPES) and not (shape or found)  # a dropped entry was not judged either
    verdict = f"{len(hits)} hit(s), printed first as ACCIDENT lines" if hits else "clean (7.6 item 2 (a) to (e))"
    sections.append("## Accident check\n" + (verdict if whole else f"not fully run: an input could not be judged (see the problems above); {verdict}"))
    return hits


def _issue_number(c: dict[str, Any]) -> int | None:
    tail = str(c.get("issue_url", "")).rsplit("/", 1)[-1]
    return int(tail) if tail.isdigit() else None


# `ruling: fix`, `**Decision: `fix`.**` and `Escalation ruling: fix.` all read
ESCALATION_RULING_RE = re.compile(r"\b(?:ruling|decision)\b[*`\s]*:[*`\s]*(fix|split|owner)\b", re.I)
DISPUTE_LINE_RE = re.compile(r"^([^:\n]*\bdispute[ds]?\b[^:\n]*):[ \t]*\S", re.I | re.M)  # a dispute word, then a colon and a reason on one line
FINDING_ID_RE = re.compile(r"\b[RSD][1-9][0-9]*-[0-9]+\b", re.I)
ACCEPTED_ROW_RE = re.compile(r"^(?:[^,\n]*,){6}([0-9a-f]{7,40}),", re.M)  # the head_sha column of a `# metrics:round` row


def results_line(pr: dict[str, Any], comments: list[dict[str, Any]]) -> str | None:
    return results_parts(pr, comments)[0]


def results_parts(pr: dict[str, Any], comments: list[dict[str, Any]]) -> tuple[str | None, dict[str, Any]]:
    """(line, facts) of one open PR: the M1-234 line of its owner comments since the cursor (oldest first), None when none says anything,
    and the comment-side facts pr_next.py reads (M1-263.1: round, verdicts, above_nit without deferred findings, progress, unparsed, reviewed,
    goldens, needs_owner, escalation, accepted, disputed, batch_round). The three that have no
    findings JSON: `escalation` is the comment of a WORKER-RESULT `role: escalation-reviewer` (its `ruling: fix|split|owner` line, `?` when
    none; round = the highest findings round before it), `disputed` the open findings above nit named by an author line
    `disputed R2-01: <reason>` (every id on a line with a dispute word before its colon and a reason after it, as in `- R1-01 and R1-02
    disputed for this PR, not fixed: <reason>`) in a comment after the reviewed round, `accepted` the head_sha of the `# metrics:round` row of an `accepted:`
    comment. `batch_round` is the highest `batch: N` line (M1-263.1.1: a line of its own, N the round's number within its batch, written by
    the reviewer, at most the PR round) of the findings comments of the highest round; null when none has one, so the cap counts per PR.
    Every WORKER-RESULT (the newest per session), every finished findings comment of the highest round (counts summed, ids above nit
    from all, each verdict: a primary and a second reviewer post their own comment for one round, R1-01), a ROUND IN PROGRESS flag
    while any comment still starts with it (it is edited in place when finished), whether the head moved past any reviewed range, and
    `UNPARSED <id>` for a comment that names a result or findings block it cannot read."""
    import findings  # noqa: PLC0415  # justified: findings.py imports this module, so the import cannot be at the top

    results, rounds, kinds, progress, unparsed = {}, [], {}, [], []
    esc, accepted, bodies = None, None, {}  # (comment id, ruling), the head an `accepted:` comment names
    for c in comments:
        body, cid = c["body"], c.get("id", "?")
        marker = body.partition("# metrics:round")[2] if re.match(r"\s*`?accepted:", body) else ""
        accepted = (ACCEPTED_ROW_RE.findall(marker) or [accepted])[-1]
        if body.lstrip().startswith("ROUND IN PROGRESS"):
            progress.append(cid)
            continue
        if findings.RESULT_HEADER_RE.search(body):
            fields = findings.result_fields(body)
            if fields.get("role") == "escalation-reviewer":
                ruling = ESCALATION_RULING_RE.search(body)
                esc = (cid, ruling.group(1).lower() if ruling else "?")
            if fields.get("status"):
                results[(fields.get("role", "?"), fields.get("session", "?"))] = fields  # a later one of the same session replaces it
            else:
                unparsed.append(cid)
        if findings.FINDINGS_HINT_RE.search(body):
            try:
                got = findings.rounds([c], strict=True)
            except findings.FindingsError:
                unparsed.append(cid)
                continue
            rounds += got
            bodies.update({r.cid: body for r in got})
            for r in got:  # R2-01: whose verdict it is: the kind of its finding ids, else of the comment's WORKER-RESULT role
                ids = [f["id"][0] for f in r.findings]
                role = findings.result_fields(body).get("role", "")
                kinds[r.cid] = ids[0] if ids else "S" if "second" in role else "R" if "reviewer" in role else "?"
    owners = [r["needs_owner"] for r in results.values() if r.get("needs_owner", "none").lower() not in ("none", "")]  # the line shows a missing one as `?`
    facts: dict[str, Any] = {
        "round": None,
        "verdicts": [],
        "above_nit": 0,
        "progress": bool(progress),
        "unparsed": bool(unparsed),
        "reviewed": None,
        "goldens": None,
        "needs_owner": owners,
        "batch_round": None,
        "escalation": None,
        "accepted": accepted,
        "disputed": 0,
        "held": {},
    }
    if not (results or rounds or progress or unparsed):
        return None, facts
    parts = []
    for res in results.values():
        branch = res.get("branch", "?").replace(" @ ", "@").replace(" ", "")
        who = f"status={res['status']} role={res.get('role', '?')} session={res.get('session', '?')}"
        parts.append(f"{who} branch={branch} needs_owner={res.get('needs_owner', '?')}")
    if rounds:
        top = max(r.round for r in rounds)
        cur = [r for r in rounds if r.round == top]
        latest = {}  # R2-02: each id once; a record still open in either comment of the round wins
        for f in (f for r in cur for f in r.findings):
            if f["id"] not in latest or f.get("status") in findings.OPEN_STATUSES:
                latest[f["id"]] = f
        open_ = [f for f in latest.values() if f.get("status") in findings.OPEN_STATUSES]  # disputed is still open (#937 M1)
        counts = " ".join(f"{sev}={sum(f.get('severity') == sev for f in open_)}" for sev in findings.SEVERITIES)
        blocking = findings.open_above_nit(latest, findings.deferral_links(pr, comments))  # a deferral link removes a finding
        above = ",".join(sorted(blocking)) or "none"
        kinded = sorted({f"{kinds.get(r.cid, '?')}:{r.verdict}" for r in cur})
        verdicts = ",".join(kinded)
        parts.append(f"round={top} verdict={verdicts} open {counts} above_nit={above}")
        heads = {r.head for r in cur if r.head}  # two reviewers at two heads: no one reviewed head
        last = max((r.cid for r in cur if isinstance(r.cid, int)), default=0)
        disputes = {
            m.upper()
            for c in comments
            if isinstance(c.get("id"), int) and c["id"] > last and findings.result_fields(c["body"]).get("role", "") not in findings.ROUND_ROLES
            for line in DISPUTE_LINE_RE.findall(c["body"])
            for m in FINDING_ID_RE.findall(line)
        }
        facts.update(
            round=top, verdicts=kinded, above_nit=len(blocking), reviewed=heads.pop() if len(heads) == 1 else None, disputed=len(disputes & set(blocking))
        )
        marks = [n for r in cur for n in findings.batch_marks(bodies.get(r.cid, ""), top)]
        facts["batch_round"] = brd = max(marks, default=None)
        bad = {r.round for r in rounds if r.verdict == "changes_requested"}
        clean = {n for r in rounds if brd and r.round > top - brd and r.round not in bad for n in findings.batch_marks(bodies.get(r.cid, ""), r.round)}
        # an escalation must have run when round 4 or a later one before this one is not known to be clean
        over = any(n not in clean for n in range(pr_next.MAX_ROUNDS, brd)) if brd else top > pr_next.MAX_ROUNDS
        # a ruling older than the inbox window is not seen: never a second escalation (R1-01). In a later batch it is the earlier batch's
        # (top - brd rounds before this one, R1-02 of #1152): pr_next sends this batch's cap to the owner and its other rounds to fix rounds
        if esc is None and brd and top - brd >= pr_next.MAX_ROUNDS:
            facts["escalation"] = {"ruling": "?", "round": top - brd}
        elif esc is None and over:
            facts["escalation"] = {"ruling": "?", "round": None}
        if esc and isinstance(esc[0], int):
            facts["escalation"] = {"ruling": esc[1], "round": max((r.round for r in rounds if isinstance(r.cid, int) and r.cid < esc[0]), default=None)}
            if (facts["escalation"]["round"] or 0) >= top:  # the ruling covers this round and is final: no dispute goes back to a reviewer (R2-01)
                facts["disputed"] = 0
        judged = [r.goldens for r in cur if r.goldens]  # M1-256: the reviewer's goldens verdict; any not_intended of the round wins
        if judged:
            verdict = "not_intended" if any(m[0] == "not_intended" for m in judged) else "intended"
            facts["goldens"] = verdict
            parts.append(f"goldens={verdict}({','.join(sorted({f for m in judged for f in m[1]}))})")
        head = str((pr.get("head") or {}).get("sha", ""))
        moved = [r.head for r in cur if r.head and not head.startswith(r.head)]
        if moved:
            parts.append(f"HEAD MOVED after reviewed {','.join(sorted(set(moved)))}")
    if progress:
        parts.append("ROUND IN PROGRESS")
    parts += [f"UNPARSED {cid}" for cid in unparsed]
    return f"#{pr['number']} results: " + " | ".join(parts), facts


def _pr_inputs(texts: dict[str, str]) -> tuple[list[dict[str, Any]], list[dict[str, Any]]] | None:
    """(the open PRs, the OWNER comments since the cursor, oldest first) when both inputs are usable, else None (never read as no items, R1-02)."""
    if "inbox-comments.json" not in texts or "open-prs.json" not in texts:
        return None
    try:
        prs = json.loads(texts["open-prs.json"])
        comments = _flat(json.loads(texts["inbox-comments.json"]))
    except (json.JSONDecodeError, FetchError):
        return None
    if not isinstance(prs, list):
        return None
    return [p for p in prs if isinstance(p, dict) and isinstance(p.get("number"), int)], _owner_comments(comments)


def _owner_comments(comments: list[Any]) -> list[dict[str, Any]]:
    """The OWNER comments of a list, oldest first; other authors' text is never read as a round."""
    mine = [c for c in comments if isinstance(c, dict) and c.get("author_association") == "OWNER" and isinstance(c.get("body"), str)]
    return sorted(mine, key=lambda c: (str(c.get("created_at", "")), c.get("id", 0) if isinstance(c.get("id"), int) else 0))


def results_section(texts: dict[str, str]) -> str | None:
    """The `## PR results` lines of the usable inbox comments and open PRs in `texts`; None when there is nothing to say, a `not read`
    section when an input is unusable (never shown as no items, R1-02)."""
    got = _pr_inputs(texts)
    if got is None:
        return "## PR results\nnot read (an input is unusable, see the problems above)"
    prs, mine = got
    lines = [ln for pr in prs if (ln := results_line(pr, [c for c in mine if _issue_number(c) == pr["number"]]))]
    return "## PR results\n" + "\n".join(lines) if lines else None


CI_OK = ("success", "neutral", "skipped")


def _ci(runs: object, draft: bool = False) -> str | None:
    """green, red (a finished run that is not ok) or pending; None when the PR has no check runs (CI unknown).
    Only the latest run of a check counts. On a ready PR a slow job that is missing or skipped has not run yet (7956734919)."""
    if not isinstance(runs, list) or not runs:
        return None
    latest = merge_ready.latest_runs(runs)
    done = [r for r in latest if r.get("status") == "completed"]
    if any(r.get("conclusion") not in CI_OK for r in done):
        return "red"
    return "pending" if len(done) < len(latest) or not draft and merge_ready.slow_unrun(latest) else "green"


def _only_main(follow: Follow, number: int, reviewed: str, head: str) -> bool:
    """Whether every commit after `reviewed` (the reviewed or the approved commit) is an update-branch merge of main by merge_ready's rule (git's
    automatic merge, nothing added), the rule `spawn_msg.py recheck` takes such a head by (M2-295). False without a merge_tree_for; an unreadable
    answer raises."""
    api, repo = follow["api"], follow["repo"]
    if not follow.get("merge_tree_for"):
        return False
    commits = api.pages(f"repos/{repo}/pulls/{number}/commits")
    approved = [c["sha"] for c in commits if c["sha"].startswith(reviewed)]
    if len(approved) != 1:
        return False
    merge_tree = follow["merge_tree_for"](number)
    return not merge_ready.update_branch_problems(api, repo, merge_ready.BASE, head, approved[0], commits, merge_tree)


def _stands(follow: Follow | None, number: int, body: str, approved: str, head: str) -> bool:
    """Whether the batch approval `body`, of the commit `approved`, stands for the later `head` (ORCHESTRATION 7.5 D2). False for the head itself (the
    record names it), offline, when a read fails, and for the orchestrator's own low-risk record: merge_ready.py runs its facts at `approved`, where the
    round of the re-check no longer passes."""
    if any(merge_ready.LOW_RISK_NOTE_RE.fullmatch(x) for x in merge_ready.approval_notes(body)):
        return False
    if not follow or not follow.get("api") or len(approved) < 7 or head.startswith(approved):
        return False
    return bool(_try(lambda: _only_main(follow, number, approved, head)))


def _delta(follow: Follow, number: int, reviewed: str, head: str) -> dict[str, Any] | None:
    """{lines, files, merge, only_main} of reviewed..head; None when it is not a run of commits ahead of the reviewed head that can be told:
    a compare that is cut (main brought too much) still counts when the head only took main, and then its lines and files are not all of it."""
    c = follow["api"].get(f"repos/{follow['repo']}/compare/{reviewed}...{head}")
    commits, files = c["commits"], c["files"]
    if c["status"] not in ("ahead", "identical"):
        return None
    cut = c["total_commits"] != len(commits) or len(files) >= 300  # 300 files: the list is cut
    merge = any(len(m.get("parents", [])) > 1 for m in commits)
    only_main = (merge or cut) and bool(_try(lambda: _only_main(follow, number, reviewed, head)))  # a failed read is new work
    if cut and not only_main:
        return None
    return {
        "lines": sum(f["additions"] + f["deletions"] for f in files),
        "files": [f["filename"] for f in files],
        "merge": merge,
        "only_main": only_main,
    }


class _Reads:
    """`api` that notes a failed read: merge_ready.py's checks turn one into a refusal, or fall back, where pr_next.py wants a rerun."""

    def __init__(self, api: Any) -> None:
        self.api, self.failed = api, False

    def get(self, path: str) -> Any:
        try:
            return self.api.get(path)
        except merge_ready.ApiError:
            self.failed = True
            raise


def _refusals(follow: Follow, base: str, head: str, files: list[dict[str, Any]]) -> dict[str, list[str]] | None:
    """pr_next.py's `refusals` (M2-415), by merge_ready.py's own checks of a `general` merge: its content checks, and tasks_problems when the PR
    changes the task rows. None (or an exception) when a read fails, so the checks were not run."""
    api, repo = _Reads(follow["api"]), follow["repo"]
    content = merge_ready.general_content_problems(api, repo, base, head, files)
    names = [n for f in files for n in (f["filename"], f.get("previous_filename")) if n]
    tasks = []
    if any(n == merge_ready.TASKS_TOML or n.startswith(merge_ready.TASKS_DONE) for n in names):
        tasks = merge_ready.tasks_problems(api, repo, merge_ready.tasks_base(api, repo, base, head), head, files)
    return None if api.failed else {"content": content, "tasks": tasks}


def _try[R](fn: Callable[[], R]) -> R | None:
    try:
        return fn()
    except (merge_ready.ApiError, ValueError, KeyError, TypeError, AttributeError):
        return None


def _with_history(pr: dict[str, Any], facts: dict[str, Any], history: dict[str, Any]) -> dict[str, Any]:
    """The comment-side `facts` of a PR whose window has no round comment, read again over all its comments in `history` (pr-history.json,
    M2-292). HistoryError, never no rounds, when the file holds no list for the PR.
    A question for the owner posted before the newest round is over; one of that round or after it still holds. A ROUND IN PROGRESS or
    unreadable comment can belong to the round after the last one finished before it, or to that last one (two reviewers): it is over only
    when a later round than that is finished. Otherwise it holds the NEXT line, also when its reviewer died (fail closed); `held` then names
    the ids of those a finished round comment followed, so the orchestrator can read them (R1-01 of #1561)."""
    found = history.get(str(pr["number"]))
    if not isinstance(found, list):
        raise HistoryError(f"{HISTORY_FILE} does not hold the comments of PR {pr['number']}: its older review rounds are not known")
    comments = _owner_comments(found)
    read = [(c, results_parts(pr, [c])[1]) for c in comments]
    top = max((f["round"] for _, f in read if f["round"] is not None), default=0)
    live: list[dict[str, Any]] = []
    done, start = 0, None  # done: the highest round finished so far; start: where the newest round's comments begin
    markers: list[tuple[Any, dict[str, Any]]] = []
    followed = 0  # the held comments with no round; followed: how many of them a finished round comment came after
    for c, f in read:
        if f["round"] is not None:
            done = max(done, f["round"])
            start = len(live) if start is None and f["round"] == top else start
            followed = len(markers)
        elif f["progress"] or f["unparsed"]:
            if top > done + 1:
                continue
            markers.append((c.get("id", "?"), f))
        live.append(c)
    older = results_parts(pr, live)[1]
    asked = results_parts(pr, live[start or 0 :])[1]["needs_owner"]
    return {
        **older,
        "needs_owner": list(dict.fromkeys([*facts["needs_owner"], *asked])),
        "progress": facts["progress"] or older["progress"],
        "unparsed": facts["unparsed"] or older["unparsed"],
        "held": {kind: [cid for cid, f in markers[:followed] if f[kind]] for kind in ("progress", "unparsed")},
    }


def pr_facts(
    pr: dict[str, Any],
    comments: list[dict[str, Any]],
    checks: dict[str, Any],
    state: dict[str, Any],
    state_comments: list[Any],
    follow: Follow | None,
    history: dict[str, Any],
) -> dict[str, Any]:
    """The FACTS of pr_next.py for one open PR (M1-263.1): the comment-side ones from results_parts of the window's `comments`, or of the
    PR's `history` when the window has no round (_with_history); ci from `checks` (pr-checks.json),
    the holder (a running session of the branch row) and the row's reviewed_through from the state body `state`, the `batch approval:`
    records of the state comments, and from the `follow` api (null offline, so a full reviewer and no record of an older head stands) the PR's
    files, the reviewed..head compare and whether each record of an older head stands (D2)."""
    _, facts = results_parts(pr, comments)
    if facts["round"] is None:
        facts = _with_history(pr, facts, history)
    n, ref, head = pr["number"], (pr.get("head") or {}).get("ref"), str((pr.get("head") or {}).get("sha", ""))
    row: dict[str, Any] = next((b for b in state.get("branches", []) if b.get("pr") == n or b.get("name") == ref), {})
    running = {s.get("id") for s in state.get("sessions", []) if s.get("status") == "running"}
    reviewed = facts["reviewed"] or (None if facts["round"] else row.get("reviewed_through"))
    records = [
        (c, sha)
        for c in state_comments
        if isinstance(c, dict) and c.get("author_association") == "OWNER" and isinstance(c.get("id"), int) and isinstance(c.get("body"), str)
        for num, sha in merge_ready.approval_entries(c["body"])
        if num == n
    ]
    approvals = [{"id": c["id"], "head": sha, "stands": _stands(follow, n, c["body"], sha, head)} for c, sha in records]
    api, repo = (follow or {}).get("api"), (follow or {}).get("repo")
    files = _try(lambda: api.pages(f"repos/{repo}/pulls/{n}/files")) if api else None
    delta = _try(lambda: _delta(follow, n, reviewed, head)) if follow and api and facts["round"] and reviewed and not head.startswith(reviewed) else None
    labels = [x["name"] for x in pr.get("labels") or [] if isinstance(x, dict) and isinstance(x.get("name"), str)]
    base = (pr.get("base") or {}).get("ref") or merge_ready.BASE
    ci = _ci(checks.get(str(n)), bool(pr.get("draft")))
    mergeable = not pr.get("draft") and ci == "green"  # pr_next.py reads `refusals` for no other PR
    refusals = _try(lambda: _refusals(follow, base, head, files)) if mergeable and follow and isinstance(files, list) else None
    return {
        **facts,
        "number": n,
        "head": head,
        "draft": bool(pr.get("draft")),
        "ci": ci,
        "reviewed": reviewed,
        "files": files if isinstance(files, list) else None,
        "refusals": refusals,
        "labels": labels,
        "delta": delta,
        "holder": row.get("holder") if row.get("holder") in running else None,
        "approvals": approvals,
    }


def digest_facts(dest: str | Path, number: int, follow: Follow | None = None) -> dict[str, Any]:
    """The FACTS of pr_next.py for open PR `number` from the saved digest in dest (M1-263.2: `pr_next.py refusal --digest DIR --pr N`), the facts
    `next_section` reads; offline unless `follow` is given, so files and delta are unknown. ValueError for a PR that is not open or an input that is
    missing, unreadable or invalid (never a guess)."""
    texts, problems = read_inputs(Path(dest))
    needed = ("open-prs.json", "inbox-comments.json", "pr-checks.json", "state-comments.json", "state.md", HISTORY_FILE)
    bad = [x for x in needed if x not in texts]
    if bad:
        raise ValueError(f"digest {dest}: {', '.join(bad)} unusable ({'; '.join(problems)[:200] or 'not read'})")
    try:
        state = state_body.load(texts["state.md"])
        checks = json.loads(texts["pr-checks.json"])
        state_comments = _flat(json.loads(texts["state-comments.json"]))
        history = json.loads(texts[HISTORY_FILE])
        got = _pr_inputs(texts)
    except (json.JSONDecodeError, FetchError, state_body.StateError, ValueError, KeyError, TypeError) as e:
        raise ValueError(f"digest {dest}: an input cannot be read ({type(e).__name__})") from None
    if got is None or not isinstance(checks, dict) or not isinstance(state, dict):
        raise ValueError(f"digest {dest}: an input cannot be read")
    prs, mine = got
    pr = next((p for p in prs if p["number"] == number), None)
    if pr is None:
        raise ValueError(f"digest {dest}: PR {number} is not open in open-prs.json")
    try:
        return pr_facts(pr, [c for c in mine if _issue_number(c) == number], checks, state, state_comments, follow, history)
    except HistoryError as e:
        raise ValueError(f"digest {dest}: {e}") from None
    except (KeyError, TypeError, AttributeError, IndexError) as e:
        raise ValueError(f"digest {dest}: the facts of PR {number} cannot be read ({type(e).__name__})") from None


def next_section(texts: dict[str, str], state: dict[str, Any] | None, follow: Follow | None, problems: list[str]) -> str:
    """The `## PR next` section: one `#N NEXT: <step>` line per open PR (pr_next.next_step of pr_facts). A PR whose facts it cannot read is a
    full reviewer, never a missing line; an unusable input is `not read` (never no items), and so is the line of a PR whose older rounds
    pr-history.json lacks (a problem is added)."""
    unread = "## PR next\nnot read (an input is unusable, see the problems above)"
    got = _pr_inputs(texts)
    try:
        checks = json.loads(texts["pr-checks.json"]) if "pr-checks.json" in texts else None
        state_comments = _flat(json.loads(texts["state-comments.json"])) if "state-comments.json" in texts else None
    except (json.JSONDecodeError, FetchError):
        return unread
    if got is None or state is None or not isinstance(checks, dict) or state_comments is None or HISTORY_FILE not in texts:
        return unread
    history = json.loads(texts[HISTORY_FILE])  # read_inputs keeps the file only when it is a JSON map
    prs, mine = got
    lines = []
    for pr in sorted(prs, key=lambda p: p["number"]):
        try:
            window = [c for c in mine if _issue_number(c) == pr["number"]]
            step = pr_next.next_step(pr_facts(pr, window, checks, state, state_comments, follow, history))
        except HistoryError as e:
            problems.append(str(e))
            step = "not read: the older review rounds of this PR are not known (see the problems above)"
        except (KeyError, TypeError, AttributeError, ValueError, IndexError) as e:
            step = f"reviewer (full): the facts could not be read ({type(e).__name__})"
        lines.append(f"#{pr['number']} NEXT: {step}")
    return "## PR next\n" + ("\n".join(lines) or "none")


SESSION_RE = re.compile(r"session_[A-Za-z0-9]+")
METRICS_RE = re.compile(r"\s*(?:```[^\n]*\n\s*)?#\s*metrics:")  # a `# metrics:<kind>` block, bare or fenced (agent_metrics.MARKER)
COMMENT_LINE_CHARS = 150  # M1-253.2: the first line of a state comment is cut there
CLAIM_KINDS = ("handover-ack", "takeover")
# the claimant is the first session id on the claim's first line, 40 characters after `kind:` at most (`orchestrator #N` may come first)
CLAIMANT_RE = re.compile(r"\s*`?(?:handover-ack|takeover)`?[ \t]*:[^\n]{0,40}?`?(session_[A-Za-z0-9]+)")
OWNER_DECISION_RE = re.compile(r"\s*decision \(owner\b")  # the owner's records; every agent comment is posted from the owner's account too


def _kind(body: str) -> str:
    m = re.match(r"\s*`?([A-Za-z][A-Za-z0-9-]*)", body)
    kind = m.group(1) if m else ""
    return "handover-addendum" if kind == "handover" and re.match(r"\s*`?handover\s+addendum\b", body) else kind  # an addendum is no handover


def _minutes(delta: timedelta) -> int:
    return int(delta.total_seconds() // 60)


def _age(minutes: int) -> str:
    return f"{minutes // 60} h {minutes % 60} min" if minutes >= 60 else f"{minutes} min"


def lock_section(me: str, data: dict[str, Any], comments: list[Any], now: datetime) -> tuple[list[str], bool]:
    """(lines, lost): the ORCHESTRATION 5.3 verdict for session `me` from the state body `data`, the state comments (REST dicts) and `now`,
    then the 1.1 check-in line. A claim is a comment whose first word is `handover-ack` or `takeover`, by the first session id in its body.
    Only claims after the latest `handover` count; an ack after the latest `handover-released` loses; a takeover counts when it was posted more
    than 4 h (nothing in flight) or 90 min (a running row) after the body's `Updated:`, or names the session the body now names, or cites
    (`decision <id>`) an OWNER-account comment that starts `decision (owner`.
    A takeover outranks the acks of the lease it replaced (one found valid against the body outranks the one the body records), and within a kind the
    lowest id wins. The named holder loses only to a winning takeover (an ack for its own handover is no loss). Raises ValueError on a
    comment that is not an API comment."""
    rows = []
    for c in comments:
        if not isinstance(c, dict) or type(c.get("id")) is not int or not isinstance(c.get("body"), str) or not isinstance(c.get("created_at"), str):
            raise ValueError(f"not a comment with id, body and created_at: {str(c)[:60]}")
        try:
            at = datetime.fromisoformat(c["created_at"].replace("Z", "+00:00"))
        except ValueError as e:
            raise ValueError(f"comment {c['id']}: created_at {c['created_at']!r} is not a time") from e
        rows.append((c["id"], _kind(c["body"]), c["body"], c.get("author_association"), at))
    rows.sort()
    handover = max((r[0] for r in rows if r[1] == "handover"), default=0)
    released = max((r[0] for r in rows if r[1] == "handover-released" and r[0] > handover), default=0)
    owner_decisions = {r[0] for r in rows if r[1] == "decision" and r[3] == "OWNER" and OWNER_DECISION_RE.match(r[2])}
    updated = (
        datetime.fromisoformat(data["updated"]["at"].replace("Z", "+00:00"))
        if data["updated"]["at"].count(":") == 2
        else datetime.strptime(data["updated"]["at"], "%Y-%m-%dT%H:%MZ").replace(tzinfo=UTC)
    )
    in_flight = any(s["status"] == "running" for s in data["sessions"])
    limit = 90 if in_flight else 240
    holder = data["orchestrator"]["session"]

    def dead_at(when: datetime) -> bool:
        return _minutes(when - updated) > limit

    claims, notes = [], []
    for cid, kind, body, _assoc, at in rows:
        if cid <= handover or kind not in CLAIM_KINDS:
            continue
        m = CLAIMANT_RE.match(body)
        if not m:
            notes.append(f"NOTE: comment {cid} is a {kind} without a session id right after the keyword and its colon; it is not counted")
            continue
        if kind == "handover-ack" and released and cid > released:
            continue
        claimant = m.group(1)
        # a takeover counts when its taker is the session the body now names (the body records the win, and the taker's new `Updated:`
        # would otherwise hide it from a revived holder), when posted while the lease was presumed dead, or when it cites an owner decision
        if kind == "takeover" and claimant != holder and at <= updated:
            continue  # posted before the body's `Updated:` it belongs to an older lease than the one the body records
        if kind == "takeover" and not (claimant == holder or dead_at(at) or owner_decisions & {int(n) for n in re.findall(r"decision\s+(\d+)", body)}):
            continue
        claims.append((cid, kind, claimant, 0 if kind == "handover-ack" else 1 if claimant == holder else 2))
    if holder == me:
        claims = [c for c in claims if c[1] == "takeover" and c[2] != me]
    claims.sort(key=lambda c: (-c[3], c[0]))  # a valid takeover outranks the acks of the lease it replaced; a takeover found valid against the body
    # outranks the one the body records (a later taker replaced it); within a tier the lowest id wins
    lines, lost = [], False
    if claims and claims[0][2] != me:
        lines.append(f"LOCK: lost to {claims[0][2]} (comment {claims[0][0]})")
        lost = True
    elif holder == me:
        lines.append("LOCK: held")
    elif claims:  # my claim won; an ack does not change `Orchestrator:` until the release (5.2 steps 4 and 5)
        lines.append("LOCK: claimed (waiting for handover-released)" if claims[0][1] == "handover-ack" and not released else "LOCK: held")
    else:
        lines.append(f"LOCK: not named (the body names {holder}; no winning claim of {me})")
    if lines[0].startswith("LOCK: not named") and _minutes(now - updated) > limit:
        lines.append(f"LOCK: holder {holder} presumed dead if not working (Updated {_age(_minutes(now - updated))})")
    lines += notes
    lines.append("CHECK-IN: 45 min" if in_flight else "CHECK-IN: 3 h")
    return lines, lost


def comments_section(data: dict[str, Any], comments: list[Any]) -> str:
    """M1-253.2 (#1015): the `## State comments` section, from the state body `data` and the state comments (REST dicts): the comments after
    the latest `handover` and not before the body's `Inbox since:` cursor, one `<id> <first line>` each (cut at COMMENT_LINE_CHARS), metrics blocks
    only counted. Raises ValueError on a comment without an id and body."""
    since = data["inbox_since"]  # R1-01: the previous `Next since:`, not Updated: (written after the fetch)
    rows = []
    for c in comments:
        if not isinstance(c, dict) or type(c.get("id")) is not int or not isinstance(c.get("body"), str):
            raise ValueError(f"not a comment with id and body: {str(c)[:60]}")
        rows.append(c)
    rows.sort(key=lambda c: c["id"])
    handover = max((c["id"] for c in rows if _kind(c["body"]) == "handover"), default=0)
    cut = since.replace("Z", ":00Z") if since.count(":") == 1 else since  # same-length UTC times compare as text
    live = [c for c in rows if c["id"] >= handover]
    shown = [c for c in live if not isinstance(c.get("created_at"), str) or c["created_at"] >= cut]  # no time: cannot be cut, so shown
    older = len(live) - len(shown)
    metrics = [c for c in shown if METRICS_RE.match(c["body"])]
    lines = ["## State comments"]
    for c in shown:
        if c not in metrics:
            first = next((ln.strip() for ln in c["body"].splitlines() if ln.strip()), "")
            lines.append(f"{c['id']} " + (first if len(first) <= COMMENT_LINE_CHARS else first[:COMMENT_LINE_CHARS] + "…"))
    if len(lines) == 1:
        lines.append(f"none since the body's Inbox since {since}")
    tail = [f"{len(metrics)} metrics comment{'s' if len(metrics) != 1 else ''} left out"] if metrics else []
    tail += [f"{older} earlier comment{'s' if older != 1 else ''} not shown"] if older else []
    return "\n".join(lines + ([f"({'; '.join(tail)})"] if tail else []))


def _comments_part(texts: dict[str, str], data: dict[str, Any] | None, problems: list[str]) -> str:
    unread = "## State comments\nnot read (see the problems above)"
    if data is None or "state-comments.json" not in texts:
        return unread
    try:
        loaded = json.loads(texts["state-comments.json"])
        if not isinstance(loaded, list):
            raise ValueError("state-comments.json is not a list")
        return comments_section(data, _flat(loaded))
    except (ValueError, FetchError) as e:
        problems.append(f"state comments not read: {e}")
        return unread


def _lock_lines(me: str, dest: Path, texts: dict[str, str], data: dict[str, Any] | None, problems: list[str]) -> tuple[list[str], bool]:
    """(lines, lost) of the `--me` verdict; a missing or unusable input is a problem and no verdict, never `held`."""
    if data is None or "state-comments.json" not in texts:
        problems.append("LOCK not checked: the state body or state-comments.json is unusable (see the problems above)")
        return [], False
    try:
        comments = _flat(json.loads(texts["state-comments.json"]))
        if not isinstance(json.loads(texts["state-comments.json"]), list):
            raise ValueError("state-comments.json is not a list")
        stamp = (dest / "fetched-at.txt").read_text(encoding="utf-8").strip() if (dest / "fetched-at.txt").is_file() else ""
        now = datetime.fromisoformat(stamp.replace("Z", "+00:00")) if stamp else datetime.now(UTC)
        return lock_section(me, data, comments, now)
    except (ValueError, TypeError, FetchError) as e:
        problems.append(f"LOCK not checked: {e}")
        return [], False


def digest(dest: str | Path, fetch_notes: Iterable[str] = (), follow: Follow | None = None, me: str | None = None) -> tuple[str, int]:
    """(text, exit code) for the saved inputs in dest: 3 an accident hit, 1 a problem, else 0; fetch_notes: the NOTE lines of the fetch."""
    head, sections, code = digest_parts(dest, fetch_notes, follow, me)
    return "\n".join([*head, "\n\n".join(sections), "", f"Fetched files: {dest}"]) + "\n", code


def digest_parts(dest: str | Path, fetch_notes: Iterable[str] = (), follow: Follow | None = None, me: str | None = None) -> tuple[list[str], list[str], int]:
    """(head lines, sections, exit code) of the digest: the lines before the first section, then one `## Name` text per section, so that
    handover_check.py start (M2-237.2) takes the ones it prints without reading headings back out of other people's text."""
    dest = Path(dest)
    texts, problems = read_inputs(dest)
    notes: set[str] = set(fetch_notes)
    sections: list[str] = []
    data = None
    out: str | None

    count = None
    comments_file = dest / "comments.txt"
    if comments_file.is_file():
        raw = comments_file.read_text(encoding="utf-8").strip()
        if raw.isdigit():
            count = raw
        else:
            problems.append(f"comments.txt is not a comment count ({raw[:30]!r}); the rotation limit is not checked")
    else:
        notes.add("NOTE: comments.txt is absent, so the rotation limit is not checked")

    if "state.md" in texts:
        args = [HERE / "state_body.py", "validate"] + (["--comments", count] if count else []) + [dest / "state.md"]
        code, out, err = run_script(args)
        if code == 0:
            data = state_body.load(texts["state.md"])
            sections.append(f"## State\n{out}")
        else:
            problems.append("the state body is invalid (state_body.py validate): " + err.replace("\n", "; "))

    script, why = tasks_script(dest)
    if why:
        problems.append(why)
    for command in ("ready", "review"):
        missing = [n for n in ("state.md", "tasks.toml", *SEARCH_FILES) if n not in texts] + (["tasks.py"] if why else [])
        if missing:
            sections.append(f"## {command.capitalize()}\nnot run: {', '.join(missing)} unusable (see the problems above)")
            continue
        out, failed = run_tasks(dest, script, command, notes)
        if failed:
            problems.append(failed)
            sections.append(f"## {command.capitalize()}\nnot available: {failed}")
        else:
            sections.append(f"## {command.capitalize()}\n{out}")

    missing = [n for n in ("tasks.toml", *SEARCH_FILES) if n not in texts] + (["tasks.py"] if why else [])
    if missing:
        sections.append(f"## Drift\nnot run: {', '.join(missing)} unusable (see the problems above)")
    else:
        out, failed = run_tasks(dest, script, "drift", notes)  # drift lines are not an accident: the exit status stays as it is
        if failed:
            problems.append(failed)
            sections.append(f"## Drift\nnot available: {failed}")
        else:
            assert out is not None  # run_tasks gives an output when it gives no problem
            extra = missed_closes(texts, data["inbox_since"] if data else None)
            if extra:  # M1-271: the ones merge_ready.py should have closed; tasks.py's own "no drift" would be wrong beside them
                out = "\n".join([ln for ln in out.splitlines() if ln.strip() != "no drift"] + extra)
            sections.append(f"## Drift\n{out}")

    since = data["inbox_since"] if data else None
    usable = all(n in texts for n in INBOX_FILES)
    if since is None:
        problems.append("inbox not read: the state body has no usable `Inbox since:`; never shown as an empty inbox")
        sections.append("## Inbox\nnot read (see the problems above)")
    elif not usable:
        sections.append("## Inbox\nnot read (an inbox file is unusable, see the problems above)")
    else:
        args = [HERE / "collab_inbox.py", "--since", since]
        fetched = dest / "fetched-at.txt"
        if fetched.is_file() and fetched.read_text(encoding="utf-8").strip():
            args += ["--fetched-at", fetched.read_text(encoding="utf-8").strip()]
        if (dest / "collaborators.json").is_file():
            args += ["--collaborators", dest / "collaborators.json"]
        code, out, err = run_script([*args, *(dest / n for n in INBOX_FILES)])
        if code == 0:
            sections.append(f"## Inbox\n{out}")  # verbatim: its fences keep other people's text data
        else:
            problems.append(f"collab_inbox.py failed: {_why(err, code)}")
            sections.append("## Inbox\nnot read (collab_inbox.py failed, see the problems above)")

    hits = accident_part(texts, since, problems, sections, data, follow)
    sections.append(_comments_part(texts, data, problems))
    results = results_section(texts)
    if results:
        sections.append(results)
    sections.append(next_section(texts, data, follow, problems))

    ref = (data or {}).get("tasks_ref", "?")
    issue: int | str
    try:
        issue = saved_state_issue(dest / STATE_ISSUES)
    except ValueError as e:
        issue = "?"
        problems.append(str(e))
    lines = [f"# Wake digest: state issue #{issue}, tasks ref {ref}", ""]
    lost = False
    if me:
        lock_lines, lost = _lock_lines(me, dest, texts, data, problems)
        lines += lock_lines
        if lock_lines:
            lines.append("")
    lines += [f"ACCIDENT: {h}" for h in hits]  # a hit prints first (7.6 item 2)
    lines += [f"PROBLEM: {p}" for p in problems]
    lines += sorted(notes)
    if problems or notes:
        lines.append("")
    return lines, sections, 4 if lost else 3 if hits else 1 if problems else 0


def fetch_live(dest: str | Path) -> tuple[list[str], Follow]:
    """Fetch every input into dest from this repository: (the fetch's NOTE lines, the `follow` api of the accident check and PR next)."""
    slug = repo_slug.resolve()
    notes = fetch(dest, make_runner(), slug)
    return notes, {"api": merge_ready.GhApi(), "repo": slug, "base": merge_ready.BASE, "merge_tree_for": merge_ready.GitMergeTree}


def fetch_failure(title: str, dest: str | Path, e: Exception) -> str:
    """The text printed when fetch_live raised `e`: never an empty digest."""
    what = "FETCH FAILED" if isinstance(e, FetchError) else "NO REPOSITORY"
    issue: int | str
    try:
        issue = saved_state_issue(Path(dest) / STATE_ISSUES)
    except ValueError:
        issue = "?"
    return f"# {title}: state issue #{issue}\n\nPROBLEM: {what}: {e}\n\nFetched files: {dest}"


def _session_arg(v: str) -> str:
    if not SESSION_RE.fullmatch(v):
        raise argparse.ArgumentTypeError(f"{v!r} is not a session id (session_ and letters or digits)")
    return v


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="One wake digest: ready and review lists, state check, collaborator inbox.")
    ap.add_argument("--offline", metavar="DIR", help="read saved JSON from DIR instead of fetching (no network)")
    ap.add_argument("--me", metavar="SESSION", type=_session_arg, help="print the 5.3 lock verdict and the check-in cadence for this session id first")
    a = ap.parse_args(argv)
    fetch_notes: list[str] = []
    follow: Follow | None = None
    if a.offline is not None:
        dest = Path(a.offline)
        if not dest.is_dir():
            print(f"error: --offline {a.offline}: not a directory", file=sys.stderr)
            return 2
    else:
        dest = make_dir()
        try:
            fetch_notes, follow = fetch_live(dest)
        except (repo_slug.RepoSlugError, FetchError) as e:
            print(fetch_failure("Wake digest", dest, e))
            return 1
    text, code = digest(dest, fetch_notes, follow, a.me)
    sys.stdout.write(text)
    return code


if __name__ == "__main__":
    sys.exit(main())
