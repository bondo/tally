#!/usr/bin/env python3
"""The light accident check of ORCHESTRATION.md 7.6 item 2, (a) to (e), and the open PRs' states (M1-157).

Pure judgement of parsed REST answers; orch_wake.py fetches them and prints the result. It only reports: no revert, no label or
branch change. `inputs` maps a file name (without .json) to what the fetch saved:
  open-prs        single-PR objects of every open PR (draft, mergeable_state, labels, head.sha/ref/repo)
  merged-prs      single-PR objects of the PRs merged since the cursor (merged_by, labels and head.sha for (c))
  closed-issues   single-issue objects of the `[owner]` issues closed since the cursor (closed_by)
  state-comments  the comments of the current and the previous state issue (records of 7.6 item 2(c))
  pr-notes        {pr number: comments of the PR}, for the PRs with a CI-steering label: the records on the PR itself (label_notes.py)
  pr-checks       {pr number: check runs of the head}
  pr-commits      {pr number: API commit list}, for the PRs whose head branch is an agent branch
  agent-branches  the names of the state issue body's `branches` rows (listed_branches); not a file, orch_wake.py reads them from state.md
  pr-branches     {pr number: 200 or 404}, whether the head branch exists
An input that cannot be judged (missing key, null where a login belongs, an odd status) is a problem, never a clean check.
Functions return (hits, problems) or (lines, problems).
"""

from __future__ import annotations

import re
import sys
from collections.abc import Callable, Container
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import collab_inbox  # noqa: E402  # justified: must follow the sys.path insert above
import label_notes  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above

AGENT_NAME = "Claude"
AGENT_EMAIL = "noreply@anthropic.com"
STEERING_LABELS = ("golden-update", "big-pr")  # CI-steering labels (7.6 item 2(c)); golden-update's record also names the head SHA
OWNER_TITLE = "[owner]"
MIN_SHA = 7


def _login(obj: object) -> str | None:
    user = obj if isinstance(obj, dict) else {}
    return user.get("login") if isinstance(user.get("login"), str) else None


def listed_branches(state: object) -> list[str]:
    """7.6 item 2(e), owner decision 7403202708 item 1 on #545: the agent branches are the state body's `branches` rows (names), not a
    name prefix. `state` is the state block (state_body.load); anything that is no row with a name is left out."""
    rows = state.get("branches") if isinstance(state, dict) else None
    return [r["name"] for r in rows if isinstance(r, dict) and isinstance(r.get("name"), str) and r["name"]] if isinstance(rows, list) else []


def agent_pr(pr: dict[str, Any], names: Container[str]) -> bool:
    """7.6 item 2(e): the PR's head branch is one the state body lists, and lives in the base repository (a fork's branch of the same name is a
    collaborator's). An unreadable head or base repository does not exclude the PR: it is judged."""
    head: dict[str, Any] = pr["head"] if isinstance(pr.get("head"), dict) else {}

    def full(side: Any) -> object:
        return (side.get("repo") or {}).get("full_name") if isinstance(side, dict) else None

    head_repo, base_repo = full(head), full(pr.get("base"))
    return head.get("ref") in names and (head_repo is None or base_repo is None or head_repo == base_repo)


def _since(value: object, since: object) -> bool | None:
    """True when the API time `value` is at or after the cursor; None when it is no time."""
    try:
        return bool(collab_inbox.parse_ts(value) >= collab_inbox.parse_ts(since))
    except ValueError:
        return None


def foreign(commit: dict[str, Any], owner: str) -> bool:
    """7.6 item 2(e): neither the owner (author or committer login) nor the agent (author name and email); never by trailer or message."""
    if owner in (_login(commit.get("author")), _login(commit.get("committer"))):
        return False
    who = (commit.get("commit") or {}).get("author") or {}
    return not (who.get("name") == AGENT_NAME and str(who.get("email", "")).lower() == AGENT_EMAIL)


