"""Traceability of acceptance lines (docs/TESTING.md section 5, M2-66, M2-67).
Run: python3 -I scripts/trace_check.py check [--root DIR] [--milestone Mx] | report [--root DIR] [--json]

Every Given/When/Then bullet of docs/product/stories.md sections 1 to 7 ends with `<!-- ac: <STORY>.<n> <milestone> -->`: the
story it sits under, n counting from 1 (gaps allowed, never reused), the milestone from docs/tasks.toml that builds the line.

One exception (M2-216, #1367): a file under app/src/androidTest that runs against the emulators is at the integration level as
well as the system level, since no other integration tree can run app/ classes. It runs against them when its code (comments,
strings and backtick names left out) declares exactly one class and has all of EMULATOR_MARKS: a Hilt test, FlowHarnessRule
(whose graph points at the emulators), a @Test and a call that reads or writes the emulators from the test. Reaching them alone
(requireRunning) is not enough. The marks are read per file, so a second class may not borrow them; what the tagged test itself
asserts is the reviewer's to check.

A test names what it covers in a whole-line comment, task id first: `trace:` and then `M2-30 LIST-02.1 LIST-02.3` (`//` in .kt
and .ts, `#` in .py); a task id alone is valid. Tags go only in the test trees of TESTING.md section 1 (TREES: the level).
A line is traced when a tag names it, charter-only when only a charter of TESTING.md section 7 names it (its Lines column),
untraced otherwise. `check` also fails on an untraced line of a closed milestone (every row done, dropped or parked, as tasks.py
defers parked rows out of a milestone; a todo row, owner rows too, keeps it open) or of --milestone Mx. `report [--json]` prints
the counts and levels.

Exit 1 prints `file:line: reason` for each violation. Standard library only.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import tomllib
from collections.abc import Iterator
from pathlib import Path
from typing import Any

STORIES = "docs/product/stories.md"
TASKS = "docs/tasks.toml"
COMMENT = re.compile(r"<!--\s*ac:(.*?)-->")
AT_END = re.compile(r"<!--\s*ac:[^>]*-->\s*$")
ANY_COMMENT = re.compile(r"<!--\s*ac:")
ID = re.compile(r"^([A-Z]+-\d{2})\.([1-9]\d*)$")
STORY = re.compile(r"^\*\*([A-Z]+-\d{2})[ .]")
SECTION = re.compile(r"^## (\d+)\.")
TESTING = "docs/TESTING.md"
TAG = re.compile(r"^\s*(//|#)\s*trace:(.*)$")
TASK_ID = re.compile(r"^[A-Z][A-Z0-9.]*-(?:\d+|O\d+|FU)(?:\.\d+)*$")
LINE_ID = re.compile(r"^[A-Z]+-\d{2}\.[1-9]\d*$")
LEVELS = ("component", "integration", "system")
MARKERS = {".kt": "//", ".ts": "//", ".py": "#"}
SKIP_DIRS = {".git", "node_modules", "build", ".gradle", "__pycache__", ".venv", "venv", ".idea", ".mypy_cache", ".ruff_cache", ".claude"}
TREES = (  # the test trees of TESTING.md section 1: (level, path)
    ("component", re.compile(r"^core/[^/]+/src/test/|^app/src/test/|^scripts/test_[^/]*\.py$|^scripts/hooks/test_[^/]*\.py$")),
    ("integration", re.compile(r"^firebase/test/|^core/[^/]+/src/androidTest/")),
    ("system", re.compile(r"^app/src/androidTest/")),
)
APP_TESTS = "app/src/androidTest/"
EMULATOR_MARKS = (
    re.compile(r"@HiltAndroidTest\b"),
    re.compile(r"\bFlowHarnessRule\("),
    re.compile(r"@Test\b"),
    re.compile(r"\b(?:AdminReads|EmulatorAdminReads|AuthEmulator)\.\w+\(|\bEmulatorRest\.(?:seedFields|seedDocument|commitAsAdmin|putRules)\("),
)
CLASS_DECLARATION = re.compile(r"(?<!::)\bclass\s+[A-Za-z_]")  # not `X::class`
KOTLIN_OPENERS = re.compile(r""" \"{3} | ["'`] | // | /\* """, re.VERBOSE)
BLOCK_MARKS = re.compile(r"/\*|\*/")
QUOTED = re.compile(r""""(?:\\.|[^"\\\n])*"?|'(?:\\.|[^'\\\n])*'?|`[^`\n]*`?""")


