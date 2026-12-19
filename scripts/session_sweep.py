"""Formatter for the session sweep (agents/prompts/session-sweep.md, Mode: sweep; M2-82). Run: python3 -I scripts/session_sweep.py

The MCP session tools cannot be called from a script, so the sweep subagent makes the calls, saves each reply as JSON and runs:
  session_sweep.py ids PAGE_JSON...     the ids to fetch from the saved list_sessions pages: rows tagged tally:* or listicles:*
                                        whose bucket is not completed, one per line, each once
  session_sweep.py lines REPLY_JSON...  the sweep lines from the saved get_session replies (completed ones are kept), sorted by
                                        bucket, then the count line
A file is bare JSON or one <other-session nonce="N"> block around it (#906; the preamble and the closing tag are dropped).
  session_sweep.py check-archive FILE --sessions N --rounds M [--posted COMMENTS_JSON]...
                                        the archive comment file holds exactly N `# metrics:session` and M `# metrics:round` blocks:
                                        exit 1 naming the counts otherwise (M1-261). With --posted (saved `gh api` comment lists of the
                                        state issue) it prints `re-archive: <id> supersedes <comment id>` for a session that already has
                                        a posted row (`identical to` for the same figures) and exits 1 for a lower cost or token count (M1-268)
A list_sessions page may end with one note after the closing tag ("More rows exist...", dropped); a get_session reply may not.
A file that is not valid JSON or has not the expected shape is an error naming it: exit 1, nothing printed.
"""

import sys
from decimal import Decimal
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import agent_metrics  # noqa: E402  # justified: must follow the sys.path insert above

BUCKET_ORDER = ("failed", "blocked", "working", "review_ready", "completed")
TAG_PREFIXES = ("tally:", "listicles:")
MAX_WORDS = 15


class SweepError(Exception):
    pass


def load(path, allow_after=False):
    try:
        return agent_metrics.load_reply(path, allow_after)
    except OSError as e:
        raise SweepError(f"{path}: cannot read ({e.strerror})") from e
    except ValueError as e:
        raise SweepError(f"{path}: not valid JSON ({e})") from e


def unwrap(data):
    return data["ccr"] if isinstance(data, dict) and isinstance(data.get("ccr"), dict | list) else data


def rows_of(path):
    data = unwrap(load(path, allow_after=True))  # a list_sessions page may end with a 'More rows exist' line
    if isinstance(data, dict):
        data = next((data[k] for k in ("data", "sessions", "items") if k in data), None)
        data = unwrap(data) if isinstance(data, dict) else data
    if not isinstance(data, list) or not all(isinstance(r, dict) for r in data):
        raise SweepError(f"{path}: expected a list_sessions page (a list of session rows, or an object holding one under data)")
    return data


def strip(value, prefix):
    return value.removeprefix(prefix).lower() if isinstance(value, str) and value else "?"


def tags_of(body):
    tags = body.get("tags")
    return [t for t in tags if isinstance(t, str)] if isinstance(tags, list) else []


def ids_main(paths):
    seen = []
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


def cost_text(body):
    em = body.get("external_metadata")
    usage = em.get("usage") if isinstance(em, dict) else None
    value = usage.get("cost_usd") if isinstance(usage, dict) else None
    if isinstance(value, Decimal):
        return format(value, "f")
    if isinstance(value, int) and not isinstance(value, bool) or isinstance(value, str) and value.strip():
        return str(value)
    return "?"


