"""Formatter for the session sweep (agents/prompts/session-sweep.md, Mode: sweep; M2-82). Run: python3 -I scripts/session_sweep.py

The MCP session tools cannot be called from a script, so the sweep subagent makes the calls and runs:
  session_sweep.py collect --dir DIR ID...  the newest get_session reply for each ID in the transcript files of this session and its subagents,
                                        written unchanged to DIR/<id>.json with the time of the reply (M2-290); prints `ID | saved`. Anything
                                        unexpected (the transcript format is not documented) prints `ID | reason`, leaves no DIR/<id>.json of that
                                        id and exits 1 (the others are still saved); the subagent saves those replies by hand
  session_sweep.py ids --state BODY     the default sweep (#1010): the id of every session row of the saved state issue body, one per line
  session_sweep.py ids PAGE_JSON...     only with no usable state (ORCHESTRATION §5.3): the ids to fetch from the saved list_sessions
                                        pages: rows tagged tally:* or listicles:* whose bucket is not completed, one per line, each once
  session_sweep.py lines REPLY_JSON...  the sweep lines from the saved get_session replies (completed ones are kept), sorted by
                                        bucket, then the count line
A file is bare JSON or one <other-session nonce="N"> block around it (#906; the preamble and the closing tag are dropped).
  session_sweep.py check-archive FILE --sessions N --rounds M [--posted COMMENTS_JSON]...
                                        the archive comment file holds exactly N `# metrics:session` and M `# metrics:round` blocks:
                                        exit 1 naming the counts otherwise (M1-261). With --posted (saved `gh api` comment lists of the
                                        metrics and state issues) it prints `re-archive: <id> supersedes <comment id>` for a session that already has
                                        a posted row (`identical to` for the same figures) and exits 1 for a lower cost or token count (M1-268.1)
  session_sweep.py plan --state BODY --dir DIR --issue N [--repo O/N] [--previous-issue N] [--date D]   Mode: archive (M1-262, M1-262.2): from the state body,
                                        the rows whose `expects` starts with `archive`; role, env, batch, PR and tasks from the row and its tags,
                                        the result from its status, a primary reviewer's round from round_rows.py. An approver with several pr:
                                        tags gets no pr and `pr:N` per PR in its tasks (M2-296). Writes DIR/spec.json and prints
                                        `ID | session-row FLAGS [| round_rows FLAGS] [| reply saved]` per session (fetch each ID with get_session,
                                        except a `reply saved` one (no orchestrator row): the newest in another DIR/../sweep.* is at most 10 minutes old, not
                                        working, and was copied to DIR/ID.json unchanged, #1020); a row it
                                        cannot fill (no batch tag, still running, a tag that disagrees with the row) refuses the whole plan;
                                        an orchestrator row also takes the figures of the `handover-metrics:` line of its own `handover` comment
                                        on the state issue (`unknown` left out), and a missing comment or line refuses (M1-270, #1167);
                                        --previous-issue also reads a rotation's old issue (kept in the spec, so `post` reads it too for
                                        re-archives, #1160); a `takeover` naming the session as dead (§5.3) leaves the three figures out
  session_sweep.py post SPEC_JSON --dir DIR   rows from the replies saved as DIR/<id>.json (own id, at most 20 minutes old), checked, one metrics issue comment;
                                        prints skipped lines, `re-archive:` lines (as check-archive; a lower row refuses the post),
                                        `comment ID`, `archive ID` per row, `ID | model note: ...` lines;
                                        saves DIR/posted.json (comment id, issue, repo, the ids with a row, their model notes)
  session_sweep.py state --dir DIR --archived [ID...]   after archive_session: drops each archived id's state row (M1-262.1)
                                        with `state_body.py archived`; prints `ID | row posted | archived` (or `| not archived` for a
                                        posted id missing from --archived, or `| refused: MESSAGE`), then the model notes; exit 1 on a refusal
A list_sessions page may end with one note after the closing tag ("More rows exist...", dropped); a get_session reply may not.
A file that is not valid JSON or has not the expected shape is an error naming it: exit 1, nothing printed.
"""

import argparse
import csv
import io
import json
import os
import re
import shutil
import subprocess
import sys
import time
from collections.abc import Callable, Iterator
from datetime import UTC, datetime
from decimal import Decimal
from pathlib import Path
from types import SimpleNamespace
from typing import Any

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import agent_metrics  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above
import state_body  # noqa: E402  # justified: must follow the sys.path insert above

BUCKET_ORDER = ("failed", "blocked", "working", "review_ready", "completed")
TAG_PREFIXES = ("tally:", "listicles:")
MAX_WORDS = 15
REUSE_SECONDS = 600  # #1020: a reply a sweep saved this recently is used again, without a second get_session
POST_SECONDS = 2 * REUSE_SECONDS  # `post` refuses an older one: the reuse limit plus the time of the run itself
GET_SESSION = "mcp__claude-code-remote__get_session"
CLOCK_SLACK = 5  # seconds a transcript time may be ahead of time.time()
COLLECT_USAGE = "collect: usage: collect --dir DIR ID..."
Run = Callable[[list[str]], tuple[int, str, str]]  # argv -> (exit code, stdout, stderr)
Calls = dict[str, tuple[str, object]]  # call id -> (session id asked for, time)
Results = dict[str, list[tuple[object, object, object]]]  # call id -> (time, content, is_error)
Rounds = tuple[str | None, dict[str, list[int]]]  # (error of round_rows.py, {reviewer session: [rounds]})


class SweepError(Exception):
    pass


def load(path: str | Path, allow_after: bool = False) -> Any:
    try:
        return agent_metrics.load_reply(path, allow_after)  # type: ignore[no-untyped-call]  # justified: agent_metrics is not typed yet
    except OSError as e:
        raise SweepError(f"{path}: cannot read ({e.strerror})") from e
    except ValueError as e:
        raise SweepError(f"{path}: not valid JSON ({e})") from e


