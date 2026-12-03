#!/usr/bin/env python3
"""The implementer spawn message, filled from PR data (M1-161 part 1; owner decision 7269669470 group 3 on #431).

The template text lives in ONE place: the fenced block under `### 8.2` of docs/ORCHESTRATION.md. This script only reads it and fills its
`{placeholders}`; it copies no template text. A placeholder it does not know, a section without a fenced block and a PR field that is
missing are errors (`PROBLEM: ...` on stderr, exit 1, nothing on stdout), so a template change that outruns the script fails loudly
instead of sending a half-filled message. The reviewer and approver messages, the gh fetch and the pointers in ORCHESTRATION section 8
and the orchestrator card are M1-179 and M1-180 (the finished version of all of it is commit cb2df15 of PR #522: git fetch origin pull/522/head).

Usage:
  python3 -I scripts/spawn_msg.py implementer --orchestrator SESSION --offline DIR --task ID [--task ID ...] --inputs TEXT [options]
  --offline DIR   saved `gh api repos/O/R/pulls/N` JSON in DIR/pr.json (no network)
  --orchestrator  the orchestrator's session id (the message tells the worker where to report)
  --task ID       a task id of the PR (repeatable, required); its title comes from --tasks-toml (default docs/tasks.toml; the orchestrator
                  passes the copy from the tasks ref, 4.3)
  --inputs TEXT   the `Inputs:` text (required, at most 500 characters, never cut);  --batch NAME: default the task ids joined with `+`
  --collab FILE   more collaborator text (data, always quoted in a fence, 7.6)
  --doc FILE      the file that holds section 8 (default docs/ORCHESTRATION.md; tests)

The branch, head sha and number come from pr.json. The PR body of a non-owner author and --collab text are collaborator text: quoted in a
fence longer than any backtick run inside, never expanded as placeholders.
Exit status: 0 printed the message, 1 a problem, 2 bad usage.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import tomllib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SECTION = {"implementer": "8.2"}
SHA_RE = re.compile(r"[0-9a-f]{40}")
SAFE_RE = re.compile(r"[A-Za-z0-9._/-]{1,200}")
SESSION_RE = re.compile(r"[A-Za-z0-9_-]{1,100}")
TASK_ID_RE = re.compile(r"[A-Za-z0-9.-]{1,30}")
MAX_INPUTS = 500  # characters; a longer --inputs is an error, never cut (the message would be half-filled)
PLACEHOLDER_RE = re.compile(r"( ?)\{([^{}]+)\}")


class Problem(Exception):
    pass


def one_line(text):
    return re.sub(r"\s+", " ", str(text)).strip()


def fence_quote(text):
    """The text in a fenced block whose fence is longer than any backtick run inside it, so the text cannot close it."""
    runs = re.findall(r"`+", text)
    fence = "`" * max(3, max(map(len, runs), default=0) + 1)
    return f"{fence}\n{text.rstrip(chr(10))}\n{fence}"


def read_json(dest, name):
    try:
        text = (Path(dest) / name).read_text(encoding="utf-8")
    except OSError as e:
        raise Problem(f"{name}: cannot read ({e.strerror or e})") from None
    if not text.strip():
        raise Problem(f"{name}: empty (never read as no data)")
    try:
        data = json.loads(text)
    except json.JSONDecodeError:
        raise Problem(f"{name}: not JSON") from None
    if not isinstance(data, dict):
        raise Problem(f"{name}: not an object (an API error body?)")
    return data


def field(data, path, name, pattern=None, kind=str):
    node = data
    for key in path.split("."):
        node = node.get(key) if isinstance(node, dict) else None
    if isinstance(node, bool) or not isinstance(node, kind) or (kind is str and not node.strip()):
        raise Problem(f"{name}: {path} missing or not a {kind.__name__} (the PR data is incomplete)")
    if pattern is not None and not pattern.fullmatch(str(node)):
        raise Problem(f"{name}: {path} has an unexpected form")
    return node


def template(doc, role):
    number = SECTION[role]
    text = Path(doc).read_text(encoding="utf-8") if Path(doc).is_file() else ""
    m = re.search(rf"^### {re.escape(number)} .*$", text, re.M)
    if not m:
        raise Problem(f"{doc}: section {number} not found")
    rest = text[m.end():]
    nxt = re.search(r"^#{1,3} ", rest, re.M)
    block = re.search(r"^```[^\n]*\n(.*?)^```[ \t]*$", rest[:nxt.start()] if nxt else rest, re.S | re.M)
    if not block:
        raise Problem(f"{doc}: section {number} has no fenced template")
    return block.group(1)


def fill(tpl, values):
    """Single pass, so placeholder text inside a value is never expanded. A value that starts with a newline replaces the space before it."""
    def sub(m):
        key = " ".join(m.group(2).split())
        if key not in values:
            raise Problem(f"template placeholder {{{key}}} is not known to spawn_msg.py")
        value = values[key]
        return value if value.startswith("\n") else m.group(1) + value
    return PLACEHOLDER_RE.sub(sub, tpl).rstrip("\n") + "\n"


def collaborator_text(pr, collab):
    parts = []
    if pr.get("author_association") != "OWNER" and isinstance(pr.get("body"), str) and pr["body"].strip():
        parts.append(fence_quote(pr["body"]))
    if collab is not None:
        parts.append(fence_quote(collab))
    return "\n" + "\n".join(parts) if parts else "none"


def build(dest, a):
    pr = read_json(dest, "pr.json")
    number = field(pr, "number", "pr.json", kind=int)
    branch = field(pr, "head.ref", "pr.json", SAFE_RE)
    field(pr, "head.sha", "pr.json", SHA_RE)
    if not a.task or not a.inputs:
        raise Problem("implementer needs --task and --inputs")
    inputs = one_line(a.inputs)
    if len(inputs) > MAX_INPUTS:
        raise Problem(f"--inputs is {len(inputs)} characters, over the {MAX_INPUTS} limit: name the section or steps, not their text")
    try:
        titles = {t["id"]: t["title"] for t in tomllib.loads(Path(a.tasks_toml).read_text(encoding="utf-8")).get("task", [])}
    except (OSError, tomllib.TOMLDecodeError, KeyError, TypeError, AttributeError) as e:
        raise Problem(f"--tasks-toml {a.tasks_toml}: unreadable ({type(e).__name__})") from None
    for tid in a.task:
        if not TASK_ID_RE.fullmatch(tid) or tid not in titles:
            raise Problem(f"--task {tid}: not a row of {a.tasks_toml}")
    return {"pr": str(number), "branch": branch, "branch_slug": branch.replace("/", "-"), "orchestrator_session": a.orchestrator,
            "batch": a.batch or "+".join(a.task),
            "task ids with titles": "; ".join(f'{t} "{one_line(titles[t])}"' for t in a.task),
            "Mx.md section / steps": inputs,
            "fenced_collaborator_text or none": collaborator_text(pr, a.collab)}


def main(argv=None):
    ap = argparse.ArgumentParser(description="Print the implementer spawn message for a PR.")
    ap.add_argument("role", choices=sorted(SECTION))
    ap.add_argument("--orchestrator", required=True, metavar="SESSION")
    ap.add_argument("--offline", required=True, metavar="DIR")
    ap.add_argument("--task", action="append")
    ap.add_argument("--inputs")
    ap.add_argument("--batch")
    ap.add_argument("--collab", metavar="FILE")
    ap.add_argument("--tasks-toml", default=str(ROOT / "docs" / "tasks.toml"))
    ap.add_argument("--doc", default=str(ROOT / "docs" / "ORCHESTRATION.md"))
    a = ap.parse_args(argv)
    try:
        if not SESSION_RE.fullmatch(a.orchestrator):
            raise Problem("--orchestrator: not a session id")
        if a.collab is not None:
            try:
                a.collab = Path(a.collab).read_text(encoding="utf-8")
            except OSError as e:
                raise Problem(f"--collab: cannot read ({e.strerror or e})") from None
            if not a.collab.strip():
                raise Problem("--collab: empty file")
        if not Path(a.offline).is_dir():
            ap.error(f"--offline {a.offline}: not a directory")
        text = fill(template(a.doc, a.role), build(a.offline, a))
    except Problem as e:
        print(f"PROBLEM: {e}", file=sys.stderr)
        return 1
    sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
