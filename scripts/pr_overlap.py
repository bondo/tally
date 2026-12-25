#!/usr/bin/env python3
"""Which ready PRs share files with main and with each other, and the merge order with the fewest updates (M2-293; finding T7 of
docs/reviews/tooling-review-1.md). Read only: no approval, label, comment, update or merge.

Usage: python3 -I scripts/pr_overlap.py    (run it before an approver starts and before a merge)

"Ready" is every open, non-draft PR with base main. The list comes from the REST API; the heads (refs/pull/N/head) and main are fetched into
this checkout and everything else is git: no branch and no file of the checkout changes (git keeps the fetched and merged objects, and a
shallow checkout is deepened). It prints:

* per PR, the files it shares with main since its merge base, a rename's old name too: what makes merge_ready.py ask for an update. Its two
  documents (merge_ready.DOCUMENTS) do not count while both sides only edit them in place and git can merge them. CONFLICT: git cannot.
* per pair of PRs, the files both change (the same documents left out) and CONFLICT when `git merge-tree` cannot merge the second one onto main
  plus the first. A pair with a PR that conflicts with main is not merge-checked.
* a merge order: first the largest set of PRs that need no update at all (no two of them share a file), then the others, each with one update
  right before its merge. So the number of updates is the lowest there is for these PRs.

Limits: merge_ready.py also runs checks on a merged document (two new task rows with one id merge in git and still fail), which this does not
run; and a PR's update can make it conflict where this says `shares files`, which shows when it is updated.
Exit status: 0 printed, 1 `PROBLEM: ...` (nothing on stdout: a partial answer is no report), 2 bad usage.
"""

from __future__ import annotations

import itertools
import os
import re
import subprocess
import sys
from collections.abc import Iterable
from dataclasses import dataclass
from pathlib import Path
from typing import Any, TextIO

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import gh_pages  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above

PLAIN_NAME_RE = re.compile(r"[A-Za-z0-9_./@+=,-]+")
STATUS = {"A": "added", "D": "removed", "M": "modified", "R": "renamed", "C": "copied", "T": "changed"}  # the names the GitHub API gives

Entry = dict[str, str]  # one changed file, shaped as the compare API's: filename, status and for a rename previous_filename
Edge = frozenset[int]


class OverlapError(Exception):
    pass


class Git:
    """The git calls, all in one checkout."""

    def __init__(self, cwd: Path) -> None:
        self.cwd = cwd
        self.tree = merge_ready.GitMergeTree(0, str(cwd))  # type: ignore[no-untyped-call]  # justified: merge_ready is not strict yet
        self.tree.fetched = True  # fetch() below fetches every head at once; GitMergeTree would fetch one

    def run(self, *args: str, env: dict[str, str] | None = None) -> str:
        try:
            done = subprocess.run(
                ["git", *args],
                cwd=self.cwd,
                capture_output=True,
                encoding="utf-8",
                errors="surrogateescape",  # a file name that is not UTF-8 is still compared and printed (escaped)
                timeout=merge_ready.MERGE_TREE_TIMEOUT,
                env={**os.environ, "GIT_TERMINAL_PROMPT": "0", **(env or {})},
            )
        except (OSError, subprocess.SubprocessError) as e:
            raise OverlapError(f"git {args[0]} failed: {type(e).__name__}") from e
        if done.returncode != 0:
            raise OverlapError(f"git {args[0]} failed: {(done.stderr or '').strip()[:200] or done.returncode}")
        return done.stdout

    def fetch(self, numbers: Iterable[int]) -> None:
        shallow = self.run("rev-parse", "--is-shallow-repository").strip() == "true"
        refs = [f"refs/pull/{n}/head" for n in numbers]
        self.run("fetch", "--quiet", "--no-tags", *(["--unshallow"] if shallow else []), "origin", merge_ready.BASE, *refs)

    def changes(self, old: str, new: str) -> list[Entry]:
        fields = self.run("diff", "--name-status", "-z", "-M", "--no-ext-diff", old, new).split("\0")[:-1]
        out = []
        while fields:
            status = STATUS.get(fields.pop(0)[:1], "unknown")
            entry = {"status": status}
            if status in ("renamed", "copied"):
                entry["previous_filename"] = fields.pop(0)
            entry["filename"] = fields.pop(0)
            out.append(entry)
        return out

    def merged(self, p1: str, p2: str) -> str | None:
        """The tree of merging p2 into p1, or None on a conflict."""
        try:
            tree: str | None = self.tree(p1, p2)
        except merge_ready.MergeCheckError as e:
            raise OverlapError(str(e)) from e
        return tree

    def commit(self, tree: str, *parents: str) -> str:
        """A commit no ref points to, so that a later merge can start from a merged tree."""
        who = {f"GIT_{role}_{what}": "pr_overlap" for role in ("AUTHOR", "COMMITTER") for what in ("NAME", "EMAIL")}
        return self.run("commit-tree", tree, *(x for p in parents for x in ("-p", p)), "-m", "pr_overlap", env=who).strip()