def unwrap(data: Any) -> Any:
    return data["ccr"] if isinstance(data, dict) and isinstance(data.get("ccr"), dict | list) else data


def rows_of(path: str) -> list[dict[str, Any]]:
    data = unwrap(load(path, allow_after=True))  # a list_sessions page may end with a 'More rows exist' line
    if isinstance(data, dict):
        data = next((data[k] for k in ("data", "sessions", "items") if k in data), None)
        data = unwrap(data) if isinstance(data, dict) else data
    if not isinstance(data, list) or not all(isinstance(r, dict) for r in data):
        raise SweepError(f"{path}: expected a list_sessions page (a list of session rows, or an object holding one under data)")
    return data


def strip(value: object, prefix: str) -> str:
    return value.removeprefix(prefix).lower() if isinstance(value, str) and value else "?"


def tags_of(body: dict[str, Any]) -> list[str]:
    tags = body.get("tags")
    return [t for t in tags if isinstance(t, str)] if isinstance(tags, list) else []


def state_rows(path: str) -> list[dict[str, Any]]:
    """The session rows of a saved state issue body, validated (state_body.py), or a SweepError naming the file."""
    try:
        rows: list[dict[str, Any]] = state_body.load(state_body.read(path))["sessions"]
        return rows
    except state_body.StateError as e:
        raise SweepError(f"{path}: {e}") from e


def ids_main(paths: list[str]) -> str:
    if "--state" in paths:
        if len(paths) != 2 or paths[0] != "--state":
            raise SweepError("ids: usage: ids --state BODY, or ids PAGE_JSON...")
        return "".join(f"{r['id']}\n" for r in state_rows(paths[1]))
    seen: list[str] = []
    for path in paths:
        for r in rows_of(path):
            sid = r.get("id")
            if (
                isinstance(sid, str)
                and sid
                and sid not in seen
                and strip(r.get("status_bucket"), "SESSION_STATUS_BUCKET_") != "completed"
                and any(t.startswith(TAG_PREFIXES) for t in tags_of(r))
            ):
                seen.append(sid)
    return "".join(f"{sid}\n" for sid in seen)


def cost_text(body: dict[str, Any]) -> str:
    em = body.get("external_metadata")
    usage = em.get("usage") if isinstance(em, dict) else None
    value = usage.get("cost_usd") if isinstance(usage, dict) else None
    if isinstance(value, Decimal):
        return format(value, "f")
    if isinstance(value, int) and not isinstance(value, bool) or isinstance(value, str) and value.strip():
        return str(value)
    return "?"


