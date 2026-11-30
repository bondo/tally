#!/usr/bin/env python3
"""One wake digest for the orchestrator (M1-156, owner decision 7269669470 group 2 on #431), part 1.

Fetches what ORCHESTRATION.md 4.3 (the ready query) and 7.6 item 1 (the collaborator inbox) fetch by hand into a
temp directory and prints one short digest: the state body check (state_body.py validate), the ready and review
lists (tasks.py, taken from the tasks ref as in 4.3) and the collaborator inbox with its `Next since:`
(collab_inbox.py). It calls those scripts and copies none of their logic. The 7.6 item 2 accident check and the open
PRs' states are part 2 (M1-157).

Usage:
  python3 -I scripts/orch_wake.py                fetch with gh and git (REST only), then print the digest
  python3 -I scripts/orch_wake.py --offline DIR  read saved JSON from DIR, no network (tests)

The state issue is merge_ready.STATE_ISSUE; the tasks ref and `Inbox since:` come from the state body's JSON block.
Files in DIR (the fetch writes them all): state.md, tasks.toml, issues.json, prs.json, followups.json (search
results, as `gh api --paginate --slurp` writes them), inbox-issues.json, inbox-comments.json, inbox-review-comments.json,
inbox-reviews.json (lists of REST pages), and, optional: tasks.py (default: this checkout's), comments.txt (the state issue's
comment count, for the `rotate:` lines), collaborators.json (a flat list), fetched-at.txt (caps `Next since:`).

A missing, empty or unparsable file, and an API error body, is a problem, never "no items". Every problem prints
first, as `PROBLEM: ...`, and the exit status is 1; a part whose inputs are unusable is not run, the others still are.
Known quirk, handled and not fixed here (M1-163): tasks.py --state errors on a claimed or in-review id that exists only on
a PR branch. The digest then leaves those ids out of the lists, says so in a `NOTE:` line and exits 0.
Exit status: 0 clean, 1 a problem, 2 bad usage.
"""

from __future__ import annotations

import argparse
import ast
import json
import os
import re
import subprocess
import sys
import tempfile
from datetime import UTC, datetime
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import collab_inbox  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above
import state_body  # noqa: E402  # justified: must follow the sys.path insert above

SEARCH_FILES = ("issues.json", "prs.json", "followups.json")
INBOX_FILES = ("inbox-issues.json", "inbox-comments.json", "inbox-review-comments.json", "inbox-reviews.json")
JSON_FILES = SEARCH_FILES + INBOX_FILES
REQUIRED = ("state.md", "tasks.toml") + JSON_FILES
REF_RE = re.compile(r"[A-Za-z0-9_][A-Za-z0-9._/-]*")
UNKNOWN_IDS = re.compile(r"--state names unknown tasks: (\[.*\])")
CALL_TIMEOUT = 300  # seconds for one gh or git call


class FetchError(Exception):
    pass


def make_runner():
    """The real runner: argv -> CompletedProcess (text), run in the checkout; a missing tool or a timeout is a failed call."""
    def run(argv):
        try:
            return subprocess.run(argv, capture_output=True, text=True, cwd=HERE.parent, timeout=CALL_TIMEOUT, check=False)
        except (OSError, subprocess.TimeoutExpired) as e:
            return subprocess.CompletedProcess(argv, 127, "", f"{type(e).__name__}: {e}")
    return run


def make_dir():
    return Path(tempfile.mkdtemp(prefix="orch-wake-", dir=os.environ.get("TMPDIR") or None))


def _need(run, argv):
    """stdout of a call that must succeed and answer something; an empty answer is a failed fetch."""
    p = run(argv)
    call = " ".join(argv)
    if p.returncode != 0:
        why = (p.stderr or "").strip().splitlines()
        raise FetchError(f"{call} failed ({why[0][:200] if why else 'exit ' + str(p.returncode)})")
    if not p.stdout.strip():
        raise FetchError(f"{call} answered nothing (empty); not read as no items")
    return p.stdout


def _pages(text, call):
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        raise FetchError(f"{call}: the answer is not JSON") from None


def _block(text):
    """The state block's JSON object when it can be read at all (for the fields the fetch needs), else {}."""
    m = re.search(r"^```json[ \t]*\n(.*?)^```[ \t]*$", text, re.S | re.M)
    try:
        data = json.loads(m.group(1)) if m else {}
    except json.JSONDecodeError:
        return {}
    return data if isinstance(data, dict) else {}


