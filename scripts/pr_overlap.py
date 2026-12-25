#!/usr/bin/env python3
"""Which ready PRs (open, non-draft, base main) share files with main and each other, and the merge order with the fewest updates (M2-293).
Run it before an approver starts and before a merge: python3 -I scripts/pr_overlap.py (read only: it fetches, no branch or file changes).
A file counts as for merge_ready.py: a rename under both names, its DOCUMENTS not while both sides only edit them in place and git can merge
them. A pair is CONFLICT if at least one of its two merge orders conflicts. The order: a largest set of PRs that need no update at all, then
each other PR with one update right before its merge. Not checked: merge_ready.py's checks on a merged document, and that the merges ahead of a
PR add to main's file count.
Exit status: 0 printed, 1 `PROBLEM: ...` (no partial report), 2 bad usage.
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
AS_IT_IS = "as it is"  # what the merge order says of a PR that needs no update
Changes = dict[str, str]  # file name -> git's status letter, renames split into the deleted and the added name
Pairs = dict[frozenset[int], tuple[tuple[str, ...], bool]]  # the two PRs that overlap -> (shared files, conflict)


class OverlapError(Exception):
    pass


class Git:
    """The git calls, all in one checkout."""

    def __init__(self, cwd: Path) -> None:
        self.cwd = cwd
        self.tree = merge_ready.GitMergeTree(0, str(cwd))  # type: ignore[no-untyped-call]  # justified: merge_ready is not strict yet
        self.tree.fetched = True  # fetch() below fetches every head at once; GitMergeTree would fetch one

    def run(self, *args: str, env: dict[str, str] | None = None) -> str:
        env = {**os.environ, "GIT_TERMINAL_PROMPT": "0", **(env or {})}
        try:  # surrogateescape: a file name that is not UTF-8 is still compared and printed (escaped)
            done = subprocess.run(
                ["git", *args], cwd=self.cwd, env=env, capture_output=True, encoding="utf-8", errors="surrogateescape", timeout=merge_ready.MERGE_TREE_TIMEOUT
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

    def changes(self, old: str, new: str) -> Changes:
        fields = self.run("diff", "--name-status", "-z", "--no-renames", "--no-ext-diff", old, new).split("\0")[:-1]
        return dict(zip(fields[1::2], fields[::2], strict=True))

    def merged(self, p1: str, p2: str) -> str | None:
        """The tree of merging p2 into p1, or None on a conflict."""
        try:
            tree: str | None = self.tree(p1, p2)
        except merge_ready.MergeCheckError as e:
            raise OverlapError(str(e)) from e
        return tree


@dataclass(frozen=True)
class Pr:
    number: int
    head: str
    changes: Changes  # its own, since its merge base with main
    shared: tuple[str, ...]  # with main's changes since that merge base
    many: int  # main's files since then (a rename is one, as for the compare API) when merge_ready.py refuses for their number, else 0
    squashed: str | None  # a commit no ref points to: main plus this PR, main its only parent (as merge_ready.py merges it); None on a conflict

    @property
    def stale(self) -> bool:
        """It needs an update even if it is merged first."""
        return bool(self.shared or self.many) or self.squashed is None


def counted(mine: Changes, theirs: Changes, conflict: bool) -> tuple[str, ...]:
    """The names both sides change that count: a document only when git cannot merge the two, or one side does more than edit it in place."""
    shared = mine.keys() & theirs.keys()
    if not conflict:
        shared -= {d for d in merge_ready.DOCUMENTS if mine.get(d) == "M" == theirs.get(d)}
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
    files = git.run("diff", "--name-only", "-z", "-M", base, main_sha).count("\0")
    many = files if files >= merge_ready.COMPARE_FILES_CAP else 0
    who = {f"GIT_{role}_{what}": "pr_overlap" for role in ("AUTHOR", "COMMITTER") for what in ("NAME", "EMAIL")}
    squashed = tree and git.run("commit-tree", tree, "-p", main_sha, "-m", "pr_overlap", env=who).strip()
    return Pr(number, head, changes, counted(changes, since, tree is None), many, squashed)


def overlapping(git: Git, main_sha: str, prs: list[Pr]) -> Pairs:
    pairs: Pairs = {}
    for a, b in itertools.combinations(prs, 2):
        conflict, unchecked = False, a.squashed is None or b.squashed is None  # a conflict with main would show up as one of the pair
        if a.squashed is not None and b.squashed is not None:  # either may be merged first, and one order can conflict while the other is clean
            conflict = git.merged(a.squashed, b.head) is None or git.merged(b.squashed, a.head) is None
        shared = counted(a.changes, b.changes, conflict or unchecked)  # unchecked: nothing says git can merge the documents
        if shared or conflict:
            pairs[frozenset((a.number, b.number))] = (shared, conflict)
    return pairs


def independent(nodes: set[int], edges: Iterable[frozenset[int]]) -> set[int]:
    """A largest subset of `nodes` with no edge inside it."""
    near: dict[int, set[int]] = {n: set() for n in nodes}
    for edge in edges:
        if edge <= nodes:
            a, b = edge
            near[a].add(b)
            near[b].add(a)

    def solve(left: set[int]) -> set[int]:
        chosen: set[int] = set()
        # a node with at most one neighbour is always in some largest set: take it without branching
        while (easy := next((n for n in sorted(left) if len(near[n] & left) <= 1), None)) is not None:
            chosen.add(easy)
            left = left - near[easy] - {easy}
        if not left:
            return chosen
        pick = max(sorted(left), key=lambda n: len(near[n] & left))
        return chosen | max({pick} | solve(left - near[pick] - {pick}), solve(left - {pick}), key=len)

    return solve(set(nodes))


def listed(numbers: Iterable[int]) -> str:
    return ", ".join(f"#{n}" for n in sorted(numbers))


def merge_order(prs: list[Pr], pairs: Pairs) -> list[tuple[Pr, str]]:
    """(PR, what it needs) in merge order: the PRs that merge as they are, then one update for each of the others."""
    clean = independent({p.number for p in prs if not p.stale}, pairs)
    order = [(p, AS_IT_IS) for p in prs if p.number in clean]
    merged = set(clean)
    for pr in (p for p in prs if p.number not in clean):
        before = {n: conflict for edge, (_, conflict) in pairs.items() if pr.number in edge for n in edge - {pr.number} if n in merged}
        conflicts = [n for n, conflict in before.items() if conflict]
        if pr.squashed is None:
            held = ["conflicts with main"]
        elif pr.shared:
            held = ["shares files with main"]
        elif pr.many:
            held = [f"main changed {pr.many} files since its base"]
        else:
            held = []
        if conflicts:
            held.append(f"conflicts with {listed(conflicts)}")
        why = ", ".join(held) or f"shares files with {listed(before)}"
        order.append((pr, f"update first: {why}"))
        merged.add(pr.number)
    return order


def shown(files: tuple[str, ...]) -> str:
    """A file list on one line: a name with anything unusual in it is quoted and escaped, since PR files are anyone's text."""
    names = [f if PLAIN_NAME_RE.fullmatch(f) else ascii(f) for f in files[: merge_ready.RACE_LISTED]]
    more = len(files) - len(names)
    return ", ".join(names) + (f", and {more} more" if more else "")