@dataclass(frozen=True)
class Pr:
    number: int
    head: str
    changes: list[Entry]  # its own, since its merge base with main
    shared: tuple[str, ...]  # with main's changes since that merge base
    many: int  # main's files since then when the compare API could not list them all (merge_ready then refuses), else 0
    tree: str | None  # main with this PR merged, None on a conflict

    @property
    def stale(self) -> bool:
        return bool(self.shared or self.many) or self.tree is None


@dataclass(frozen=True)
class Pair:
    a: Pr
    b: Pr
    shared: tuple[str, ...]
    conflict: bool

    @property
    def overlaps(self) -> bool:
        return self.conflict or bool(self.shared)


def names(entries: list[Entry]) -> set[str]:
    return {name for e in entries for name in (e["filename"], e.get("previous_filename")) if name}


def counted(mine: list[Entry], theirs: list[Entry], conflict: bool) -> tuple[str, ...]:
    """The names both sides change that count: a document only when git cannot merge the two, or one side does more than edit it in place."""
    shared = names(mine) & names(theirs)
    if not conflict:
        for d in merge_ready.DOCUMENTS:
            if merge_ready.plain_edits(mine, {d}) and merge_ready.plain_edits(theirs, {d}):  # type: ignore[no-untyped-call]  # justified: not strict yet
                shared.discard(d)
    return tuple(sorted(shared))


def ready_prs(pulls: list[Any]) -> list[tuple[int, str]]:
    """(number, head sha) of the non-draft PRs with base main, by number; anything unreadable is an error, never a PR left out."""
    ready = []
    for pull in pulls:
        try:
            number, draft, head, base = pull["number"], pull["draft"], pull["head"]["sha"], pull["base"]["ref"]
            if type(number) is not int or number <= 0 or type(draft) is not bool or not merge_ready.SHA_RE.fullmatch(head):
                raise ValueError
        except (KeyError, TypeError, ValueError):
            raise OverlapError(f"an unreadable pull request in the list: {str(pull)[:120]!r}") from None
        if not draft and base == merge_ready.BASE:
            ready.append((number, head))
    return sorted(ready)


def read_pr(git: Git, main_sha: str, number: int, head: str) -> Pr:
    try:
        git.run("cat-file", "-e", f"{head}^{{commit}}")
    except OverlapError:
        raise OverlapError(f"#{number}: its head {head[:7]} is not in this checkout after the fetch (it moved): run again") from None
    base = git.run("merge-base", main_sha, head).strip()
    changes, since = git.changes(base, head), git.changes(base, main_sha)
    tree = git.merged(main_sha, head)
    many = len(since) if len(since) >= merge_ready.COMPARE_FILES_CAP else 0
    return Pr(number, head, changes, counted(changes, since, tree is None), many, tree)


def read_pair(git: Git, main_sha: str, a: Pr, b: Pr) -> Pair:
    conflict = False
    if a.tree is not None and b.tree is not None:  # a conflict with main would show up as one of the pair
        conflict = git.merged(git.commit(a.tree, main_sha, a.head), b.head) is None
    return Pair(a, b, counted(a.changes, b.changes, conflict), conflict)


def independent(nodes: set[int], edges: set[Edge]) -> set[int]:
    """A largest subset of `nodes` with no edge inside it; of equals, one with the lower numbers."""
    near = {n: {m for e in edges if n in e for m in e if m != n and m in nodes} for n in nodes}

    def solve(left: set[int]) -> set[int]:
        chosen: set[int] = set()
        while True:  # a node with at most one neighbour is always in some largest set: take it without branching
            easy = next((n for n in sorted(left) if len(near[n] & left) <= 1), None)
            if easy is None:
                break
            chosen.add(easy)
            left = left - near[easy] - {easy}
        if not left:
            return chosen
        pick = max(sorted(left), key=lambda n: len(near[n] & left))
        without, with_it = solve(left - {pick}), {pick} | solve(left - near[pick] - {pick})
        return chosen | min((with_it, without), key=lambda s: (-len(s), sorted(s)))

    return solve(set(nodes))


