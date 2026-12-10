#!/usr/bin/env python3
"""The implementer, reviewer and approver spawn messages, filled from PR data (M1-161, M1-179, M1-180; owner decision 7269669470 group 3 on #431);
the implementer message also for a new branch with no PR yet (M1-201; owner decision 7453628849 item 2 on #593).
The implementer and reviewer messages tell the worker to post the full WORKER-RESULT on the PR and to send_message the orchestrator only when the
result is blocking or needs the owner (owner decision 7457791636 item 1 on #640); that text is in the §8.2 and §8.3 blocks, not here.

The template text lives in ONE place: the fenced blocks under `### 8.2` (implementer), `### 8.3` (reviewer)
and `### 8.7` (approver) of docs/ORCHESTRATION.md. This script only reads it and fills its
`{placeholders}`; it copies no template text. A placeholder it does not know, a section without a fenced block and a PR field that is
missing are errors (`PROBLEM: ...` on stderr, exit 1, nothing on stdout), so a template change that outruns the script fails loudly
instead of sending a half-filled message.

Usage:
  python3 -I scripts/spawn_msg.py reviewer --orchestrator SESSION (--pr N | --offline DIR)   (DIR also holds compare.json, comments.json, files.json)
  python3 -I scripts/spawn_msg.py approver --orchestrator SESSION (--pr N | --offline DIR) [--state-issue N]   (pr.json and comments.json only)
  python3 -I scripts/spawn_msg.py implementer --orchestrator SESSION (--pr N | --offline DIR) --task ID [--task ID ...] --inputs TEXT [options]
  python3 -I scripts/spawn_msg.py implementer --orchestrator SESSION --branch B --task ID [--task ID ...] [--title TEXT] --inputs TEXT [options]
  --pr N          fetch the PR's data with `gh api` (REST only, paged with per_page and page; a failed or empty answer is an error) into a temp dir
  --offline DIR   saved `gh api repos/O/R/pulls/N` JSON in DIR/pr.json (no network)
  --state-issue N approver: the current state issue (default merge_ready.STATE_ISSUE)
  --orchestrator  the orchestrator's session id (the message tells the worker where to report)
  --task ID       implementer: a task id of the PR (repeatable, required); its title comes from --tasks-toml (default docs/tasks.toml; the orchestrator
                  passes the copy from the tasks ref, 4.3)
  --branch B      implementer, instead of --pr and --offline (mutually exclusive; reviewer and approver refuse it): the branch has no PR yet, so no PR data is
                  read; B is checked like a PR's branch (letters, digits and `._/-`); the PR is written "none yet",
                  the worker opens a draft PR on its first push
  --title TEXT    implementer with --branch: the title of a task id that is not a row of --tasks-toml yet (a new row), with exactly one --task; an
                  existing row's title always comes from the file, so a title for one is an error
  --tasks-ref B   implementer: read the task rows from `git show origin/B:docs/tasks.toml` (a branch that adds its own task row, M1-208), instead of
                  --tasks-toml (the two exclude each other); B is checked like --branch, and a ref that is not fetched is an error
  --inputs TEXT   implementer: the `Inputs:` text (required, at most 500 characters, never cut);  --batch NAME: default the task ids joined with `+`
  --collab FILE   more collaborator text (data, always quoted in a fence, 7.6)
  --doc FILE      the file that holds section 8 (default docs/ORCHESTRATION.md; tests)

The branch, head sha and number come from pr.json. The PR body of a non-owner author and --collab text are collaborator text: quoted in a
fence longer than any backtick run inside, never expanded as placeholders.
Exit status: 0 printed the message, 1 a problem, 2 bad usage.
"""

from __future__ import annotations

import argparse
import contextlib
import json
import re
import subprocess
import sys
import tempfile
import tomllib
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
sys.path.insert(0, str(HERE))
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import orch_wake  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above