def task_text(root: Path) -> str:
    """docs/tasks.toml, then the finished rows of docs/tasks-done/ (tasks.py, M2-303.1.1): together still one TOML document."""
    live = root / TASKS
    return "".join(p.read_text(encoding="utf-8") + "\n" for p in (live, *sorted(live.with_name("tasks-done").glob("*.toml"))))


def milestones(root: Path) -> list[str]:
    return list(tomllib.loads((root / TASKS).read_text(encoding="utf-8")).get("milestones", []))


def scan_stories(root: Path) -> tuple[list[str], dict[str, tuple[str, int]]]:
    """Id and format errors of the stories file, and its valid acceptance lines: id -> (milestone, line number)."""
    path = root / STORIES
    if not path.is_file():
        return [f"{STORIES}:1: stories file not found"], {}
    known = milestones(root)
    found_lines: dict[str, tuple[str, int]] = {}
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
        else:
            found_lines.setdefault(ac, (ms, n))
    return errors, found_lines


def task_rows(root: Path) -> list[tuple[str, str, str]]:
    """(id, milestone, status) of every row of docs/tasks.toml and docs/tasks-done/."""
    raw = tomllib.loads(task_text(root)).get("task", [])
    return [(t["id"], t["milestone"], t["status"]) for t in raw if all(isinstance(t.get(k), str) for k in ("id", "milestone", "status"))]


def closed_milestones(rows: list[tuple[str, str, str]]) -> set[str]:
    """Milestones whose rows are all done, dropped or parked (tasks.py defers parked rows, owner decision 7436163716), at least
    one not parked. A todo row, owner rows too, keeps a milestone open."""
    by: dict[str, set[str]] = {}
    for _, ms, status in rows:
        by.setdefault(ms, set()).add(status)
    return {ms for ms, statuses in by.items() if statuses <= {"done", "dropped", "parked"} and statuses != {"parked"}}


def kotlin_code(text: str) -> str:
    """`text` without its comments (block comments nest), string and character literals and backtick names."""
    out: list[str] = []
    pos = 0
    while m := KOTLIN_OPENERS.search(text, pos):
        out.append(text[pos : m.start()])
        opener = m.group()
        if opener == "//":
            end = text.find("\n", m.end())
            pos = len(text) if end < 0 else end
        elif opener == "/*":
            depth, pos = 1, m.end()
            while depth:
                mark = BLOCK_MARKS.search(text, pos)
                if mark is None:
                    pos = len(text)
                    break
                depth += 1 if mark.group() == "/*" else -1
                pos = mark.end()
        elif opener == '"""':
            end = text.find('"""', m.end())
            pos = len(text) if end < 0 else end + 3
        else:
            quoted = QUOTED.match(text, m.start())
            pos = quoted.end() if quoted else m.end()
        out.append(" ")
    out.append(text[pos:])
    return "".join(out)


def levels_of(rel: str, text: str) -> tuple[str, ...]:
    """The levels of a test file: its tree's, and integration too for an app test that runs against the emulators."""
    level = next((level for level, tree in TREES if tree.match(rel)), None)
    if level is None:
        return ()
    if rel.startswith(APP_TESTS) and rel.endswith(".kt"):
        code = kotlin_code(text)
        if len(CLASS_DECLARATION.findall(code)) == 1 and all(mark.search(code) for mark in EMULATOR_MARKS):
            return ("integration", level)
    return (level,)