def main_line(pr: Pr) -> str:
    parts = (["CONFLICT"] if pr.squashed is None else []) + ([shown(pr.shared)] if pr.shared else [])
    many = f"; main changed {pr.many} files since its base, merge_ready.py takes under {merge_ready.COMPARE_FILES_CAP}" if pr.many else ""
    return f"#{pr.number} @{pr.head[:7]}: {', '.join(parts) or 'none'}{many}"


def pair_line(numbers: list[int], shared: tuple[str, ...], conflict: bool, broken: set[int]) -> str:
    text = ", ".join((["CONFLICT"] if conflict else []) + ([f"share {shown(shared)}"] if shared else []))
    if unchecked := broken.intersection(numbers):
        text += f" (not merge-checked: {listed(unchecked)} conflict{'s' if len(unchecked) == 1 else ''} with main)"
    return f"#{numbers[0]} #{numbers[1]}: {text}"


def report(git: Git, main_sha: str, ready: list[tuple[int, str]]) -> str:
    head = f"main {main_sha[:7]}, ready PRs: {len(ready)}\n"
    if not ready:
        return head
    git.fetch(n for n, _ in ready)
    prs = [read_pr(git, main_sha, n, sha) for n, sha in ready]
    pairs = overlapping(git, main_sha, prs)
    order = merge_order(prs, pairs)
    broken = {p.number for p in prs if p.squashed is None}
    lines = [f"## shared with main since the merge base ({' and '.join(merge_ready.DOCUMENTS)} left out if only mergeable edits)", *map(main_line, prs), ""]
    lines += ["## pairs", *([pair_line(sorted(edge), *pairs[edge], broken) for edge in sorted(pairs, key=sorted)] or ["none"]), ""]
    lines += [f"## merge order (updates: {sum(what != AS_IT_IS for _, what in order)})"]
    lines += [f"{i}. #{pr.number} @{pr.head[:7]}: {what}" for i, (pr, what) in enumerate(order, 1)]
    return head + "\n" + "\n".join(lines) + "\n"


def main(argv: list[str], api: Any = None, cwd: Path | None = None, out: TextIO | None = None, err: TextIO | None = None, repo: str | None = None) -> int:
    out, err = out or sys.stdout, err or sys.stderr
    if argv:
        print("usage: python3 -I scripts/pr_overlap.py", file=err)
        return 2
    api = api or merge_ready.GhApi()
    try:
        repo = repo or repo_slug.resolve(owner=merge_ready.OWNER)
        ref = api.get(f"repos/{repo}/git/ref/heads/{merge_ready.BASE}")
        target = ref.get("object") if isinstance(ref, dict) else None
        main_sha = target.get("sha") if isinstance(target, dict) else None
        if not isinstance(main_sha, str) or not merge_ready.SHA_RE.fullmatch(main_sha):
            raise OverlapError(f"the tip of {merge_ready.BASE} cannot be read from the API")
        pulls = gh_pages.fetch(api._gh, f"repos/{repo}/pulls?state=open&base={merge_ready.BASE}")  # noqa: SLF001  # justified: the one raw gh call GhApi offers
        text = report(Git(cwd or HERE.parent), main_sha, ready_prs(pulls))
    except (OverlapError, merge_ready.ApiError, gh_pages.PageError, repo_slug.RepoSlugError, OSError, ValueError) as e:  # no gh, not JSON
        print(f"PROBLEM: {e}", file=err)
        return 1
    out.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
