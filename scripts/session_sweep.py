"""Formatter for the session sweep (agents/prompts/session-sweep.md, Mode: sweep; M2-82). Run: python3 -I scripts/session_sweep.py

The MCP session tools cannot be called from a script, so the sweep subagent makes the calls, saves each reply as JSON and runs:
  session_sweep.py ids PAGE_JSON...     the ids to fetch from the saved list_sessions pages: rows tagged tally:* or listicles:*
                                        whose bucket is not completed, one per line, each once
  session_sweep.py lines REPLY_JSON...  the sweep lines from the saved get_session replies (completed ones are kept), sorted by
                                        bucket, then the count line
A file is bare JSON or one <other-session nonce="N"> block around it (#906; the preamble and the closing tag are dropped).
  session_sweep.py check-archive FILE --sessions N --rounds M
                                        the archive comment file holds exactly N `# metrics:session` and M `# metrics:round` blocks:
                                        exit 1 naming the counts otherwise (M1-261)
  session_sweep.py plan SPEC_JSON       Mode: archive (M1-262): the ids to fetch with get_session, one per line, from the orchestrator's spec
  session_sweep.py post SPEC_JSON --dir DIR [--dry-run]
                                        session-row and round rows from the replies saved as DIR/<id>.json, the check, one comment on
                                        the state issue; prints the skipped lines, `comment ID` and one `archive ID` line per row
  session_sweep.py state --dir DIR --archived ID...
                                        after archive_session: drops each archived session's state row (state_body.py archived), prints
                                        the report lines
A list_sessions page may end with one note after the closing tag ("More rows exist...", dropped); a get_session reply may not.
A file that is not valid JSON or has not the expected shape is an error naming it: exit 1, nothing printed.
"""

import argparse
import json
import re
import subprocess
import sys
from decimal import Decimal
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import agent_metrics  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above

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
            if (isinstance(sid, str) and sid and sid not in seen and strip(r.get("status_bucket"), "SESSION_STATUS_BUCKET_") != "completed"
                    and any(t.startswith(TAG_PREFIXES) for t in tags_of(r))):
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
    fields = [sid, role, strip(body.get("session_status"), "SESSION_STATUS_"), bucket, context_text(body), cost_text(body),
              action_text(body), needs_text(body)]
    return bucket, " | ".join(fields)


def lines_main(paths):
    kept = [line_of(p) for p in paths]
    rank = {b: i for i, b in enumerate(BUCKET_ORDER)}
    kept.sort(key=lambda item: rank.get(item[0], len(rank)))  # stable: the given order within a bucket
    working = sum(b == "working" for b, _ in kept)
    bad = sum(b in ("blocked", "failed") for b, _ in kept)
    return "".join(f"{line}\n" for _, line in kept) + f"{len(kept)} sessions, {working} working, {bad} blocked or failed\n"


def block_problems(text, label, sessions, rounds):
    problems = []
    for kind, want in (("session", sessions), ("round", rounds)):
        have = text.count(f"# metrics:{kind}")
        if have != want:
            problems.append(f"{label}: {have} of {want} requested {kind} blocks; do not post it, rerun the missing step and report which")
    return problems


def check_archive_main(args):
    """check-archive FILE --sessions N --rounds M: the archive comment holds exactly N session blocks and M round blocks."""
    if not args or args[0].startswith("--"):
        raise SweepError("check-archive: usage: check-archive FILE --sessions N --rounds M")
    path, flags = args[0], args[1:]
    if len(flags) % 2:
        raise SweepError("check-archive: usage: check-archive FILE --sessions N --rounds M")
    want = {}
    for name, value in zip(flags[::2], flags[1::2], strict=True):
        if name not in ("--sessions", "--rounds") or not value.isdigit() or name in want:
            raise SweepError(f"check-archive: bad argument {name} {value}")
        want[name] = int(value)
    if set(want) != {"--sessions", "--rounds"}:
        raise SweepError("check-archive: usage: check-archive FILE --sessions N --rounds M")
    try:
        text = Path(path).read_text(encoding="utf-8")
    except OSError as e:
        raise SweepError(f"{path}: cannot read ({e.strerror})") from e
    problems = block_problems(text, path, want["--sessions"], want["--rounds"])
    if problems:
        raise SweepError("\n".join(problems))
    return ""