def _merged(prs: list[dict[str, Any]], since: object, owner: str, hits: list[str], problems: list[str]) -> None:
    for p in prs:
        when = _since(p.get("merged_at"), since)
        if when is None:
            problems.append(f"(a) merged PR #{p.get('number')} has no readable merged_at")
        elif when:
            by = _login(p.get("merged_by"))
            if by is None:
                problems.append(f"(a) PR #{p.get('number')} was merged but has no merged_by; cannot judge it")
            elif by != owner:
                hits.append(f"(a) PR #{p['number']} was merged by {by}, not the owner")


def _closed(issues: list[dict[str, Any]], since: object, owner: str, hits: list[str], problems: list[str]) -> None:
    for i in issues:
        if not str(i.get("title", "")).lower().startswith(OWNER_TITLE):
            continue
        when = _since(i.get("closed_at"), since)
        if when is None:
            problems.append(f"(b) issue #{i.get('number')} has no readable closed_at; cannot judge it")
        if not when:
            continue
        by = _login(i.get("closed_by"))
        if by is None:
            problems.append(f"(b) issue #{i.get('number')} is closed but has no closed_by; cannot judge it")
        elif by != owner:
            hits.append(f"(b) {OWNER_TITLE} issue #{i['number']} was closed by {by}, not the owner")


GOLDEN_RE = re.compile(r"^app/src/test/screenshots/.*\.png$")  # where the goldens live; a wireframe .png is not one


def _noted(sha: str, body: str) -> list[str]:
    return [t.lower() for t in re.findall(rf"\b[0-9a-fA-F]{{{MIN_SHA},40}}\b", body) if not sha.startswith(t.lower())]


def _follows(noted: str, head: str, commits: list[dict[str, Any]] | None, follow: dict[str, Any], problems: list[str], number: object) -> bool:
    """M1-228: True when every commit after `noted` up to `head` is an update-branch merge of main whose tree is git's automatic merge and which
    changes no golden .png (the D2 rule of merge_ready.py, reused). Anything unreadable is a problem and False, never a pass."""
    if not isinstance(commits, list) or not commits:
        problems.append(f"(c) PR #{number}: no commit list, so a golden-update note for {noted[:7]} cannot be followed to the head")
        return False
    if any(not isinstance(c.get("parents"), list) or not all(isinstance(q, dict) and isinstance(q.get("sha"), str) for q in c["parents"]) for c in commits):
        problems.append(f"(c) PR #{number}: the commit list has no parents; a golden-update note for {noted[:7]} cannot be followed to the head")
        return False
    approved = next((c["sha"] for c in commits if c["sha"].startswith(noted)), None)
    if approved is None:
        return False
    try:
        merge_tree = follow["merge_tree_for"](number) if follow.get("merge_tree_for") else follow["merge_tree"]
        bad = merge_ready.update_branch_problems(follow["api"], follow["repo"], follow["base"], head, approved, commits, merge_tree)  # type: ignore[no-untyped-call]  # justified: merge_ready is not typed yet
        if bad:
            if bad[0].startswith("cannot check"):
                problems.append(f"(c) PR #{number}: cannot follow the golden-update note {noted[:7]} to the head: {bad[0][:120]}")
            return False
        by = {c["sha"]: c for c in commits}
        later = _ancestors(head, by) - _ancestors(approved, by)
        for sha in sorted(later):
            files = follow["api"].get(f"repos/{follow['repo']}/compare/{by[sha]['parents'][0]['sha']}...{sha}").get("files")
            if not isinstance(files, list):
                raise merge_ready.MergeCheckError(f"no file list for merge {sha[:7]}")
            if len(files) >= merge_ready.COMPARE_FILES_CAP:  # the API lists at most this many, first page only: a longer list may be cut off
                raise merge_ready.MergeCheckError(f"the file list of merge {sha[:7]} may be cut off at {len(files)} files")
            if any(GOLDEN_RE.search(str(f.get(k))) for f in files for k in ("filename", "previous_filename")):
                return False
    except (merge_ready.MergeCheckError, merge_ready.ApiError, KeyError, TypeError) as e:
        problems.append(f"(c) PR #{number}: cannot follow the golden-update note {noted[:7]} to the head: {str(e)[:100]}")
        return False
    return True


def _ancestors(start: str, by: dict[str, dict[str, Any]]) -> set[str]:
    seen: set[str] = set()
    todo = [start]
    while todo:
        sha = todo.pop()
        if sha in by and sha not in seen:
            seen.add(sha)
            todo += [q["sha"] for q in by[sha].get("parents", [])]
    return seen


