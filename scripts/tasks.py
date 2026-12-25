#!/usr/bin/env python3
"""Task graph for Tally: validate docs/tasks.toml and list ready tasks deterministically.

Process: docs/ORCHESTRATION.md section 4. Standard library only (Python 3.11+ for tomllib).

Usage:
  scripts/tasks.py [--file PATH | --ref GITREF] [--issues JSON] [--prs JSON] [--claimed IDS]
                   [--in-review IDS | --state BODY] [--assignee owner|agent|ROLE] [--json]
                   {validate,ready,review,status,drift}
  scripts/tasks.py [--file PATH] [--max-lines N] archive

  validate  schema, ids, dependencies and cycles; exit 1 on any error. Without --file and --ref also: a new top-level row
            above the slot lines is an error unless the change edits its docs/milestones/<M>.md (M2-159; base_commit).
            A file near the size scripts/guards.sh refuses gets `warning:` lines on stderr, exit 0 (M2-303.1; size_warnings)
  ready     todo tasks whose dependencies are all satisfied and that nobody has claimed or delivered
  review    todo tasks delivered on a branch and awaiting review or merge (the pick list for review rounds)
  status    every task with its derived state and unmet dependencies
  drift     places where the file disagrees with GitHub (closed issue / merged PR vs. status);
            needs --issues and/or --prs (or --followups for the follow-up rules), otherwise exit 2
  followups open follow-up issues (docs/FOLLOW-UPS.md), counted by severity; needs --followups
  archive   move finished rows out of the task file into docs/tasks-done/<milestone>.toml (M2-303.1.1): whole families
            only (a row and its derived rows, all done or dropped), the most bytes per line first. --max-lines N moves only
            what keeps the change within N counted lines (removed plus added, as scripts/pr_size.py counts them; exact up to the
            guard's 1,500, above that git's diff can count more)
  next-id X  X a task id: the next id derived from it (M1-184 -> M1-184.1), for an extra agent row its branch adds.
            X a milestone M1, or M1-O for an owner id (needs --state; M needs docs/milestones/M.md): a new top-level id for
            the orchestrator, above every id of its kind on the tasks ref and in the state block, in a slot no new row in
            flight uses (every slot in use: the least crowded one, with a warning)

Finished rows (M2-303.1.1): every command reads the rows in the tasks-done/ folder beside the task file (with --ref, of
that ref; standard input has none) together with the task file. Only done and dropped rows belong there, and a row is in
one file.

New rows (M1-184, ORCHESTRATION 4.4): a new top-level row goes below the line '# slot <last digit of its number>' of the
slot lines at the end of the file ('# slot 0' to '# slot 9'); rows there sort after the rows above, by id. A derived row
(M1-184.1) goes directly below its parent or a row derived from it. Parallel PRs so add rows in different places.

--issues: JSON from GitHub issue list or search: an array of {"number", "title", "state", "state_reason"},
          {"items": [...]}, an array of such pages (gh api --paginate --slurp), or JSON lines.
          An issue closed with state_reason "not_planned" does NOT finish an owner task.
--prs:    same shapes, items {"number", "state", "merged"} or {"number", "merged_at"} or a search item with pull_request.merged_at.
--followups: same shapes, OPEN issues labelled `follow-up`, plus "labels". Labels:
          severity:<blocker|major|minor|nit>, target:<milestone>, area:<security-rules|sync-merge|release>, owner-ok.
--claimed: comma-separated task ids held by running sessions (the state issue's Sessions table).
--in-review: comma-separated task ids committed on a branch and awaiting review or merge
          (the state issue's Branches table). They are not ready, and `review` lists them.
--state:  the state issue body (gh api repos/{owner}/{repo}/issues/15 --jq .body > FILE): both lists come from
          its ```json block (sessions[].tasks, branches[].in_review; scripts/state_body.py validates the rest).
          Instead of --claimed and --in-review, not with them. An id there that the tasks ref does not have
          (an open PR adds it) gives one warning line on stderr and is ignored; --claimed and --in-review fail on it.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import tomllib
from collections import Counter
from collections.abc import Iterable
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, NamedTuple

DEFAULT_FILE = "docs/tasks.toml"
DONE_DIR = "docs/tasks-done"  # M2-303.1.1: finished rows, one file per milestone, beside the task file
DONE_HEADER = "# Finished rows, moved out of docs/tasks.toml by `scripts/tasks.py archive` and read together with it. Do not edit.\n"
FINISHED = ("done", "dropped")  # the statuses a moved row may have
MAX_BYTES = 1024 * 1024  # MAX_FILE of scripts/guards.sh, which refuses a larger file (a test keeps them equal)
WARN_BYTES = 950_000  # M2-303.1: validate warns above this, under a day of the busiest growth seen before the limit
NAMED_NOTES = 5  # the done rows the size warning names
STATUSES = ("todo", "done", "dropped", "parked")  # parked: deferred by an owner decision, never ready (M1-194)
UNFINISHED = ("todo", "parked")  # what a done task must not depend on
RISKS = ("normal", "high")
ASSIGNEES = ("owner", "implementer", "planner", "process", "retro")
SEVERITIES = ("blocker", "major", "minor", "nit")
PROTECTED_AREAS = ("security-rules", "sync-merge", "release")  # deferred only with the owner-ok label (owner decision 7325527346)
BURN_DOWN = "FU"
REQUIRED = ("id", "title", "milestone", "status", "assignee", "risk", "depends_on")
OPTIONAL = ("issue", "pr", "notes", "risk_class")
RISK_CLASSES = ("A", "B", "C")
MILESTONE_DEP = "milestone:"
MILESTONE_FIELDS = ("id", "title", "purpose")
MAX_MILESTONE_TITLE = 40
MAX_MILESTONE_PURPOSE = 110
AGENT_ID = r"\d{2,3}(?:\.[1-9]\d*)*"  # M1-184, or derived from it: M1-184.1, M1-184.1.2 (M1-184)
SLOT_LINE = re.compile(r"# slot (\d)")
TABLE_LINE = re.compile(r"\[\[?\s*[A-Za-z0-9_.\"' -]+\s*\]\]?")
OWNER_TITLE = re.compile(r"^\[owner\]\s+([A-Za-z0-9.]+-[A-Za-z0-9]+)\b")


class TaskFileError(Exception):
    def __init__(self, errors: list[str]):
        super().__init__("\n".join(errors))
        self.errors = errors


@dataclass
class Task:
    id: str
    title: str
    milestone: str
    status: str
    assignee: str
    risk: str
    depends_on: list[str]
    index: int
    issue: int | None = None
    pr: int | None = None
    notes: str = ""
    risk_class: str | None = None
    done_file: str | None = None  # the tasks-done file the row is in, None for a row of the task file


@dataclass
class Milestone:
    id: str
    title: str
    purpose: str


@dataclass
class Graph:
    milestones: list[str]
    tasks: list[Task]
    info: dict[str, Milestone] = field(default_factory=dict)
    by_id: dict[str, Task] = field(default_factory=dict)

    def __post_init__(self) -> None:
        self.by_id = {t.id: t for t in self.tasks}


def done_rows(done: dict[str, str], errors: list[str]) -> list[tuple[str, dict[str, Any]]]:
    """(file, row) for every row of the moved files, in file-name order. A file holds done and dropped [[task]] rows only."""
    out: list[tuple[str, dict[str, Any]]] = []
    for name, text in sorted(done.items()):
        try:
            data = tomllib.loads(text)
        except tomllib.TOMLDecodeError as e:
            errors.append(f"{name}: invalid TOML: {e}")
            continue
        rows = data.get("task", [])
        if set(data) - {"task"} or not isinstance(rows, list) or not all(isinstance(r, dict) for r in rows):
            errors.append(f"{name}: only [[task]] rows belong there")
            continue
        for r in rows:
            if r.get("status") not in FINISHED:
                errors.append(f"{name}: {r.get('id', '?')}: only done or dropped rows belong there (an open row goes in {DEFAULT_FILE})")
            own = f"{DONE_DIR}/{r.get('milestone')}.toml"
            if name != own:
                errors.append(f"{name}: {r.get('id', '?')}: a row of {r.get('milestone')} belongs in {own}")
        out += [(name, r) for r in rows]
    return out


def parse(text: str, burn_down: bool = True, done: dict[str, str] | None = None) -> Graph:
    """Parse and validate. Raises TaskFileError listing every problem found.

    done: the moved files (name -> text, read_done); their rows are rows of the graph like any other.

    burn_down: also require each milestone with agent work to have its Mx-FU task and reject its redundant
    depends_on entries (see check_burn_downs).
    """
    try:
        data = tomllib.loads(text)
    except tomllib.TOMLDecodeError as e:
        raise TaskFileError([f"invalid TOML: {e}"]) from e
    errors: list[str] = []
    unknown_top = set(data) - {"milestones", "milestone", "task"}
    if unknown_top:
        errors.append(f"unknown top-level keys: {sorted(unknown_top)}")
    milestones = data.get("milestones")
    if not isinstance(milestones, list) or not milestones or not all(isinstance(m, str) for m in milestones):
        errors.append("milestones must be a non-empty list of strings")
        milestones = []
    if len(set(milestones)) != len(milestones):
        errors.append("milestones contains duplicates")
    info = parse_milestone_info(data.get("milestone", []), milestones, errors)
    live = data.get("task", [])
    if not isinstance(live, list):
        raise TaskFileError(errors + ["task must be an array of tables ([[task]])"])

    moved = done_rows(done or {}, errors)
    raw_tasks = [r for _, r in moved] + live
    files: list[str | None] = [name for name, _ in moved] + [None] * len(live)
    live_slots, slot_errors = slot_rows(text, len(live))
    slot_of = [None] * len(moved) + live_slots
    errors += slot_errors
    tasks: list[Task] = []
    seen: dict[str, str] = {}
    for i, raw in enumerate(raw_tasks):
        where = f"task #{i + 1} ({raw.get('id', '?')})"
        missing = [k for k in REQUIRED if k not in raw]
        unknown = sorted(set(raw) - set(REQUIRED) - set(OPTIONAL))
        if missing:
            errors.append(f"{where}: missing {missing}")
        if unknown:
            errors.append(f"{where}: unknown fields {unknown}")
        if missing:
            continue
        t = Task(
            id=raw["id"],
            title=raw["title"],
            milestone=raw["milestone"],
            status=raw["status"],
            assignee=raw["assignee"],
            risk=raw["risk"],
            depends_on=raw["depends_on"],
            index=i,
            issue=raw.get("issue"),
            pr=raw.get("pr"),
            notes=raw.get("notes", ""),
            risk_class=raw.get("risk_class"),
            done_file=files[i],
        )
        if not isinstance(t.id, str) or not re.fullmatch(rf"[A-Za-z0-9.]+-({AGENT_ID}|O\d+|FU)", t.id):
            errors.append(f"{where}: id must look like M1-03 (agent), M1-03.1 (derived), M1-O2 (owner) or M1-FU (burn-down)")
        elif t.id in seen:
            places = f" (in {seen[t.id]} and {files[i] or DEFAULT_FILE})" if moved else ""
            errors.append(f"{where}: duplicate id{places}")
        seen[str(t.id)] = files[i] or DEFAULT_FILE
        if t.milestone not in milestones:
            errors.append(f"{where}: milestone {t.milestone!r} not in milestones")
        elif isinstance(t.id, str) and not t.id.startswith(t.milestone + "-"):
            errors.append(f"{where}: id must start with its milestone ({t.milestone}-)")
        if t.status not in STATUSES:
            errors.append(f"{where}: status must be one of {STATUSES}")
        if t.assignee not in ASSIGNEES:
            errors.append(f"{where}: assignee must be one of {ASSIGNEES}")
        if t.risk not in RISKS:
            errors.append(f"{where}: risk must be one of {RISKS}")
        if t.risk_class is not None:
            if not isinstance(t.risk_class, str) or t.risk_class not in RISK_CLASSES:
                errors.append(f"{where}: risk_class must be one of {RISK_CLASSES}")
            elif t.assignee != "implementer":
                errors.append(f"{where}: risk_class is allowed only on implementer rows")
            elif (t.risk_class == "A") != (t.risk == "high"):
                errors.append(f"{where}: class A is exactly risk high (risk_class {t.risk_class}, risk {t.risk})")
        elif t.assignee == "implementer" and t.status in UNFINISHED:
            errors.append(f"{where}: risk_class is required on open implementer rows (todo or parked; docs/TESTING.md section 3)")
        owner_id = isinstance(t.id, str) and re.search(r"-O\d+$", t.id) is not None
        if owner_id != (t.assignee == "owner"):
            errors.append(f"{where}: owner tasks (and only they) use ids like {t.milestone}-O1")
        if not isinstance(t.depends_on, list) or not all(isinstance(d, str) for d in t.depends_on):
            errors.append(f"{where}: depends_on must be a list of strings")
            t.depends_on = []
        for key in ("issue", "pr"):
            v = getattr(t, key)
            if v is not None and (not isinstance(v, int) or isinstance(v, bool) or v <= 0):
                errors.append(f"{where}: {key} must be a positive integer")
        if not isinstance(t.title, str) or not t.title.strip():
            errors.append(f"{where}: title must be a non-empty string")
        if not isinstance(t.notes, str):
            errors.append(f"{where}: notes must be a string")
        if len(set(t.depends_on)) != len(t.depends_on):
            errors.append(f"{where}: depends_on has duplicates")
        slot, num = slot_of[i], id_key(t.id)
        if slot is not None and isinstance(t.id, str):
            if num is None:
                errors.append(f"{t.id}: a burn-down row stays above the slot lines")
            elif num[0] % 10 != slot:
                errors.append(f"{t.id}: in slot {slot}, but its number ends in {num[0] % 10} (move it below '# slot {num[0] % 10}')")
        tasks.append(t)
    ids = {t.id for t in tasks}
    in_task_file = {t.id for t in tasks if t.done_file is None}
    has_slots = any(SLOT_LINE.fullmatch(line.strip()) for line in text.splitlines())
    moved_to = {t.id: t.done_file for t in tasks if t.done_file is not None}
    for k, t in enumerate(tasks):
        prev = tasks[k - 1] if k and tasks[k - 1].done_file is None else None  # a moved row is not above anything
        if isinstance(t.id, str) and "." in t.id.rsplit("-", 1)[-1]:
            parent = t.id.rsplit(".", 1)[0]
            if parent not in ids:
                errors.append(f"{t.id}: derived from {parent}, which has no row")
            elif t.done_file is not None:
                continue  # M2-303.1.1: the order of moved rows says nothing
            elif parent not in in_task_file:
                num = id_key(t.id)
                if has_slots and slot_of[k] is None and num is not None:  # with its parent gone it goes where a new row goes
                    errors.append(f"{t.id}: derived from {parent}, which is in {moved_to[parent]}: it goes below '# slot {num[0] % 10}'")
            elif prev is None or not (prev.id == parent or str(prev.id).startswith(parent + ".")):
                errors.append(f"{t.id}: a derived row goes directly below {parent} or a row derived from it")
    # Rows in the slots come after the rows above, in id order (agent ids, then owner ids), whatever their slot.
    in_slots = sorted(
        (t for t in tasks if slot_of[t.index] is not None and id_key(t.id) is not None), key=lambda t: (t.assignee == "owner", id_key(t.id) or ())
    )
    for rank, t in enumerate(in_slots):
        t.index = len(raw_tasks) + rank

    for t in tasks:
        for d in t.depends_on:
            if d.startswith(MILESTONE_DEP):
                m = d[len(MILESTONE_DEP) :]
                if m not in milestones:
                    errors.append(f"{t.id}: depends on unknown milestone {m!r}")
                elif m == t.milestone:
                    errors.append(f"{t.id}: cannot depend on its own milestone")
            elif d not in ids:
                errors.append(f"{t.id}: depends on unknown task {d!r}")
            elif d == t.id:
                errors.append(f"{t.id}: depends on itself")
    if burn_down:
        errors += check_burn_downs(milestones, tasks)
    by_id = {t.id: t for t in tasks}
    for t in tasks:
        if t.status != "done" or t.assignee == "owner":
            continue
        implied = implied_deps(tasks, t)
        for d in [*t.depends_on, *implied]:
            if d.startswith(MILESTONE_DEP):
                for x in tasks:
                    if x.milestone == d[len(MILESTONE_DEP) :] and x.assignee != "owner" and x.status == "todo":  # parked: skipped (7436163716)
                        errors.append(f"{t.id}: status done but depends on {d}, where {x.id} is still {x.status}")
                        break
                continue
            dep = by_id.get(d)
            if d in implied and dep is not None and dep.status == "parked":
                continue  # a burn-down skips the parked tasks of its milestone
            if dep is not None and dep.assignee != "owner" and dep.status in UNFINISHED:
                errors.append(f"{t.id}: status done but depends on {d}, which is still {dep.status}")
    if errors:
        raise TaskFileError(errors)
    graph = Graph(milestones, tasks, info)
    cycle = find_cycle(graph)
    if cycle:
        raise TaskFileError(["dependency cycle: " + " -> ".join(cycle)])
    return graph


def size_warnings(graph: Graph, text: str, done: dict[str, str]) -> list[str]:
    """M2-303.1: warnings (never errors) once a file is near MAX_BYTES, with its done rows whose notes would free the most."""
    out: list[str] = []
    for name, body in [(None, text), *sorted(done.items())]:  # None: the task file (M2-303.1.1)
        size = len(body.encode("utf-8"))
        if size <= WARN_BYTES:
            continue
        which = "of done rows" if name is None else "there"
        out.append(
            f"{name or DEFAULT_FILE} is {size} bytes; scripts/guards.sh refuses more than {MAX_BYTES} ({MAX_BYTES - size} left). "
            f"Shorten long notes {which} in a PR of its own (git history keeps the full text); a feature PR changes only `status` and `pr`."
        )
        mine = [t for t in graph.tasks if t.done_file == name and t.status == "done" and t.notes]
        if notes := sorted(((len(t.notes.encode("utf-8")), t.id) for t in mine), key=lambda x: (-x[0], x[1])):
            where = "" if name is None else f" in {name}"
            out.append(f"longest notes of done rows{where}: " + ", ".join(f"{tid} ({n} bytes)" for n, tid in notes[:NAMED_NOTES]))
    return out


def slot_rows(text: str, count: int) -> tuple[list[int | None], list[str]]:
    """The slot (0 to 9) of each [[task]] row in file order, None for rows above the slot lines (M1-184).

    The slot lines are optional (test fixtures have none), but when present they are '# slot 0' to '# slot 9', once
    each, in order, and only [[task]] rows follow them. A row header tomllib does not see as one (inside a multi-line
    string) makes the rows impossible to place: an error, never a guess.
    """
    errors: list[str] = []
    seen: list[int] = []
    out: list[int | None] = []
    for line in text.splitlines():
        s = line.strip()
        m = SLOT_LINE.fullmatch(s)
        if m:
            seen.append(int(m.group(1)))
        elif s == "[[task]]":
            out.append(seen[-1] if seen else None)
        elif seen and TABLE_LINE.fullmatch(s):
            errors.append(f"only [[task]] rows may follow the slot lines, not {s}")
    if seen and seen != list(range(10)):
        errors.append("the slot lines must be '# slot 0' to '# slot 9', each once, in order")
    if len(out) != count:
        errors.append(f"{len(out)} [[task]] lines for {count} rows (one inside a string?): cannot place rows in slots")
        return [None] * count, errors
    return out, errors


def git_out(root: Path, *args: str) -> str | None:
    """The output of a git command in root, None when it fails."""
    res = subprocess.run(["git", "-C", str(root), *args], capture_output=True, encoding="utf-8")
    return res.stdout if res.returncode == 0 else None


def base_commit(root: Path) -> str:
    """What new rows are told by (M2-159): the merge base of HEAD and $GUARD_BASE, else origin/$GITHUB_BASE_REF, else
    origin/main; that ref itself without history. CI's `tasks` job has a depth-1 checkout, so in CI a missing base is
    fetched: the first parent of a PR's merge commit (what it was built on; the branch may have moved since), else the
    branch (a $GUARD_BASE that does not resolve is an error, never swapped for another base).
    """
    branch = os.environ.get("GITHUB_BASE_REF") or "main"
    override = os.environ.get("GUARD_BASE")
    ref = override or f"origin/{branch}"
    if git_out(root, "rev-parse", "--verify", "-q", f"{ref}^{{commit}}") is None:
        header = (git_out(root, "cat-file", "-p", "HEAD") or "").split("\n\n")[0]  # names the parents in a shallow clone too
        parents = re.findall(r"(?m)^parent (\w+)$", header)
        want = parents[0] if len(parents) > 1 else branch
        if override or os.environ.get("CI") != "true" or git_out(root, "fetch", "-q", "--no-tags", "--depth=1", "origin", want) is None:
            hint = "GUARD_BASE does not resolve" if override else f"`git fetch origin {branch}:refs/remotes/origin/{branch}` brings it"
            raise TaskFileError([f"cannot check where new rows are: no base {ref!r} ({hint})"])
        ref = "FETCH_HEAD"
    return (git_out(root, "merge-base", ref, "HEAD") or ref).strip()


def misplaced_new_rows(root: Path, text: str) -> list[str]:
    """New top-level rows above the slot lines that no planning change explains (M2-159, #527); text has passed parse."""
    base = base_commit(root)
    try:
        old = {row["id"] for row in tomllib.loads(git_out(root, "show", f"{base}:{DEFAULT_FILE}") or "?").get("task", [])}
        for body in read_done(None, base, root).values():
            old |= {row["id"] for row in tomllib.loads(body).get("task", [])}
    except (tomllib.TOMLDecodeError, KeyError, TypeError):
        raise TaskFileError([f"cannot check where new rows are: no readable {DEFAULT_FILE} at the base {base}"]) from None
    rows = tomllib.loads(text).get("task", [])
    errors: list[str] = []
    for row, slot in zip(rows, slot_rows(text, len(rows))[0], strict=True):
        number = re.fullmatch(r"[A-Za-z0-9.]+-O?(\d+)", row["id"])  # top-level: derived and burn-down rows have their places
        if slot is not None or number is None or row["id"] in old:
            continue
        plan = f"docs/milestones/{row['milestone']}.md"
        now = (root / plan).read_text(encoding="utf-8") if (root / plan).is_file() else None
        if now is None or now == git_out(root, "show", f"{base}:{plan}"):
            errors.append(
                f"{row['id']}: a new row goes below '# slot {int(number.group(1)) % 10}' at the end of the file "
                f"(above the slot lines only when the change also edits {plan}: a planning PR)"
            )
    return errors


def id_key(tid: object) -> tuple[int, ...] | None:
    """(number, sub-numbers) of an agent (M1-184.1 -> (184, 1)) or owner (M1-O4 -> (4,)) id; None for a burn-down."""
    m = re.fullmatch(r"[A-Za-z0-9.]+-O?(\d+(?:\.\d+)*)", tid) if isinstance(tid, str) else None
    return tuple(int(n) for n in m.group(1).split(".")) if m else None


def next_id(graph: Graph, tid: str) -> str:
    """The next id derived from agent task tid (M1-184 -> M1-184.1, then .2): for an extra row tid's branch adds.

    Only the branch of tid derives from it, so two open branches never pick the same id (M1-184, R1-01 of #526).
    """
    t = graph.by_id.get(tid)
    if t is None or t.assignee == "owner" or is_burn_down(t):
        raise TaskFileError([f"next-id: {tid!r} is not an agent task in the file (like M1-184)"])
    taken = [int(m.group(1)) for x in graph.by_id if (m := re.fullmatch(re.escape(tid) + r"\.(\d+)", x))]
    return f"{tid}.{max(taken, default=0) + 1}"


def new_id(graph: Graph, milestone: str, in_flight: list[str], owner: bool = False) -> str:
    """A new top-level agent (or, with owner, owner) id for the orchestrator to hand out (ORCHESTRATION 4.4).

    in_flight: every task id of the state block (claimed or in review; the orchestrator records each id it hands out
    there). The id is above every number of its kind in the milestone on the tasks ref and in flight, and its last digit
    is not that of a top-level id in flight that the ref lacks (a new row on its way into that slot), so new rows in
    parallel PRs go below different slot lines. With every such slot taken, the least crowded one, and a warning on
    stderr (M2-159). Fails closed.
    """
    mine = [t for t in graph.tasks if t.milestone == milestone and (t.assignee == "owner") == owner and not is_burn_down(t)]
    if milestone not in graph.milestones or not (mine or owner):
        raise TaskFileError([f"next-id: milestone {milestone!r} has no rows yet (its planning PR numbers them) or is unknown"])
    new = [m for x in set(in_flight) if x not in graph.by_id and (m := re.fullmatch(r"([A-Za-z0-9.]+)-(O?)(\d+)", x))]
    busy = Counter(int(m.group(3)) % 10 for m in new)
    top = max([(id_key(t.id) or (0,))[0] for t in mine] + [int(m.group(3)) for m in new if m.group(1) == milestone and bool(m.group(2)) == owner], default=0)
    free = [n for n in range(top + 1, top + 11) if owner or n <= 999]
    if not free:
        raise TaskFileError([f"next-id: no free id in {milestone}: past {milestone}-999"])
    pick = min(free, key=lambda n: (busy[n % 10], n))
    if busy[pick % 10]:
        print(
            f"warning: next-id: every slot has a new row in flight; slot {pick % 10} has the fewest ({busy[pick % 10]}), so "
            "its PRs may conflict in docs/tasks.toml",
            file=sys.stderr,
        )
    return f"{milestone}-O{pick}" if owner else f"{milestone}-{pick:02d}"


def planned(milestone: str, file: str | None, ref: str | None) -> bool:
    """docs/milestones/<M>.md exists next to the task file read (R2-02): before that, the planning PR numbers M's rows."""
    rel = f"docs/milestones/{milestone}.md"
    if ref:
        return subprocess.run(["git", "cat-file", "-e", f"{ref}:{rel}"], capture_output=True).returncode == 0
    if file == "-":
        return False
    return Path(file or Path(__file__).resolve().parent.parent / DEFAULT_FILE).parent.joinpath("milestones", f"{milestone}.md").is_file()


def parse_milestone_info(raw: object, milestones: list[str], errors: list[str]) -> dict[str, Milestone]:
    """The [[milestone]] tables: a human-friendly title and a one-line purpose for every milestone, in milestones order."""
    if not isinstance(raw, list) or not all(isinstance(r, dict) for r in raw):
        errors.append("milestone must be an array of tables ([[milestone]])")
        return {}
    found: dict[str, Milestone] = {}
    for r in raw:
        mid = r.get("id")
        if not isinstance(mid, str) or mid not in milestones:
            errors.append(f"[[milestone]] table for unknown milestone {mid!r}")
            continue
        if mid in found:
            errors.append(f"duplicate [[milestone]] table for {mid}")
            continue
        unknown = sorted(set(r) - set(MILESTONE_FIELDS))
        if unknown:
            errors.append(f"{mid}: unknown fields {unknown}")
        values = {}
        for key, limit in (("title", MAX_MILESTONE_TITLE), ("purpose", MAX_MILESTONE_PURPOSE)):
            if key not in r:
                errors.append(f"{mid}: missing {key}")
            elif not isinstance(r[key], str) or not r[key].strip():
                errors.append(f"{mid}: {key} must be a non-empty string")
            elif len(r[key].strip()) > limit:
                errors.append(f"{mid}: {key} is longer than {limit} characters")
            else:
                values[key] = r[key].strip()
        if len(values) == 2:
            found[mid] = Milestone(mid, values["title"], values["purpose"])
    for m in milestones:
        if m not in found and not any(m in e for e in errors if e.startswith(f"{m}:")):
            errors.append(f"{m} has no [[milestone]] table (title and purpose)")
    return {m: found[m] for m in milestones if m in found}


def is_burn_down(t: Task) -> bool:
    return t.id == f"{t.milestone}-{BURN_DOWN}"


def implied_deps(tasks: list[Task], t: Task) -> list[str]:
    """Dependencies a task has without listing them: a burn-down Mx-FU depends on every other non-owner task of Mx.

    Owner decision 7242447401 item 2 on #399: the explicit list made every PR that adds a task edit the same
    line. Owner tasks, other milestones and any other dependency stay explicit. File order.
    """
    if not is_burn_down(t):
        return []
    return [x.id for x in tasks if x.milestone == t.milestone and x.assignee != "owner" and x is not t]


def dependencies(graph: Graph, t: Task) -> list[str]:
    """Explicit depends_on plus the implied ones (no duplicates; milestone: entries are not expanded)."""
    implied = implied_deps(graph.tasks, t)
    return [*implied, *(d for d in t.depends_on if d not in implied)]


def check_burn_downs(milestones: list[str], tasks: list[Task]) -> list[str]:
    """Each milestone with non-owner work has one Mx-FU task, an implementer task that depends on all that work.

    The dependency is implicit (implied_deps), so the follow-up burn-down is the last agent task of its
    milestone and `milestone:Mx` dependencies (and the merge task) cannot be satisfied while follow-ups are
    un-triaged. A depends_on entry naming such a task is redundant and rejected, so the list cannot grow back.
    """
    errors: list[str] = []
    for m in milestones:
        mine = [t for t in tasks if t.milestone == m]
        work = [t for t in mine if t.assignee != "owner" and t.id != f"{m}-{BURN_DOWN}"]
        fu = next((t for t in mine if t.id == f"{m}-{BURN_DOWN}"), None)
        if fu is None:
            if work:
                errors.append(f"{m} has no burn-down task {m}-{BURN_DOWN} (docs/FOLLOW-UPS.md)")
            continue
        if fu.assignee != "implementer":
            errors.append(f"{fu.id} must be assigned to implementer")
        errors += [
            f"{fu.id} lists {t.id} in depends_on, but it depends on every other non-owner task of {m} already (remove the entry; docs/FOLLOW-UPS.md section 8)"
            for t in work
            if t.id in fu.depends_on
        ]
    return errors


def edges(graph: Graph, t: Task) -> list[str]:
    """Task-level dependencies, implied ones included, with milestone dependencies expanded to their tasks."""
    out: list[str] = []
    for d in dependencies(graph, t):
        if d.startswith(MILESTONE_DEP):
            m = d[len(MILESTONE_DEP) :]
            out.extend(x.id for x in graph.tasks if x.milestone == m)
        else:
            out.append(d)
    return out


def find_cycle(graph: Graph) -> list[str] | None:
    state: dict[str, int] = {}
    stack: list[str] = []

    def visit(tid: str) -> list[str] | None:
        state[tid] = 1
        stack.append(tid)
        for d in edges(graph, graph.by_id[tid]):
            if state.get(d) == 1:
                return stack[stack.index(d) :] + [d]
            if d not in state:
                found = visit(d)
                if found:
                    return found
        stack.pop()
        state[tid] = 2
        return None

    for t in graph.tasks:
        if t.id not in state:
            found = visit(t.id)
            if found:
                return found
    return None


def chain_lengths(graph: Graph) -> dict[str, int]:
    """M1-259: per task, the length (in tasks) of the longest path of not-done (todo or parked, any state but done or dropped) tasks
    that transitively depend on it; 0 when none. A dependency cycle raises TaskFileError naming its ids."""
    cycle = find_cycle(graph)
    if cycle:
        raise TaskFileError([f"dependency cycle: {' -> '.join(cycle)}"])
    open_ids = {t.id for t in graph.tasks if t.status not in ("done", "dropped")}
    dependants: dict[str, list[str]] = {t.id: [] for t in graph.tasks}
    for t in graph.tasks:
        if t.id in open_ids:
            for d in edges(graph, t):
                if d in dependants:
                    dependants[d].append(t.id)
    memo: dict[str, int] = {}

    def depth(tid: str) -> int:  # the graph is acyclic, so this ends; the longest chain is far below the recursion limit
        if tid not in memo:
            memo[tid] = max((1 + depth(n) for n in dependants[tid]), default=0)
        return memo[tid]

    return {t.id: depth(t.id) for t in graph.tasks}


def load_github(issues: list[dict[str, Any]] | None, prs: list[dict[str, Any]] | None) -> tuple[dict[int, str], dict[str, str], set[int], dict[str, set[str]]]:
    """Return (issue number -> issue state, owner task id from title -> issue state, merged PR numbers).

    Issue state is "open", "completed" or "not_planned" (any close reason other than completed). Several
    issues titled for one task id are combined independent of their order: any open one wins, then any
    completed one.
    """
    by_number: dict[int, str] = {}
    by_title: dict[str, str] = {}
    title_states: dict[str, set[str]] = {}
    rank = {"open": 0, "completed": 1, "not_planned": 2}
    for it in issues or []:
        if str(it.get("state", "")).lower() != "closed":
            st = "open"
        elif str(it.get("state_reason") or "completed").lower() != "completed":
            st = "not_planned"  # not_planned, duplicate, ...: closed without the work being done
        else:
            st = "completed"
        by_number[int(it["number"])] = st
        m = OWNER_TITLE.match(str(it.get("title", "")))
        if m:
            title_states.setdefault(m.group(1), set()).add(st)
        if m and (m.group(1) not in by_title or rank[st] < rank[by_title[m.group(1)]]):
            by_title[m.group(1)] = st
    merged = {
        int(p["number"])
        for p in prs or []
        if p.get("merged") is True
        or p.get("merged_at")
        or str(p.get("state", "")).lower() == "merged"
        or (p.get("pull_request") or {}).get("merged_at")  # search/issues item shape
    }
    return by_number, by_title, merged, title_states


def owner_issue_state(t: Task, by_number: dict[int, str], by_title: dict[str, str]) -> str | None:
    """Combined GitHub state of a task's issues (linked by number or by title): open > completed > not_planned."""
    states = {s for s in (by_number.get(t.issue) if t.issue is not None else None, by_title.get(t.id)) if s}
    for st in ("open", "completed", "not_planned"):
        if st in states:
            return st
    return None


def derive(
    graph: Graph,
    issues: list[dict[str, Any]] | None = None,
    prs: list[dict[str, Any]] | None = None,
    claimed: Iterable[str] = (),
    in_review: Iterable[str] = (),
) -> dict[str, dict[str, Any]]:
    """Derived state per task: done | dropped | parked | claimed | in-review | ready | blocked, plus unmet dependencies."""
    by_number, by_title, merged, _ = load_github(issues, prs)
    claimed, in_review = set(claimed), set(in_review)

    def finished(t: Task) -> bool:
        if t.status == "done":
            return True
        if t.assignee != "owner" or t.status != "todo":
            return False
        if owner_issue_state(t, by_number, by_title) == "completed":
            return True
        return t.pr is not None and t.pr in merged

    out: dict[str, dict[str, Any]] = {}
    for t in graph.tasks:

        def satisfied(tid: str) -> bool:
            return graph.by_id[tid].status == "dropped" or finished(graph.by_id[tid])

        unmet = []
        implied = set(implied_deps(graph.tasks, t))
        for d in dependencies(graph, t):
            if d.startswith(MILESTONE_DEP):
                m = d[len(MILESTONE_DEP) :]
                members = [x for x in graph.tasks if x.milestone == m]
                # A milestone with no tasks yet (not planned) is not satisfied. Parked tasks are deferred out of it (7436163716).
                if not members or not all(satisfied(x.id) or x.status == "parked" for x in members):
                    unmet.append(d)
            elif d in implied and graph.by_id[d].status == "parked":
                continue  # a burn-down skips the parked tasks of its milestone
            elif not satisfied(d):
                unmet.append(d)
        if t.status in ("dropped", "parked"):
            state = t.status
        elif finished(t):
            state = "done"
        elif t.id in claimed:
            state = "claimed"
        elif t.id in in_review:
            state = "in-review"
        elif unmet:
            state = "blocked"
        else:
            state = "ready"
        out[t.id] = {"state": state, "unmet": unmet}
    return out


def drift(graph: Graph, issues: list[dict[str, Any]] | None = None, prs: list[dict[str, Any]] | None = None) -> list[str]:
    by_number, by_title, merged, title_states = load_github(issues, prs)
    msgs: list[str] = []
    for t in graph.tasks:
        st = owner_issue_state(t, by_number, by_title)
        linked = {by_number[t.issue]} if t.issue in by_number else set()
        linked |= title_states.get(t.id, set())
        if len(linked) > 1:
            msgs.append(f"{t.id}: linked issues disagree ({', '.join(sorted(linked))}); the task counts as {st}")
        if t.status == "todo" and st == "completed":
            msgs.append(f"{t.id}: issue closed but status is todo (set done in the next PR)")
        if t.status == "todo" and st == "not_planned":
            msgs.append(f"{t.id}: issue closed without completion (not planned, duplicate, ...; owner decides: drop the task, or reopen the issue)")
        if t.status == "done" and st == "open":
            msgs.append(f"{t.id}: status done but its issue is still open")
        if t.status == "todo" and t.pr is not None and t.pr in merged:
            msgs.append(f"{t.id}: PR #{t.pr} merged but status is todo (set done in the next PR)")
    known = {t.id for t in graph.tasks}
    for tid in sorted(set(by_title) - known):
        msgs.append(f"{tid}: owner issue title names an unknown task id")
    return msgs + owner_issue_drift(graph, issues, prs)


def label_names(it: dict[str, Any]) -> list[str]:
    """Label names of an issue item; labels may be strings or {"name": ...} objects."""
    return [str(x.get("name", "") if isinstance(x, dict) else x) for x in it.get("labels") or []]


def owner_issue_drift(graph: Graph, issues: list[dict[str, Any]] | None, prs: list[dict[str, Any]] | None) -> list[str]:
    """ORCHESTRATION 4.5 (M1-230): a ready owner task has exactly one open `[owner] <id>:` issue (or an open issue its `issue`
    field names), an open [owner] issue carries owner-todo, and a task's `issue` field names an issue titled for that task.
    An issue item without a "labels" key has no label data: its label is not judged. Without issues nothing is judged."""
    if issues is None:
        return []
    by_number = {int(it["number"]): it for it in issues}
    open_by_title: dict[str, list[int]] = {}
    msgs: list[str] = []
    for it in issues:
        m = OWNER_TITLE.match(str(it.get("title", "")))
        if not m or str(it.get("state", "")).lower() == "closed":
            continue
        open_by_title.setdefault(m.group(1), []).append(int(it["number"]))
        if "labels" in it and "owner-todo" not in label_names(it):
            msgs.append(f"#{it['number']}: [owner] issue for {m.group(1)} lacks the owner-todo label")
    derived = derive(graph, issues, prs)
    for t in graph.tasks:
        titled = sorted(open_by_title.get(t.id, []))
        linked = by_number.get(t.issue) if t.issue is not None else None
        if len(titled) > 1:
            msgs.append(f"{t.id}: {len(titled)} open [owner] {t.id}: issues ({', '.join(f'#{n}' for n in titled)}); keep one")
        elif (
            t.assignee == "owner"
            and derived[t.id]["state"] == "ready"
            and not titled
            and not (linked is not None and str(linked.get("state", "")).lower() != "closed")
        ):
            msgs.append(f"{t.id}: ready owner task has no open [owner] {t.id}: issue")
        named = OWNER_TITLE.match(str(linked.get("title", ""))) if linked is not None else None
        if named and named.group(1) != t.id:
            msgs.append(f"{t.id}: issue #{t.issue} is titled for {named.group(1)}, not {t.id}")
    return msgs


@dataclass
class FollowUp:
    number: int
    title: str
    severity: str | None
    target: str | None
    areas: list[str]
    owner_ok: bool
    conflicts: list[str] = field(default_factory=list)  # label prefixes that appear more than once


def load_followups(items: list[dict[str, Any]] | None) -> list[FollowUp]:
    """Open issues labelled `follow-up`. Labels may be strings or {"name": ...} objects."""
    out: list[FollowUp] = []
    for it in items or []:
        if str(it.get("state", "open")).lower() == "closed":
            continue
        names = [str(x.get("name", "") if isinstance(x, dict) else x) for x in it.get("labels") or []]
        if "follow-up" not in names:
            continue

        def one(prefix: str, names: list[str] = names) -> str | None:
            vals = [n[len(prefix) :] for n in names if n.startswith(prefix)]
            return vals[0] if vals else None

        out.append(
            FollowUp(
                number=int(it["number"]),
                title=str(it.get("title", "")),
                severity=one("severity:"),
                target=one("target:"),
                areas=[n[len("area:") :] for n in names if n.startswith("area:")],
                owner_ok="owner-ok" in names,
                conflicts=[p for p in ("severity:", "target:") if sum(n.startswith(p) for n in names) > 1],
            )
        )
    return out


def followup_counts(fus: list[FollowUp], target: str | None = None) -> dict[str, int]:
    counts = dict.fromkeys(SEVERITIES, 0)
    for f in fus:
        if (target is None or f.target == target) and f.severity in counts:
            counts[f.severity] += 1
    return counts


def followup_summary(fus: list[FollowUp], target: str | None = None) -> str:
    counts = followup_counts(fus, target)
    scoped = [f for f in fus if target is None or f.target == target]
    text = f"open follow-ups: {len(scoped)} (" + ", ".join(f"{k} {v}" for k, v in counts.items()) + ")"
    bare = [f"#{f.number}" for f in scoped if f.severity not in counts]  # in the total, in no severity count (M1-229)
    return text + (f", unlabelled {len(bare)} ({', '.join(bare)})" if bare else "")


def followup_notes(graph: Graph, fus: list[FollowUp]) -> dict[str, str]:
    """Burn-down task id -> its milestone's open follow-ups, for the ready/status output."""
    return {t.id: followup_summary(fus, t.milestone) for t in graph.tasks if t.id == f"{t.milestone}-{BURN_DOWN}" and any(f.target == t.milestone for f in fus)}


def followup_drift(graph: Graph, fus: list[FollowUp]) -> list[str]:
    """Violations of the deferral rules that can be seen from labels alone."""
    msgs: list[str] = []
    for f in fus:
        n = f"#{f.number}"
        msgs += [f"{n}: more than one {c} label (keep exactly one)" for c in f.conflicts]
        if f.severity is None:
            msgs.append(f"{n}: follow-up has no severity:<level> label")
        elif f.severity not in SEVERITIES:
            msgs.append(f"{n}: unknown severity {f.severity!r}")
        elif f.severity == "blocker":
            msgs.append(f"{n}: blockers are never deferred")
        elif f.severity == "major" and not f.owner_ok:
            msgs.append(f"{n}: major follow-up needs the owner-ok label")
        if not f.owner_ok:
            msgs += [f"{n}: area:{a} follow-up needs the owner-ok label" for a in f.areas if a in PROTECTED_AREAS]
        if f.target is None:
            msgs.append(f"{n}: follow-up has no target:<milestone> label")
        elif f.target not in graph.milestones:
            msgs.append(f"{n}: target milestone {f.target!r} is unknown")
        else:
            fu = graph.by_id.get(f"{f.target}-{BURN_DOWN}")
            if fu is not None and fu.status in ("done", "dropped"):
                msgs.append(f"{n}: target {f.target} but burn-down {fu.id} is already {fu.status} (retarget it)")
    return msgs


BATCH_CAP = 2  # TO3: up to two burn-down batches at once
BATCH_TITLE = re.compile(r"^M\d+(?:\.\d+)?-FU batch\b")


def is_batch(t: Task) -> bool:
    return BATCH_TITLE.match(t.title) is not None


def batch_key(t: Task, fus: list[FollowUp]) -> tuple[int, int]:
    """M1-256 (TO3): (worst severity of the batch's issues named in its title, oldest of them); an issue with no known severity ranks last."""
    nums = [int(n) for n in re.findall(r"#(\d+)", t.title)]
    sev = {f.number: SEVERITIES.index(f.severity) for f in fus if f.severity in SEVERITIES}
    return (min((sev.get(n, len(SEVERITIES)) for n in nums), default=len(SEVERITIES)), min(nums, default=10**9))


def order_batches(rows: list[Task], fus: list[FollowUp]) -> list[Task]:
    """`rows` with the batch rows reordered among the places the batch rows hold; every other row keeps its place."""
    batches = sorted((t for t in rows if is_batch(t)), key=lambda t: (batch_key(t, fus), t.index))
    it = iter(batches)
    return [next(it) if is_batch(t) else t for t in rows]


def batch_line(graph: Graph, derived: dict[str, dict[str, Any]], fus: list[FollowUp]) -> str | None:
    """The `ready` line that says how many burn-down batches run and which starts next (None when no batch row is open)."""
    batches = [t for t in graph.tasks if is_batch(t) and derived[t.id]["state"] not in ("done", "dropped", "parked")]
    if not batches:
        return None
    running = sum(derived[t.id]["state"] in ("claimed", "in-review") for t in batches)
    ready = order_batches([t for t in batches if derived[t.id]["state"] == "ready"], fus)
    if running >= BATCH_CAP:
        tail = "no batch starts"
    elif ready:
        tail = f"start {ready[0].id} next"
    else:
        tail = "no batch is ready"
    return f"burn-down batches: {running} of {BATCH_CAP} running; {tail} (TO3)"


def order_key(graph: Graph, t: Task) -> tuple[int, int]:
    return (graph.milestones.index(t.milestone), t.index)


def matches(t: Task, assignee: str | None) -> bool:
    if assignee is None:
        return True
    if assignee == "agent":
        return t.assignee != "owner"
    return t.assignee == assignee


def read_text(file: str | None, ref: str | None) -> str:
    if ref:
        res = subprocess.run(["git", "show", f"{ref}:{DEFAULT_FILE}"], capture_output=True, text=True)
        if res.returncode != 0:
            raise TaskFileError([f"cannot read {DEFAULT_FILE} at {ref}: {res.stderr.strip()}"])
        return res.stdout
    path = Path(file or Path(__file__).resolve().parent.parent / DEFAULT_FILE)
    return sys.stdin.read() if str(path) == "-" else path.read_text(encoding="utf-8")


def read_done(file: str | None, ref: str | None, root: Path | None = None) -> dict[str, str]:
    """name -> text of the moved files that go with read_text(file, ref): those of the ref (of the repository at root, else
    of the current directory), else of the tasks-done/ folder beside the file. Standard input has none."""
    if ref:
        git = ["git", *(["-C", str(root)] if root else [])]

        def run(*args: str) -> str:
            res = subprocess.run([*git, *args], capture_output=True, encoding="utf-8")
            if res.returncode != 0:
                raise TaskFileError([f"cannot read {DONE_DIR} at {ref}: {res.stderr.strip()}"])
            return res.stdout

        names = run("ls-tree", "--full-tree", "--name-only", ref, "--", f"{DONE_DIR}/").splitlines()
        trees = set(run("ls-tree", "--full-tree", "-d", "--name-only", ref, "--", f"{DONE_DIR}/").splitlines())
        only_milestone_files(n for n in names if n in trees or not n.endswith(".toml"))
        return {n: run("show", f"{ref}:{n}") for n in names}
    if file == "-":
        return {}
    folder = Path(file or Path(__file__).resolve().parent.parent / DEFAULT_FILE).parent / Path(DONE_DIR).name
    found = sorted(folder.iterdir()) if folder.is_dir() else []
    only_milestone_files(f"{DONE_DIR}/{p.name}" for p in found if not (p.is_file() and p.name.endswith(".toml")))
    return {f"{DONE_DIR}/{p.name}": p.read_text(encoding="utf-8") for p in found}


def only_milestone_files(others: Iterable[str]) -> None:
    """An entry of tasks-done/ that is not read would hide its rows, and next-id would give their ids away again."""
    if errors := [f"{name}: only <milestone>.toml files belong in {DONE_DIR}" for name in others]:
        raise TaskFileError(errors)


def row_spans(lines: list[str]) -> list[tuple[int, int]]:
    """(first, past the last) line of each row of a task file parse accepted, without the blank and comment lines after it."""
    starts = [i for i, line in enumerate(lines) if line.strip() == "[[task]]"]
    spans = []
    for start, stop in zip(starts, [*starts[1:], len(lines)], strict=False):
        while not lines[stop - 1].strip() or lines[stop - 1].lstrip().startswith("#"):
            stop -= 1
        spans.append((start, stop))
    return spans


class Block(NamedTuple):
    """A row of the task file and its lines: start to stop is the row, stop to after the blank lines behind it."""

    row: dict[str, Any]
    start: int
    stop: int
    after: int


def plan_archive(text: str, done: dict[str, str], max_lines: int | None) -> tuple[str, dict[str, str], int, int]:
    """(new task file, the moved files that change, rows moved, counted lines) for `archive`; reads and writes nothing.

    A family (a top-level row and its derived rows) moves whole, when every one of its rows in the task file is finished.
    Families that free the most bytes per line go first; with max_lines, one that no longer fits is passed over.
    """
    lines = text.splitlines(keepends=True)
    if lines and not lines[-1].endswith("\n"):
        lines[-1] += "\n"
    families: dict[str, list[Block]] = {}
    for row, (start, stop) in zip(tomllib.loads(text).get("task", []), row_spans(lines), strict=True):
        after = stop
        while after < len(lines) and not lines[after].strip():
            after += 1
        prefix, number = row["id"].rsplit("-", 1)
        families.setdefault(f"{prefix}-{number.split('.')[0]}", []).append(Block(row, start, stop, after))

    def density(family: list[Block]) -> float:
        return sum(len("".join(lines[b.start : b.stop]).encode("utf-8")) for b in family) / sum(b.stop - b.start for b in family)

    movable = [f for f in families.values() if all(b.row["status"] in FINISHED for b in f)]
    chosen: list[Block] = []
    targets: set[str] = set()
    counted = 0
    for family in sorted(movable, key=lambda f: (-density(f), f[0].row["id"])):
        new = {f"{DONE_DIR}/{b.row['milestone']}.toml" for b in family} - targets
        # removed (the row and the blank lines after it) plus added (the row and a blank line; a new file also its header)
        cost = sum((b.after - b.start) + (b.stop - b.start + 1) for b in family) + sum(1 for n in new if n not in done)
        if max_lines is None or counted + cost <= max_lines:
            chosen += family
            targets |= new
            counted += cost
    chosen.sort(key=lambda b: b.start)
    gone = {i for b in chosen for i in range(b.start, b.after)}
    live = "".join(line for i, line in enumerate(lines) if i not in gone)
    changed: dict[str, str] = {}
    for b in chosen:
        name = f"{DONE_DIR}/{b.row['milestone']}.toml"
        old = changed.get(name, done.get(name, DONE_HEADER))
        changed[name] = old.rstrip("\n") + "\n\n" + "".join(lines[b.start : b.stop])
    added = sum(len(body.splitlines()) - len(done.get(name, "").splitlines()) for name, body in changed.items())
    return live, changed, len(chosen), len(gone) + added


def every_row(text: str, done: dict[str, str]) -> list[dict[str, Any]]:
    return sorted((row for body in (text, *done.values()) for row in tomllib.loads(body).get("task", [])), key=lambda row: str(row["id"]))


def archive(file: str | None, text: str, done: dict[str, str], max_lines: int | None) -> str:
    """Move finished rows (plan_archive) and say what moved. Writes nothing unless the result reads back as the same rows."""
    live, changed, count, counted = plan_archive(text, done, max_lines)
    if not count:
        return "moved 0 rows"
    refused = "archive: the result does not read back as the same rows; nothing written"
    after = {**done, **changed}
    try:
        parse(live, done=after)
        same = every_row(live, after) == every_row(text, done)
    except TaskFileError as e:
        raise TaskFileError([refused, *e.errors]) from None
    except tomllib.TOMLDecodeError as e:
        raise TaskFileError([refused, str(e)]) from None
    if not same:
        raise TaskFileError([refused])
    path = Path(file or Path(__file__).resolve().parent.parent / DEFAULT_FILE)
    folder = path.parent / Path(DONE_DIR).name
    folder.mkdir(exist_ok=True)
    for name, body in changed.items():  # first: a stop in between leaves rows in two places, which validate reports
        (folder / Path(name).name).write_text(body, encoding="utf-8")
    path.write_text(live, encoding="utf-8")
    return f"moved {count} rows to {', '.join(sorted(changed))} ({counted} counted lines)"


class InputError(Exception):
    pass


def read_json(path: str | None) -> list[dict[str, Any]] | None:
    """Accept an array, {"items": [...]}, an array of such pages (gh --paginate --slurp), or JSON lines."""
    if not path:
        return None
    text = Path(path).read_text(encoding="utf-8")
    if not text.strip():
        raise InputError(f"{path} is empty (a failed gh call?); refusing to treat it as zero items")
    try:
        data = json.loads(text)
    except json.JSONDecodeError:
        data = [json.loads(line) for line in text.splitlines() if line.strip()]
    pages = data if isinstance(data, list) else [data]
    out: list[dict[str, Any]] = []
    for page in pages:
        if isinstance(page, dict) and "items" in page and "number" not in page:
            out.extend(page["items"])
        elif isinstance(page, list):
            out.extend(page)
        else:
            out.append(page)
    return out


def state_ids(text: str) -> tuple[list[str], list[str]]:
    """Claimed and in-review task ids from the state body's one ```json block (M1-77; same block as state_body.py)."""
    if not text.strip():
        raise InputError("the state body is empty (a failed gh call?); refusing to read it as no claims")
    lines = re.split(r"\r\n|\r|\n", text)  # the same CommonMark line ends and fence matching as state_body.py
    opens = [i for i, ln in enumerate(lines) if ln.rstrip(" \t") == "```json"]
    if len(opens) != 1:
        raise InputError(f"{len(opens) or 'no'} ```json blocks in the state body; exactly one holds the state")
    close = next((i for i in range(opens[0] + 1, len(lines)) if lines[i].rstrip(" \t") == "```"), None)
    if close is None:
        raise InputError("the ```json block in the state body is not closed")
    try:
        data = json.loads("\n".join(lines[opens[0] + 1 : close]))
    except json.JSONDecodeError as e:
        raise InputError(f"malformed JSON in the state block: {e}") from None
    if not isinstance(data, dict) or data.get("schema") != 1:
        raise InputError("the state block must be a JSON object with schema 1")
    out: list[list[str]] = []
    for key, field_name in (("sessions", "tasks"), ("branches", "in_review")):
        rows, ids = data.get(key), []
        if not isinstance(rows, list):
            raise InputError(f"state block: {key} must be a list")
        for i, row in enumerate(rows):
            got = row.get(field_name, []) if isinstance(row, dict) else None  # M1-120: a lean row leaves out an empty list
            if not isinstance(got, list) or not all(isinstance(x, str) for x in got):
                raise InputError(f"state block: {key}[{i}].{field_name} must be a list of task ids")
            ids += got
        out.append(ids)
    return out[0], out[1]


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    src = ap.add_mutually_exclusive_group()
    src.add_argument("--file", help=f"path to the task file (default {DEFAULT_FILE}; '-' for stdin)")
    src.add_argument("--ref", help=f"read {DEFAULT_FILE} from this git ref, e.g. origin/main")
    ap.add_argument("--issues", help="JSON file with GitHub issues (number, title, state)")
    ap.add_argument("--prs", help="JSON file with GitHub PRs (number, merged / merged_at)")
    ap.add_argument("--followups", help="JSON file with OPEN `follow-up` issues (number, title, state, labels)")
    ap.add_argument("--claimed", default="", help="comma-separated task ids held by running sessions")
    ap.add_argument("--in-review", default="", help="comma-separated task ids awaiting review or merge")
    ap.add_argument("--state", help="state issue body: read the claimed and in-review ids from its JSON block")
    ap.add_argument("--assignee", help="filter: owner, agent, or one role")
    ap.add_argument("--json", action="store_true", help="machine-readable output")
    ap.add_argument("--max-lines", type=int, help="archive only: the most counted lines (removed plus added) the move may change")
    ap.add_argument("command", choices=("validate", "ready", "review", "status", "drift", "followups", "next-id", "archive"))
    ap.add_argument("id", nargs="?", help="next-id only: a task id (M1-184) or, with --state, a milestone (M1)")
    a = ap.parse_args(argv)
    if (a.command == "next-id") != (a.id is not None):
        print("error: " + ("next-id needs one task id" if a.id is None else "only next-id takes a task id"), file=sys.stderr)
        return 1
    if a.max_lines is not None and (a.command != "archive" or a.max_lines <= 0):
        print("error: " + ("only archive takes --max-lines" if a.command != "archive" else "--max-lines must be a positive number"), file=sys.stderr)
        return 1
    if a.command == "archive" and (a.ref or a.file == "-"):
        print("error: archive writes files: it takes --file or the checkout's own file, not --ref or standard input", file=sys.stderr)
        return 1

    try:
        text = read_text(a.file, a.ref)
        done = read_done(a.file, a.ref)
        graph = parse(text, done=done)
        own_file = a.command == "validate" and not a.file and not a.ref
        if own_file and (misplaced := misplaced_new_rows(Path(__file__).resolve().parent.parent, text)):
            raise TaskFileError(misplaced)
    except TaskFileError as e:
        for msg in e.errors:
            print(f"error: {msg}", file=sys.stderr)
        return 1
    try:
        issues, prs = read_json(a.issues), read_json(a.prs)
        fus = load_followups(read_json(a.followups))
    except InputError as e:
        print(f"error: {e}", file=sys.stderr)
        return 1
    if a.command == "followups" and not a.followups:
        print("error: followups needs --followups (open issues labelled follow-up)", file=sys.stderr)
        return 1
    claimed = [c.strip() for c in a.claimed.split(",") if c.strip()]
    in_review = [c.strip() for c in a.in_review.split(",") if c.strip()]
    if a.state is not None:
        if a.claimed or a.in_review:
            print("error: --state gives the claimed and in-review ids; do not pass --claimed or --in-review with it", file=sys.stderr)
            return 1
        try:
            claimed, in_review = state_ids(Path(a.state).read_text(encoding="utf-8"))
        except (InputError, OSError) as e:
            print(f"error: --state {a.state}: {e}", file=sys.stderr)
            return 1
    in_flight = claimed + in_review
    if a.state is not None:
        # M1-163: the state issue may name an id that only an open PR adds to the tasks ref (the M1-141 case):
        # warn once per id and carry on without it. The explicit flags below still fail on an unknown id.
        for tid in sorted(set(claimed + in_review) - set(graph.by_id)):
            print(f"warning: --state names {tid}, which the tasks ref does not have (an open PR may add it); ignored", file=sys.stderr)
        claimed = [c for c in claimed if c in graph.by_id]
        in_review = [c for c in in_review if c in graph.by_id]
    else:
        for flag, ids in (("--claimed", claimed), ("--in-review", in_review)):
            unknown_ids = sorted(set(ids) - set(graph.by_id))
            if unknown_ids:
                print(f"error: {flag} names unknown tasks: {unknown_ids}", file=sys.stderr)
                return 1
    if a.assignee is not None and a.assignee not in ("agent", *ASSIGNEES):
        print(f"error: --assignee must be agent or one of {ASSIGNEES}", file=sys.stderr)
        return 1

    if a.command == "validate":
        for msg in size_warnings(graph, text, done):
            print(f"warning: {msg}", file=sys.stderr)
        print(f"ok: {len(graph.tasks)} tasks in {len(graph.milestones)} milestones")
        return 0
    if a.command == "archive":
        try:
            print(archive(a.file, text, done, a.max_lines))
        except TaskFileError as e:
            for msg in e.errors:
                print(f"error: {msg}", file=sys.stderr)
            return 1
        return 0
    if a.command == "next-id":
        owner = a.id.endswith("-O") and a.id[:-2] in graph.milestones
        milestone = a.id[:-2] if owner else a.id
        if milestone in graph.milestones and a.state is None:
            print("error: next-id: a new id needs --state (the state issue body: the ids in flight)", file=sys.stderr)
            return 1
        if milestone in graph.milestones and not planned(milestone, a.file, a.ref):
            print(f"error: next-id: {milestone} is not planned yet (no docs/milestones/{milestone}.md): its planning PR numbers its rows", file=sys.stderr)
            return 1
        try:
            print(new_id(graph, milestone, in_flight, owner) if milestone in graph.milestones else next_id(graph, a.id))
        except TaskFileError as e:
            print(f"error: {e}", file=sys.stderr)
            return 1
        return 0
    if a.command == "drift":
        if issues is None and prs is None and not a.followups:
            print("error: drift needs --issues, --prs and/or --followups (no GitHub input, so nothing to compare)", file=sys.stderr)
            return 2
        msgs = drift(graph, issues, prs) + followup_drift(graph, fus)
        print(json.dumps(msgs, indent=2) if a.json else "\n".join(msgs) or "no drift")
        return 0

    if a.command == "followups":
        if a.json:
            print(
                json.dumps(
                    {
                        "counts": followup_counts(fus),
                        "items": [
                            {"number": f.number, "title": f.title, "severity": f.severity, "target": f.target, "areas": f.areas, "owner_ok": f.owner_ok}
                            for f in fus
                        ],
                    },
                    indent=2,
                )
            )
            return 0
        for f in sorted(fus, key=lambda f: (SEVERITIES.index(f.severity) if f.severity in SEVERITIES else 9, f.number)):
            print(f"#{f.number:<5} {f.severity or '?':<8} {f.target or '?':<5} {f.title}")
        print(followup_summary(fus))
        return 0

    derived = derive(graph, issues, prs, claimed, in_review)
    rows = sorted((t for t in graph.tasks if matches(t, a.assignee)), key=lambda t: order_key(graph, t))
    if a.command in ("ready", "review"):
        want = "ready" if a.command == "ready" else "in-review"
        rows = [t for t in rows if derived[t.id]["state"] == want]
        if a.command == "ready":
            rows = order_batches(rows, fus)
    notes = followup_notes(graph, fus)
    chains: dict[str, int] = {}
    if a.command == "ready":
        try:
            chains = chain_lengths(graph)
        except TaskFileError as e:
            print(f"error: {e}", file=sys.stderr)
            return 1
    if a.json:
        print(
            json.dumps(
                [
                    {
                        "id": t.id,
                        "title": t.title,
                        "milestone": t.milestone,
                        "assignee": t.assignee,
                        "risk": t.risk,
                        "issue": t.issue,
                        "pr": t.pr,
                        "risk_class": t.risk_class,
                        **derived[t.id],
                        **({"chain": chains[t.id]} if chains else {}),
                    }
                    for t in rows
                ],
                indent=2,
            )
        )
        return 0
    for t in rows:
        d = derived[t.id]
        line = f"{t.id:<9} {t.assignee:<11} {t.risk:<6} "
        if a.command == "status":
            line += f"{d['state']:<10} "
        if chains:
            line += f"chain={chains[t.id]:<3} "
        line += t.title
        if a.command == "status" and d["unmet"] and d["state"] in ("blocked", "claimed"):
            line += f"  [waits on {', '.join(d['unmet'])}]"
        if t.issue:
            line += f"  (#{t.issue})"
        if t.id in notes:
            line += f"  [{notes[t.id]}]"
        print(line)
    if a.command in ("ready", "review") and not rows:
        print(f"no {'ready' if a.command == 'ready' else 'in-review'} tasks")
    if a.command == "ready" and (summary := batch_line(graph, derived, fus)):
        print(summary)
    if a.followups and a.command == "ready":
        print(followup_summary(fus))
    return 0


if __name__ == "__main__":
    sys.exit(main())
