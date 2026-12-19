"""Coverage model of the status page (docs/TESTING.md sections 3, 6 and 8, M2-73).
Run: python3 -I scripts/coverage_model.py [--root DIR] [--json]

A pure function of the repository tree: trace_check.py's lines and tags (M2-67), the rows of docs/tasks.toml and the stories
of docs/product/flow.md section 9. `model(root)` returns, with every list sorted so that one tree gives one output:
  milestones  per milestone with acceptance lines: traced, charter_only, untraced counts
  classes     per risk class A, B, C: done implementer rows covered at the required level, not covered (and their ids)
  unclassed   done implementer rows without a risk_class, apart from every slice
  docs_only   done implementer rows with a title ending in `(docs)` and no tag, apart from every slice
  areas       per story area (START ... LANG): `system` (a story of the area is traced at system level) and its story count
  stories     the stories with a flow: traced at system level, traced only below it, untraced (charter-only counts as untraced)
A row counts as covered through any tag naming its task id, with or without line ids. Its kind comes from where its tagged
tests live: a tag under core/ or app/ makes it app code, only firebase/test rules, only scripts/ tooling (TESTING.md section 3).
Class A needs component and integration for app code, integration for rules, component for tooling; a row mixing rules and
tooling tags needs both levels, as app code does. B and C need any tag. A row with no risk_class goes to `unclassed` before
the docs rule. A tag outside the test trees counts nothing. Standard library only; a tasks.py or stories problem is not
reported here (trace_check.py check does that).
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import tomllib
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import trace_check as trace  # noqa: E402  # justified: must follow the sys.path insert above

FLOW = "docs/product/flow.md"
AREAS = ("START", "AUTH", "HH", "LIST", "ITEM", "VIS", "SYNC", "LANG")
CLASSES = ("A", "B", "C")
STORY_ID = re.compile(r"\b([A-Z]+-\d{2})\b")
DOCS = re.compile(r"\(docs\)\s*$")


def natural(tid: str) -> list[int | str]:
    return [int(p) if p.isdigit() else p for p in re.split(r"(\d+)", tid)]


def flow_stories(root: Path) -> list[str]:
    """Story ids named in the table of section 9 of the flow document."""
    path = root / FLOW
    if not path.is_file():
        return []
    found: set[str] = set()
    in_section = False
    for line in path.read_text(encoding="utf-8").split("\n"):
        if line.startswith("## "):
            in_section = re.match(r"^## 9\.", line) is not None
        elif in_section and line.startswith("|"):
            found.update(STORY_ID.findall(line.split("|", 2)[-1]))
    return sorted(found)


def rows_of(root: Path) -> list[dict[str, Any]]:
    path = root / trace.TASKS
    raw = tomllib.loads(path.read_text(encoding="utf-8")).get("task", []) if path.is_file() else []
    return [t for t in raw if isinstance(t.get("id"), str)]


def kind_needs(prefixes: set[str]) -> set[str]:
    """Levels a class A row needs, from the top-level trees its tags live in (core, app, firebase, scripts)."""
    if prefixes <= {"firebase"}:
        return {"integration"}
    if prefixes <= {"scripts"}:
        return {"component"}
    return {"component", "integration"}


def model(root: Path) -> dict[str, Any]:
    data = trace.load(root)
    rep = trace.report(root)
    rows = rows_of(root)
    ids = {r["id"] for r in rows}
    _, tags = trace.scan_tags(root, ids, set(data["lines"]))
    levels: dict[str, set[str]] = {}
    prefixes: dict[str, set[str]] = {}
    for level, rel, task, _ in tags:
        if task:
            levels.setdefault(task, set()).add(level)
            prefixes.setdefault(task, set()).add(rel.split("/", 1)[0])
    classes: dict[str, dict[str, Any]] = {c: {"covered": 0, "not_covered": 0, "not_covered_ids": []} for c in CLASSES}
    unclassed: list[str] = []
    docs_only: list[str] = []
    for r in sorted(rows, key=lambda t: natural(t["id"])):
        if r.get("status") != "done" or r.get("assignee") != "implementer":
            continue
        tid, cls = r["id"], r.get("risk_class")
        if cls not in CLASSES:
            unclassed.append(tid)
            continue
        tagged = tid in levels
        if not tagged and DOCS.search(str(r.get("title", ""))):
            docs_only.append(tid)
            continue
        covered = tagged and (cls != "A" or levels[tid] >= kind_needs(prefixes[tid]))
        slot = classes[cls]
        slot["covered" if covered else "not_covered"] += 1
        if not covered:
            slot["not_covered_ids"].append(tid)
    stories: dict[str, list[str]] = {"system": [], "below": [], "untraced": []}
    areas = {a: {"system": False, "stories": 0} for a in AREAS}
    story_levels = {s: set(v["levels"]) for s, v in rep["stories"].items()}
    for story in flow_stories(root):
        lv = story_levels.get(story, set())
        traced = {ident for ident, v in rep["lines"].items() if ident.rsplit(".", 1)[0] == story and v["status"] == "traced"}
        group = "system" if "system" in lv else "below" if traced else "untraced"
        stories[group].append(story)
        area = story.split("-")[0]
        if area in areas:
            areas[area]["stories"] += 1
            areas[area]["system"] = areas[area]["system"] or group == "system"
    return {
        "milestones": {ms: {k: c[k] for k in ("traced", "charter_only", "untraced")} for ms, c in rep["milestones"].items()},
        "classes": classes,
        "unclassed": unclassed,
        "docs_only": docs_only,
        "areas": areas,
        "stories": stories,
    }


def format_model(m: dict[str, Any]) -> str:
    out = [f"{ms}: {c['traced']} traced, {c['charter_only']} charter-only, {c['untraced']} untraced" for ms, c in m["milestones"].items()]
    out += [f"Class {c}: {v['covered']} covered, {v['not_covered']} not covered" for c, v in m["classes"].items()]
    out.append(f"Apart: {len(m['unclassed'])} done rows without a class, {len(m['docs_only'])} docs-only rows")
    out.append("System level, areas: " + ", ".join(f"{a} {'yes' if v['system'] else 'no'}" for a, v in m["areas"].items()))
    out.append("Stories: " + ", ".join(f"{len(v)} {k}" for k, v in m["stories"].items()))
    return "\n".join(out)


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(prog="coverage_model.py")
    ap.add_argument("--json", action="store_true")
    ap.add_argument("--root", type=Path, default=Path(__file__).resolve().parent.parent)
    args = ap.parse_args(argv)
    if not (args.root / trace.STORIES).is_file():
        print(f"{trace.STORIES}:1: stories file not found")
        return 1
    m = model(args.root)
    print(json.dumps(m, indent=2) if args.json else format_model(m))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
