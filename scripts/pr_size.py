#!/usr/bin/env python3
"""The counted size of a branch, with the one pathspec the CI diff guard uses (M1-237; candidate 10 of docs/proposals/scripts-over-agents.md),
and the foreign-commit check .githooks/pre-push runs (ORCHESTRATION 7.6 item 2(e)). scripts/guards.sh and approve_facts.py both take their
count and excludes from here, so the numbers cannot drift.

Usage:
  python3 -I scripts/pr_size.py [--base origin/main] [--head HEAD]  prints `N counted lines (merge base with BASE)`; warns above 500
  python3 -I scripts/pr_size.py --count [--base BASE]           prints only N (guards.sh)
  python3 -I scripts/pr_size.py --deleted [--base BASE]         prints the DELETABLE files that BASE..HEAD deletes whole (guards.sh)
  python3 -I scripts/pr_size.py --foreign [--base BASE]         lists commits in BASE..HEAD whose author or committer is neither the owner nor
                                                                the agent identity; exit 1 if there is one
Exit status: 0 ok, 1 a foreign commit, 2 bad usage or a base that cannot be read (fails closed: nothing is printed on stdout).
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

WARN_ABOVE = 500  # a PR above 500 counted lines is split before its first review round (implementer prompt); the CI guard fails at 600
# Generated and third-party files do not count; docs and tests do. A git pathspec glob (`:!*.png`), as guards.sh used to spell it.
EXCLUDES = ("*.lock", "gradle/wrapper", "gradlew", "gradlew.bat", "gradle/verification-metadata.xml", "*package-lock.json", "*.png", "*.jar")
# M2-144: the whole-file deletion of exactly these paths is not counted, and guards.sh leaves it out of its removed check settings, so the
# prompt-wording checker can go (finding C-01 on #1207, owner request 7943281870 on #1088). Full paths only, never a pattern.
DELETABLE = ("scripts/prompt_rules.py", "scripts/test_prompt_rules.py")
AGENT_EMAIL = "noreply@anthropic.com"
OWNER_EMAILS = ("andersen.bjarke@gmail.com",)
OWNER_NOREPLY = re.compile(r"(\d+\+)?bondo@users\.noreply\.github\.com")  # the owner's GitHub web-edit address
WEB_FLOW = "noreply@github.com"  # the committer of a web edit, an update-branch merge or an API commit; the author says who made it


class Problem(Exception):
    pass


def git(*args: str, cwd: str | Path | None = None) -> str:
    r = subprocess.run(["git", *args], cwd=cwd, capture_output=True, text=True, errors="surrogateescape")
    if r.returncode != 0:
        raise Problem(f"git {args[0]} failed: {r.stderr.strip() or r.stdout.strip()}")
    return r.stdout


def merge_base(base: str, head: str = "HEAD", cwd: str | Path | None = None) -> str:
    try:
        return git("merge-base", base, head, cwd=cwd).strip()
    except Problem as e:
        raise Problem(f"cannot read the base {base!r} ({e})") from None


def whole_deletions(changes: list[tuple[bool, str]]) -> list[str]:
    """The DELETABLE paths deleted whole, from every changed path as (deleted, path). A rename is not a deletion (the caller reports it as
    not deleted), and neither is a directory put in the file's place: its files would be hidden with it."""
    return [p for p in DELETABLE if (True, p) in changes and not any(path.startswith(p + "/") for _, path in changes)]


def deleted_whole(base: str, head: str = "HEAD", cwd: str | Path | None = None) -> list[str]:
    """whole_deletions of the branch. -M and -l0 (no limit) are explicit, so no git config turns a move into a deletion."""
    fields = iter(git("diff", "--name-status", "-z", "-M", "-l0", merge_base(base, head, cwd), head, cwd=cwd).split("\0")[:-1])
    changes = []
    for status in fields:
        path = next(fields)
        changes.append((status == "D", next(fields) if status[0] in "RC" else path))
    return whole_deletions(changes)


def count(base: str, head: str = "HEAD", cwd: str | Path | None = None) -> int:
    """Added plus deleted lines from the merge base with `base` to HEAD, outside EXCLUDES and whole deletions of DELETABLE files
    (binary files count nothing)."""
    skip = (*EXCLUDES, *deleted_whole(base, head, cwd))
    out = git("diff", "--numstat", merge_base(base, head, cwd), head, "--", ".", *(f":!{e}" for e in skip), cwd=cwd)
    total = 0
    for line in out.splitlines():
        added, deleted, _ = line.split("\t", 2)
        if added != "-":
            total += int(added) + int(deleted)
    return total


def owner_or_agent(email: str) -> bool:
    return email in OWNER_EMAILS or email == AGENT_EMAIL or bool(OWNER_NOREPLY.fullmatch(email))


def foreign(base: str, head: str = "HEAD", cwd: str | Path | None = None) -> list[list[str]]:
    """[(short sha, author, committer, subject)] in BASE..HEAD that are neither the owner's nor the agent's. A web-flow committer passes only
    when the author does (an owner's web edit, an update-branch merge); a collaborator's web edit shows their author and is foreign."""
    merge_base(base, head, cwd)  # the base and the head must exist
    out = git("log", f"{base}..{head}", "--format=%h%x09%ae%x09%ce%x09%s", cwd=cwd)
    rows = [line.split("\t", 3) for line in out.splitlines()]
    return [r for r in rows if not (owner_or_agent(r[1]) and (owner_or_agent(r[2]) or r[2] == WEB_FLOW))]


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=(__doc__ or "").split("\n")[0])
    ap.add_argument("--base", default="origin/main")
    ap.add_argument("--head", default="HEAD", help="the commit to judge (the pre-push hook passes each pushed sha)")
    ap.add_argument("--count", action="store_true", help="print only the number")
    ap.add_argument("--deleted", action="store_true", help="print the DELETABLE files the branch deletes whole")
    ap.add_argument("--foreign", action="store_true", help="list foreign commits instead of the size")
    a = ap.parse_args(argv)
    try:
        if a.foreign:
            bad = foreign(a.base, a.head)
            for sha, au, co, subject in bad:
                print(f"foreign commit {sha}: author {au}, committer {co}: {subject}")
            return 1 if bad else 0
        if a.deleted:
            print("\n".join(deleted_whole(a.base, a.head)))
            return 0
        n = count(a.base, a.head)
    except Problem as e:
        print(f"PROBLEM: {e}", file=sys.stderr)
        return 2
    if a.count:
        print(n)
        return 0
    print(f"{n} counted lines (merge base with {a.base})")
    if n > WARN_ABOVE:
        print(f"warning: above {WARN_ABOVE} counted lines: split the PR before its first review round (the CI guard fails above 600)", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