# Mode: archive (M1-262). The orchestrator's spec is JSON; every flag, row, comment and state edit below is built from it and from the
# saved replies, so the agent only makes the MCP calls and saves.
REQUIRED = ("date", "batch", "role", "result")
OPTIONAL = ("pr", "tasks", "env", "effort", "handoffs", "verify_fails", "ci_red_runs", "post_cap_commits", "owner_interventions",
            "context_pct_first_checkin", "context_pct_handover", "checkin_turns")
ROUND_ROLES = ("reviewer", "recheck-reviewer")
ID_RE = re.compile(r"[A-Za-z0-9_-]+")


def run_cmd(argv):
    try:
        p = subprocess.run(argv, capture_output=True, text=True, timeout=300, check=False)
    except (OSError, subprocess.TimeoutExpired) as e:
        return 1, "", f"{argv[0]}: {e}"
    return p.returncode, p.stdout, p.stderr


def script(name, *args):
    return [sys.executable, "-I", str(HERE / name), *args]


def message(text):
    return " / ".join(line.strip() for line in text.strip().splitlines()) or "failed without a message"


def session_problems(s, seen):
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


def load_spec(path):
    spec = load(path)
    if not isinstance(spec, dict):
        raise SweepError(f"{path}: expected a JSON object")
    problems = [f"{path}: unknown key {k}" for k in spec if k not in ("issue", "repo", "sessions")]
    issue = spec.get("issue")
    if not isinstance(issue, int) or isinstance(issue, bool) or issue < 1:
        problems.append(f"{path}: issue must be the state issue number")
    if "repo" in spec and not (isinstance(spec["repo"], str) and repo_slug.valid(spec["repo"])):
        problems.append(f"{path}: repo must be OWNER/NAME")
    sessions = spec.get("sessions")
    if not isinstance(sessions, list) or not sessions:
        problems.append(f"{path}: sessions must be a non-empty list")
    else:
        seen = []
        for s in sessions:
            problems += session_problems(s, seen)
            seen.append(s.get("id") if isinstance(s, dict) else None)
    if problems:
        raise SweepError("\n".join(problems))
    return spec


def plan_main(args):
    if len(args) != 1:
        raise SweepError("plan: usage: plan SPEC_JSON")
    return "".join(f"{s['id']}\n" for s in load_spec(args[0])["sessions"])


def row_flags(s):
    flags = []
    for key in (*REQUIRED, *OPTIONAL):
        if key in s:
            value = s[key]
            flags += [f"--{key.replace('_', '-')}", " ".join(map(str, value)) if isinstance(value, list) else str(value)]
    return flags


def write_all(path, text):
    try:
        path.write_text(text, encoding="utf-8")
    except OSError as e:
        raise SweepError(f"{path}: cannot write ({e.strerror})") from e