def fetch(dest, run, slug):
    """Write every input file of the digest into dest. Raises FetchError on the first failed or empty call."""
    dest = Path(dest)
    began = datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")
    (dest / "fetched-at.txt").write_text(began + "\n", encoding="utf-8")  # before the first request
    gh = ["gh", "api"]
    issue_call = [*gh, f"repos/{slug}/issues/{merge_ready.STATE_ISSUE}"]
    issue = _pages(_need(run, issue_call), " ".join(issue_call))
    body = issue.get("body") if isinstance(issue, dict) else None
    if not isinstance(body, str) or not body.strip():
        raise FetchError(f"{' '.join(issue_call)}: the state issue body is empty (a failed fetch?)")
    (dest / "state.md").write_text(body, encoding="utf-8")
    (dest / "comments.txt").write_text(f"{issue.get('comments')}\n", encoding="utf-8")
    block = _block(body)

    ref = block.get("tasks_ref") if isinstance(block.get("tasks_ref"), str) else "main"
    if not REF_RE.fullmatch(ref):
        raise FetchError(f"the state block's tasks_ref {ref[:60]!r} is not a branch name")
    p = run(["git", "fetch", "-q", "origin", ref])
    if p.returncode != 0:
        raise FetchError(f"git fetch -q origin {ref} failed ({(p.stderr or '').strip()[:200]})")
    for src, name in (("docs/tasks.toml", "tasks.toml"), ("scripts/tasks.py", "tasks.py")):
        (dest / name).write_text(_need(run, ["git", "show", f"origin/{ref}:{src}"]), encoding="utf-8")

    search = [*gh, "-X", "GET", "search/issues", "--paginate", "--slurp", "-f", "per_page=100", "-f"]
    for name, q in (("issues.json", f"repo:{slug} is:issue -label:follow-up"),
                    ("prs.json", f"repo:{slug} is:pr is:merged"),
                    ("followups.json", f"repo:{slug} is:issue is:open label:follow-up")):
        (dest / name).write_text(_need(run, [*search, f"q={q}"]), encoding="utf-8")

    since = block.get("inbox_since")
    try:
        collab_inbox.parse_ts(since, "inbox_since")
    except ValueError:
        return  # an unreadable cursor: the state body is reported invalid by the digest, the inbox is not guessed
    paged = [*gh, "-X", "GET", "--paginate", "--slurp", "-f", "per_page=100"]
    since_args = ["-f", f"since={since}"]
    for name, path, extra in (("inbox-issues.json", "issues", ["-f", "state=all"]),
                              ("inbox-comments.json", "issues/comments", []),
                              ("inbox-review-comments.json", "pulls/comments", [])):
        (dest / name).write_text(_need(run, [*paged, *since_args, *extra, f"repos/{slug}/{path}"]), encoding="utf-8")
    open_prs = _pages(_need(run, [*paged, "-f", "state=open", f"repos/{slug}/pulls"]), "open pull requests")
    reviews = []
    for pr in (x for page in open_prs for x in page):
        call = [*paged, f"repos/{slug}/pulls/{pr['number']}/reviews"]
        reviews.extend(_pages(_need(run, call), " ".join(call)))
    (dest / "inbox-reviews.json").write_text(json.dumps(reviews), encoding="utf-8")
    people = _pages(_need(run, [*paged, f"repos/{slug}/collaborators"]), "collaborators")
    flat = [x for page in people for x in (page if isinstance(page, list) else [page])]
    (dest / "collaborators.json").write_text(json.dumps(flat), encoding="utf-8")


def _json_problem(name, text):
    """Why a saved API answer is unusable, or None."""
    try:
        data = json.loads(text)
    except json.JSONDecodeError as e:
        return f"{name} is not JSON ({e.msg}, line {e.lineno})"
    for page in [data, *(data if isinstance(data, list) else [])]:
        if isinstance(page, dict) and "message" in page and "items" not in page:
            return f"{name} holds an API error body ({str(page['message'])[:100]}), not data"
    return None


def read_inputs(dest):
    """({name: text} of the usable required files, [problems])."""
    texts, problems = {}, []
    for name in REQUIRED:
        path = Path(dest, name)
        try:
            text = path.read_text(encoding="utf-8")
        except FileNotFoundError:
            problems.append(f"{name} is missing (a fetch that never ran?)")
            continue
        except (OSError, UnicodeDecodeError) as e:
            problems.append(f"{name} cannot be read ({e})")
            continue
        if not text.strip():
            problems.append(f"{name} is empty (a failed fetch?); never read as no items")
            continue
        why = _json_problem(name, text) if name in JSON_FILES else None
        if why:
            problems.append(why)
            continue
        texts[name] = text
    return texts, problems


def run_script(args):
    p = subprocess.run([sys.executable, "-I", *map(str, args)], capture_output=True, text=True, cwd=HERE.parent, check=False)
    return p.returncode, p.stdout.rstrip("\n"), p.stderr.strip()


def _tasks_cmd(dest, command, state):
    tasks_py = Path(dest, "tasks.py")
    base = [tasks_py if tasks_py.is_file() else HERE / "tasks.py", "--file", Path(dest, "tasks.toml")]
    for flag, name in (("--issues", "issues.json"), ("--prs", "prs.json"), ("--followups", "followups.json")):
        base += [flag, Path(dest, name)]
    return [*base, *state, command]


