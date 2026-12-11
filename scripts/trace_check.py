"""Traceability of acceptance lines (docs/TESTING.md section 5, M2-66). Run: python3 -I scripts/trace_check.py check [--root DIR]

Every Given/When/Then bullet of docs/product/stories.md sections 1 to 7 ends with `<!-- ac: <STORY>.<n> <milestone> -->`: the
story it sits under, n counting from 1 (gaps allowed, never reused), the milestone from docs/tasks.toml that builds the line.
Exit 1 prints `file:line: reason` for each violation. Standard library only.
"""

from __future__ import annotations

import argparse
import re
import sys
import tomllib
from pathlib import Path

STORIES = "docs/product/stories.md"
TASKS = "docs/tasks.toml"
COMMENT = re.compile(r"<!--\s*ac:(.*?)-->")
AT_END = re.compile(r"<!--\s*ac:[^>]*-->\s*$")
ANY_COMMENT = re.compile(r"<!--\s*ac:")
ID = re.compile(r"^([A-Z]+-\d{2})\.([1-9]\d*)$")
STORY = re.compile(r"^\*\*([A-Z]+-\d{2})[ .]")
SECTION = re.compile(r"^## (\d+)\.")


def milestones(root: Path) -> list[str]:
    return list(tomllib.loads((root / TASKS).read_text(encoding="utf-8")).get("milestones", []))


def check(root: Path) -> list[str]:
    path = root / STORIES
    if not path.is_file():
        return [f"{STORIES}:1: stories file not found"]
    known = milestones(root)
    lines = path.read_text(encoding="utf-8").split("\n")
    errors: list[str] = []
    seen: dict[str, int] = {}
    section = 0
    story = ""
    # Each bullet is a block: its first line starts with "* ", continuation lines are indented. The id belongs on the block's last line.
    blocks: list[tuple[int, int]] = []
    start = None
    for i, line in enumerate(lines):
        if start is not None and not (line.startswith("  ") and line.strip()):
            blocks.append((start, i - 1))
            start = None
        if start is None and line.startswith("* "):
            start = i
    if start is not None:
        blocks.append((start, len(lines) - 1))
    last_of = {s: e for s, e in blocks}
    in_block = {i: s for s, e in blocks for i in range(s, e + 1)}
    for i, line in enumerate(lines):
        n = i + 1
        m = SECTION.match(line)
        if m:
            section = int(m.group(1))
            story = ""
        m = STORY.match(line)
        if m:
            story = m.group(1)
        first = in_block.get(i)
        acceptance = first is not None and 1 <= section <= 7 and lines[first].startswith("* Given")
        has = ANY_COMMENT.search(line)
        if has and not acceptance:
            errors.append(f"{STORIES}:{n}: acceptance id on a line that is not an acceptance line")
            continue
        if first is None or not acceptance:
            continue
        if last_of[first] != i:
            if has:
                errors.append(f"{STORIES}:{n}: acceptance id is not the last line of its bullet (it belongs on line {last_of[first] + 1})")
            continue
        found = COMMENT.findall(line) if has else []
        if not found:
            errors.append(f"{STORIES}:{n}: acceptance line has no acceptance id (<!-- ac: {story or 'STORY'}.<n> <milestone> -->)")
            continue
        if len(found) > 1 or len(ANY_COMMENT.findall(line)) > 1:
            errors.append(f"{STORIES}:{n}: more than one acceptance id on the line")
            continue
        if not AT_END.search(line):
            errors.append(f"{STORIES}:{n}: acceptance id is not at the end of the line")
            continue
        parts = found[0].split()
        if len(parts) != 2:
            errors.append(f"{STORIES}:{n}: malformed acceptance id, expected `<STORY>.<n> <milestone>`")
            continue
        ac, ms = parts
        m = ID.match(ac)
        if not m:
            errors.append(f"{STORIES}:{n}: malformed acceptance id {ac!r} (STORY-NN.n, n from 1, no leading zero)")
            continue
        if m.group(1) != story:
            errors.append(f"{STORIES}:{n}: id {ac} is not of story {story or '(none)'} that the line sits under")
        if ac in seen:
            errors.append(f"{STORIES}:{n}: duplicate acceptance id {ac} (first on line {seen[ac]})")
        else:
            seen[ac] = n
        if ms not in known:
            errors.append(f"{STORIES}:{n}: milestone {ms} is not in {TASKS}")
    return errors


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(prog="trace_check.py")
    sub = ap.add_subparsers(dest="cmd", required=True)
    c = sub.add_parser("check")
    c.add_argument("--root", type=Path, default=Path(__file__).resolve().parent.parent)
    args = ap.parse_args(argv)
    errors = check(args.root)
    for e in errors:
        print(e)
    if errors:
        print(f"trace check: {len(errors)} problem(s)")
        return 1
    print("trace check: ok")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