def context_text(body):
    em = body.get("external_metadata")
    usage = em.get("context_usage") if isinstance(em, dict) else None
    used, size = (usage.get("used_tokens"), usage.get("max_tokens")) if isinstance(usage, dict) else (None, None)
    if not all(isinstance(n, int) and not isinstance(n, bool) for n in (used, size)) or used <= 0 or size <= 0:
        return "?"
    return str((200 * used + size) // (2 * size))  # round half up, whole numbers only


def action_text(body):
    summary = body.get("post_turn_summary")
    summary = summary if isinstance(summary, dict) else {}
    text = next((v for v in (summary.get("recent_action"), body.get("task_summary")) if isinstance(v, str) and v.strip()), "")
    words = text.replace("|", " ").split()[:MAX_WORDS]
    if body.get("connection_status") == "disconnected":
        words.append("disconnected")
    em = body.get("external_metadata")
    served = em.get("last_served_model") if isinstance(em, dict) else None
    configured = body.get("configured_model")
    if isinstance(served, str) and served and isinstance(configured, str) and configured and not agent_metrics._same_model(configured, served):
        words.append("fallback")
    return " ".join(words) or "?"


def needs_text(body):
    summary = body.get("post_turn_summary")
    value = summary.get("needs_action") if isinstance(summary, dict) else None
    return " ".join(value.replace("|", " ").split()) or "none" if isinstance(value, str) else "none"


def line_of(path):
    body = unwrap(load(path))
    sid = body.get("id") if isinstance(body, dict) else None
    if not isinstance(sid, str) or not sid:
        raise SweepError(f"{path}: not a get_session reply (no id)")
    role = next((t.removeprefix("role:") for t in tags_of(body) if t.startswith("role:") and t != "role:"), "?")
    bucket = strip(body.get("status_bucket"), "SESSION_STATUS_BUCKET_")
    fields = [sid, role, strip(body.get("session_status"), "SESSION_STATUS_"), bucket, context_text(body), cost_text(body), action_text(body), needs_text(body)]
    return bucket, " | ".join(fields)


def lines_main(paths):
    kept = [line_of(p) for p in paths]
    rank = {b: i for i, b in enumerate(BUCKET_ORDER)}
    kept.sort(key=lambda item: rank.get(item[0], len(rank)))  # stable: the given order within a bucket
    working = sum(b == "working" for b, _ in kept)
    bad = sum(b in ("blocked", "failed") for b, _ in kept)
    return "".join(f"{line}\n" for _, line in kept) + f"{len(kept)} sessions, {working} working, {bad} blocked or failed\n"


def check_archive_main(args):
    """check-archive FILE --sessions N --rounds M [--posted COMMENTS_JSON]...: the archive comment holds exactly N session blocks and
    M round blocks; with --posted, each session that already has a posted row is reported (M1-268)."""
    usage = "check-archive: usage: check-archive FILE --sessions N --rounds M [--posted COMMENTS_JSON]..."
    if not args or args[0].startswith("--"):
        raise SweepError(usage)
    path, flags = args[0], args[1:]
    if len(flags) % 2:
        raise SweepError(usage)
    want, posted_files = {}, []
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
    problems = []
    for kind, flag in (("session", "--sessions"), ("round", "--rounds")):
        have = text.count(f"# metrics:{kind}")
        if have != want[flag]:
            problems.append(f"{path}: {have} of {want[flag]} requested {kind} blocks; do not post it, rerun the missing step and report which")
    if problems:
        raise SweepError("\n".join(problems))
    return re_archives(path, text, posted_files) if posted_files else ""


def re_archives(path, text, posted_files):
    """The `re-archive:` report lines for the session rows of the archive comment text that a posted comment already has (M1-268).
    A row with a lower cost or token count than the posted one is an error: do not post it."""
    posted, errors = agent_metrics.posted_sessions(posted_files)
    rows, row_errors = agent_metrics.build([text], [path], only=("session",))
    errors += row_errors
    lines = []
    for row in rows:
        entry = posted.get(row["session_id"])
        if entry is None or not row["session_id"]:
            continue
        verdict = agent_metrics.rearchive(entry[1], row)
        if verdict == "lower":
            errors.append(
                f"{path}: session {row['session_id']} has a lower cost or token count than its row posted in comment "
                f"{entry[0]}; do not post it, a re-archive is cumulative"
            )
        else:
            lines.append(f"re-archive: {row['session_id']} " + (f"supersedes {entry[0]}" if verdict == "later" else f"identical to {entry[0]}"))
    if errors:
        raise SweepError("\n".join(errors))
    return "".join(f"{line}\n" for line in lines)


def main(argv):
    commands = {"ids": ids_main, "lines": lines_main, "check-archive": check_archive_main}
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