FetchError = orch_wake.FetchError
SECTION = {"implementer": "8.2", "reviewer": "8.3", "approver": "8.7"}
SHA_RE = re.compile(r"[0-9a-f]{40}")
RANGE_HEAD_RE = re.compile(r"\s*([0-9a-f]{7,40})\b")  # a round's reviewed_range end: short SHAs and trailing text occur
SAFE_RE = re.compile(r"[A-Za-z0-9._/-]{1,200}")
NO_PR = "none yet \u2014 open a draft PR from your branch on your first push"  # the PR words of the implementer message of a branch without a PR
SESSION_RE = re.compile(r"[A-Za-z0-9_-]{1,100}")
TASK_ID_RE = re.compile(r"[A-Za-z0-9.-]{1,30}")
MAX_INPUTS = 500  # characters; a longer --inputs is an error, never cut (the message would be half-filled)
PLACEHOLDER_RE = re.compile(r"( ?)\{([^{}]+)\}")
JSON_BLOCK_RE = re.compile(r"^```json[ \t]*\n(.*?)^```[ \t]*$", re.S | re.M)
MAX_PAGES = 30
# A deferral line as the decider writes it (FOLLOW-UPS 6): `R9-03 minor -> #52 (target M1)` in the PR body list,
# `[decision:] defer R9-03 -> #52` in a decision comment.
DEFER_RE = re.compile(r"^[ \t]*(?:[-*][ \t]+)?(?:decision:[ \t]*)?(?:defer[ \t]+)?`?([A-Z]\d+-\d+)`?(?:[ \t]+[a-z]+)?[ \t]*(?:\u2192|->)[ \t]*#(\d+)", re.M)
DEFERRED_SECTION_RE = re.compile(r"^#{2,4}[ \t]+Deferred follow-ups[ \t]*$(.*?)(?=^#{1,4}[ \t]|\Z)", re.S | re.M)
TASK_ROWS_RE = re.compile(
    r"^if this PR's docs/tasks\.toml diff changes more than status lines: \"(.*)\" (\(owner decision[^)]*\)); otherwise omit this line$", re.S
)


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
    rest = text[m.end() :]
    nxt = re.search(r"^#{1,3} ", rest, re.M)
    block = re.search(r"^```[^\n]*\n(.*?)^```[ \t]*$", rest[: nxt.start()] if nxt else rest, re.S | re.M)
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
    """[(round, head_sha_or_None, verdict, comment_id, findings)] sorted, from the OWNER's finished round comments only."""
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
            found = (
                [f for f in data.get("findings", []) if isinstance(f, dict) and isinstance(f.get("id"), str)] if isinstance(data.get("findings"), list) else []
            )
            head = RANGE_HEAD_RE.match(str(data.get("reviewed_range", "")).partition("..")[2])
            out.append((data["round"], head.group(1) if head else None, one_line(data.get("verdict", "unknown")), c.get("id", "?"), found))
            break
    return sorted(out, key=lambda r: r[0])


def latest_findings(history):
    """Finding id -> its latest record (a later round overrides an earlier one)."""
    latest = {}
    for *_, found in history:
        for f in found:
            latest[f["id"]] = f
    return latest


def owner_texts(comments):
    return [c["body"] for c in comments if isinstance(c, dict) and c.get("author_association") == "OWNER" and isinstance(c.get("body"), str)]


def round_label(entry):
    """Which review a round JSON came from, told by its finding ids (R reviewer, S second reviewer, FOLLOW-UPS 5 and second-reviewer.md) and its comment."""
    _, _, _, cid, found = entry
    kinds = {f["id"][:1] for f in found}
    kind = "no findings" if not found else {"R": "reviewer", "S": "second reviewer"}.get(next(iter(kinds)), "mixed") if len(kinds) == 1 else "mixed"
    return f"{kind}, comment {cid}"


def deferral_records(pr, comments, history):
    """The deferrals as the decider records them, not as a reviewer's JSON does (it has no issue field): the issue links come from the PR body's
    `### Deferred follow-ups` list (an owner-written PR only) and the owner's decision comments; a finding counts when its latest round JSON says
    `deferred`, or says anything but fixed or withdrawn while a link names it (ready_deferred, FOLLOW-UPS 4 step 3: the round JSON stays `open`)."""
    texts = owner_texts(comments)
    body = pr.get("body")
    section = DEFERRED_SECTION_RE.search(body) if pr.get("author_association") == "OWNER" and isinstance(body, str) else None
    texts += [section.group(1)] if section else []
    links = {m.group(1): m.group(2) for t in texts for m in DEFER_RE.finditer(t)}
    latest = latest_findings(history)
    ids = [i for i, f in latest.items() if f.get("status") == "deferred" or (i in links and f.get("status") not in ("fixed", "withdrawn", "disputed"))]
    ids += [i for i in links if i not in latest]
    records = [
        " ".join(filter(None, (i, one_line(latest.get(i, {}).get("title", "")), f"-> #{links[i]}" if i in links else "(no issue link recorded)"))) for i in ids
    ]
    accepted = [one_line(t.strip().split("\n", 1)[0]) for t in owner_texts(comments) if t.strip().lower().startswith("accepted:")]
    if accepted:
        records.append(f"the PR was accepted without another round: {accepted[-1]}")
    if not records and pr.get("author_association") != "OWNER":
        return "none found in the owner's comments (the PR body is not the owner's: read its review table)"
    return "; ".join(records) or "none"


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
    if a.branch is not None:
        return implementer(a, None, {}, a.branch)
    pr = read_json(dest, "pr.json")
    number = field(pr, "number", "pr.json", kind=int)
    branch = field(pr, "head.ref", "pr.json", SAFE_RE)
    head = field(pr, "head.sha", "pr.json", SHA_RE)
    if role == "approver":
        comments = read_json(dest, "comments.json", need_list=True)
        history = rounds(comments)
        return {
            "pr": str(number),
            "head_sha": head,
            "orchestrator_session": a.orchestrator,
            "state_issue": str(a.state_issue),
            "round history": "; ".join(f"round {e[0]} ({round_label(e)}): {e[2]}" for e in history) or "none",
            "deferral records": deferral_records(pr, comments, history),
        }
    if role == "reviewer":
        history = rounds(read_json(dest, "comments.json", need_list=True))
        base = field(read_json(dest, "compare.json"), "merge_base_commit.sha", "compare.json", SHA_RE)
        done, more = tasks_from_patch(read_json(dest, "files.json", need_list=True))
        latest = latest_findings(history)
        if history and history[-1][1] is None:
            raise Problem(f"comments.json: round {history[-1][0]} has no readable reviewed_range head (never fall back to an older round)")
        values = {
            "pr": str(number),
            "head_sha": head,
            "orchestrator_session": a.orchestrator,
            "base_sha": base,
            "round": str((history[-1][0] if history else 0) + 1),
            "reviewed_through": history[-1][1] if history else base,
            "ids with one line each": "; ".join(f"{i} {one_line(f.get('title', ''))}" for i, f in latest.items() if f.get("status") == "open") or "none",
            "task ids": ", ".join(done) or "none",
        }
        if more:
            values["task rows"] = ""
        return values
    return implementer(a, number, pr, branch)