def context_text(body: dict[str, Any]) -> str:
    em = body.get("external_metadata")
    usage = em.get("context_usage") if isinstance(em, dict) else None
    used, size = (usage.get("used_tokens"), usage.get("max_tokens")) if isinstance(usage, dict) else (None, None)
    if not isinstance(used, int) or not isinstance(size, int) or isinstance(used, bool) or isinstance(size, bool) or used <= 0 or size <= 0:
        return "?"
    return str((200 * used + size) // (2 * size))  # round half up, whole numbers only


def action_text(body: dict[str, Any]) -> str:
    summary = body.get("post_turn_summary")
    summary = summary if isinstance(summary, dict) else {}
    text = next((v for v in (summary.get("recent_action"), body.get("task_summary")) if isinstance(v, str) and v.strip()), "")
    words = text.replace("|", " ").split()[:MAX_WORDS]
    if body.get("connection_status") == "disconnected":
        words.append("disconnected")
    em = body.get("external_metadata")
    served = em.get("last_served_model") if isinstance(em, dict) else None
    configured = body.get("configured_model")
    if isinstance(served, str) and served and isinstance(configured, str) and configured and not agent_metrics._same_model(configured, served):  # type: ignore[no-untyped-call]  # justified: agent_metrics is not typed yet
        words.append("fallback")
    return " ".join(words) or "?"


def needs_text(body: dict[str, Any]) -> str:
    summary = body.get("post_turn_summary")
    value = summary.get("needs_action") if isinstance(summary, dict) else None
    return " ".join(value.replace("|", " ").split()) or "none" if isinstance(value, str) else "none"


def line_of(path: str | Path) -> tuple[str, str]:
    body = unwrap(load(path))
    sid = body.get("id") if isinstance(body, dict) else None
    if not isinstance(sid, str) or not sid:
        raise SweepError(f"{path}: not a get_session reply (no id)")
    role = next((t.removeprefix("role:") for t in tags_of(body) if t.startswith("role:") and t != "role:"), "?")
    bucket = strip(body.get("status_bucket"), "SESSION_STATUS_BUCKET_")
    fields = [sid, role, strip(body.get("session_status"), "SESSION_STATUS_"), bucket, context_text(body), cost_text(body), action_text(body), needs_text(body)]
    return bucket, " | ".join(fields)


def lines_main(paths: list[str]) -> str:
    kept = [line_of(p) for p in paths]
    rank = {b: i for i, b in enumerate(BUCKET_ORDER)}
    kept.sort(key=lambda item: rank.get(item[0], len(rank)))  # stable: the given order within a bucket
    working = sum(b == "working" for b, _ in kept)
    bad = sum(b in ("blocked", "failed") for b, _ in kept)
    return "".join(f"{line}\n" for _, line in kept) + f"{len(kept)} sessions, {working} working, {bad} blocked or failed\n"


def transcript_files() -> list[Path]:
    """The transcript files of this session and its subagents (M2-290), or a SweepError."""
    sid = os.environ.get("CLAUDE_CODE_SESSION_ID", "")
    if not ID_RE.fullmatch(sid):
        raise SweepError("CLAUDE_CODE_SESSION_ID is not set to a session id, so the transcript files are unknown")
    projects = Path(os.environ.get("CLAUDE_CONFIG_DIR") or Path.home() / ".claude") / "projects"
    files = sorted([*projects.glob(f"*/{sid}.jsonl"), *projects.glob(f"*/{sid}/subagents/**/*.jsonl")])
    if not files:
        raise SweepError(f"no transcript file of session {sid} under {projects}")
    return files


def transcript_blocks(path: Path) -> Iterator[tuple[dict[str, Any], dict[str, Any]]]:
    """(line, content block) of every `assistant` and `user` line of one transcript. A line that is no JSON object is a SweepError:
    it could hide a newer reply."""
    try:
        text = path.read_text(encoding="utf-8")
    except (OSError, UnicodeError) as e:
        raise SweepError(f"cannot read {path} ({e})") from e
    for number, line in enumerate(text.split("\n"), 1):  # not splitlines(): a JSON string may hold U+2028 as it is
        if not line.strip():
            continue
        try:
            entry = json.loads(line)
        except (ValueError, RecursionError):
            entry = None
        if not isinstance(entry, dict):
            raise SweepError(f"{path}:{number}: not a JSON object")
        msg = entry.get("message")
        content = msg.get("content") if isinstance(msg, dict) else None
        if entry.get("type") in ("assistant", "user") and isinstance(content, list):
            yield from ((entry, block) for block in content if isinstance(block, dict))


def get_session_calls(files: list[Path], wanted: list[str]) -> tuple[Calls, Results]:
    """({call id: (session id asked for, time)} of the get_session calls for `wanted`, {call id: [(time, content, is_error)]} of
    every tool result). Only a tool_use and the tool_result with its id count, so a text that quotes a reply is none."""
    calls: Calls = {}
    results: Results = {}
    for path in files:
        for entry, block in transcript_blocks(path):
            if entry["type"] == "assistant" and block.get("type") == "tool_use" and block.get("name") == GET_SESSION:
                args = block.get("input")
                sid = args.get("session_id") if isinstance(args, dict) else None
                if sid in wanted and isinstance(block.get("id"), str):
                    calls[block["id"]] = (sid, entry.get("timestamp"))
            elif entry["type"] == "user" and block.get("type") == "tool_result" and isinstance(block.get("tool_use_id"), str):
                results.setdefault(block["tool_use_id"], []).append((entry.get("timestamp"), block.get("content"), block.get("is_error")))
    return calls, results


def instant(value: Any) -> float:
    """Epoch seconds of a transcript time with a zone, or a SweepError."""
    try:
        parsed = datetime.fromisoformat(value)
    except (TypeError, ValueError):
        parsed = None
    if parsed is None or parsed.tzinfo is None:
        raise SweepError(f"a transcript line has no usable time ({value!r})")
    return parsed.timestamp()


def newest_reply(sid: str, calls: Calls, results: Results) -> tuple[str, float]:
    """(text, time) of the reply to the newest get_session call for `sid`, or a SweepError saying why it cannot be used. An older
    reply never stands in for it."""
    own = [(instant(at), call) for call, (asked, at) in calls.items() if asked == sid]
    if not own:
        raise SweepError("no get_session call for it in the transcript")
    newest = max(at for at, _ in own)
    latest = [call for at, call in own if at == newest]
    if len(latest) > 1:
        raise SweepError("two get_session calls for it at the same time, so neither is the newest")
    answers = results.get(latest[0])
    if not answers:
        raise SweepError("the newest get_session call has no reply in the transcript")
    if len({json.dumps(a[1:], sort_keys=True) for a in answers}) > 1:
        raise SweepError("two different replies for one get_session call")
    at = min(instant(a[0]) for a in answers)
    _, content, is_error = answers[0]
    if is_error:
        raise SweepError("the newest get_session reply is an error")
    if isinstance(content, list) and len(content) == 1 and isinstance(content[0], dict) and content[0].get("type") == "text":
        content = content[0].get("text")
    if not isinstance(content, str):
        raise SweepError("the newest get_session reply has an unexpected shape")
    try:
        data = unwrap(json.loads(agent_metrics.reply_json_text(content)))  # type: ignore[no-untyped-call]  # justified: agent_metrics is not typed yet
    except (ValueError, RecursionError) as e:
        raise SweepError(f"the newest get_session reply is not one JSON reply ({e})") from e
    if not isinstance(data, dict) or not isinstance(data.get("id"), str):
        raise SweepError("the newest reply is not a get_session reply (no id)")
    if data["id"] != sid:
        raise SweepError(f"the newest reply holds the id {data['id']!r}, not this one")
    age = time.time() - at
    if age > POST_SECONDS:
        raise SweepError(f"the newest reply is older than {POST_SECONDS // 60} minutes")
    if age < -CLOCK_SLACK:
        raise SweepError("the time of the newest reply is ahead of the clock")
    return content, at


def collect_main(args: list[str]) -> str:
    if len(args) < 3 or args[0] != "--dir":
        raise SweepError(COLLECT_USAGE)
    out_dir, ids = Path(args[1]), list(dict.fromkeys(args[2:]))
    if not out_dir.is_dir() or not all(ID_RE.fullmatch(i) for i in ids):
        raise SweepError(f"{COLLECT_USAGE} (DIR is a directory, an ID has letters, digits, _ and - only)")
    for sid in ids:  # an earlier file must not stand in for a reply that is refused below
        try:
            (out_dir / f"{sid}.json").unlink(missing_ok=True)
        except OSError as e:
            raise SweepError(f"{sid} | cannot remove the earlier file ({e.strerror})") from e
    try:
        calls, results = get_session_calls(transcript_files(), ids)
    except SweepError as e:
        raise SweepError("\n".join(f"{sid} | {e}" for sid in ids)) from e
    saved = ""
    problems: list[str] = []
    for sid in ids:
        try:
            text, at = newest_reply(sid, calls, results)
            path = out_dir / f"{sid}.json"
            path.write_bytes(text.encode("utf-8"))  # encoded first: a text that cannot be written leaves no empty file
            os.utime(path, (at, at))  # `post` and `plan` judge the age by the file time
        except (SweepError, OSError, UnicodeError) as e:
            problems.append(f"{sid} | {e}")
        else:
            saved += f"{sid} | saved\n"
    if problems:
        sys.stdout.write(saved)
        raise SweepError("\n".join(problems))
    return saved


def block_problems(text: str, label: str, sessions: int, rounds: int) -> list[str]:
    problems = []
    for kind, want in (("session", sessions), ("round", rounds)):
        have = text.count(f"# metrics:{kind}")
        if have != want:
            problems.append(f"{label}: {have} of {want} requested {kind} blocks; do not post it, rerun the missing step and report which")
    return problems


def check_archive_main(args: list[str]) -> str:
    """check-archive FILE --sessions N --rounds M [--posted COMMENTS_JSON]...: the archive comment holds exactly N session blocks and
    M round blocks; with --posted, each session that already has a posted row is reported (M1-268.1)."""
    usage = "check-archive: usage: check-archive FILE --sessions N --rounds M [--posted COMMENTS_JSON]..."
    if not args or args[0].startswith("--"):
        raise SweepError(usage)
    path, flags = args[0], args[1:]
    if len(flags) % 2:
        raise SweepError(usage)
    want: dict[str, int] = {}
    posted_files: list[str] = []
    for name, value in zip(flags[::2], flags[1::2], strict=True):
        if name == "--posted":
            posted_files.append(value)
        elif name not in ("--sessions", "--rounds") or not value.isdigit() or name in want:
            raise SweepError(f"check-archive: bad argument {name} {value}")
        else:
            want[name] = int(value)
    if set(want) != {"--sessions", "--rounds"}:
        raise SweepError(usage)
    try:
        text = Path(path).read_text(encoding="utf-8")
    except OSError as e:
        raise SweepError(f"{path}: cannot read ({e.strerror})") from e
    problems = block_problems(text, path, want["--sessions"], want["--rounds"])
    if problems:
        raise SweepError("\n".join(problems))
    return re_archives(path, text, posted_files) if posted_files else ""


def re_archives(label: str, text: str, posted_files: list[str]) -> str:
    """The `re-archive:` lines for the session rows of the comment text that a posted comment (saved `gh api` lists) already has.
    A row with a lower cost or token count than the posted one is an error: do not post it, a re-archive is cumulative (M1-268.1)."""
    posted, errors = agent_metrics.posted_sessions(posted_files)  # type: ignore[no-untyped-call]  # justified: agent_metrics is not typed yet
    rows, row_errors = agent_metrics.build([text], [label], only=("session",))  # type: ignore[no-untyped-call]  # justified: agent_metrics is not typed yet
    errors += row_errors
    lines = []
    for row in rows:
        entry = posted.get(row["session_id"])
        if entry is None or not row["session_id"]:
            continue
        verdict = agent_metrics.rearchive(entry[1], row)  # type: ignore[no-untyped-call]  # justified: agent_metrics is not typed yet
        if verdict == "lower":
            errors.append(
                f"{label}: session {row['session_id']} has a lower cost or token count than its row posted in comment "
                f"{entry[0]}; do not post it, a re-archive is cumulative"
            )
        else:
            lines.append(f"re-archive: {row['session_id']} " + (f"supersedes {entry[0]}" if verdict == "later" else f"identical to {entry[0]}"))
    if errors:
        raise SweepError("\n".join(errors))
    return "".join(f"{line}\n" for line in lines)


# Mode: archive (M1-262): every flag, row and comment is built from the orchestrator's JSON spec and the saved replies, so the agent only calls.
REQUIRED = ("date", "batch", "role", "result")
HANDOVER = ("context_pct_first_checkin", "context_pct_handover", "checkin_turns")
OPTIONAL = ("pr", "tasks", "env", "effort", "handoffs", "verify_fails", "ci_red_runs", "post_cap_commits", "owner_interventions", *HANDOVER)
ROUND_ROLES = ("reviewer", "recheck-reviewer")
ID_RE = re.compile(r"[A-Za-z0-9_-]+")
PY = [sys.executable, "-I"]


def run_cmd(argv: list[str]) -> tuple[int, str, str]:
    try:
        p = subprocess.run(argv, capture_output=True, text=True, timeout=300, check=False)
    except (OSError, subprocess.TimeoutExpired) as e:
        return 1, "", f"{argv[0]}: {e}"
    return p.returncode, p.stdout, p.stderr


def message(text: str, limit: int = 300) -> str:
    """One line of a command's output, at most `limit` characters (a reply can be a whole page of JSON)."""
    one = " / ".join(line.strip() for line in text.strip().splitlines()) or "failed without a message"
    return one if len(one) <= limit else one[:limit] + "..."


def session_problems(s: object, seen: list[object]) -> list[str]:
    if not isinstance(s, dict):
        return ["a session entry is not an object"]
    sid = s.get("id")
    if not isinstance(sid, str) or not ID_RE.fullmatch(sid):
        return [f"session id {sid!r}: expected letters, digits, _ and - only"]
    name, problems = f"{sid}:", []
    if sid in seen:
        problems.append(f"{name} listed twice")
    allowed = ("id", "round", *REQUIRED, *OPTIONAL)
    problems += [f"{name} unknown key {k}; allowed: {', '.join(allowed)}" for k in s if k not in allowed]
    problems += [f"{name} missing {k}" for k in REQUIRED if s.get(k) in (None, "")]
    rnd = s.get("round")
    if rnd is not None:
        if not isinstance(rnd, int) or isinstance(rnd, bool) or rnd < 1:
            problems.append(f"{name} round must be a whole number from 1")
        if not s.get("pr"):
            problems.append(f"{name} round needs pr")
        if s.get("role") not in ROUND_ROLES:
            problems.append(f"{name} round is for the primary reviewer only (role {' or '.join(ROUND_ROLES)})")
    return problems


def check_spec(spec: object, path: str) -> dict[str, Any]:
    """The spec `post` reads, checked; a SweepError naming every problem. `plan` checks the one it writes with the same rules."""
    if not isinstance(spec, dict):
        raise SweepError(f"{path}: expected a JSON object")
    problems = [f"{path}: unknown key {k}" for k in spec if k not in ("issue", "previous_issue", "repo", "sessions")]
    for key in ("issue", "previous_issue") if "previous_issue" in spec else ("issue",):
        number = spec.get(key)
        if not isinstance(number, int) or isinstance(number, bool) or number < 1:
            problems.append(f"{path}: {key} must be a state issue number")
    if "repo" in spec and not (isinstance(spec["repo"], str) and repo_slug.valid(spec["repo"])):
        problems.append(f"{path}: repo must be OWNER/NAME")
    sessions = spec.get("sessions")
    if not isinstance(sessions, list) or not sessions:
        problems.append(f"{path}: sessions must be a non-empty list")
    else:
        seen: list[object] = []
        for s in sessions:
            problems += session_problems(s, seen)
            seen.append(s.get("id") if isinstance(s, dict) else None)
    if problems:
        raise SweepError("\n".join(problems))
    return spec


def load_spec(path: str) -> dict[str, Any]:
    return check_spec(load(path), path)


PLAN_USAGE = "plan: usage: plan --state BODY --dir DIR --issue N [--repo OWNER/NAME] [--previous-issue N] [--date YYYY-MM-DD]"
RESULTS = {"idle-with-result": "done", "idle-no-result": "no-result", "failed": "failed"}  # the statuses a session can be archived from
ENVS = ("normal", "tooling")


def tag_values(tags: list[str], key: str) -> list[str]:
    return sorted({t.split(":", 1)[1] for t in tags if t.startswith(f"{key}:")})


def single_tag(sid: str, tags: list[str], key: str, problems: list[str]) -> str | None:
    values = tag_values(tags, key)
    if len(values) > 1:
        problems.append(f"{sid}: {len(values)} different {key}: tags ({', '.join(values)})")
    return values[0] if len(values) == 1 else None


def approver_prs(r: dict[str, Any], values: list[str], problems: list[str]) -> list[str]:
    """`pr:N` for each pr: tag of an approver of several PRs: a session row holds one pr, so it is left empty and the PRs go into its
    tasks (M2-296). A tag that is no PR number, or a row pr that none of the tags names, is a problem."""
    sid, bad = r["id"], [v for v in values if not agent_metrics.INT.match(v)]
    if bad:
        problems.append(f"{sid}: pr: tag {', '.join(map(repr, bad))} is not a PR number")
    if r.get("pr") is not None and str(r["pr"]) not in values:
        problems.append(f"{sid}: the row's pr {r['pr']} is none of its pr: tags {', '.join(values)}")
    return [f"pr:{v}" for v in values]


def planned_session(r: dict[str, Any], date: str, problems: list[str]) -> dict[str, Any]:
    """One spec entry from a state row: the fields it holds, its tags and its status; every gap or disagreement is a problem."""
    sid, tags, found = r["id"], r["tags"], len(problems)
    batch = single_tag(sid, tags, "batch", problems)
    if batch is None and len(problems) == found:
        problems.append(f"{sid}: no batch: tag, so no batch column")
    role_tag = single_tag(sid, tags, "role", problems)
    if role_tag is not None and role_tag != r["role"]:
        problems.append(f"{sid}: role: tag {role_tag} disagrees with the row's role {r['role']}")
    env = single_tag(sid, tags, "env", problems)
    if env is not None and env not in ENVS:
        problems.append(f"{sid}: env: tag {env} is not one of {', '.join(ENVS)}")
    pr_values = tag_values(tags, "pr")
    several = r["role"] == "approver" and len(pr_values) > 1
    pr_refs = approver_prs(r, pr_values, problems) if several else []
    pr_tag = None if several else single_tag(sid, tags, "pr", problems)
    if pr_tag is not None and r.get("pr") is not None and pr_tag != str(r["pr"]):
        problems.append(f"{sid}: pr: tag {pr_tag} disagrees with the row's pr {r['pr']}")
    result = RESULTS.get(r["status"])
    if result is None:
        problems.append(f"{sid}: status {r['status']} cannot be archived (idle-with-result, idle-no-result or failed)")
    pr = None if several else str(r["pr"]) if r.get("pr") is not None else pr_tag
    tasks = list(dict.fromkeys([*r["tasks"], *tag_values(tags, "task"), *pr_refs]))
    entry = {"id": sid, "date": date, "batch": batch, "role": r["role"], "result": result}
    entry.update({k: v for k, v in (("pr", pr), ("tasks", tasks), ("env", env)) if v})
    return entry


def round_records(text: object) -> Iterator[dict[str, str]]:
    """The rows of every `# metrics:round` block in text, as dicts keyed by the header. A block ends at the first blank line, `#` line
    or fence (as agent_metrics._parse_block ends it, #1156). A row without a whole-number pr and round (ASCII digits, as
    agent_metrics.INT) is skipped, never an error."""
    lines = text.splitlines() if isinstance(text, str) else []
    for start, line in enumerate(lines):
        marker = agent_metrics.MARKER.match(line)
        if not marker or marker.group(1) != "round":
            continue
        end = start + 1
        while end < len(lines) and lines[end].strip() and not lines[end].lstrip().startswith(("```", "#")):
            end += 1
        for rec in csv.DictReader(io.StringIO("\n".join(lines[start + 1 : end]))):
            if all(agent_metrics.INT.match(rec.get(k) or "") for k in ("pr", "round")):
                yield rec


def primary_rounds(pr: str, batch: str, run: Run, cache: dict[str, Rounds]) -> Rounds:
    """{reviewer session: [rounds]} of a PR from round_rows.py, or its error message; one call per PR."""
    if pr not in cache:
        code, out, err = run([*PY, str(HERE / "round_rows.py"), "--pr", pr, "--batch", batch])
        rounds: dict[str, list[int]] = {}
        try:
            for rec in round_records(out) if code == 0 else ():
                rounds.setdefault(rec["reviewer_session"], []).append(int(rec["round"]))
            cache[pr] = (None if code == 0 else message(err), rounds)
        except (KeyError, ValueError):
            cache[pr] = ("its answer is not metrics:round blocks", {})
    return cache[pr]


def issue_comments(repo: str, issue: int, run: Run, then: str, what: str = "state issue") -> list[Any]:
    """Every comment of one issue (REST, 100 a page), or a SweepError that ends with `then`."""
    comments: list[Any] = []
    for page in range(1, 101):
        code, out, err = run(["gh", "api", f"repos/{repo}/issues/{issue}/comments?per_page=100&page={page}"])
        try:
            got = json.loads(out) if code == 0 else None
            if not isinstance(got, list):
                raise ValueError
        except ValueError:
            raise SweepError(f"{what} {issue}: comments page {page} not read ({message(err or out)}); {then}") from None
        comments += got
        if len(got) < 100:
            return comments
    raise SweepError(f"{what} {issue}: more than 100 pages of comments; {then}")


def both_issues(repo: str, previous: int | None, issue: int, run: Run, then: str) -> list[Any]:
    """The comments of the state issue, after those of the previous one when there was a rotation (#1160)."""
    old = issue_comments(repo, previous, run, then) if previous else []
    return [*old, *issue_comments(repo, issue, run, then)]


def metrics_open_and_all(repo: str, run: Run, then: str) -> tuple[list[int], list[int]]:
    """(open numbers, all numbers) of the metrics issues (agent_metrics.metrics_issues through this runner), or a SweepError."""

    def get(path: str) -> Any:
        code, out, err = run(["gh", "api", path])
        if code != 0:
            raise OSError(message(err or out))
        return json.loads(out)

    try:
        found: tuple[list[int], list[int]] = agent_metrics.metrics_issues(SimpleNamespace(get=get), repo)  # type: ignore[no-untyped-call]  # justified: agent_metrics is not typed yet
        return found
    except ValueError as e:
        raise SweepError(f"{e}; {then}") from None


def row_comments(repo: str, previous: int | None, issue: int, run: Run, then: str, metrics: list[int] | None = None) -> list[Any]:
    """Where posted rows are (M1-289): the state issues' comments, then those of every metrics issue, open or closed
    (`metrics`: their numbers, when the caller has listed them)."""
    found = both_issues(repo, previous, issue, run, then)
    for n in metrics_open_and_all(repo, run, then)[1] if metrics is None else metrics:
        found += issue_comments(repo, n, run, then, "metrics issue")
    return found


def posted_rounds(repo: str, previous: int | None, issue: int, run: Run) -> set[tuple[int, int]]:
    """{(pr, round)} the state and metrics issues' comments already hold (R1-02 of #1151: a session left in the body is planned again), or a SweepError.
    round_records skips a row that is not a whole number, so every row it gives is safe for int()."""
    return {
        (int(r["pr"]), int(r["round"]))
        for c in row_comments(repo, previous, issue, run, "plan nothing")
        for r in round_records(c.get("body") if isinstance(c, dict) else None)
    }


HANDOVER_HEAD = re.compile(r"\s*`?handover(?![\w-])(?!\s+addendum\b)")  # a `handover` comment; an addendum is none (as orch_wake.py)
TAKEOVER_HEAD = re.compile(r"\s*`?takeover`?[ \t]*:")  # a §5.3 claim; the dead holder is named after the claimant
SESSION_ID = re.compile(r"(?<![A-Za-z0-9_-])session_[A-Za-z0-9]+(?![A-Za-z0-9_-])")


def handover_figures(session: str, comments: list[Any]) -> dict[str, str]:
    """{flag key: figure} from the `handover-metrics:` line of `session`'s own handover comment (the first session id of its first line is
    the session); `unknown` is left out. No handover but a takeover that names the session as dead (§5.3) gives {} (all three unknown).
    Otherwise a SweepError naming the session when there is no such comment or its line is missing or malformed (#1167)."""

    def first(body: str) -> str | None:
        m = SESSION_ID.search(body.split("\n", 1)[0])
        return m.group(0) if m else None

    bodies: list[tuple[dict[str, Any], str]] = [(c, c["body"]) for c in reversed(comments) if isinstance(c, dict) and isinstance(c.get("body"), str)]
    for c, body in bodies:
        if HANDOVER_HEAD.match(body) and first(body) == session:
            figures, error = agent_metrics.handover_figures(body)
            if error:
                raise SweepError(f"{session}: its handover comment {c.get('id')}: {error}")
            assert figures is not None  # agent_metrics gives None only together with an error
            return {k: figures[k] for k in HANDOVER if figures.get(k)}
    own = re.compile(rf"(?<![A-Za-z0-9_-]){re.escape(session)}(?![A-Za-z0-9_-])")
    if any(TAKEOVER_HEAD.match(b) and first(b) != session and own.search(b) for _, b in bodies):
        return {}
    raise SweepError(
        f"{session}: no handover comment on the state issue (or the previous one, --previous-issue) names this session first on its first line, "
        "and no takeover comment names it as dead; an orchestrator row needs its handover-metrics"
    )


def plan_main(args: list[str], run: Run) -> str:
    ap = argparse.ArgumentParser(prog="session_sweep.py plan", add_help=False)
    ap.add_argument("--state", required=True)
    ap.add_argument("--dir", required=True)
    ap.add_argument("--issue", required=True, type=int)
    ap.add_argument("--repo")
    ap.add_argument("--previous-issue", type=int)
    ap.add_argument("--date", default=datetime.now(UTC).date().isoformat())
    try:
        a = ap.parse_args(args)
        datetime.strptime(a.date, "%Y-%m-%d")
    except (SystemExit, ValueError):
        raise SweepError(PLAN_USAGE) from None
    out_dir = Path(a.dir)
    if not out_dir.is_dir():
        raise SweepError(f"{a.dir}: not a directory; make it first")
    rows = [r for r in state_rows(a.state) if state_body.ARCHIVE_RX.match(r.get("expects", ""))]
    if not rows:
        raise SweepError(f"{a.state}: no session row has an `expects` that starts with archive; nothing to plan")
    problems: list[str] = []
    sessions: list[dict[str, Any]] = []
    cache: dict[str, Rounds] = {}
    skipped: dict[str, str] = {}
    posted: set[tuple[int, int]] | None = None
    state_log: list[Any] | None = None
    for r in rows:
        entry = planned_session(r, a.date, problems)
        if r["role"] == "orchestrator":
            try:
                if state_log is None:
                    state_log = both_issues(state_repo(a.repo), a.previous_issue, a.issue, run, "plan nothing")
                entry.update(handover_figures(r["id"], state_log))
            except SweepError as e:
                problems.append(str(e))
        if r["role"] in ROUND_ROLES and entry.get("pr") and entry.get("batch"):
            error, rounds = primary_rounds(entry["pr"], entry["batch"], run, cache)
            found = rounds.get(r["id"], [])
            if error:
                problems.append(f"{r['id']}: round rows for PR {entry['pr']}: {error}")
            elif len(found) > 1:
                problems.append(f"{r['id']}: primary reviewer of rounds {', '.join(map(str, found))} of PR {entry['pr']}; post one")
            elif found:
                if posted is None:
                    posted = posted_rounds(state_repo(a.repo), a.previous_issue, a.issue, run)
                if (int(entry["pr"]), found[0]) in posted:
                    skipped[r["id"]] = f"round {found[0]} of PR {entry['pr']} already posted"
                else:
                    entry["round"] = found[0]
        sessions.append(entry)
    previous = {"previous_issue": a.previous_issue} if a.previous_issue else {}
    spec = {"issue": a.issue, **previous, **({"repo": a.repo} if a.repo else {}), "sessions": sessions}
    try:
        check_spec(spec, "plan")
    except SweepError as e:
        problems.append(str(e))
    if problems:
        raise SweepError("\n".join(dict.fromkeys(problems)))
    (out_dir / "spec.json").write_text(json.dumps(spec, indent=2), encoding="utf-8")
    lines = []
    for s in sessions:
        line = f"{s['id']} | session-row {' '.join(row_flags(s))}"
        if "round" in s:
            line += f" | round_rows --pr {s['pr']} --batch {s['batch']} --round {s['round']}"
        elif s["id"] in skipped:
            line += f" | {skipped[s['id']]}"
        if s["role"] != "orchestrator" and reuse_reply(out_dir, s["id"]):  # an orchestrator has turns after the handover sweep
            line += " | reply saved"
        lines.append(line + "\n")
    return "".join(lines)


def reuse_reply(out_dir: Path, sid: str) -> bool:
    """Copies the newest reply of `sid` that a sweep saved beside `out_dir` to DIR/ID.json, its time kept, if it is at most
    REUSE_SECONDS old, holds that id and a bucket that is not working (#1020). False: get_session is needed. A newest reply
    already in `out_dir` is never overwritten."""
    out_dir = out_dir.resolve()
    try:
        saved_at, path = max((p.stat().st_mtime, p) for p in out_dir.parent.glob(f"sweep.*/{sid}.json"))
        # only the newest counts: a later `working` reply outdates an idle one
        if path.parent == out_dir or not 0 <= time.time() - saved_at <= REUSE_SECONDS:
            return False
        body = unwrap(load(path))
        ok = isinstance(body, dict) and body.get("id") == sid
        if not ok or strip(body.get("status_bucket"), "SESSION_STATUS_BUCKET_") not in set(BUCKET_ORDER) - {"working"}:
            return False
        shutil.copy2(path, out_dir / f"{sid}.json")
    except (ValueError, SweepError, OSError):  # ValueError: max() of no file
        return False
    return True


def row_flags(s: dict[str, Any]) -> list[str]:
    text = {k: " ".join(map(str, v)) if isinstance(v, list) else str(v) for k, v in s.items()}
    return [x for k in (*REQUIRED, *OPTIONAL) if k in s for x in (f"--{k.replace('_', '-')}", text[k])]


def state_repo(given: str | None) -> str:
    """The repository of the state issue: the one given, else this checkout's (a SweepError naming the way out)."""
    try:
        return given or repo_slug.resolve(owner="bondo")
    except repo_slug.RepoSlugError as e:
        raise SweepError(f"repo: {e}; give repo in the spec (plan: --repo)") from e


def post_main(args: list[str], run: Run) -> str:
    ap = argparse.ArgumentParser(prog="session_sweep.py post", add_help=False)
    ap.add_argument("spec")
    ap.add_argument("--dir", required=True)
    try:
        a = ap.parse_args(args)
    except SystemExit:
        raise SweepError("post: usage: post SPEC_JSON --dir DIR") from None
    spec, out_dir = load_spec(a.spec), Path(a.dir)
    replies = {s["id"]: out_dir / f"{s['id']}.json" for s in spec["sessions"]}
    missing = [str(p) for p in replies.values() if not p.is_file()]
    if missing:
        raise SweepError("no saved get_session reply for: " + ", ".join(missing) + "; call get_session, then collect (by hand, unchanged, only if it refuses)")
    wrong = []
    for sid, path in replies.items():
        body = unwrap(load(path))
        got = body.get("id") if isinstance(body, dict) else None
        if got != sid:
            wrong.append(f"{path} holds the reply of {got!r}, not {sid}")
    if wrong:
        raise SweepError("; ".join(wrong) + "; run collect, and save a reply by hand only if it refuses, unchanged and under its own id")
    old = [str(p) for p in replies.values() if time.time() - p.stat().st_mtime > POST_SECONDS]
    if old:
        raise SweepError(f"saved more than {POST_SECONDS // 60} minutes ago: {', '.join(old)}; call get_session again and run collect")
    repo = state_repo(spec.get("repo"))
    lines: list[str] = []
    rows: list[tuple[str, str]] = []
    rounds: list[str] = []
    notes: dict[str, list[str]] = {}
    failures: list[str] = []
    want = 0
    for s in spec["sessions"]:
        sid = s["id"]
        if line_of(replies[sid])[0] == "working":
            lines.append(f"{sid} | skipped: working")
            continue
        code, out, err = run([*PY, str(HERE / "agent_metrics.py"), "session-row", str(replies[sid]), *row_flags(s)])
        if code != 0:
            lines.append(f"{sid} | skipped: {message(err)}")
            continue
        rows.append((sid, out))
        notes[sid] = [x.strip() for x in err.splitlines() if x.strip()]
        if "round" in s:
            want += 1
            code, out, err = run([*PY, str(HERE / "round_rows.py"), "--pr", str(s["pr"]), "--batch", str(s["batch"]), "--round", str(s["round"])])
            if code == 0:
                rounds.append(out)
            else:
                failures.append(f"{sid} | round rows: {message(err)}")
    comment = "\n".join([out for _, out in rows] + rounds)
    problems = failures + block_problems(comment, "comment", len(rows), want)
    if problems:
        raise SweepError("\n".join(problems))
    report = "".join(f"{line}\n" for line in lines)
    if not rows:
        return report
    then = "post nothing, archive nothing"
    opened, numbers = metrics_open_and_all(repo, run, then)
    if len(opened) > 1:
        raise SweepError(f"{agent_metrics.metrics_note(opened)}; {then}")  # type: ignore[no-untyped-call]  # justified: agent_metrics is not typed yet
    target = opened[0] if opened else spec["issue"]
    if note := agent_metrics.metrics_note(opened):  # type: ignore[no-untyped-call]  # justified: agent_metrics is not typed yet
        report = f"{note}\n{report}"
    comments = out_dir / "posted-comments.json"
    found = row_comments(repo, spec.get("previous_issue"), spec["issue"], run, then, numbers)
    comments.write_text(json.dumps(found), encoding="utf-8")
    report += re_archives("comment", "\n".join(out for _, out in rows), [str(comments)])  # M1-268.1: a lower row refuses the post
    path = out_dir / "comment.md"
    path.write_text(comment, encoding="utf-8")
    code, out, err = run(["gh", "api", f"repos/{repo}/issues/{target}/comments", "-F", f"body=@{path}"])
    try:
        cid = json.loads(out)["id"] if code == 0 else None
    except (ValueError, KeyError, TypeError):
        cid = None
    if not isinstance(cid, int):
        raise SweepError(f"the comment was not posted ({message(err or out)}); archive nothing")
    saved = {"comment": cid, "issue": spec["issue"], "repo": repo, "ids": [sid for sid, _ in rows], "notes": notes}
    (out_dir / "posted.json").write_text(json.dumps(saved), encoding="utf-8")
    archive = "".join(f"archive {sid}\n" for sid, _ in rows)
    return f"{report}comment {cid}\n{archive}" + "".join(f"{sid} | model note: {n}\n" for sid, found in notes.items() for n in found)


STATE_USAGE = "state: usage: state --dir DIR --archived ID..."


def load_posted(path: Path) -> dict[str, Any]:
    """DIR/posted.json as `post` saved it, checked field by field: a hand-made or damaged one is refused, never guessed at."""
    saved: dict[str, Any] = load(path)
    ok = (
        isinstance(saved, dict)
        and all(isinstance(saved.get(k), int) and not isinstance(saved.get(k), bool) and saved[k] >= 1 for k in ("comment", "issue"))
        and isinstance(saved.get("repo"), str)
        and repo_slug.valid(saved["repo"])
        and isinstance(saved.get("ids"), list)
        and all(isinstance(i, str) and ID_RE.fullmatch(i) for i in saved["ids"])
        and isinstance(saved.get("notes", {}), dict)
    )
    if not ok:
        raise SweepError(f"{path}: not what `post` saves (comment, issue, repo, ids); run post again")
    return saved


def state_main(args: list[str], run: Run) -> str:
    if len(args) < 3 or args[0] != "--dir" or args[2] != "--archived" or args[1].startswith("--"):
        raise SweepError(STATE_USAGE)
    out_dir, archived = Path(args[1]), args[3:]
    saved = load_posted(out_dir / "posted.json")
    unposted = [i for i in archived if i not in saved["ids"]]
    if unposted:
        raise SweepError("; ".join(f"{i}: no posted row in {out_dir / 'posted.json'}, so no state edit" for i in unposted))
    lines: list[str] = []
    failed = False
    for sid in saved["ids"]:
        if sid not in archived:
            lines.append(f"{sid} | row posted | not archived")
            continue
        argv = [
            *PY,
            str(HERE / "state_body.py"),
            "archived",
            "--session",
            sid,
            "--sweep-comment",
            str(saved["comment"]),
            "--issue",
            str(saved["issue"]),
            "--repo",
            saved["repo"],
        ]
        code, _, err = run(argv)
        failed = failed or code != 0
        lines.append(f"{sid} | row posted | " + ("archived" if code == 0 else f"refused: {message(err)}"))
    notes = saved.get("notes", {})
    lines += [f"{sid} | model note: {n}" for sid in saved["ids"] for n in notes.get(sid, [])]
    out = "".join(f"{line}\n" for line in lines)
    if failed:
        sys.stdout.write(out)
        raise SweepError("state: a state row was not dropped; the lines above name it")
    return out


def main(argv: list[str], run: Run = run_cmd) -> int:
    commands: dict[str, Callable[[list[str]], str]] = {
        "collect": collect_main,
        "ids": ids_main,
        "lines": lines_main,
        "check-archive": check_archive_main,
        "plan": lambda a: plan_main(a, run),
        "post": lambda a: post_main(a, run),
        "state": lambda a: state_main(a, run),
    }
    if not argv or argv[0] not in commands:
        print(__doc__, file=sys.stderr)
        return 2
    try:
        out = commands[argv[0]](argv[1:])
    except SweepError as e:
        print(e, file=sys.stderr)
        return 1
    sys.stdout.write(out)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