def run_tasks(dest, command, data, notes):
    """(output, problem) for tasks.py ready or review. Works around the known quirk (module docstring) once."""
    code, out, err = run_script(_tasks_cmd(dest, command, ["--state", Path(dest, "state.md")]))
    if code == 0:
        return out, None
    m = UNKNOWN_IDS.search(err)
    if m and data is not None:
        try:
            unknown = {x for x in ast.literal_eval(m.group(1)) if isinstance(x, str)}
        except (ValueError, SyntaxError):
            unknown = set()
        if unknown:
            claimed = [t for s in data["sessions"] for t in s["tasks"] if t not in unknown]
            in_review = [t for b in data["branches"] for t in b["in_review"] if t not in unknown]
            notes.add(f"NOTE: {', '.join(sorted(unknown))} claimed or in review in the state body but not in the tasks ref "
                      "(on a PR branch only; tasks.py --state errors on that, M1-163): left out of the ready and review lists")
            code, out, err = run_script(_tasks_cmd(
                dest, command, ["--claimed", ",".join(claimed), "--in-review", ",".join(in_review)]))
            if code == 0:
                return out, None
    return None, f"tasks.py {command} failed: {err.splitlines()[0] if err else 'exit ' + str(code)}"


def digest(dest):
    """(text, ok) for the saved inputs in dest."""
    dest = Path(dest)
    texts, problems = read_inputs(dest)
    notes: set[str] = set()
    sections: list[str] = []
    data = None

    count = None
    comments_file = dest / "comments.txt"
    if comments_file.is_file():
        raw = comments_file.read_text(encoding="utf-8").strip()
        if raw.isdigit():
            count = raw
        else:
            problems.append(f"comments.txt is not a comment count ({raw[:30]!r}); the rotation limit is not checked")
    else:
        notes.add("NOTE: comments.txt is absent, so the rotation limit is not checked")

    if "state.md" in texts:
        args = [HERE / "state_body.py", "validate"] + (["--comments", count] if count else []) + [dest / "state.md"]
        code, out, err = run_script(args)
        if code == 0:
            data = state_body.load(texts["state.md"])
            sections.append(f"## State\n{out}")
        else:
            problems.append("the state body is invalid (state_body.py validate): " + err.replace("\n", "; "))

    needs = {"ready": ("state.md", "tasks.toml", *SEARCH_FILES)}
    needs["review"] = needs["ready"]
    for command in ("ready", "review"):
        missing = [n for n in needs[command] if n not in texts]
        if missing:
            sections.append(f"## {command.capitalize()}\nnot run: {', '.join(missing)} unusable (see the problems above)")
            continue
        out, why = run_tasks(dest, command, data, notes)
        if why:
            problems.append(why)
            sections.append(f"## {command.capitalize()}\nnot available: {why}")
        else:
            sections.append(f"## {command.capitalize()}\n{out}")

    since = data["inbox_since"] if data else None
    usable = all(n in texts for n in INBOX_FILES)
    if since is None:
        problems.append("inbox not read: the state body has no usable `Inbox since:`; never shown as an empty inbox")
        sections.append("## Inbox\nnot read (see the problems above)")
    elif not usable:
        sections.append("## Inbox\nnot read (an inbox file is unusable, see the problems above)")
    else:
        args = [HERE / "collab_inbox.py", "--since", since]
        fetched = dest / "fetched-at.txt"
        if fetched.is_file() and fetched.read_text(encoding="utf-8").strip():
            args += ["--fetched-at", fetched.read_text(encoding="utf-8").strip()]
        if (dest / "collaborators.json").is_file():
            args += ["--collaborators", dest / "collaborators.json"]
        code, out, err = run_script([*args, *(dest / n for n in INBOX_FILES)])
        if code == 0:
            sections.append(f"## Inbox\n{out}")  # verbatim: its fences keep other people's text data
        else:
            problems.append(f"collab_inbox.py failed: {err.splitlines()[0] if err else 'exit ' + str(code)}")
            sections.append("## Inbox\nnot read (collab_inbox.py failed, see the problems above)")

    ref = (data or {}).get("tasks_ref", "?")
    lines = [f"# Wake digest: state issue #{merge_ready.STATE_ISSUE}, tasks ref {ref}", ""]
    lines += [f"PROBLEM: {p}" for p in problems]
    lines += sorted(notes)
    if problems or notes:
        lines.append("")
    lines += ["\n\n".join(sections), "", f"Fetched files: {dest}"]
    return "\n".join(lines) + "\n", not problems


def main(argv=None):
    ap = argparse.ArgumentParser(description="One wake digest: ready and review lists, state check, collaborator inbox.")
    ap.add_argument("--offline", metavar="DIR", help="read saved JSON from DIR instead of fetching (no network)")
    a = ap.parse_args(argv)
    if a.offline is not None:
        dest = Path(a.offline)
        if not dest.is_dir():
            print(f"error: --offline {a.offline}: not a directory", file=sys.stderr)
            return 2
    else:
        dest = make_dir()
        try:
            slug = repo_slug.resolve()
            fetch(dest, make_runner(), slug)
        except (repo_slug.RepoSlugError, FetchError) as e:
            what = "FETCH FAILED" if isinstance(e, FetchError) else "NO REPOSITORY"
            print(f"# Wake digest: state issue #{merge_ready.STATE_ISSUE}\n\nPROBLEM: {what}: {e}\n\nFetched files: {dest}")
            return 1
    text, ok = digest(dest)
    sys.stdout.write(text)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