def git_show_tasks(ref):
    """docs/tasks.toml as the remote branch `ref` has it (REST-free: the clone's origin/<ref>), or raises Problem."""
    spec = f"origin/{ref}:docs/tasks.toml"
    try:
        done = subprocess.run(["git", "-C", str(ROOT), "show", spec], capture_output=True, text=True, check=False)
    except OSError as e:
        raise Problem(f"--tasks-ref {ref}: cannot run git ({e.strerror or e})") from None
    if done.returncode != 0:
        raise Problem(f"--tasks-ref {ref}: `git show {spec}` failed (is the branch fetched?)")
    return done.stdout


def implementer(a, number, pr, branch):
    """The values of the implementer block; number is None for a branch without a PR (--branch: pr is then {})."""
    if not a.task or not a.inputs:
        raise Problem("implementer needs --task and --inputs")
    inputs = one_line(a.inputs)
    if len(inputs) > MAX_INPUTS:
        raise Problem(f"--inputs is {len(inputs)} characters, over the {MAX_INPUTS} limit: name the section or steps, not their text")
    source = f"--tasks-ref {a.tasks_ref}" if a.tasks_ref is not None else f"--tasks-toml {a.tasks_toml}"
    try:
        text = git_show_tasks(a.tasks_ref) if a.tasks_ref is not None else Path(a.tasks_toml).read_text(encoding="utf-8")
        titles = {t["id"]: t["title"] for t in tomllib.loads(text).get("task", [])}
    except (OSError, tomllib.TOMLDecodeError, KeyError, TypeError, AttributeError) as e:
        raise Problem(f"{source}: unreadable ({type(e).__name__})") from None
    title = one_line(a.title) if a.title is not None else None
    if title is not None and (len(a.task) != 1 or not title or a.task[0] in titles):
        raise Problem("--title: needs exactly one --task that is not a row of the tasks file yet, and a non-empty title")
    for tid in a.task:
        if not TASK_ID_RE.fullmatch(tid):
            raise Problem(f"--task {tid}: not a task id")
        if tid not in titles:
            if title is None:
                raise Problem(f"--task {tid}: not a row of {source[source.index(' ') + 1 :]}" + (" (a new task row needs --title)" if number is None else ""))
            titles[tid] = title
    return {
        "#N or none yet": f"#{number}" if number is not None else NO_PR,
        "PR #N or the PR": f"PR #{number}" if number is not None else "the PR",
        "branch": branch,
        "branch_slug": branch.replace("/", "-"),
        "orchestrator_session": a.orchestrator,
        "batch": a.batch or "+".join(a.task),
        "task ids with titles": "; ".join(f'{t} "{one_line(titles[t])}"' for t in a.task),
        "Mx.md section / steps": inputs,
        "fenced_collaborator_text or none": collaborator_text(pr, a.collab),
    }


