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
  python3 -I scripts/spawn_msg.py recheck --orchestrator SESSION (--pr N | --offline DIR)   the §8.3 block with the recheck-reviewer role line (M1-265);
      needs an earlier round, and an open finding or a head that has only taken main since (M2-295: DIR then holds commits.json, and GitHub and git
      are asked also with --offline)
  python3 -I scripts/spawn_msg.py second --orchestrator SESSION (--pr N | --offline DIR)   the §8.3 block with the second-reviewer role line (S ids, #1005)
  python3 -I scripts/spawn_msg.py fixround --orchestrator SESSION (--pr N | --offline DIR)   the §8.8 block: open findings above nit, deferred ones apart
  python3 -I scripts/spawn_msg.py approver --orchestrator SESSION (--pr N [--pr M ...] | --offline DIR) [--state-issue N]   (pr.json and comments.json only);
      --pr repeats for a batch: one message, the block of each PR; a security-rules, sync-merge or release PR (by its label) is refused in a batch
  python3 -I scripts/spawn_msg.py implementer --orchestrator SESSION (--pr N | --offline DIR) --task ID [--task ID ...] --inputs TEXT [options]
  python3 -I scripts/spawn_msg.py implementer --orchestrator SESSION --branch B --task ID [--task ID ...] [--title TEXT] --inputs TEXT [options]
  --pr N          fetch the PR's data with `gh api` (REST only, paged with per_page and page; a failed or empty answer is an error) into a temp dir
  --offline DIR   saved `gh api repos/O/R/pulls/N` JSON in DIR/pr.json (no network)
  --state-issue N approver: the current state issue (default: the one open issue labelled orchestrator-state, merge_ready.find_state_issues;
                  required with --offline, which reads no network)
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
  --new-batch     reviewer, recheck: this round is the first of a new batch (the implementer started it), so its batch round is 1; without it the
                  batch round is the last round's `batch: N` line plus 1 (its round number when no round has the line)
  --collab FILE   more collaborator text (data, always quoted in a fence, 7.6)
  oneoff --role R --task ID [--task ID ...] --branch B --inputs TEXT   the §8.4 message (planner, retro, process review; no PR)
  design (--pr N | --offline DIR) --owner-handle H [--collaborator-handle H]   the §8.5 message (the round follows the PR's findings comments)
  --profile       print only the one profile line instead of the message (after building it, so a bad argument still fails): the §7.1 profile name, model and
                  effort from agents/roles.yaml (--roles FILE; reviewer: reviewer-sonnet, or reviewer for a PR labelled
                  area:security-rules, area:sync-merge or area:release (owner decision 7956655498), at max for the first two in round 1 of a batch only
                  (owner decision 8046639482: pass --new-batch for a new batch), or for a plan PR;
                  recheck: recheck-reviewer; implementer: a task's "Profile x" note, else implementer for a risk:high task in one of those three areas
                  (notes or PR label), else implementer-sonnet; tooling after a failed review round stays a pick by hand), the environment (a task's
                  notes naming tooling, or a changed path under the guard's PROTECTED list: --pr, --offline, or --changed-path P, repeatable) and the
                  §2.1 tags; approver: approver-sonnet only when docs/tasks.toml is the only
                  owner-only path of every PR (--pr repeats for a batch) and merge_ready.py's general content checks refuse none of its files
                  (they read the base and head text of a working draft or res XML file; --offline takes it from DIR/contents.json, {"path@ref": text})
  --doc FILE      the file that holds section 8 (default docs/ORCHESTRATION.md; tests)
  --short         print a spawn prompt of a few lines instead (M2-237.1, owner decision 8034374024), plus the profile line: the worker runs the printed command,
                  which prints the full message from origin/main (not from its own branch), pinned with --expect-head (the PR head; a moved head stops the
                  worker), --comments-through (later comments are ignored) and --rounds-through (a `ROUND IN PROGRESS` comment finished later is ignored), so
                  round and findings are those of spawn time. --note TEXT (repeatable) adds a line of the orchestrator's. --collab, --tasks-toml and
                  --profile are refused (the worker cannot read a local file), and so is free text or a branch name that speaks of an approval (a tripwire
                  against accidents, not a guarantee). The approver has no short form: its message is already shorter than one.

The branch, head sha and number come from pr.json. The PR body of a non-owner author and --collab text are collaborator text: quoted in a
fence longer than any backtick run inside, never expanded as placeholders.
Exit status: 0 printed the message, 1 a problem, 2 bad usage.
"""

from __future__ import annotations

import argparse
import base64
import contextlib
import json
import re
import shlex
import subprocess
import sys
import tempfile
import tomllib
from collections.abc import Callable, Iterable, Mapping, Sequence
from pathlib import Path
from typing import Any, cast

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
sys.path.insert(0, str(HERE))
import findings  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import orch_wake  # noqa: E402  # justified: must follow the sys.path insert above
import pr_next  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above
import tasks  # noqa: E402  # justified: must follow the sys.path insert above

sys.path.append(str(HERE / "hooks"))
from pretooluse_guard import PROTECTED  # noqa: E402  # justified: must follow the sys.path append above

FetchError = orch_wake.FetchError
SECTION = dict.fromkeys(("reviewer", "recheck", "second"), "8.3")
SECTION |= {"implementer": "8.2", "fixround": "8.8", "approver": "8.7", "oneoff": "8.4", "design": "8.5"}
MAX_EFFORT_LABELS = ("area:security-rules", "area:sync-merge")  # roles.yaml reviewer.max_effort_when
ROLES = ROOT / "agents" / "roles.yaml"
# ORCHESTRATION 7.1: the process files are the guard's PROTECTED list (an entry ending in / is a directory), so the two cannot differ
PROCESS_RE = re.compile("|".join(re.escape(p) + (".*" if p.endswith("/") else "") for p in PROTECTED))
TOOLING_NOTES_RE = re.compile(r"environment:\s*tooling|tooling env(?:ironment)?\b|TALLY_TASK=tooling", re.I)
# M2-207.2: notes that name one of the three areas of roles.yaml's `implementer` use_when (`area:x`, `area x`, `X area`)
_AREA = r"(?:security[- ]rules|sync[- ]merge|release)"
_AREA_MENTION = rf"(?:\barea[: ]\s*{_AREA}(?![\w-])|\b{_AREA}[ -]areas?\b)"
AREA_NOTES_RE = re.compile(_AREA_MENTION, re.I)
# a mention the notes rule out ("outside the release area", "not in the security-rules, sync-merge or release area") is cut before the two searches;
# only these small words and area names may stand between the negation and the mention, so "no data impact, release area" still counts
NEGATED_RE = re.compile(
    rf"\b(?:no|not|never|without|outside)(?:\s+(?:in|a|an|the|any|or|and|{_AREA},?))*\s+(?:{_AREA_MENTION}|tooling env(?:ironment)?\b)", re.I
)
# M1-269: notes that record screenshot goldens get the section 8.2 golden block; the label name, idioms and a negation ("no goldens") do not
GOLDEN_NOTES_RE = re.compile(r"(?<!\bno )(?<!\bnot )(?<!\bnever )(?<!\bwithout )\bgoldens?\b(?!-|\s+(?:path|master|guard|label))", re.I)
HUNK_ID_RE = re.compile(r'@@ [^@]*@@ id = "([^"]+)"')
NOTES_PROFILE_RE = re.compile(r"\bProfile (implementer-sonnet|implementer)\b")
HANDLE_RE = re.compile(r"[A-Za-z0-9][A-Za-z0-9-]{0,38}")
SHA_RE = re.compile(r"[0-9a-f]{40}")
SAFE_RE = re.compile(r"[A-Za-z0-9._/-]{1,200}")
NO_PR = "none yet \u2014 open a draft PR from your branch on your first push"  # the PR words of the implementer message of a branch without a PR
SESSION_RE = findings.SESSION_RE
TASK_ID_RE = re.compile(r"[A-Za-z0-9.-]{1,100}")  # derived ids pass 40 characters (T8); `task:<id>` still fits a session tag (128)
MAX_INPUTS = 500  # characters; a longer --inputs or --note is an error, never cut (the message would be half-filled)
# a tripwire for --short free text, not a guarantee; "approver" is a role, not an approval
APPROVAL_RE = re.compile(
    r"(?:\b|pre-?)approv(?:al|als|e|ed|es|ing)\b|\bauthori[sz](?:e|ed|es|ation)\b|\bsign(?:ed|s)?[- ]off\b|\blgtm\b|\bgo[- ]ahead\b|\bveto\b"
    r"|\bowner(?:'s)? ok(?:ay)?\b|decision \(owner",
    re.I,
)
# the command of a short prompt: the script and docs of origin/main in a throwaway worktree, so neither the worker's commit nor the PR under review picks them
# the refs are spelled out: a narrow clone's `git fetch origin main` creates no origin/main
RUN_MAIN = (
    'git fetch -q origin {refs} && d=$(mktemp -d) && git worktree add -q --detach "$d/m" origin/main && '
    '{{ python3 -I -B "$d/m/scripts/spawn_msg.py" {args}; s=$?; git worktree remove "$d/m"; (exit $s); }}'
)
PLACEHOLDER_RE = re.compile(r"( ?)\{([^{}]+)\}")
TASK_ROWS_RE = re.compile(
    r"^if this PR's docs/tasks\.toml diff changes more than status lines: \"(.*)\" (\(owner decision[^)]*\)); otherwise omit this line$", re.S
)


Problem = findings.FindingsError  # the one error type of the shared parser, so a read_json failure is a problem here too


def one_line(text: object) -> str:
    return re.sub(r"\s+", " ", str(text)).strip()


def fence_quote(text: str) -> str:
    """The text in a fenced block whose fence is longer than any backtick run inside it, so the text cannot close it."""
    runs = re.findall(r"`+", text)
    fence = "`" * max(3, max(map(len, runs), default=0) + 1)
    return f"{fence}\n{text.rstrip(chr(10))}\n{fence}"


def field(data: object, path: str, name: str, pattern: re.Pattern[str] | None = None, kind: type = str) -> Any:
    node: Any = data
    for key in path.split("."):
        node = node.get(key) if isinstance(node, dict) else None
    if isinstance(node, bool) or not isinstance(node, kind) or (kind is str and not str(node).strip()):
        raise Problem(f"{name}: {path} missing or not a {kind.__name__} (the PR data is incomplete)")
    if pattern is not None and not pattern.fullmatch(str(node)):
        raise Problem(f"{name}: {path} has an unexpected form")
    return node


def blocks(doc: str, role: str) -> list[str]:
    """The fenced blocks of the section of `role` in the doc, in order (the first is the template), or a Problem."""
    number = SECTION[role]
    text = Path(doc).read_text(encoding="utf-8") if Path(doc).is_file() else ""
    m = re.search(rf"^### {re.escape(number)} .*$", text, re.M)
    if not m:
        raise Problem(f"{doc}: section {number} not found")
    rest = text[m.end() :]
    nxt = re.search(r"^#{1,3} ", rest, re.M)
    found = re.findall(r"^```[^\n]*\n(.*?)^```[ \t]*$", rest[: nxt.start()] if nxt else rest, re.S | re.M)
    if not found:
        raise Problem(f"{doc}: section {number} has no fenced template")
    return found


def template(doc: str, role: str) -> str:
    return blocks(doc, role)[0]


def role_line(doc: str, role: str) -> str:
    """The `{role line}` of the §8.3 block: the second fenced block of the section for the reviewer, the third for the recheck (M1-265),
    the fourth for the second reviewer (#1005)."""
    found = blocks(doc, role)
    index = {"recheck": 2, "second": 3}.get(role, 1)
    if len(found) <= index or not found[index].strip():
        raise Problem(f"{doc}: section {SECTION[role]} has no role line block for {role}")
    return one_line(found[index])


def fill(tpl: str, values: Mapping[str, str | None]) -> str:
    """Single pass, so placeholder text inside a value is never expanded. A value that starts with a newline replaces the space before it."""

    def sub(m: re.Match[str]) -> str:
        key = " ".join(m.group(2).split())
        value: str | None
        task_rows = TASK_ROWS_RE.match(key)
        if task_rows:
            if "task rows" not in values:
                return "\x00DROP\x00"
            value = f"{task_rows.group(1)} {task_rows.group(2)}"
        elif key in values:
            value = values[key]
        else:
            raise Problem(f"template placeholder {{{key}}} is not known to spawn_msg.py")
        if value is None:  # a line this message does not have
            return "\x00DROP\x00"
        return value if value.startswith("\n") else m.group(1) + value

    out = PLACEHOLDER_RE.sub(sub, tpl)
    return "".join(line + "\n" for line in out.split("\n") if "\x00DROP\x00" not in line).rstrip("\n") + "\n"


def plan_review(dest: Path) -> bool:
    """Whether this PR is a plan review (ORCHESTRATION 7.2.2), which stays on Opus: it changes a docs/milestones/*.md and nothing outside docs/ and handoff/."""
    paths = changed_paths(dest)
    return any(re.fullmatch(r"docs/milestones/[^/]+\.md", p) for p in paths) and all(p.startswith(("docs/", "handoff/")) for p in paths)


def round_label(entry: findings.Round) -> str:
    """Which review a round JSON came from, told by its finding ids (R reviewer, S second reviewer, FOLLOW-UPS 5 and second-reviewer.md) and its comment."""
    cid, found = entry.cid, entry.findings
    kinds = {f["id"][:1] for f in found}
    kind = "no findings" if not found else {"R": "reviewer", "S": "second reviewer"}.get(next(iter(kinds)), "mixed") if len(kinds) == 1 else "mixed"
    return f"{kind}, comment {cid}"


def deferral_records(pr: Mapping[str, Any], comments: list[Any], history: list[findings.Round]) -> str:
    """The deferrals as the decider records them, not as a reviewer's JSON does (it has no issue field): the issue links come from the PR body's
    `### Deferred follow-ups` list (an owner-written PR only) and the owner's decision comments; a finding counts when its latest round JSON says
    `deferred`, or says anything but fixed or withdrawn while a link names it (ready_deferred, FOLLOW-UPS 4 step 3: the round JSON stays `open`)."""
    links = findings.deferral_links(pr, comments)
    latest = findings.latest_findings(history)
    ids = [i for i, f in latest.items() if findings.is_deferred(f, i, links)]
    ids += [i for i in links if i not in latest]
    records = [
        " ".join(filter(None, (i, one_line(latest.get(i, {}).get("title", "")), f"-> #{links[i]}" if i in links else "(no issue link recorded)"))) for i in ids
    ]
    accepted = [one_line(t.strip().split("\n", 1)[0]) for t in findings.owner_texts(comments) if t.strip().lower().startswith("accepted:")]
    if accepted:
        records.append(f"the PR was accepted without another round: {accepted[-1]}")
    if not records and pr.get("author_association") != "OWNER":
        return "none found in the owner's comments (the PR body is not the owner's: read its review table)"
    return "; ".join(records) or "none"


def tasks_from_patch(files: Sequence[Any]) -> tuple[list[str] | None, bool, str]:
    """(ids this PR marks done, whether its docs/tasks.toml diff changes more than status lines, why the ids are unread or ""). The ids are None, never
    a guess, when GitHub gives no patch for a move of finished rows to docs/tasks-done/, which is large (M2-303.1.2), or when a flipped status has its
    row's id neither among the lines of its hunk nor on the hunk's @@ line (M2-415): an id of an earlier hunk is another row's."""
    for f in files:
        if isinstance(f, dict) and f.get("filename") == "docs/tasks.toml":
            patch = f.get("patch")
            if not isinstance(patch, str) or not patch.strip():
                if any(isinstance(x, dict) and str(x.get("filename")).startswith(merge_ready.TASKS_DONE) for x in files):
                    return None, True, "GitHub gives no patch for docs/tasks.toml: read its diff"
                raise Problem("files.json: docs/tasks.toml has no patch (too large for the API?); cannot tell its tasks")
            done, row_id, other, unread = [], None, False, ""
            for line in patch.split("\n"):
                if line.startswith("@@"):  # git puts the last line before the hunk that starts with a letter on it: the id, when that is the row's
                    m = HUNK_ID_RE.match(line)
                    row_id = m.group(1) if m else None
                    continue
                body = line[1:]
                if not line.startswith("-"):  # a removed line is the old row's
                    if body.startswith("[[task]]"):
                        row_id = None
                    elif m := re.match(r'id = "([^"]+)"', body):
                        row_id = m.group(1)
                if line.startswith(("+++", "---")) or not line.startswith(("+", "-")):
                    continue
                if not re.match(r"status = ", body):
                    other = True
                elif line.startswith("+") and re.match(r'status = "done"', body):
                    if row_id:
                        done.append(row_id)
                    else:
                        unread = "the docs/tasks.toml patch does not show the id of every finished row: read its diff"
            return (None if unread else list(dict.fromkeys(done))), other, unread
    return [], False, ""


def collaborator_text(pr: Mapping[str, Any], collab: str | None) -> str:
    parts = []
    if pr.get("author_association") != "OWNER" and isinstance(pr.get("body"), str) and pr["body"].strip():
        parts.append(fence_quote(pr["body"]))
    if collab is not None:
        parts.append(fence_quote(collab))
    return "\n" + "\n".join(parts) if parts else "none"


def comments_of(a: argparse.Namespace, dest: Path) -> list[Any]:
    """dest/comments.json; with --comments-through, only the comments that existed at spawn time."""
    comments: list[Any] = findings.read_json(dest, "comments.json", need_list=True)
    if a.comments_through is not None:
        comments = [c for c in comments if comment_id(c) <= a.comments_through]
    if a.rounds_through is not None:  # a comment edited into a later round after the spawn (8.3: ROUND IN PROGRESS)
        later = {r.cid for r in findings.rounds(comments) if r.round > a.rounds_through}
        comments = [c for c in comments if comment_id(c) not in later]
    return comments


def comment_id(c: object) -> int:
    cid = c.get("id") if isinstance(c, dict) else None
    if not isinstance(cid, int):
        raise Problem("comments.json: a comment has no numeric id (the PR data is incomplete)")
    return cid


def approver_state_issue(a: argparse.Namespace) -> int:
    """--state-issue, else the current state issue found by its label (owner decision 7929668571 item 6)."""
    if a.state_issue is None:
        if a.offline is not None:
            raise Problem("approver: --offline reads no network, so give the current state issue with --state-issue N")
        try:
            a.state_issue = orch_wake._state_issues(orch_wake.make_runner(), repo_slug.resolve())[0]  # kept: a batch looks it up once
        except (repo_slug.RepoSlugError, FetchError) as e:
            raise Problem(f"approver: the state issue cannot be told ({e}); pass --state-issue N") from None
    return cast(int, a.state_issue)


def check_approver_batch(a: argparse.Namespace, dests: list[Path]) -> None:
    """7368963250 item 2: a security-rules, sync-merge or release PR keeps one approver each, so none goes into a batch; nor does a PR twice."""
    numbers = pr_numbers(a, dests)
    if len(set(numbers)) != len(numbers):
        raise Problem("approver: --pr names a PR twice")
    for number, dest in zip(numbers, dests, strict=True):
        labels = sorted(pr_next.SENSITIVE & set(pr_labels(dest)))
        if labels:
            raise Problem(f"approver: PR #{number} is labelled {', '.join(labels)}: it keeps an approver of its own, run it alone (7368963250 item 2)")


def check_only_main(dest: Path, number: int, history: list[findings.Round], latest: Mapping[str, dict[str, Any]], head: str) -> str:
    """A recheck with no open finding (T8): every commit after the head the last primary reviewer's round reviewed must be an update-branch merge of
    main by merge_ready's own rule (git's automatic merge, nothing added), and no finding may be disputed, so nothing else reaches the cheaper
    reviewer. Returns that head, where the message's focus starts; else a Problem. Asks GitHub and git, with --offline too."""

    def refuse(what: object) -> findings.FindingsError:
        why = "recheck: no finding is open, so the head may only have taken main since the last round"
        return Problem(f"{why}: {what} (use `reviewer` for a full round)")

    disputed = [i for i, f in latest.items() if f.get("status") in findings.OPEN_STATUSES]  # none is `open` here
    if disputed:
        raise refuse(f"still disputed: {', '.join(disputed)}")
    primary = [e.head for e in history if findings.is_primary(e, e.round)]
    if not primary or primary[-1] is None:
        raise refuse("no primary reviewer's round with a readable head")
    reviewed = primary[-1]
    if head.startswith(reviewed):
        raise refuse("nothing new since the reviewed head")
    try:
        commits = findings.read_json(dest, "commits.json", need_list=True)
        approved = [c["sha"] for c in commits if c["sha"].startswith(reviewed)]
        if len(approved) != 1:
            raise refuse(f"the reviewed head {reviewed[:7]} is not a commit of this PR")
        merges = merge_ready.GitMergeTree(number, cwd=ROOT)
        problems = merge_ready.update_branch_problems(merge_ready.GhApi(), repo_slug.resolve(), merge_ready.BASE, head, approved[0], commits, merges)
    except (KeyError, TypeError, AttributeError) as e:
        raise refuse(f"commits.json has an unexpected form ({type(e).__name__})") from None
    except (merge_ready.ApiError, repo_slug.RepoSlugError) as e:
        raise refuse(e) from None
    except Problem as e:
        if str(e).startswith("recheck:"):
            raise
        raise refuse(e) from None
    if problems:
        raise refuse(problems[0])
    return reviewed


def build(role: str, dest: Path | None, a: argparse.Namespace) -> dict[str, str]:
    if role == "oneoff":
        return oneoff(a)
    if role == "design":
        return design(a, cast(Path, dest))
    if a.branch is not None:
        return implementer(a, None, {}, a.branch)
    dest = cast(Path, dest)  # only --branch has no PR data
    pr = findings.read_json(dest, "pr.json")
    number = field(pr, "number", "pr.json", kind=int)
    branch = field(pr, "head.ref", "pr.json", SAFE_RE)
    head = field(pr, "head.sha", "pr.json", SHA_RE)
    if a.expect_head is not None and head != a.expect_head:
        raise Problem(f"the PR head moved: this spawn pinned {a.expect_head}, PR #{number} is now at {head}; do not continue, report status blocked")
    if role == "approver":
        comments = comments_of(a, dest)
        history = findings.rounds(comments)
        return {
            "pr": str(number),
            "head_sha": head,
            "orchestrator_session": a.orchestrator,
            "state_issue": "0" if a.profile else str(approver_state_issue(a)),  # a profile line does not print it, so nothing is looked up
            "round history": "; ".join(f"round {e.round} ({round_label(e)}): {e.verdict}" for e in history) or "none",
            "deferral records": deferral_records(pr, comments, history),
        }
    if role == "fixround":
        return fixround(pr, comments_of(a, dest), number, branch, head, a)
    if role in ("reviewer", "recheck", "second"):
        comments = comments_of(a, dest)
        history = findings.rounds(comments)
        base = field(findings.read_json(dest, "compare.json"), "merge_base_commit.sha", "compare.json", SHA_RE)
        done, more, unread = tasks_from_patch(findings.read_json(dest, "files.json", need_list=True))
        latest = findings.latest_findings(history)
        if history and history[-1].head is None:
            raise Problem(f"comments.json: round {history[-1].round} has no readable reviewed_range head (never fall back to an older round)")
        still_open = "; ".join(f"{i} {one_line(f.get('title', ''))}" for i, f in latest.items() if f.get("status") == "open") or "none"
        since = history[-1].head if history else base
        if role == "recheck":
            if not history:
                raise Problem("recheck: needs an earlier round (use `reviewer` for a full round)")
            if still_open == "none":
                since = check_only_main(dest, number, history, latest, head)  # not a later second reviewer's head: that range would be empty
                still_open = "none (the commits since the reviewed head are only merges of main)"
        values = {
            "role line": role_line(a.doc, role),
            "pr": str(number),
            "head_sha": head,
            "orchestrator_session": a.orchestrator,
            "base_sha": base,
            "round": str((history[-1].round if history else 0) + 1),
            "batch round": str(batch_round(a, history, comments)),
            "reviewed_through": since,
            "ids with one line each": still_open,
            "task ids": f"unread ({unread})" if done is None else ", ".join(done) or "none",
        }
        if more:
            values["task rows"] = ""
        return values
    return implementer(a, number, pr, branch)


def batch_round(a: argparse.Namespace, history: list[findings.Round], comments: list[Any]) -> int:
    """This round's number within its batch (M1-263.1.1): 1 for the first round or with --new-batch, else the last round's batch number
    (findings.batch_round) plus 1 (a PR whose rounds carry no line is one batch so far: its round number)."""
    if a.new_batch or not history:
        return 1
    return (findings.batch_round(comments, history) or history[-1].round) + 1


def fixround(pr: Mapping[str, Any], comments: list[Any], number: int, branch: str, head: str, a: argparse.Namespace) -> dict[str, str]:
    """The values of the §8.8 block: the latest findings open above nit that no deferral record covers, and the deferred ids apart."""
    history = findings.rounds(comments)
    if not history:
        raise Problem("fixround: no earlier review round on this PR, nothing to fix")
    latest = findings.latest_findings(history)
    links = findings.deferral_links(pr, comments)
    todo = findings.open_above_nit(latest, links)
    if not todo:
        raise Problem("fixround: no finding is open above nit and not deferred, nothing to fix")
    deferred = [i for i, f in latest.items() if findings.is_deferred(f, i, links)]
    return {
        "pr": str(number),
        "round": str(history[-1].round),
        "head_sha": head,
        "branch": branch,
        "branch_slug": branch.replace("/", "-"),
        "orchestrator_session": a.orchestrator,
        "ids with severity and one line each": "; ".join(f"{i} ({f['severity']}) {one_line(f.get('title', ''))}" for i, f in todo.items()),
        "deferred ids": ", ".join(deferred) or "none",
    }


def git_show_tasks(ref: str) -> str:
    """docs/tasks.toml as the remote branch `ref` has it (REST-free: the clone's origin/<ref>), or raises Problem."""
    spec = f"origin/{ref}:docs/tasks.toml"
    try:
        done = subprocess.run(["git", "-C", str(ROOT), "show", spec], capture_output=True, text=True, check=False)
    except OSError as e:
        raise Problem(f"--tasks-ref {ref}: cannot run git ({e.strerror or e})") from None
    if done.returncode != 0:
        raise Problem(f"--tasks-ref {ref}: `git show {spec}` failed (is the branch fetched?)")
    return done.stdout


def golden_task(a: argparse.Namespace) -> bool:
    """True when a --task row's notes mention goldens (M1-269); the rows are read again from the same tasks file."""
    _, _, rows = task_data(a, None)
    return any(GOLDEN_NOTES_RE.search(str(rows[t].get("notes", ""))) for t in a.task if t in rows)


def golden_block(doc: str) -> str:
    """The second fenced block of section 8.2: what an implementer does when the golden guard refuses its push (M1-269)."""
    found = blocks(doc, "implementer")
    if len(found) < 2 or not found[1].strip():
        raise Problem(f"{doc}: section 8.2 has no golden block (its second fenced block), which a task whose notes mention goldens needs")
    return found[1]


def implementer(a: argparse.Namespace, number: int | None, pr: Mapping[str, Any], branch: str) -> dict[str, str]:
    """The values of the implementer block; number is None for a branch without a PR (--branch: pr is then {})."""
    inputs, titles, _ = task_data(a, number)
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


def task_data(a: argparse.Namespace, number: int | None) -> tuple[str, dict[str, str], dict[str, dict[str, Any]]]:
    """(the --inputs text, the titles of the --task ids, the task rows read) or a Problem; number is None when there is no PR yet."""
    if not a.task or not a.inputs:
        raise Problem(f"{a.role} needs --task and --inputs")
    inputs = one_line(a.inputs)
    if len(inputs) > MAX_INPUTS:
        raise Problem(f"--inputs is {len(inputs)} characters, over the {MAX_INPUTS} limit: name the section or steps, not their text")
    source = f"--tasks-ref {a.tasks_ref}" if a.tasks_ref is not None else f"--tasks-toml {a.tasks_toml}"
    try:
        text = git_show_tasks(a.tasks_ref) if a.tasks_ref is not None else Path(a.tasks_toml).read_text(encoding="utf-8")
        moved = tasks.read_done(None, f"origin/{a.tasks_ref}", ROOT) if a.tasks_ref is not None else tasks.read_done(a.tasks_toml, None)
        rows = {t["id"]: t for t in tomllib.loads("\n".join([text, *moved.values()])).get("task", [])}
        titles = {i: r["title"] for i, r in rows.items()}
    except (OSError, tomllib.TOMLDecodeError, tasks.TaskFileError, KeyError, TypeError, AttributeError) as e:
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
    return inputs, titles, rows


def oneoff(a: argparse.Namespace) -> dict[str, str]:
    """The values of the §8.4 block (no PR): the role must be one of agents/roles.yaml."""
    if not a.role_name:
        raise Problem("oneoff needs --role")
    read_profile(a, a.role_name)
    if a.branch is None or not SAFE_RE.fullmatch(a.branch):
        raise Problem("oneoff needs --branch (letters, digits and . _ / - only, 1 to 200 characters)")
    inputs, titles, _ = task_data(a, None)
    return {
        "role": a.role_name,
        "task id": ", ".join(a.task),
        "task": "; ".join(one_line(titles[t]) for t in a.task),
        "files/issues": inputs,
        "branch": a.branch,
        "orchestrator_session": a.orchestrator,
        "fenced_collaborator_text or none": collaborator_text({}, a.collab),
    }


def design(a: argparse.Namespace, dest: Path) -> dict[str, str]:
    """The values of the §8.5 block: the reviewer's round, base, head and open findings, plus the handles (never read from a file or a comment)."""
    if not a.owner_handle or not HANDLE_RE.fullmatch(a.owner_handle) or not HANDLE_RE.fullmatch(a.collaborator_handle):
        raise Problem("design needs --owner-handle (and --collaborator-handle when given) as a GitHub login: letters, digits and - only, no @")
    v = build("reviewer", dest, a)
    return {
        "pr": v["pr"],
        "round": v["round"],
        "base_sha": v["base_sha"],
        "head_sha": v["head_sha"],
        "orchestrator_session": a.orchestrator,
        "ids with one line each or none": v["ids with one line each"],
        "owner_handle": a.owner_handle,
        "collaborator_handle or none": a.collaborator_handle,
        "collaborator_handle": a.collaborator_handle,
    }


def read_roles(path: str) -> dict[str, dict[str, str]]:
    """{role: {model, effort}} from agents/roles.yaml's `roles:` map (two-space role names, four-space fields; no YAML library needed)."""
    roles: dict[str, dict[str, str]] = {}
    cur: dict[str, str] | None = None
    inside = False
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        if re.match(r"\S", line) and not line.startswith("#"):
            inside = line.startswith("roles:")
        m = re.match(r"  ([a-z][a-z-]*):\s*$", line) if inside else None
        if m:
            cur = roles.setdefault(m.group(1), {})
        f = re.match(r"    (model|effort): *([a-z]+)\s*$", line) if inside and cur is not None else None
        if f and cur is not None:
            cur[f.group(1)] = f.group(2)
    return roles


def read_profile(a: argparse.Namespace, name: str) -> dict[str, str]:
    """The model and effort of role `name` in the roles file, or a Problem."""
    try:
        roles = read_roles(a.roles)
    except OSError as e:
        raise Problem(f"--roles {a.roles}: unreadable ({e.strerror or e})") from None
    if set(roles.get(name, {})) != {"model", "effort"}:
        raise Problem(f"{a.roles}: no role {name} with a model and an effort")
    return roles[name]


def pick_environment(notes: Iterable[str], paths: Iterable[str]) -> tuple[str, str]:
    """(`tooling` or `normal`, why): a changed path under a process file forces tooling, else a task's notes naming it (ORCHESTRATION 7.1)."""
    for path in paths:
        if PROCESS_RE.fullmatch(path):
            return "tooling", f"changed path {path}"
    if any(TOOLING_NOTES_RE.search(NEGATED_RE.sub(" ", n)) for n in notes):
        return "tooling", "task notes name tooling"
    return "normal", "no process file, notes do not name tooling"


def implementer_pick(tasks: Iterable[str], rows: Mapping[str, Mapping[str, Any]], dest: Path | None) -> str:
    """`implementer` or `implementer-sonnet` (roles.yaml use_when): a task's own "Profile x" note, else `implementer` for a risk:high task in the
    security-rules, sync-merge or release area (its notes, or the PR's label); a batch takes the stronger pick."""
    found = [rows[t] for t in tasks if t in rows]
    labelled = dest is not None and any(r.get("risk") == "high" for r in found) and bool(pr_next.SENSITIVE & set(pr_labels(dest)))
    picks = []
    for row in found:
        notes = str(row.get("notes", ""))
        named = NOTES_PROFILE_RE.search(notes)
        sensitive = row.get("risk") == "high" and (labelled or AREA_NOTES_RE.search(NEGATED_RE.sub(" ", notes)))
        picks.append(named.group(1) if named else "implementer" if sensitive else "implementer-sonnet")
    return "implementer" if "implementer" in picks else "implementer-sonnet"


def approver_profile(paths_per_pr: Sequence[Iterable[str]]) -> str:
    """`approver-sonnet` only when docs/tasks.toml is the only owner-only path of every PR (owner decision 7254118509 item 4, 7368963250 item 2)."""

    def owner_only(paths: Iterable[str]) -> set[str]:
        return {p for p in paths if p == merge_ready.TASKS_TOML or merge_ready.owner_only(p)}

    only_tasks = bool(paths_per_pr) and all(owner_only(paths) == {merge_ready.TASKS_TOML} for paths in paths_per_pr)
    return "approver-sonnet" if only_tasks else "approver"


class SavedContents:
    """merge_ready's content reads from DIR/contents.json ({"path@ref": text}), as --offline reads no network; a missing entry fails as gh does."""

    def __init__(self, dest: Path) -> None:
        self.texts: dict[str, Any] = findings.read_json(dest, "contents.json") if (dest / "contents.json").is_file() else {}

    def get(self, path: str) -> dict[str, str]:
        m = re.search(r"/contents/(.+)\?ref=(.+)", path)
        text = self.texts.get(f"{m[1]}@{m[2]}") if m else None
        if not isinstance(text, str):
            raise merge_ready.ApiError(f"contents.json has no {path}")
        return {"content": base64.b64encode(text.encode()).decode()}


def content_refused(a: argparse.Namespace, dest: Path) -> bool:
    """Whether merge_ready.py's `general` content checks refuse a file of the PR (M2-415): such a file is owner-only whatever its path says. A file
    they cannot read is refused (fail closed), and so is a --changed-path besides the task rows when the dir has no files.json to judge it by."""
    if not (dest / "files.json").is_file():
        return any(p != merge_ready.TASKS_TOML for p in a.changed_path or [])
    files = findings.read_json(dest, "files.json", need_list=True)
    pr = findings.read_json(dest, "pr.json")
    sha = field(pr, "head.sha", "pr.json", SHA_RE)
    base = field(pr, "base.ref", "pr.json", SAFE_RE)
    api = SavedContents(dest) if a.offline is not None else merge_ready.GhApi()
    repo = "offline" if a.offline is not None else repo_slug.resolve()
    try:
        return bool(merge_ready.general_content_problems(api, repo, base, sha, files))
    except (merge_ready.ApiError, KeyError, TypeError, ValueError, AttributeError):
        return True


def changed_paths(dest: Path) -> list[str]:
    """The paths (a rename's old name too) of dest/files.json."""
    files = findings.read_json(dest, "files.json", need_list=True)
    return [n for f in files if isinstance(f, dict) for n in (f.get("filename"), f.get("previous_filename")) if isinstance(n, str)]


def milestone_tags(ids: Iterable[str], rows: Mapping[str, Mapping[str, Any]]) -> list[str]:
    """`tally:<milestone>` for each task id: the row's milestone, else the id's prefix (a new row), else `tally:process` (ORCHESTRATION 2.1)."""
    found = []
    for t in ids:
        m = re.match(r"(M[0-9.]+)-", t)
        found.append(str(rows.get(t, {}).get("milestone") or (m.group(1) if m else "")))
    return [f"tally:{m}" for m in dict.fromkeys(f for f in found if f)] or ["tally:process"]


def pr_numbers(a: argparse.Namespace, dests: Sequence[Path]) -> list[str]:
    """The PR numbers of the profile's PRs, from each pr.json (--offline has no --pr)."""
    return [str(field(findings.read_json(d, "pr.json"), "number", "pr.json", kind=int)) for d in dests] if dests else []


def pr_done_ids(dests: Iterable[Path]) -> list[str]:
    """The task ids the PRs mark done in docs/tasks.toml (their milestones tag a design or approver session); a dir without files.json has none."""
    return [t for d in dests if (Path(d) / "files.json").is_file() for t in tasks_from_patch(findings.read_json(d, "files.json", need_list=True))[0] or ()]


def pr_labels(dest: Path) -> list[str]:
    """The label names of dest/pr.json (a missing or malformed `labels` is a Problem: the effort is never guessed)."""
    labels = findings.read_json(dest, "pr.json").get("labels")
    if not isinstance(labels, list) or not all(isinstance(x, dict) and isinstance(x.get("name"), str) for x in labels):
        raise Problem("pr.json: labels missing or not a list of labels (the PR data is incomplete)")
    return [x["name"] for x in labels]


def first_reviewer_round(a: argparse.Namespace, dest: Path, values: Mapping[str, str]) -> bool:
    """True while no finished primary-reviewer round is in this batch: its first round, or a later one when only the second reviewer finished it."""
    history = findings.rounds(comments_of(a, dest))
    start = int(values["round"]) - int(values["batch round"]) + 1
    return not any(e.round >= start and findings.is_primary(e, e.round) for e in history)


def profile_line(a: argparse.Namespace, dest: Path | None, values: Mapping[str, str], dests: list[Path]) -> str:
    """The one `profile:` line: profile name, model, effort, environment and the §2.1 tags (a PR number, round and task rows as the role has them)."""
    notes: list[str] = []
    rows: dict[str, dict[str, Any]] = {}
    paths = list(a.changed_path or [])
    prs = [f"pr:{n}" for n in pr_numbers(a, dests)]
    if a.role in ("reviewer", "recheck", "second"):
        name = {"recheck": "recheck-reviewer", "second": "second-reviewer"}.get(a.role, "reviewer")
        tags = milestone_tags(pr_done_ids(dests), {}) + [f"role:{name}", *prs, f"round:R{values['round']}"]
        if a.role == "reviewer" and not pr_next.SENSITIVE & set(pr_labels(cast(Path, dest))) and not plan_review(cast(Path, dest)):
            name = "reviewer-sonnet"  # ordinary full rounds run on Sonnet (owner decision 7956655498); the tag stays role:reviewer
    elif a.role in ("implementer", "oneoff"):
        _, _, rows = task_data(a, None if a.pr is None else a.pr[0])
        notes = [str(rows[t].get("notes", "")) for t in a.task if t in rows]
        base = "implementer" if a.role == "implementer" or a.role_name == "implementer" else a.role_name
        name = implementer_pick(a.task, rows, dest) if base == "implementer" else base
        tags = milestone_tags(a.task, rows) + [f"role:{base}"] + prs
        tags += ([f"batch:{values['batch']}"] if a.role == "implementer" else []) + [f"task:{t}" for t in a.task]
    elif a.role == "design":
        name = "design-reviewer"
        tags = milestone_tags(pr_done_ids(dests), {}) + [f"role:{name}", *prs, f"round:D{values['round']}"]
    else:
        raise Problem(f"--profile is not supported for the {a.role}")
    if a.role in ("design", "implementer", "reviewer", "recheck", "second") and dest is not None and not paths:
        paths = changed_paths(dest)
    env, why = pick_environment(notes, paths)
    spec = read_profile(a, name)
    effort = spec["effort"]
    if name == "reviewer" and dest is not None and set(pr_labels(dest)) & set(MAX_EFFORT_LABELS) and first_reviewer_round(a, dest, values):
        effort = "max"  # roles.yaml reviewer.max_effort_when: the first reviewer of a security-rules or sync-merge PR, round 1 of a batch
    if name == "implementer-sonnet" and (env == "tooling" or any(str(rows[t].get("title", "")).startswith("Tooling") for t in a.task if t in rows)):
        effort = "high"  # roles.yaml high_effort_when: the task is tooling
    return f"profile: {name} model={spec['model']} effort={effort} environment={env} tags={','.join(tags)}\n"


def approver_profile_line(a: argparse.Namespace, dests: list[Path]) -> str:
    """The profile line of an approver message for one PR or a batch (--pr repeats): the batch decides sonnet, not one PR."""
    paths = [list(a.changed_path)] if a.changed_path else [changed_paths(d) for d in dests]
    name = approver_profile(paths)
    if name == "approver-sonnet" and any(content_refused(a, d) for d in dests):
        name = "approver"
    spec = read_profile(a, name)
    tags = [*milestone_tags(pr_done_ids(dests), {}), "role:approver", *(f"pr:{n}" for n in pr_numbers(a, dests))]
    return f"profile: {name} model={spec['model']} effort={spec['effort']} environment=normal tags={','.join(tags)}\n"


def worker_args(a: argparse.Namespace, values: Mapping[str, str], dest: Path | None) -> list[str]:
    """The arguments of the command in a short prompt: those of this call, with the PR head and the newest comment of now pinned."""
    args = [a.role]
    if dest is not None:
        pr = findings.read_json(dest, "pr.json")
        args += ["--pr", str(pr["number"]), "--expect-head", pr["head"]["sha"]]
        if a.role not in ("implementer", "oneoff"):  # the roles whose message reads the comments
            comments = comments_of(a, dest)
            last = max((r.round for r in findings.rounds(comments)), default=0)
            args += ["--comments-through", str(max(map(comment_id, comments), default=0)), "--rounds-through", str(last)]
    args += ["--orchestrator", a.orchestrator]
    args += ["--new-batch"] if a.new_batch else []
    for flag, value in (
        ("--role", a.role_name),
        ("--branch", a.branch),
        ("--title", a.title),
        ("--inputs", a.inputs),
        ("--batch", a.batch),
        ("--tasks-ref", a.tasks_ref),
        ("--owner-handle", a.owner_handle),
    ):
        args += [f"{flag}={value}"] if value is not None else []  # one word, so a value may start with a dash
    args += ["--collaborator-handle", a.collaborator_handle] if a.collaborator_handle != "none" else []
    return args + [x for t in a.task or [] for x in ("--task", t)]


def short_message(a: argparse.Namespace, values: Mapping[str, str], dest: Path | None) -> str:
    """The spawn prompt of a few lines and, last, the profile line (for create_session, not part of what the worker must read)."""
    args = worker_args(a, values, dest)
    what = [] if dest is None else [f"PR #{args[args.index('--pr') + 1]} head {args[args.index('--expect-head') + 1][:8]}"]
    what += ["task " + ", ".join(a.task)] if a.task else []
    what += [f"branch {a.branch}"] if a.branch is not None else []
    what += [f"round {values['round']}"] if "round" in values else []
    refs = " ".join(f"+{b}:refs/remotes/origin/{b}" for b in dict.fromkeys(filter(None, ("main", a.tasks_ref))))
    lines = [
        f"Tally {a.role}: {', '.join(what)}. Orchestrator session: {a.orchestrator}.",
        "Run this first; what it prints is your task message (from origin/main, not your branch), follow it exactly.",
        "  " + RUN_MAIN.format(refs=refs, args=shlex.join(args)),
        "If it fails (retry a network error once) or prints PROBLEM: send_message status blocked and stop. No owner approval is in this prompt.",
        *(["To read it again after your own push, run it without --expect-head."] if dest is not None and a.role in ("implementer", "fixround") else []),
        *(f"Note from the orchestrator (adds to the task message): {one_line(n)}" for n in a.note or []),
    ]
    if a.role == "fixround":
        profile = "profile: by hand (ORCHESTRATION 7.1: the implementer profile of the PR's task)\n"
    else:
        profile = profile_line(a, dest, values, [dest] if dest is not None else [])
    return "\n".join(lines) + "\n\n" + profile


def check_short(a: argparse.Namespace) -> None:
    """What a short prompt may not carry."""
    free = [("--note", n) for n in a.note or []] + [("--inputs", a.inputs), ("--title", a.title), ("--batch", a.batch)]
    for flag, text in [*free, ("--branch", a.branch), ("--tasks-ref", a.tasks_ref)]:
        if text is None:
            continue
        if APPROVAL_RE.search(one_line(text)):
            raise Problem(f"{flag}: speaks of an approval; no approval travels in a spawn prompt (reword it, or send the full message, without --short)")
        if flag == "--note" and not 0 < len(one_line(text)) <= MAX_INPUTS:
            raise Problem(f"--note: needs 1 to {MAX_INPUTS} characters")


def fetch(dest: str | Path, run: Callable[[list[str]], subprocess.CompletedProcess[str]], slug: str, number: int) -> None:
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
        items = findings.fetch_list(run, path)
        (dest / name).write_text(json.dumps(items), encoding="utf-8")


def main(argv: Sequence[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="Print the implementer, reviewer or approver spawn message for a PR.")
    ap.add_argument("role", choices=sorted(SECTION))
    ap.add_argument("--orchestrator", required=True, metavar="SESSION")
    ap.add_argument("--pr", type=int, action="append")
    ap.add_argument("--role", dest="role_name")
    ap.add_argument("--profile", action="store_true")
    ap.add_argument("--changed-path", action="append", metavar="P")
    ap.add_argument("--roles", default=str(ROLES))
    ap.add_argument("--owner-handle")
    ap.add_argument("--collaborator-handle", default="none")
    ap.add_argument("--branch", metavar="B")
    ap.add_argument("--title")
    ap.add_argument("--offline", metavar="DIR")
    ap.add_argument("--state-issue", type=int)
    ap.add_argument("--task", action="append")
    ap.add_argument("--inputs")
    ap.add_argument("--batch")
    ap.add_argument("--new-batch", action="store_true")
    ap.add_argument("--collab", metavar="FILE")
    ap.add_argument("--tasks-toml")
    ap.add_argument("--tasks-ref", metavar="B")
    ap.add_argument("--doc", default=str(ROOT / "docs" / "ORCHESTRATION.md"))
    ap.add_argument("--short", action="store_true")
    ap.add_argument("--note", action="append", metavar="TEXT")
    ap.add_argument("--expect-head", metavar="SHA")
    ap.add_argument("--comments-through", type=int, metavar="ID")
    ap.add_argument("--rounds-through", type=int, metavar="N")
    a = ap.parse_args(argv)
    if a.short and (a.profile or a.collab is not None or a.tasks_toml is not None):
        ap.error("--short excludes --profile, --collab and --tasks-toml (the worker cannot read a local file: use --tasks-ref)")
    if a.note and not a.short:
        ap.error("--note is for --short only")
    if a.short and a.role == "approver":
        ap.error("--short: the approver's message is already shorter than a short prompt, send it whole")
    if a.tasks_ref is not None and (a.role != "implementer" or a.tasks_toml is not None):
        ap.error("--tasks-ref is for the implementer only and excludes --tasks-toml")
    if a.new_batch and a.role not in ("reviewer", "recheck", "second"):
        ap.error("--new-batch is for the reviewer and recheck only")
    a.tasks_toml = a.tasks_toml if a.tasks_toml is not None else str(ROOT / "docs" / "tasks.toml")
    try:
        if a.tasks_ref is not None and (not SAFE_RE.fullmatch(a.tasks_ref) or a.tasks_ref.startswith("-") or ".." in a.tasks_ref):
            raise Problem("--tasks-ref: not a branch name (letters, digits and . _ / - only, 1 to 200 characters)")
        if not SESSION_RE.fullmatch(a.orchestrator):
            raise Problem("--orchestrator: not a session id")
        if a.expect_head is not None and not SHA_RE.fullmatch(a.expect_head):
            raise Problem("--expect-head: not a full commit sha")
        if a.short:
            check_short(a)
        if a.collab is not None:
            try:
                a.collab = Path(a.collab).read_text(encoding="utf-8")
            except OSError as e:
                raise Problem(f"--collab: cannot read ({e.strerror or e})") from None
            if not a.collab.strip():
                raise Problem("--collab: empty file")
        if a.role == "oneoff":
            if a.branch is None or a.pr is not None or a.offline is not None:
                ap.error("oneoff needs --branch and excludes --pr and --offline")
        elif a.role_name is not None:
            ap.error("--role is for oneoff only")
        if a.role != "design" and (a.owner_handle is not None or a.collaborator_handle != "none"):
            ap.error("--owner-handle and --collaborator-handle are for design only")
        if a.pr is not None and len(a.pr) > 1 and a.role != "approver":
            ap.error("--pr repeats only for the approver")
        if a.branch is not None and a.role != "oneoff":
            if a.role != "implementer" or a.pr is not None or a.offline is not None:
                ap.error("--branch is for the implementer only and excludes --pr and --offline")
            if not SAFE_RE.fullmatch(a.branch):
                raise Problem("--branch: not a branch name (letters, digits and . _ / - only, 1 to 200 characters)")
        elif a.title is not None:
            ap.error("--title is only for --branch")
        if a.role == "oneoff" and a.branch is not None and not SAFE_RE.fullmatch(a.branch):
            raise Problem("--branch: not a branch name (letters, digits and . _ / - only, 1 to 200 characters)")
        with contextlib.ExitStack() as stack:
            dests = []
            if a.branch is not None:
                dest = None
            elif a.offline is not None:
                dest = Path(a.offline)
                if not dest.is_dir():
                    ap.error(f"--offline {a.offline}: not a directory")
                dests = [dest]
            else:
                if a.pr is None:
                    ap.error("--pr is required without --offline")
                for number in a.pr:
                    dest = Path(stack.enter_context(tempfile.TemporaryDirectory(prefix="spawn-msg-")))
                    try:
                        runner, slug = orch_wake.make_runner(), repo_slug.resolve()
                        fetch(dest, runner, slug, number)
                        if a.role == "recheck":  # only check_only_main reads them
                            commits = findings.fetch_list(runner, f"repos/{slug}/pulls/{number}/commits")
                            (dest / "commits.json").write_text(json.dumps(commits), encoding="utf-8")
                    except (repo_slug.RepoSlugError, FetchError) as e:
                        raise Problem(f"FETCH FAILED: {e}") from None
                    dests.append(dest)
                dest = dests[0]
            if a.role == "approver" and len(dests) > 1:
                check_approver_batch(a, dests)
            if a.profile and a.role == "fixround":
                raise Problem("--profile is not supported for the fixround (its implementer profile follows §7.1 from the task)")
            values = build(a.role, dest, a)
            text = fill(template(a.doc, a.role), values)
            if a.role == "implementer" and not a.profile and golden_task(a):
                text += fill(golden_block(a.doc), values)
            if a.short:
                text = short_message(a, values, dest)
            elif a.profile:
                text = approver_profile_line(a, dests) if a.role == "approver" else profile_line(a, dest, values, dests)
            elif a.role == "approver":  # one message for a batch: the block of each PR, one after another (§8.7)
                text = "\n".join([text, *(fill(template(a.doc, a.role), build(a.role, d, a)) for d in dests[1:])])
    except Problem as e:
        print(f"PROBLEM: {e}", file=sys.stderr)
        return 1
    sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