def source_files(root: Path) -> Iterator[tuple[str, str]]:
    """(relative path, text) of every .kt, .ts and .py file, build and dependency directories left out."""
    for base, dirs, files in os.walk(root):
        dirs[:] = sorted(d for d in dirs if d not in SKIP_DIRS)
        for name in sorted(files):
            if Path(name).suffix in MARKERS:
                path = Path(base) / name
                yield path.relative_to(root).as_posix(), path.read_text(encoding="utf-8", errors="replace")


def scan_tags(root: Path, task_ids: set[str], line_ids: set[str]) -> tuple[list[str], list[tuple[str, str, str | None, list[str]]]]:
    """Tag errors, and the tags: (level, path, task id if known, the known line ids it names)."""
    errors: list[str] = []
    tags: list[tuple[str, str, str | None, list[str]]] = []
    for rel, text in source_files(root):
        levels = levels_of(rel, text)
        for n, line in enumerate(text.split("\n"), 1):
            m = TAG.match(line) if "trace:" in line else None
            if not m:
                continue
            if m.group(1) != MARKERS[Path(rel).suffix]:
                continue  # not a comment of that language (the compiler rejects it)
            where = f"{rel}:{n}: "
            if not levels:
                errors.append(f"{where}trace tag outside the test trees (docs/TESTING.md section 1)")
                continue
            tokens = m.group(2).split()
            if not tokens:
                errors.append(f"{where}tag names no task id")
                continue
            task = tokens[0] if tokens[0] in task_ids else None
            if task is None:
                if LINE_ID.match(tokens[0]):
                    errors.append(f"{where}task id must come first (found line id {tokens[0]})")
                elif TASK_ID.match(tokens[0]):
                    errors.append(f"{where}unknown task id {tokens[0]} ({TASKS} has no such row)")
                else:
                    errors.append(f"{where}malformed tag: {tokens[0]!r} is not a task id")
            named = []
            for tok in tokens[1:]:
                if tok in task_ids and task is None:
                    continue  # already reported: the task id is not first
                if not LINE_ID.match(tok):
                    errors.append(f"{where}malformed line id {tok!r} (STORY-NN.n, upper case, with its story)")
                elif tok not in line_ids:
                    errors.append(f"{where}unknown line id {tok} ({STORIES} has no such acceptance line)")
                else:
                    named.append(tok)
            tags.extend((level, rel, task, named) for level in levels)
    return errors, tags


def scan_charters(root: Path, line_ids: set[str]) -> tuple[list[str], set[str]]:
    """Line ids in the Lines column (last) of the charter table of docs/TESTING.md section 7, and errors for bad ones."""
    path = root / TESTING
    if not path.is_file():
        return [], set()
    errors: list[str] = []
    named: set[str] = set()
    in_section = False
    for n, line in enumerate(path.read_text(encoding="utf-8").split("\n"), 1):
        if line.startswith("## "):
            in_section = re.match(r"^## 7\.", line) is not None
        row = re.match(r"^\|\s*(C\d+)\s*\|", line)
        if not (in_section and row):
            continue
        for tok in re.split(r"[,\s]+", line.strip().strip("|").split("|")[-1].strip()):
            if not tok:
                continue
            if not LINE_ID.match(tok):
                errors.append(f"{TESTING}:{n}: charter {row.group(1)}: malformed line id {tok!r} (STORY-NN.n)")
            elif tok not in line_ids:
                errors.append(f"{TESTING}:{n}: charter {row.group(1)}: unknown line id {tok}")
            else:
                named.add(tok)
    return errors, named


def load(root: Path) -> dict[str, Any]:
    errors, lines = scan_stories(root)
    rows = task_rows(root) if (root / TASKS).is_file() else []
    tag_errors, tags = scan_tags(root, {r[0] for r in rows}, set(lines))
    charter_errors, charter = scan_charters(root, set(lines))
    levels: dict[str, set[str]] = {}
    tasks: dict[str, set[str]] = {}
    for level, _, task, named in tags:
        for ident in named:
            levels.setdefault(ident, set()).add(level)
        if task:
            tasks.setdefault(task, set()).add(level)
    return {"errors": errors + tag_errors + charter_errors, "lines": lines, "rows": rows, "levels": levels, "charter": charter, "tasks": tasks}