def _golden_push(noted: str, head: str, commits: list[dict[str, Any]] | None, follow: dict[str, Any], owner: str, problems: list[str], number: object) -> bool:
    """#886: the label and its note come before the held goldens can be pushed, so the note names the reviewed head. True only when the
    head is one commit (not a merge, not foreign) on the noted one that changes goldens only, and the PR changed no golden at the noted
    head. Goldens pushed before the note, or a second push, stay a hit."""
    by = {c["sha"]: c for c in commits or []}
    tip = by.get(head) or {}
    parents = tip.get("parents")
    parent = parents[0] if isinstance(parents, list) and len(parents) == 1 else None
    before = str(parent.get("sha", "")) if isinstance(parent, dict) else ""
    if not before.startswith(noted) or foreign(tip, owner):
        return False

    def names(span: str) -> list[str]:
        files = follow["api"].get(f"repos/{follow['repo']}/compare/{span}").get("files")
        if not isinstance(files, list) or len(files) >= merge_ready.COMPARE_FILES_CAP:
            raise merge_ready.MergeCheckError(f"the file list of {span[:20]} is missing or may be cut off")
        return [str(n) for f in files for n in (f.get("filename"), f.get("previous_filename")) if n is not None]

    try:
        pushed = names(f"{before}...{head}")
        return bool(pushed) and all(GOLDEN_RE.search(n) for n in pushed) and not any(GOLDEN_RE.search(n) for n in names(f"{follow['base']}...{before}"))
    except (merge_ready.MergeCheckError, merge_ready.ApiError, KeyError, TypeError, AttributeError) as e:
        problems.append(f"(c) PR #{number}: cannot judge the golden push on the noted {noted[:7]}: {str(e)[:100]}")
        return False


def _pr_records(label: str, number: object, notes: list[dict[str, Any]], owner: str) -> list[dict[str, Any]]:
    """The notes of one PR thread for `label`, cut to what the note itself names (a later SHA in its text records nothing)."""
    out = []
    for c in notes:
        if _login(c.get("user")) != owner or not isinstance(number, int):
            continue
        if label == "golden-update":
            head = label_notes.golden_head(c, number)
            if head:
                out.append({**c, "body": f"golden-update: #{number} at {head}, round 1"})
        elif label_notes.big_note(c, number):
            out.append({**c, "body": f"big-pr: #{number}"})
    return out


def _recorded(
    label: str,
    number: object,
    sha: str,
    comments: list[dict[str, Any]],
    owner: str,
    commits: list[dict[str, Any]] | None = None,
    follow: dict[str, Any] | None = None,
    problems: list[str] | None = None,
    head_only: bool = False,
    held_push: bool = False,
) -> bool:
    """7.6 item 2(c): an owner comment on the state issue naming the label, `#number` and (golden-update) the head SHA, or a note on the PR
    (_pr_records). With `follow` (M1-228) the SHA may also be an earlier commit of the PR whose later commits are only update-branch merges of
    main (see _follows), or, for a strict golden note, the parent of the held golden push (see _golden_push)."""
    newest = None  # the latest strict golden note: only it can allow a held push, a later one (the re-check) ends that
    if held_push and isinstance(number, int):
        strict = [(c.get("id", 0), h) for c in comments if _login(c.get("user")) == owner and (h := label_notes.golden_head(c, number))]
        newest = max(strict, default=(0, None))[1]
    for c in comments:
        body = str(c.get("body", ""))
        if _login(c.get("user")) != owner or label not in body or not re.search(rf"#{number}(?!\d)", body):
            continue
        if label != "golden-update" or any(sha.startswith(t.lower()) for t in re.findall(rf"\b[0-9a-fA-F]{{{MIN_SHA},40}}\b", body)):
            return True
        if follow and problems is not None:
            for t in _noted(sha, body):
                if _follows(t, sha, commits, follow, problems, number):
                    return True
    return bool(newest and follow and problems is not None and _golden_push(newest, sha, commits, follow, owner, problems, number))