def post_main(args, run):
    ap = argparse.ArgumentParser(prog="session_sweep.py post", add_help=False)
    ap.add_argument("spec")
    ap.add_argument("--dir", required=True)
    ap.add_argument("--dry-run", action="store_true")
    try:
        a = ap.parse_args(args)
    except SystemExit:
        raise SweepError("post: usage: post SPEC_JSON --dir DIR [--dry-run]") from None
    spec, out_dir = load_spec(a.spec), Path(a.dir)
    replies = {s["id"]: out_dir / f"{s['id']}.json" for s in spec["sessions"]}
    missing = [str(p) for p in replies.values() if not p.is_file()]
    if missing:
        raise SweepError("no saved get_session reply for: " + ", ".join(missing) + "; call get_session and save the reply unchanged first")
    lines, rows, rounds, notes, failures = [], [], [], {}, []
    for s in spec["sessions"]:
        sid = s["id"]
        if line_of(replies[sid])[0] == "working":
            lines.append(f"{sid} | skipped: working")
            continue
        code, out, err = run(script("agent_metrics.py", "session-row", str(replies[sid]), *row_flags(s)))
        if code != 0:
            lines.append(f"{sid} | skipped: {message(err)}")
            continue
        rows.append((sid, out))
        notes[sid] = [x.strip() for x in err.splitlines() if x.strip()]
        if "round" in s:
            code, out, err = run(script("round_rows.py", "--pr", str(s["pr"]), "--batch", str(s["batch"]), "--round", str(s["round"])))
            if code == 0:
                rounds.append(out)
            else:
                failures.append(f"{sid} | round rows: {message(err)}")
    comment = "\n".join([out for _, out in rows] + rounds)
    problems = failures + (block_problems(comment, "comment", len(rows), sum("round" in s for s in spec["sessions"] if s["id"] in dict(rows)))
                           if rows else [])
    if problems:
        raise SweepError("\n".join(problems))
    report = "".join(f"{line}\n" for line in lines)
    if not rows:
        return report
    path = out_dir / "comment.md"
    write_all(path, comment)
    if a.dry_run:
        return report + f"dry run: comment in {path}, nothing posted\n"
    repo = spec.get("repo") or repo_slug.resolve(owner="bondo")
    code, out, err = run(["gh", "api", f"repos/{repo}/issues/{spec['issue']}/comments", "-F", f"body=@{path}"])
    try:
        cid = json.loads(out)["id"] if code == 0 else None
    except (ValueError, KeyError, TypeError):
        cid = None
    if not isinstance(cid, int):
        raise SweepError(f"the comment was not posted ({message(err or out)}); archive nothing")
    posted = {"comment": cid, "issue": spec["issue"], "repo": repo, "sessions": [sid for sid, _ in rows], "notes": notes}
    write_all(out_dir / "posted.json", json.dumps(posted))
    return report + f"comment {cid}\n" + "".join(f"archive {sid}\n" for sid, _ in rows)


def state_main(args, run):
    ap = argparse.ArgumentParser(prog="session_sweep.py state", add_help=False)
    ap.add_argument("--dir", required=True)
    ap.add_argument("--archived", nargs="*", default=[])
    try:
        a = ap.parse_args(args)
    except SystemExit:
        raise SweepError("state: usage: state --dir DIR --archived ID...") from None
    path = Path(a.dir) / "posted.json"
    try:
        posted = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        raise SweepError(f"{path}: no posted comment to work from ({e}); run post first") from e
    unknown = [sid for sid in a.archived if sid not in posted["sessions"]]
    if unknown:
        raise SweepError(f"{', '.join(unknown)}: no row in comment {posted['comment']}; only {', '.join(posted['sessions'])} may be archived")
    lines, failed = [], False
    for sid in posted["sessions"]:
        line = f"{sid} | row posted | " + ("archived" if sid in a.archived else "not archived")
        if sid in a.archived:
            code, _, err = run(script("state_body.py", "archived", "--session", sid, "--sweep-comment", str(posted["comment"]),
                                      "--issue", str(posted["issue"]), "--repo", posted["repo"]))
            if code != 0:
                failed = True
                line += f" | state: {message(err)}"
        notes = posted["notes"].get(sid, [])
        lines.append(line + "".join(f" | model note: {n}" for n in notes))
    text = "".join(f"{line}\n" for line in lines) + f"comment {posted['comment']}\n"
    if failed:
        sys.stdout.write(text)
        raise SweepError("a state edit failed: the rows above name it; the session is archived, fix its row with state_body.py")
    return text


def main(argv, run=run_cmd):
    commands = {"ids": ids_main, "lines": lines_main, "check-archive": check_archive_main, "plan": plan_main,
                "post": lambda a: post_main(a, run), "state": lambda a: state_main(a, run)}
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
