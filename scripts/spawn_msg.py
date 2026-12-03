#!/usr/bin/env python3
"""The implementer and reviewer spawn messages, filled from PR data (M1-161 part 1, M1-179 part 2; owner decision 7269669470 group 3 on #431).

The template text lives in ONE place: the fenced block under `### 8.2` of docs/ORCHESTRATION.md. This script only reads it and fills its
`{placeholders}`; it copies no template text. A placeholder it does not know, a section without a fenced block and a PR field that is
missing are errors (`PROBLEM: ...` on stderr, exit 1, nothing on stdout), so a template change that outruns the script fails loudly
instead of sending a half-filled message. The approver message, the gh fetch and the pointers in ORCHESTRATION section 8
and the orchestrator card are M1-180 (the finished version of all of it is commit cb2df15 of PR #522: git fetch origin pull/522/head).

Usage:
  python3 -I scripts/spawn_msg.py reviewer --orchestrator SESSION --offline DIR   (DIR also holds compare.json, comments.json, files.json)
  python3 -I scripts/spawn_msg.py implementer --orchestrator SESSION --offline DIR --task ID [--task ID ...] --inputs TEXT [options]
  --offline DIR   saved `gh api repos/O/R/pulls/N` JSON in DIR/pr.json (no network)
  --orchestrator  the orchestrator's session id (the message tells the worker where to report)
  --task ID       implementer: a task id of the PR (repeatable, required); its title comes from --tasks-toml (default docs/tasks.toml; the orchestrator
                  passes the copy from the tasks ref, 4.3)
  --inputs TEXT   implementer: the `Inputs:` text (required, at most 500 characters, never cut);  --batch NAME: default the task ids joined with `+`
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
SECTION = {"implementer": "8.2", "reviewer": "8.3"}
SHA_RE = re.compile(r"[0-9a-f]{40}")
RANGE_HEAD_RE = re.compile(r"\s*([0-9a-f]{7,40})\b")  # a round's reviewed_range end: short SHAs and trailing text occur
SAFE_RE = re.compile(r"[A-Za-z0-9._/-]{1,200}")
SESSION_RE = re.compile(r"[A-Za-z0-9_-]{1,100}")
TASK_ID_RE = re.compile(r"[A-Za-z0-9.-]{1,30}")
MAX_INPUTS = 500  # characters; a longer --inputs is an error, never cut (the message would be half-filled)
PLACEHOLDER_RE = re.compile(r"( ?)\{([^{}]+)\}")
JSON_BLOCK_RE = re.compile(r"^```json[ \t]*\n(.*?)^```[ \t]*$", re.S | re.M)
TASK_ROWS_RE = re.compile(
    r"^if this PR's docs/tasks\.toml diff changes more than status lines: \"(.*)\" (\(owner decision[^)]*\)); otherwise omit this line$", re.S)


class Problem(Exception):
    pass


def one_line(text):
    return re.sub(r"\s+", " ", str(text)).strip()


def fence_quote(text):
    """The text in a fenced block whose fence is longer than any backtick run inside it, so the text cannot close it."""
    runs = re.findall(r"`+", text)
    fence = "`" * max(3, max(map(len, runs), default=0) + 1)
    return f"{fence}\n{text.rstrip(chr(10))}\n{fence}"


def flatten(data):
    return [x for page in data for x in (page if isinstance(page, list) else [page])]


def read_json(dest, name, need_list=False):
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
    if need_list:
        if not isinstance(data, list):
            raise Problem(f"{name}: not a list (an API error body?)")
        return flatten(data)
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
        task_rows = TASK_ROWS_RE.match(key)
        if task_rows:
            if "task rows" not in values:
                return "\x00DROP\x00"
            value = f"{task_rows.group(1)} {task_rows.group(2)}"
        elif key in values:
            value = values[key]
        else:
            raise Problem(f"template placeholder {{{key}}} is not known to spawn_msg.py")
        return value if value.startswith("\n") else m.group(1) + value
    out = PLACEHOLDER_RE.sub(sub, tpl)
    return "".join(line + "\n" for line in out.split("\n") if "\x00DROP\x00" not in line).rstrip("\n") + "\n"


def rounds(comments):
    """[(round, head_sha_or_None, findings)] sorted, from the OWNER's finished round comments only."""
    out = []
    for c in comments:
        if not isinstance(c, dict) or c.get("author_association") != "OWNER" or not isinstance(c.get("body"), str):
            continue
        if c["body"].lstrip().startswith("ROUND IN PROGRESS"):
            continue
        for m in JSON_BLOCK_RE.finditer(c["body"]):
            try:
                data = json.loads(m.group(1))
            except json.JSONDecodeError:
                continue
            if not isinstance(data, dict) or isinstance(data.get("round"), bool) or not isinstance(data.get("round"), int):
                continue
            found = [f for f in data.get("findings", []) if isinstance(f, dict) and isinstance(f.get("id"), str)] \
                if isinstance(data.get("findings"), list) else []
            head = RANGE_HEAD_RE.match(str(data.get("reviewed_range", "")).partition("..")[2])
            out.append((data["round"], head.group(1) if head else None, found))
            break
    return sorted(out, key=lambda r: r[0])