SHAPES: dict[str, Any] = {
    "open-prs": list,
    "merged-prs": list,
    "closed-issues": list,
    "state-comments": list,
    "pr-notes": dict,
    "pr-checks": dict,
    "pr-commits": dict,
    "pr-branches": dict,
    "agent-branches": list,
}
VALUE_TYPES: dict[str, type] = {"pr-notes": list, "pr-checks": list, "pr-commits": list, "pr-branches": int, "agent-branches": str}


def _entry_problem(name: str, x: object) -> str | None:
    """The first nested field of one saved entry that cannot be judged (as text), else None. Only fields the judgement reads."""
    if name == "agent-branches":
        return None if x else "is not a branch name"
    if not isinstance(x, dict):
        return "is not an object"
    if name == "pr-commits":
        if not isinstance(x.get("sha"), str) or not isinstance(x.get("commit"), dict) or not isinstance(x["commit"].get("author"), dict):
            return "has no sha or commit.author object"
        return None
    if name in ("open-prs", "merged-prs", "closed-issues") and (not isinstance(x.get("number"), int) or isinstance(x.get("number"), bool)):
        return "has no number"
    if name in ("open-prs", "merged-prs"):
        labels, head = x.get("labels"), x.get("head")
        if not isinstance(labels, list) or not all(isinstance(m, dict) and isinstance(m.get("name"), str) for m in labels):
            return "has no labels list of {name}"
        if not isinstance(head, dict):
            return "has no head"
        if name == "open-prs" and not isinstance(head.get("ref"), str):
            return "has no head.ref"
        if not isinstance(head.get("sha"), str):
            return "has no head.sha"
    return None


def _file(name: str) -> str:
    return "agent-branches (the state body's branches rows)" if name == "agent-branches" else f"{name}.json"


def _well_formed(name: str, items: list[Any], problems: list[str], where: str = "") -> list[Any]:
    kept = []
    for i, x in enumerate(items):
        why = _entry_problem(name, x)
        if why:
            problems.append(f"{_file(name)} {where}entry {i}{f' (#{x["number"]})' if isinstance(x, dict) and 'number' in x else ''} {why}; it is not judged")
        else:
            kept.append(x)
    return kept


def usable(raw: dict[str, Any]) -> tuple[dict[str, Any], list[str]]:
    """(inputs, problems): the well-shaped entries of `raw`. A wrong top-level shape drops the file, a bad entry only itself, each with a problem
    naming the field; an absent file is the reader's to report."""
    inputs: dict[str, Any] = {}
    problems: list[str] = []
    for name, shape in SHAPES.items():
        if name not in raw:
            continue
        v = raw[name]
        items = list(v.values()) if isinstance(v, dict) else v
        want = VALUE_TYPES.get(name, dict)
        if (
            not isinstance(v, shape)
            or not all(isinstance(x, want) and not isinstance(x, bool) for x in items)
            or (want is list and not all(isinstance(y, dict) for x in items for y in x))
        ):
            problems.append(f"{_file(name)} has the wrong shape (a {shape.__name__} of {want.__name__}s expected); it is not judged")
        elif name == "pr-commits":
            inputs[name] = {k: _well_formed(name, commits, problems, f"PR #{k} ") for k, commits in v.items()}
        elif shape is list:
            inputs[name] = _well_formed(name, v, problems)
        else:
            inputs[name] = v
    return inputs, problems


def _labelled(
    prs: list[dict[str, Any]],
    comments: list[dict[str, Any]],
    owner: str,
    hits: list[str],
    commits: dict[str, list[dict[str, Any]]] | None = None,
    follow: dict[str, Any] | None = None,
    problems: list[str] | None = None,
    notes: dict[str, list[dict[str, Any]]] | None = None,
) -> None:
    """7.6 item 2(c): each CI-steering label on these PRs needs an owner note on the PR or on a state issue."""
    for p in prs:
        n, sha = p.get("number"), str((p.get("head") or {}).get("sha", "")).lower()
        for label in (x.get("name") for x in p.get("labels") or []):
            if label not in STEERING_LABELS:
                continue
            records = [*comments, *_pr_records(label, n, (notes or {}).get(str(n), []), owner)]
            open_ = not p.get("merged_at")  # the held push is allowed before the merge only: a merged PR needs the re-note
            if not _recorded(label, n, sha, records, owner, (commits or {}).get(str(n)), follow, problems, held_push=open_ and label == "golden-update"):
                hits.append(f"(c) PR #{n} has the label {label}, which no owner note on the PR or the state issue records")