def merge_order(prs: list[Pr], pairs: list[Pair]) -> list[tuple[Pr, str]]:
    """(PR, what it needs) in merge order: the PRs that merge as they are, then one update for each of the others."""
    overlapping = [p for p in pairs if p.overlaps]
    clean = independent({p.number for p in prs if not p.stale}, {frozenset((p.a.number, p.b.number)) for p in overlapping})
    first = [(p, "as it is") for p in prs if p.number in clean]
    merged = set(clean)
    rest = []
    for pr in (p for p in prs if p.number not in clean):
        hits = [(p, other) for p in overlapping for this, other in ((p.a, p.b), (p.b, p.a)) if this is pr and other.number in merged]
        conflicts = [other for p, other in hits if p.conflict]
        if pr.tree is None:
            why = "conflicts with main"
        elif conflicts:
            why = f"conflicts with {', '.join(f'#{o.number}' for o in conflicts)}"
        elif pr.stale:
            why = "shares files with main"
        else:
            why = f"shares files with {', '.join(f'#{other.number}' for _, other in hits)}"
        rest.append((pr, f"update first: {why}"))
        merged.add(pr.number)
    return first + rest


def shown(files: tuple[str, ...]) -> str:
    """A file list on one line: a name with anything unusual in it is quoted and escaped, since PR files are anyone's text."""
    listed = [f if PLAIN_NAME_RE.fullmatch(f) else ascii(f) for f in files[: merge_ready.RACE_LISTED]]
    more = len(files) - len(listed)
    return ", ".join(listed) + (f", and {more} more" if more else "")


def main_line(pr: Pr) -> str:
    parts = ["CONFLICT"] if pr.tree is None else []
    parts += [shown(pr.shared)] if pr.shared else [] if pr.tree is None else ["none"]
    text = ", ".join(parts)
    if pr.many:
        text += f"; main changed {pr.many} files or more since its base"
    return f"#{pr.number} @{pr.head[:7]}: {text}"


def pair_line(pair: Pair) -> str:
    text = ", ".join((["CONFLICT"] if pair.conflict else []) + ([f"share {shown(pair.shared)}"] if pair.shared else []))
    broken = [f"#{p.number}" for p in (pair.a, pair.b) if p.tree is None]
    if broken:
        text += f" (not merge-checked: {' and '.join(broken)} conflicts with main)"
    return f"#{pair.a.number} #{pair.b.number}: {text}"


def report(git: Git, main_sha: str, ready: list[tuple[int, str]]) -> str:
    head = f"main {main_sha[:7]}, ready PRs: {len(ready)}\n"
    if not ready:
        return head
    git.fetch(n for n, _ in ready)
    prs = [read_pr(git, main_sha, n, sha) for n, sha in ready]
    pairs = [read_pair(git, main_sha, a, b) for a, b in itertools.combinations(prs, 2)]
    order = merge_order(prs, pairs)
    documents = " and ".join(merge_ready.DOCUMENTS)
    lines = [f"## shared with main since the merge base ({documents} left out)", *map(main_line, prs), ""]
    lines += ["## pairs", *([pair_line(p) for p in pairs if p.overlaps] or ["none"]), ""]
    lines += [f"## merge order (updates: {sum(what != 'as it is' for _, what in order)})"]
    lines += [f"{i}. #{pr.number} @{pr.head[:7]}: {what}" for i, (pr, what) in enumerate(order, 1)]
    return head + "\n" + "\n".join(lines) + "\n"


def main(
    argv: list[str],
    api: Any = None,
    cwd: Path | None = None,
    out: TextIO | None = None,
    err: TextIO | None = None,
    repo: str | None = None,
) -> int:
    out, err = out or sys.stdout, err or sys.stderr
    if argv:
        print("usage: python3 -I scripts/pr_overlap.py", file=err)
        return 2
    api = api or merge_ready.GhApi()
    try:
        repo = repo or repo_slug.resolve(owner=merge_ready.OWNER)
        main_sha = ((api.get(f"repos/{repo}/git/ref/heads/{merge_ready.BASE}") or {}).get("object") or {}).get("sha")
        if not isinstance(main_sha, str) or not merge_ready.SHA_RE.fullmatch(main_sha):
            raise OverlapError(f"the tip of {merge_ready.BASE} cannot be read from the API")
        pulls = gh_pages.fetch(api._gh, f"repos/{repo}/pulls?state=open&base={merge_ready.BASE}")  # noqa: SLF001  # justified: the one raw gh call GhApi offers
        text = report(Git(cwd or HERE.parent), main_sha, ready_prs(pulls))
    except (OverlapError, merge_ready.ApiError, gh_pages.PageError, repo_slug.RepoSlugError) as e:
        print(f"PROBLEM: {e}", file=err)
        return 1
    out.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
