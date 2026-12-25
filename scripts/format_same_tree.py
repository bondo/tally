#!/usr/bin/env python3
"""Proof that a reformat changed no code (M2-294, issue 40): every Python file the branch changes has the same syntax tree and the same
comments at its merge base with BASE and at HEAD. A formatting PR runs it instead of having its lines read.

Usage: python3 -I scripts/format_same_tree.py [--base origin/main] [--head HEAD]

It judges commits, so commit first. Beside the Python files only docs/tasks.toml, scripts/hooks/guard.pins and handoff/ may differ.
A comment may move to another line of its statement (a linter's line comment that the reformat left behind), and `#text` may become `# text`.
A rewrite with the same value (`0o755` as `493`) passes: the reviewer also compares with ruff format of the base files.
Exit status: 0 nothing differs, 1 a difference (or no Python file at all), 2 the two sides cannot be read.
"""

from __future__ import annotations

import argparse
import ast
import io
import re
import subprocess
import sys
import tokenize
from pathlib import Path

PINNED_OR_STATUS = ("docs/tasks.toml", "scripts/hooks/guard.pins")  # a status row; the hash of a formatted pinned file
FILE_MODES = ("100644", "100755")


class Problem(Exception):
    pass


def git(cwd: str | Path | None, *args: str) -> bytes:
    r = subprocess.run(["git", *args], cwd=cwd, capture_output=True)
    if r.returncode != 0:
        raise Problem(f"git {args[0]} failed: {r.stderr.decode(errors='replace').strip()}")
    return r.stdout


def comment(text: str) -> str:
    """A comment as ruff format writes it: a space after the `#`, but not in a shebang or `#:`."""
    return re.sub(r"\A#(?=[^ !:#'])", "# ", text.rstrip())


def shebang(source: bytes) -> bytes:
    first = source.split(b"\n", 1)[0]
    return first if first.startswith(b"#!") else b""


def read(source: bytes) -> tuple[str, list[tuple[int, int, str]]]:
    """The syntax tree without positions, and each comment in order with where it stands: the number of the innermost statement around
    it, and how many statements start on its line or above."""
    tree = ast.parse(source)
    spans = [(n.lineno, n.end_lineno or n.lineno) for n in ast.walk(tree) if isinstance(n, ast.stmt)]

    def statement(line: int) -> int:
        return max(((first, number) for number, (first, last) in enumerate(spans) if first <= line <= last), default=(0, -1))[1]

    def started(line: int) -> int:
        return sum(first <= line for first, _ in spans)

    tokens = tokenize.tokenize(io.BytesIO(source).readline)
    return ast.dump(tree), [(statement(t.start[0]), started(t.start[0]), comment(t.string)) for t in tokens if t.type == tokenize.COMMENT]


def difference(path: str, before: bytes, after: bytes) -> str | None:
    try:
        (old_tree, old_comments), (new_tree, new_comments) = read(before), read(after)
    except (SyntaxError, ValueError, tokenize.TokenError) as e:
        return f"{path} cannot be parsed ({type(e).__name__})"
    if old_tree != new_tree:
        return f"{path} has another syntax tree: the code or a docstring changed"
    if shebang(before) != shebang(after):
        return f"{path} has another shebang line"
    if old_comments != new_comments:
        return f"{path} has other comments: one was added, removed, reworded, reordered or moved past a statement"
    return None


def compare(base: str, head: str, cwd: str | Path | None = None) -> tuple[list[str], int]:
    """(what differs, how many Python files were compared)."""
    merge_base = git(cwd, "merge-base", base, head).decode().strip()
    fields = git(cwd, "diff", "--raw", "-z", "--no-renames", "--no-abbrev", merge_base, head).split(b"\0")[:-1]  # every field ends in NUL
    problems: list[str] = []
    compared = 0
    for meta, name in zip(fields[0::2], fields[1::2], strict=True):
        old_mode, new_mode, old_blob, new_blob, status = meta.decode().lstrip(":").split()
        path = name.decode(errors="surrogateescape")
        if (path.startswith("handoff/") and not path.endswith(".py")) or (path in PINNED_OR_STATUS and status == "M"):
            print(f"not compared: {path}")
            continue
        if not path.endswith(".py"):
            problems.append(f"{path} is no Python file: a formatting PR does not change it")
        elif status != "M":
            problems.append(f"{path} was added, deleted or changed its type")
        elif old_mode != new_mode or new_mode not in FILE_MODES:
            problems.append(f"{path} changed its file mode")
        else:
            compared += 1
            found = difference(path, git(cwd, "cat-file", "blob", old_blob), git(cwd, "cat-file", "blob", new_blob))
            if found:
                problems.append(found)
    return problems, compared


def main(argv: list[str] | None = None, cwd: str | Path | None = None) -> int:
    ap = argparse.ArgumentParser(description=(__doc__ or "").split("\n")[0])
    ap.add_argument("--base", default="origin/main")
    ap.add_argument("--head", default="HEAD")
    a = ap.parse_args(argv)
    try:
        problems, compared = compare(a.base, a.head, cwd)
    except Problem as e:
        print(f"PROBLEM: {e}", file=sys.stderr)
        return 2
    for line in problems:
        print(line)
    if problems:
        return 1
    if not compared:
        print("no Python file differs: nothing was proven")
        return 1
    print(f"{compared} Python file(s) with the same syntax tree and comments as at the merge base with {a.base}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