def check(
    inputs: dict[str, Any],
    since: str,
    owner: str = merge_ready.OWNER,
    api: Any = None,
    repo: str | None = None,
    base: str | None = None,
    merge_tree: Any = None,
    merge_tree_for: Callable[[Any], Any] | None = None,
) -> tuple[list[str], list[str]]:
    """(hits, problems) of 7.6 item 2 (a) to (e). A part whose input is absent is skipped (the reader reports the file); the others run.
    api, repo, base and merge_tree (merge_ready.GitMergeTree) let (c) accept a golden-update note whose SHA the head follows only by update-branch
    merges of main (M1-228); without them the note must name the head. merge_tree_for(pr number) builds the merge_tree per PR."""
    follow = None
    if api and (merge_tree or merge_tree_for):
        follow = {"api": api, "repo": repo, "base": base, "merge_tree": merge_tree, "merge_tree_for": merge_tree_for}
    hits: list[str] = []
    problems: list[str] = []
    if "merged-prs" in inputs:
        _merged(inputs["merged-prs"], since, owner, hits, problems)
    if "closed-issues" in inputs:
        _closed(inputs["closed-issues"], since, owner, hits, problems)
    if "state-comments" in inputs:  # (c) on the open PRs and on those merged since the cursor (their label steered the CI that passed them)
        _labelled(
            [*inputs.get("open-prs", []), *(p for p in inputs.get("merged-prs", []) if _since(p.get("merged_at"), since))],
            inputs["state-comments"],
            owner,
            hits,
            inputs.get("pr-commits"),
            follow,
            problems,
            inputs.get("pr-notes"),
        )
    for p in inputs.get("open-prs", []):
        n, head = p.get("number"), p.get("head") or {}
        if "pr-branches" in inputs:
            status = inputs["pr-branches"].get(str(n))
            if status == 404:
                hits.append(f"(d) open PR #{n} has no head branch {head.get('ref')}")
            elif status != 200:
                problems.append(f"(d) PR #{n}: the head branch check answered {status!r}, not 200 or 404")
        if "pr-commits" in inputs and "agent-branches" in inputs and agent_pr(p, inputs["agent-branches"]):
            commits = inputs["pr-commits"].get(str(n))
            if not commits:
                problems.append(f"(e) PR #{n}: no commit list (a PR has at least one commit); cannot judge it")
            for c in commits or []:
                if foreign(c, owner):
                    who = _login(c.get("author")) or ((c.get("commit") or {}).get("author") or {}).get("email") or "unknown"
                    hits.append(f"(e) PR #{n} has a foreign commit {str(c.get('sha', ''))[:8]} by {who}")
    return hits, problems


def states(inputs: dict[str, Any]) -> tuple[list[str], list[str]]:
    """(lines, problems): per open PR, draft or ready, head SHA, check-run conclusions and mergeable state."""
    lines: list[str] = []
    problems: list[str] = []
    for p in sorted(inputs.get("open-prs", []), key=lambda x: x.get("number", 0)):
        n = p.get("number")
        runs = inputs.get("pr-checks", {}).get(str(n))
        if runs is None or "mergeable_state" not in p or not isinstance(p.get("draft"), bool):
            problems.append(f"PR #{n}: draft, mergeable state or check runs are missing; its state is not shown")
            continue
        counts: dict[str, int] = {}
        for r in runs:
            key = r.get("conclusion") or "pending"
            counts[key] = counts.get(key, 0) + 1
        checks = ", ".join(f"{v} {k}" for k, v in sorted(counts.items())) or "no checks"
        sha = str((p.get("head") or {}).get("sha", ""))[:MIN_SHA]
        lines.append(f"#{n} {'draft' if p['draft'] else 'ready'} {sha} checks: {checks}; mergeable: {p['mergeable_state']}")
    return lines, problems