def tasks_from_patch(files):
    """(ids this PR marks done, whether its docs/tasks.toml diff changes more than status lines)."""
    for f in files:
        if isinstance(f, dict) and f.get("filename") == "docs/tasks.toml":
            patch = f.get("patch")
            if not isinstance(patch, str) or not patch.strip():
                raise Problem("files.json: docs/tasks.toml has no patch (too large for the API?); cannot tell its tasks")
            done, row_id, other = [], None, False
            for line in patch.split("\n"):
                body = line[1:]
                m = re.match(r'id = "([^"]+)"', body)
                if m:
                    row_id = m.group(1)
                if line.startswith(("+++", "---", "@@")) or not line.startswith(("+", "-")):
                    continue
                if re.match(r"status = ", body):
                    if line.startswith("+") and re.match(r'status = "done"', body) and row_id:
                        done.append(row_id)
                else:
                    other = True
            return list(dict.fromkeys(done)), other
    return [], False


def collaborator_text(pr, collab):
    parts = []
    if pr.get("author_association") != "OWNER" and isinstance(pr.get("body"), str) and pr["body"].strip():
        parts.append(fence_quote(pr["body"]))
    if collab is not None:
        parts.append(fence_quote(collab))
    return "\n" + "\n".join(parts) if parts else "none"


def build(role, dest, a):
    pr = read_json(dest, "pr.json")
    number = field(pr, "number", "pr.json", kind=int)
    branch = field(pr, "head.ref", "pr.json", SAFE_RE)
    head = field(pr, "head.sha", "pr.json", SHA_RE)
    if role == "reviewer":
        history = rounds(read_json(dest, "comments.json", need_list=True))
        base = field(read_json(dest, "compare.json"), "merge_base_commit.sha", "compare.json", SHA_RE)
        done, more = tasks_from_patch(read_json(dest, "files.json", need_list=True))
        latest = {f["id"]: f for _, _, found in history for f in found}
        if history and history[-1][1] is None:
            raise Problem(f"comments.json: round {history[-1][0]} has no readable reviewed_range head (never fall back to an older round)")
        values = {"pr": str(number), "head_sha": head, "orchestrator_session": a.orchestrator, "base_sha": base,
                  "round": str((history[-1][0] if history else 0) + 1), "reviewed_through": history[-1][1] if history else base,
                  "ids with one line each": "; ".join(f"{i} {one_line(f.get('title', ''))}" for i, f in latest.items()
                                                      if f.get("status") == "open") or "none",
                  "task ids": ", ".join(done) or "none"}
        if more:
            values["task rows"] = ""
        return values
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
    ap = argparse.ArgumentParser(description="Print the implementer or reviewer spawn message for a PR.")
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
        text = fill(template(a.doc, a.role), build(a.role, a.offline, a))
    except Problem as e:
        print(f"PROBLEM: {e}", file=sys.stderr)
        return 1
    sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