def fetch(dest, run, slug, number):
    """Write pr.json, compare.json, comments.json and files.json into dest with REST calls only; a failed or empty answer is an error."""
    dest = Path(dest)
    pr_call = ["gh", "api", f"repos/{slug}/pulls/{number}"]
    pr = orch_wake._pages(orch_wake._need(run, pr_call), " ".join(pr_call))
    (dest / "pr.json").write_text(json.dumps(pr), encoding="utf-8")
    base, head = (pr.get("base") or {}).get("sha"), (pr.get("head") or {}).get("sha")
    if not (isinstance(base, str) and isinstance(head, str) and SHA_RE.fullmatch(base) and SHA_RE.fullmatch(head)):
        raise FetchError(f"{' '.join(pr_call)}: base.sha or head.sha missing")
    cmp_call = ["gh", "api", f"repos/{slug}/compare/{base}...{head}", "-X", "GET", "-f", "per_page=1", "-f", "page=1"]
    (dest / "compare.json").write_text(json.dumps(orch_wake._pages(orch_wake._need(run, cmp_call), " ".join(cmp_call))), encoding="utf-8")
    for name, path in (("comments.json", f"repos/{slug}/issues/{number}/comments"), ("files.json", f"repos/{slug}/pulls/{number}/files")):
        items = []
        for page in range(1, MAX_PAGES + 1):
            call = ["gh", "api", path, "-X", "GET", "-f", "per_page=100", "-f", f"page={page}"]
            got = orch_wake._pages(orch_wake._need(run, call), " ".join(call))
            if not isinstance(got, list):
                raise FetchError(f"{' '.join(call)}: the answer is not a list")
            items += got
            if len(got) < 100:
                break
        else:
            raise FetchError(f"{path}: more than {MAX_PAGES} pages")
        (dest / name).write_text(json.dumps(items), encoding="utf-8")


def main(argv=None):
    ap = argparse.ArgumentParser(description="Print the implementer, reviewer or approver spawn message for a PR.")
    ap.add_argument("role", choices=sorted(SECTION))
    ap.add_argument("--orchestrator", required=True, metavar="SESSION")
    ap.add_argument("--pr", type=int)
    ap.add_argument("--branch", metavar="B")
    ap.add_argument("--title")
    ap.add_argument("--offline", metavar="DIR")
    ap.add_argument("--state-issue", type=int, default=merge_ready.STATE_ISSUE)
    ap.add_argument("--task", action="append")
    ap.add_argument("--inputs")
    ap.add_argument("--batch")
    ap.add_argument("--collab", metavar="FILE")
    ap.add_argument("--tasks-toml")
    ap.add_argument("--tasks-ref", metavar="B")
    ap.add_argument("--doc", default=str(ROOT / "docs" / "ORCHESTRATION.md"))
    a = ap.parse_args(argv)
    if a.tasks_ref is not None and (a.role != "implementer" or a.tasks_toml is not None):
        ap.error("--tasks-ref is for the implementer only and excludes --tasks-toml")
    a.tasks_toml = a.tasks_toml if a.tasks_toml is not None else str(ROOT / "docs" / "tasks.toml")
    try:
        if a.tasks_ref is not None and (not SAFE_RE.fullmatch(a.tasks_ref) or a.tasks_ref.startswith("-") or ".." in a.tasks_ref):
            raise Problem("--tasks-ref: not a branch name (letters, digits and . _ / - only, 1 to 200 characters)")
        if not SESSION_RE.fullmatch(a.orchestrator):
            raise Problem("--orchestrator: not a session id")
        if a.collab is not None:
            try:
                a.collab = Path(a.collab).read_text(encoding="utf-8")
            except OSError as e:
                raise Problem(f"--collab: cannot read ({e.strerror or e})") from None
            if not a.collab.strip():
                raise Problem("--collab: empty file")
        if a.branch is not None:
            if a.role != "implementer" or a.pr is not None or a.offline is not None:
                ap.error("--branch is for the implementer only and excludes --pr and --offline")
            if not SAFE_RE.fullmatch(a.branch):
                raise Problem("--branch: not a branch name (letters, digits and . _ / - only, 1 to 200 characters)")
        elif a.title is not None:
            ap.error("--title is only for --branch")
        with contextlib.ExitStack() as stack:
            if a.branch is not None:
                dest = None
            elif a.offline is not None:
                dest = Path(a.offline)
                if not dest.is_dir():
                    ap.error(f"--offline {a.offline}: not a directory")
            else:
                if a.pr is None:
                    ap.error("--pr is required without --offline")
                dest = Path(stack.enter_context(tempfile.TemporaryDirectory(prefix="spawn-msg-")))
                try:
                    fetch(dest, orch_wake.make_runner(), repo_slug.resolve(), a.pr)
                except (repo_slug.RepoSlugError, FetchError) as e:
                    raise Problem(f"FETCH FAILED: {e}") from None
            text = fill(template(a.doc, a.role), build(a.role, dest, a))
    except Problem as e:
        print(f"PROBLEM: {e}", file=sys.stderr)
        return 1
    sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