def status_of(model: dict[str, Any], ident: str) -> str:
    if ident in model["levels"]:
        return "traced"
    return "charter-only" if ident in model["charter"] else "untraced"


def ordered(levels: set[str]) -> list[str]:
    return [lv for lv in LEVELS if lv in levels]


def check(root: Path, milestone: str | None = None) -> list[str]:
    if not (root / STORIES).is_file():
        return [f"{STORIES}:1: stories file not found"]
    model = load(root)
    errors: list[str] = list(model["errors"])
    known = milestones(root)
    if milestone is not None and milestone not in known:
        return errors + [f"--milestone {milestone}: not a milestone of {TASKS}"]
    closed = closed_milestones(model["rows"])
    for ident, (ms, n) in sorted(model["lines"].items(), key=lambda kv: kv[1][1]):
        if ms not in closed and ms != milestone:
            continue
        if status_of(model, ident) == "untraced":
            why = f"milestone {ms} is closed" if ms in closed else f"--milestone {ms}"
            errors.append(f"{STORIES}:{n}: acceptance line {ident} ({ms}) is untraced: no test names it ({why})")
    return errors


def report(root: Path) -> dict[str, Any]:
    model = load(root)
    order = {ms: i for i, ms in enumerate(milestones(root))}
    by_ms: dict[str, dict[str, Any]] = {}
    by_story: dict[str, dict[str, Any]] = {}
    out_lines: dict[str, dict[str, Any]] = {}
    for ident, (ms, _) in sorted(model["lines"].items(), key=lambda kv: kv[1][1]):
        status = status_of(model, ident)
        levels = ordered(model["levels"].get(ident, set()))
        out_lines[ident] = {"milestone": ms, "status": status, "levels": levels}
        story = by_story.setdefault(ident.rsplit(".", 1)[0], {"lines": 0, "traced": 0, "levels": set()})
        story["lines"] += 1
        story["traced"] += status == "traced"
        story["levels"].update(levels)
        counts = by_ms.setdefault(ms, {"traced": 0, "charter_only": 0, "untraced": 0, "untraced_ids": []})
        counts[status.replace("-", "_")] += 1
        if status == "untraced":
            counts["untraced_ids"].append(ident)
    return {
        "milestones": {ms: by_ms[ms] for ms in sorted(by_ms, key=lambda m: order[m])},
        "stories": {s: {**v, "levels": ordered(v["levels"])} for s, v in by_story.items()},
        "lines": out_lines,
        "tasks": {t: ordered(lv) for t, lv in sorted(model["tasks"].items())},
    }


def format_report(rep: dict[str, Any]) -> str:
    out = []
    for ms, c in rep["milestones"].items():
        out.append(
            f"{ms}: {c['traced'] + c['charter_only'] + c['untraced']} lines, {c['traced']} traced, {c['charter_only']} charter-only, {c['untraced']} untraced"
        )
        if c["untraced_ids"]:
            out.append("  untraced: " + " ".join(c["untraced_ids"]))
    out.append("Levels that trace each story:")
    out += [f"  {s}: {', '.join(v['levels']) or '-'}" for s, v in rep["stories"].items()]
    return "\n".join(out)


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(prog="trace_check.py")
    sub = ap.add_subparsers(dest="cmd", required=True)
    c = sub.add_parser("check")
    c.add_argument("--milestone", help="also fail on every untraced line of this milestone, closed or not")
    r = sub.add_parser("report")
    r.add_argument("--json", action="store_true")
    for p in (c, r):
        p.add_argument("--root", type=Path, default=Path(__file__).resolve().parent.parent)
    args = ap.parse_args(argv)
    if args.cmd == "report":
        if not (args.root / STORIES).is_file():
            print(f"{STORIES}:1: stories file not found")
            return 1
        rep = report(args.root)
        print(json.dumps(rep, indent=2) if args.json else format_report(rep))
        return 0
    errors = check(args.root, args.milestone)
    for e in errors:
        print(e)
    if errors:
        print(f"trace check: {len(errors)} problem(s)")
        return 1
    print("trace check: ok")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
