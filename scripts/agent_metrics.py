"""Turns the orchestrator's metrics CSV blocks (ORCHESTRATION section 6) into docs/agent-metrics.csv.

Input: text files holding state-issue comment bodies, saved as they were posted. The orchestrator pastes the
numbers from get_session (external_metadata.usage etc.) into the CSV blocks; this script never calls a
network or reads transcripts. A block starts with a marker line, then a header line, then one CSV row per line:

    # metrics:session | metrics:round | metrics:incident | metrics:review | metrics:escaped | metrics:usage
    <header>
    <row>...

A block ends at a blank line, a code fence or another marker line; prose around blocks is ignored. Rows are
single-line CSV (quote fields containing commas). Empty fields mean "unknown"; numbers are never estimated.
Output: one CSV, first column row_type (session, round, incident, review, escaped, usage), other columns empty where they do
not apply, rows sorted deterministically. Input is validated; every problem is reported as `file:line: message`,
exit 1, and nothing is written.

Review rows reuse the disputed, deferred and cost_usd columns that round and session rows also have (the output has
one column per name), so filter by row_type before summing or averaging them.

Usage rows (M1-225): an owner reading of the weekly usage. One `usage` row is read_at (a UTC stamp), percent (a whole number
from 1 to 100), spent_usd (S when it was read, a plain decimal) and resets_at (the window's resetsAt;
read_at lies in the 7 days before it). `calibrate` fits B from them.

Escaped defects (Agent Usage Redesign): a bug found after merge gets the line `Caused by: #N` (N = the PR that caused
it) in its issue and one `escaped` row (date, bug, caused_by, area). No per-PR labels. `--caused-by FILE` reads the line.

Usage: python3 -I scripts/agent_metrics.py [--check] [-o docs/agent-metrics.csv] [input ...]
       python3 -I scripts/agent_metrics.py --caused-by ISSUE_BODY_FILE   (prints N, exit 1 without exactly one such line)
  input defaults to docs/metrics/*.txt. --check exits 1 when the output file differs from what the inputs give.
       python3 -I scripts/agent_metrics.py pacing --help   (the daily pacing cap from saved state-issue comments)
       python3 -I scripts/agent_metrics.py session-row --help   (a saved get_session reply -> the metrics:session row)
       python3 -I scripts/agent_metrics.py reading --help   (an owner usage reading -> the metrics:usage row)
       python3 -I scripts/agent_metrics.py calibrate --help   (fit B from the readings of a window; flags a gap of 15 points or more)
       python3 -I scripts/agent_metrics.py ledger-add --help   (saved comments -> the append-only cost ledger, M1-226)
       python3 -I scripts/agent_metrics.py unrowed --help   (idle or completed sessions with no metrics:session row)
       python3 -I scripts/agent_metrics.py digest --week YYYY-Www   (the R3 weekly digest body from the CSV, M1-240)
       python3 -I scripts/agent_metrics.py ledger --open FILE   (open review runs and those past window_end, M1-240)
"""

import argparse
import csv
import datetime
import io
import json
import math
import re
import sys
from decimal import Decimal
from fractions import Fraction
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import gh_pages  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import repo_slug  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
MARKER = re.compile(r"^\s*#\s*metrics:(\S*)\s*$")
INT = re.compile(r"^(0|[1-9][0-9]*)$")  # ASCII digits only: \d would accept e.g. Arabic-Indic digits
MONEY = re.compile(r"^[0-9]+(\.[0-9]+)?$")
DATE = re.compile(r"^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
REVIEW_ID = re.compile(r"^R(1|[3-9]|1[0-2])$")  # R1..R12; R2 is not ledgered (docs/reviews/README.md 5.1)
# a context percentage: 0 to 100, one decimal place at most, no leading zero (M1-210)
PERCENT = re.compile(r"^(100(\.0)?|([0-9]|[1-9][0-9])(\.[0-9])?)$")
PERCENT_FIELDS = ("context_pct_first_checkin", "context_pct_handover")
# run_ref: a PR number, an ISO week (2026-W47) or a milestone (M1, M0.5)
RUN_REF = re.compile(r"^([1-9][0-9]*|[0-9]{4}-W(0[1-9]|[1-4][0-9]|5[0-3])|M[0-9]+(\.[0-9]+)?)$")
REVIEW_MAX_LEN = 32

# kind -> (required columns, optional columns). Optional ones came later; older comments may omit them.
SESSION_REQ = ["date", "batch", "pr", "tasks", "role", "session_id", "model", "effort", "result", "cost_usd",
               "input_tokens", "output_tokens", "cache_read_tokens", "cache_write_tokens", "handoffs",
               "verify_fails_before_push", "ci_red_runs"]
HANDOVER_COLUMNS = ["context_pct_first_checkin", "context_pct_handover", "checkin_turns"]  # M1-210
SESSION_OPT = ["env", "post_cap_commits", "owner_interventions", *HANDOVER_COLUMNS]
ROUND_REQ = ["date", "batch", "pr", "round", "reviewer_session", "base_sha", "head_sha", "blocker", "major",
             "minor", "nit", "disputed", "withdrawn", "deferred", "verdict"]
INCIDENT_REQ = ["date", "batch", "session_id", "kind", "impact", "recovery", "prevention"]
REVIEW_REQ = ["date", "review_id", "run_ref", "findings", "acted_on", "ignored", "disputed", "deferred",
              "cost_usd", "window_end"]
ESCAPED_REQ = ["date", "bug", "caused_by", "area"]
USAGE_REQ = ["read_at", "percent", "spent_usd", "resets_at"]
STAMP = re.compile(r"^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$")
ESCAPED_AREAS = ("security-rules", "sync-merge", "release", "risk-high", "process", "general")
CAUSED_BY = re.compile(r"^Caused by: #([1-9][0-9]*)$")
REVIEW_COUNTS = ["findings", "acted_on", "ignored", "disputed", "deferred"]
SCHEMA = {
    "session": (SESSION_REQ, SESSION_OPT),
    "round": (ROUND_REQ, []),
    "incident": (INCIDENT_REQ, []),
    "review": (REVIEW_REQ, []),
    "escaped": (ESCAPED_REQ, []),
    "usage": (USAGE_REQ, []),
}
RENAME = {"incident": {"kind": "incident_kind"}}  # `kind` would clash with the marker word in the output
INT_FIELDS = {"pr", "round", "input_tokens", "output_tokens", "cache_read_tokens", "cache_write_tokens",
              "handoffs", "verify_fails_before_push", "ci_red_runs", "post_cap_commits", "owner_interventions",
              "blocker", "major", "minor", "nit", "disputed", "withdrawn", "deferred", "findings", "acted_on",
              "ignored", "bug", "caused_by", "checkin_turns", "percent"}

COLUMNS = (["row_type", "date", "batch", "pr", "tasks", "role", "session_id", "model", "effort", "env", "result",
            "cost_usd", "input_tokens", "output_tokens", "cache_read_tokens", "cache_write_tokens", "handoffs",
            "verify_fails_before_push", "ci_red_runs", "post_cap_commits", "owner_interventions",
            "context_pct_first_checkin", "context_pct_handover", "checkin_turns", "round", "reviewer_session",
            "base_sha", "head_sha", "blocker", "major", "minor", "nit", "disputed",
            "withdrawn", "deferred", "verdict", "incident_kind", "impact", "recovery", "prevention",
            "review_id", "run_ref", "findings", "acted_on", "ignored", "window_end", "bug", "caused_by", "area",
            "read_at", "percent", "spent_usd", "resets_at"])
TYPE_ORDER = {"session": 0, "round": 1, "incident": 2, "review": 3, "escaped": 4, "usage": 5}


def _parse_date(value):
    """The date for a YYYY-MM-DD string, or None."""
    try:
        return datetime.date.fromisoformat(value) if DATE.match(value) else None
    except ValueError:
        return None


def _check_review(row):
    problems = []
    for field in REVIEW_REQ:
        if field != "cost_usd" and not row.get(field):
            problems.append(f"{field} is required for a review row")
    review_id = row.get("review_id", "")
    if review_id and not REVIEW_ID.match(review_id):
        problems.append(f"review_id {review_id!r} is not R1..R12 (R2 is not ledgered)")
    run_ref = row.get("run_ref", "")
    if run_ref and not RUN_REF.match(run_ref):
        problems.append(f"run_ref {run_ref!r} is not a PR number, an ISO week (2026-W47) or a milestone (M1)")
    start, end = _parse_date(row.get("date", "")), _parse_date(row.get("window_end", ""))
    if row.get("window_end") and end is None:
        problems.append(f"window_end {row['window_end']!r} is not YYYY-MM-DD")
    elif start and end and end < start:
        problems.append(f"window_end {row['window_end']} is before date {row['date']}")
    if all(INT.match(row.get(f, "")) for f in REVIEW_COUNTS):
        n = {f: int(row[f]) for f in REVIEW_COUNTS}
        if n["findings"] != n["acted_on"] + n["ignored"] + n["disputed"] + n["deferred"]:
            problems.append(f"counts do not add up: findings {n['findings']} != acted_on + ignored + disputed "
                            f"+ deferred ({n['acted_on']} + {n['ignored']} + {n['disputed']} + {n['deferred']})")
    return problems


def _check_escaped(row):
    problems = []
    for field in ("bug", "caused_by"):
        value = row.get(field, "")
        if not value:
            problems.append(f"{field} is required for an escaped row")
        elif INT.match(value) and int(value) < 1:
            problems.append(f"{field} {value!r} is not a whole number of 1 or more")
    if row.get("bug") and row.get("bug") == row.get("caused_by"):
        problems.append(f"bug {row['bug']} cannot be caused by itself")
    if row.get("area") not in ESCAPED_AREAS:
        problems.append(f"area {row.get('area')!r} is not one of {', '.join(ESCAPED_AREAS)}")
    return problems


def _check_usage(row):
    problems = []
    for field in USAGE_REQ:
        if not row.get(field):
            problems.append(f"{field} is required for a usage row")
    percent = row.get("percent", "")
    if INT.match(percent) and not 1 <= int(percent) <= 100:
        problems.append(f"percent {percent} is not from 1 to 100 (a reading of 0 fits nothing)")
    moments = {}
    for field in ("read_at", "resets_at"):
        value = row.get(field, "")
        if value:
            try:
                moments[field] = STAMP.match(value) and datetime.datetime.fromisoformat(value.replace("Z", "+00:00"))
            except ValueError:
                moments[field] = None
            if not moments[field]:
                problems.append(f"{field} {value!r} is not a UTC time like 2026-12-14T08:00:00Z")
    read, resets = moments.get("read_at"), moments.get("resets_at")
    if read and resets and not resets - datetime.timedelta(days=7) <= read < resets:
        problems.append(f"read_at {row['read_at']} is outside the window of resets_at {row['resets_at']} "
                        "(from resets_at minus 7 days up to resets_at)")
    return problems


def caused_by(body):
    """N from the one `Caused by: #N` line of an issue body (outside code fences), or None (none, malformed or two different)."""
    found, fenced = set(), False
    for line in body.splitlines():
        if line.lstrip().startswith("```"):
            fenced = not fenced
        elif not fenced and (m := CAUSED_BY.match(line)):
            found.add(int(m.group(1)))
    return found.pop() if len(found) == 1 else None


def _check_values(kind, row):
    problems = []
    date = row.get("date", "")
    if date and _parse_date(date) is None:
        problems.append(f"date {date!r} is not YYYY-MM-DD")
    for field, value in row.items():
        if kind == "review" and len(value) > REVIEW_MAX_LEN:
            problems.append(f"{field} is too long ({len(value)} characters, max {REVIEW_MAX_LEN})")
            continue
        if re.search(r"[\x00-\x1f\x7f]", value):
            problems.append(f"{field} contains a control character")
            continue
        if value != value.strip():
            problems.append(f"{field} has leading or trailing whitespace")
            continue
        if field not in INT_FIELDS and field not in ("cost_usd", "spent_usd") and value and value[0] in "=+-@":
            problems.append(f"{field} starts with {value[0]!r} (spreadsheet formula risk)")
        if field in INT_FIELDS and value and not INT.match(value):
            problems.append(f"{field} {value!r} is not a whole number")
    for field in PERCENT_FIELDS:
        value = row.get(field, "")
        if value and not PERCENT.match(value):
            problems.append(f"{field} {value!r} is not a percentage from 0 to 100 with one decimal at most (no %, ~ or sign)")
    for field in ("cost_usd", "spent_usd"):
        value = row.get(field, "")
        if value and not MONEY.match(value):
            problems.append(f"{field} {value!r} is not a plain decimal number (no ~, $, sign or exponent)")
    if kind == "round":
        for field in ("pr", "round"):
            if not row.get(field):
                problems.append(f"{field} is required for a round row")
    if kind == "review":
        problems += _check_review(row)
    if kind == "escaped":
        problems += _check_escaped(row)
    if kind == "usage":
        problems += _check_usage(row)
    return problems


def _parse_block(kind, lines, start, name, errors):
    """lines[start] is the header line. Returns (rows as (lineno, dict), index after the block)."""
    required, optional = SCHEMA[kind]
    i = start
    if i >= len(lines) or not lines[i].strip() or lines[i].lstrip().startswith(("```", "#")):
        errors.append(f"{name}:{start}: metrics:{kind} block has no header line")
        return [], i
    try:
        header = next(csv.reader([lines[i]]))
    except csv.Error as e:
        errors.append(f"{name}:{start + 1}: malformed header ({e})")
        header = None
    i += 1
    ok = header is not None
    header = header or []
    for col in dict.fromkeys(c for c in header if header.count(c) > 1):
        errors.append(f"{name}:{start + 1}: duplicate column {col!r}")
        ok = False
    for col in header:
        if col not in required and col not in optional:
            errors.append(f"{name}:{start + 1}: unknown column {col!r} for metrics:{kind}")
            ok = False
    for col in required:
        if col not in header:
            errors.append(f"{name}:{start + 1}: missing column {col!r} for metrics:{kind}")
            ok = False
    rows = []
    while i < len(lines):
        line = lines[i]
        if not line.strip() or line.lstrip().startswith(("```", "#")):
            break
        lineno = i + 1
        i += 1
        if not ok:
            continue
        try:
            fields = next(csv.reader([line]))
        except csv.Error as e:
            errors.append(f"{name}:{lineno}: malformed row ({e})")
            continue
        if len(fields) != len(header):
            errors.append(f"{name}:{lineno}: row has {len(fields)} fields, header has {len(header)}")
            continue
        row = dict(zip(header, fields, strict=True))
        for col in optional:
            row.setdefault(col, "")
        problems = _check_values(kind, row)
        for p in problems:
            errors.append(f"{name}:{lineno}: {p}")
        if not problems:
            rows.append((lineno, row))
    return rows, i


TOKEN_COLUMNS = ("input_tokens", "output_tokens", "cache_read_tokens", "cache_write_tokens")


def session_figures(row):
    """(cost as a Fraction, the four token counts) of a metrics:session row; an empty figure reads as 0."""
    return (Fraction(row["cost_usd"] or 0), *(int(row[c] or 0) for c in TOKEN_COLUMNS))


def rearchive(earlier, row):
    """How one more row of a session_id relates to the rows of it read so far (M1-268; `earlier`: their session_figures, latest last).
    "same": it repeats a row already read, so it counts once. "later": its cost and every token count are at least the latest
    row's, a cumulative re-archive that replaces it. "lower": a figure fell, which is an error."""
    figures = session_figures(row)
    if figures in earlier:
        return "same"
    return "later" if all(new >= old for new, old in zip(figures, earlier[-1], strict=True)) else "lower"


def build(texts, names=None, only=None):
    """Parse comment bodies. Returns (sorted rows as dicts keyed by COLUMNS, error strings). only: a tuple of kinds whose rows
    are kept and duplicate-checked (blocks of other kinds are still parsed for errors but their rows are dropped)."""
    names = names or [f"input{n + 1}" for n in range(len(texts))]
    errors, out, copies = [], [], {}  # copies: (kind, the row's figures) -> the first block that holds it
    sessions, rounds, reviews, bugs, readings = {}, {}, {}, {}, {}  # sessions: id -> [first at, block, figures, index in out]
    for text, name in zip(texts, names, strict=True):
        lines = text.splitlines()
        i = 0
        while i < len(lines):
            m = MARKER.match(lines[i])
            if not m:
                i += 1
                continue
            kind = m.group(1)
            if kind not in SCHEMA:
                errors.append(f"{name}:{i + 1}: unknown metrics kind {kind!r}")
                i += 1
                continue
            block_at = (name, i + 1)  # a milestone file holds several comments: a block, not an input, is the unit
            rows, i = _parse_block(kind, lines, i + 1, name, errors)
            for lineno, row in rows:
                if only is not None and kind not in only:
                    continue
                replaces = None
                # M1-289: the same row in another block was saved from both issues (a session row has its own rule below; an incident has no
                # key, so two alike are two incidents)
                if kind not in ("session", "incident") and copies.setdefault((kind, *sorted(row.items())), block_at) != block_at:
                    continue
                if kind == "session" and row["session_id"]:
                    prev = sessions.get(row["session_id"])
                    if prev is None:
                        sessions[row["session_id"]] = [f"{name}:{lineno}", block_at, [session_figures(row)], len(out)]
                    elif prev[1] == block_at:  # two rows of one block: never a re-archive
                        errors.append(f"{name}:{lineno}: duplicate session_id {row['session_id']!r} (first at {prev[0]})")
                        continue
                    else:
                        verdict = rearchive(prev[2], row)
                        if verdict == "lower":  # a re-archive is cumulative: a figure that fell is a mistake
                            errors.append(f"{name}:{lineno}: duplicate session_id {row['session_id']!r} with a lower cost or token "
                                          f"count than the earlier row (first at {prev[0]})")
                        if verdict != "later":
                            continue
                        replaces = prev[3]
                        sessions[row["session_id"]] = [f"{name}:{lineno}", block_at, [*prev[2], session_figures(row)], prev[3]]
                if kind == "round":
                    key = (row["pr"], row["round"])
                    prev = rounds.setdefault(key, f"{name}:{lineno}")
                    if prev != f"{name}:{lineno}":
                        errors.append(f"{name}:{lineno}: duplicate round {row['round']} for pr {row['pr']} "
                                      f"(first at {prev})")
                        continue
                if kind == "review":
                    key = (row["review_id"], row["run_ref"])
                    prev = reviews.setdefault(key, f"{name}:{lineno}")
                    if prev != f"{name}:{lineno}":
                        errors.append(f"{name}:{lineno}: duplicate review {row['review_id']} for run "
                                      f"{row['run_ref']} (first at {prev})")
                        continue
                if kind == "escaped":
                    prev = bugs.setdefault(row["bug"], f"{name}:{lineno}")
                    if prev != f"{name}:{lineno}":
                        errors.append(f"{name}:{lineno}: duplicate escaped bug {row['bug']} (first at {prev})")
                        continue
                if kind == "usage":
                    prev = readings.setdefault(row["read_at"], f"{name}:{lineno}")
                    if prev != f"{name}:{lineno}":
                        errors.append(f"{name}:{lineno}: duplicate usage reading at {row['read_at']} (first at {prev})")
                        continue
                renamed = {RENAME.get(kind, {}).get(k, k): v for k, v in row.items()}
                entry = {**{c: "" for c in COLUMNS}, "row_type": kind, **renamed}
                if replaces is None:
                    out.append(entry)
                else:
                    out[replaces] = entry  # the later cumulative row of a re-archived session
    out.sort(key=lambda r: (TYPE_ORDER[r["row_type"]], r["date"] == "", r["date"],
                            int(r["pr"] or 0), int(r["round"] or 0), tuple(r[c] for c in COLUMNS)))
    return out, errors


def render(rows):
    buf = io.StringIO()
    writer = csv.DictWriter(buf, fieldnames=COLUMNS, lineterminator="\n")
    writer.writeheader()
    writer.writerows(rows)
    return buf.getvalue()


DEFAULT_WORKER_RATE = "4"  # r, dollars per worker-hour, when none is given (owner decision 7246353514)


PACING_HELP = """Recompute the daily pacing cap (ORCHESTRATION section 7.1 (Cap and slots); owner decisions 7140524328 and 7159312200;
docs/DECISIONS.md PC1: 7541568913 item 1 and 7541376561, 100 % of the weekly budget at the next reset, the cap rounded up).

With no file it reads the metrics issues and the state-issue chain itself (gh api): from --state-issue (default the open issue labelled orchestrator-state) back
through each body's 'replaces #N' line until an issue whose comments are all older than min(week start, now - 24 h); an
unreadable issue or a dangling or looping chain is an error naming the issue. A session_id twice with the same figures counts once.
A re-archived session (M1-268: archived, unarchived for more work, archived again) has several rows: the row of the latest comment
wins and only it counts when its cost_usd and every token count are each at least the earlier row's (the later row is cumulative);
a later row with a lower figure is an error naming both comments.
The cost ledger (docs/ledger/cost-ledger.txt, `ledger-add`) is read first, so the chain only matters for rows not yet in it; in
that mode (no saved file) it is always read, with saved files only when --ledger FILE is given. A missing or invalid ledger is an error.

Reads saved `gh api` JSON of comments (several files: the metrics issues, the current and the previous state issue; a
`--paginate --slurp` list of pages is fine) and sums cost_usd of the metrics:session rows in comments created from the
week start (resetsAt minus 7 days) up to now. Live sessions' cost is not in the comments: read it from get_session and pass
it as --live-usd (added to S, 7140524328).
--live-json FILE replaces --live-usd: a JSON list of {session_id, role, cost_usd} for the live sessions (from get_session); a live
session that already has a posted row counts once (the row). The last 24 h of orchestrator and worker cost (posted rows and live
sessions; role "orchestrator" against every other role) gives O when --orchestrator-rate is not given; r defaults to $4.
--line prints the one-line pacing text of the state issue (the shape of 7464798328) instead of the figures. --live-usd needs
--orchestrator-rate (a lump of live cost has no role, so it cannot be part of the derived O).
The 24 h window is its own: rows posted in the last 24 h count in O and the burn even when they precede the week start.
Comments with no metrics block are ignored; a malformed block, a row with no
usable cost_usd or a session_id seen again with a lower cost or token count is an error (exit 1, nothing printed), never a silent zero.

  S = spent so far (comments + --live-usd); B = the calibrated weekly budget; the target is 100 % of B at the next reset, so R = B - S;
  H = hours to the reset; O = orchestrator $/h and r = worker $/worker-hour (last 24 h; given by you, else O is derived and r is $4);
  cap = ceil(((B - S) / H - O) / r), clamped 1..10 while S is below 90 % of B, else 0..10.

Nothing is read from the network: B, the reset time, "now", O and r are arguments (times: ISO 8601 with a zone, or epoch seconds)."""


def _fraction(value, what, positive=True):
    """A Fraction from a plain decimal argument (no exponent, sign or text), or a ValueError naming the argument."""
    if not MONEY.match(value) or (positive and Fraction(value) == 0):
        raise ValueError(f"{what} {value!r} is not a plain {'positive ' if positive else ''}decimal number")
    return Fraction(value)


def _instant(value, what):
    """An aware datetime from epoch seconds or an ISO 8601 string with a zone, or a ValueError naming the argument."""
    try:
        if INT.match(value):
            return datetime.datetime.fromtimestamp(int(value), datetime.UTC)
        moment = datetime.datetime.fromisoformat(value)
        if moment.tzinfo is None:
            raise ValueError(f"{what} {value!r} has no time zone (use ...Z or epoch seconds)")
        return moment.astimezone(datetime.UTC)
    except (OverflowError, OSError):
        raise ValueError(f"{what} {value!r} is outside the supported range of times") from None
    except ValueError as e:
        if "time zone" in str(e):
            raise
        raise ValueError(f"{what} {value!r} is not epoch seconds or an ISO 8601 time with a zone") from None


def _stamp(moment):
    return moment.strftime("%Y-%m-%dT%H:%M:%SZ")


def _money(x):
    """x (a Fraction) as dollars with two decimals, rounded half away from zero."""
    cents = math.floor(abs(x) * 100 + Fraction(1, 2))
    return f"{'-' if x < 0 and cents else ''}{cents // 100}.{cents % 100:02d}"


WRAPPER_OPEN = re.compile(r'<other-session\s+nonce="([^"\s]+)"[^>]*>')


def reply_json_text(text, allow_after=False):
    """The JSON text of one saved MCP reply (#906): bare JSON as it is, or one <other-session nonce="N" ...> block around a
    prose preamble and one JSON value, closed by </other-session nonce="N">, unwrapped. Raises ValueError for any other shape
    (no matching closing nonce, text after the closing tag, no JSON or more than one value inside). allow_after (a list_sessions page,
    M1-261) drops one trailing note such as "More rows exist..." and still refuses a second <other-session block after the tag."""
    body = text.strip()
    opening = WRAPPER_OPEN.match(body)
    if not opening:
        return text
    closing = f'</other-session nonce="{opening.group(1)}">'
    inner, found, after = body[opening.end():].partition(closing)
    if not found:
        raise ValueError(f"the <other-session> wrapper has no closing {closing}")
    if after.strip() and not (allow_after and "<other-session" not in after):
        raise ValueError("text after the closing </other-session> tag")
    starts = [m.start(1) for m in re.finditer(r"^[ \t]*([{\[])", inner, re.M)]
    if not starts:
        raise ValueError("no JSON value inside the <other-session> wrapper")
    rest = inner[starts[0]:]
    try:
        _, end = json.JSONDecoder().raw_decode(rest)
    except ValueError as e:
        raise ValueError(f"the JSON inside the <other-session> wrapper is not valid ({e})") from None
    if rest[end:].strip():
        raise ValueError("more than one JSON value inside the <other-session> wrapper")
    return rest[:end]


def load_reply(path, allow_after=False):
    """json.loads of one saved reply file (floats as Decimal), unwrapped by reply_json_text; raises OSError or ValueError."""
    return json.loads(reply_json_text(Path(path).read_text(encoding="utf-8"), allow_after), parse_float=Decimal)


def _load_comments(path):
    """The comments of one saved gh api JSON file (a list, or a list of pages), or raises ValueError."""
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except OSError as e:
        raise ValueError(f"{path}: cannot read ({e.strerror})") from None
    except ValueError as e:
        raise ValueError(f"{path}: not JSON ({e})") from None
    if not isinstance(data, list):
        raise ValueError(f"{path}: expected a JSON list of comments")
    try:
        comments = gh_pages.flatten(data)
    except gh_pages.PageError as e:
        raise ValueError(f"{path}: {e}") from None
    for c in comments:
        if not isinstance(c, dict) or not isinstance(c.get("body") or "", str):
            raise ValueError(f"{path}: every comment must be an object with a text body")
    return comments


def posted_sessions(paths):
    """({session_id: [id of the comment of its latest posted row, the session_figures of its posted rows, latest last]},
    error strings) from saved state-issue comment lists, the comments read in the order they were posted (M1-268)."""
    errors, found = [], []
    for path in paths:
        try:
            comments = _load_comments(path)
        except ValueError as e:
            errors.append(str(e))
            continue
        for c in comments:
            body = c.get("body") or ""
            if not any(MARKER.match(line) for line in body.splitlines()):
                continue
            name = f"{path}#{c.get('id', '?')}"
            try:
                created = _instant(str(c.get("created_at", "")).replace("Z", "+00:00"), "created_at")
            except ValueError as e:
                errors.append(f"{name}: comment has no usable created_at ({e})")
                continue
            rows, row_errors = build([body], [name], only=("session",))
            errors += row_errors
            found += [(created, len(found), c.get("id", "?"), row) for row in rows if row["cost_usd"] and row["session_id"]]
    posted = {}
    for _, _, cid, row in sorted(found, key=lambda r: r[:2]):
        entry = posted.get(row["session_id"])
        if entry is None:
            posted[row["session_id"]] = [cid, [session_figures(row)]]
        elif rearchive(entry[1], row) == "later":
            posted[row["session_id"]] = [cid, [*entry[1], session_figures(row)]]
    return posted, errors


def _load_live(path):
    """The live sessions of one saved JSON list of {session_id, role, cost_usd} as (id, role, Fraction), or raises ValueError."""
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"), parse_float=Decimal)
    except OSError as e:
        raise ValueError(f"{path}: cannot read ({e.strerror})") from None
    except ValueError as e:
        raise ValueError(f"{path}: not JSON ({e})") from None
    if not isinstance(data, list):
        raise ValueError(f"{path}: expected a JSON list of {{session_id, role, cost_usd}}")
    live, seen = [], set()
    for n, item in enumerate(data, 1):
        item = item if isinstance(item, dict) else {}
        sid, role, cost = item.get("session_id"), item.get("role"), item.get("cost_usd")
        if isinstance(cost, str) and MONEY.match(cost):
            cost = Decimal(cost)
        if not (isinstance(sid, str) and sid and isinstance(role, str) and role):
            raise ValueError(f"{path}: item {n} needs a session_id and a role (text)")
        if isinstance(cost, bool) or not isinstance(cost, Decimal | int) or cost < 0:
            raise ValueError(f"{path}: item {n} ({sid}) has no usable cost_usd (a non-negative number; never estimated)")
        if sid in seen:
            raise ValueError(f"{path}: duplicate session_id {sid!r}")
        seen.add(sid)
        live.append((sid, role, Fraction(cost)))
    return live


REPLACES = re.compile(r"\breplaces[ \t]+#(\d+)", re.IGNORECASE)


def fetch_issue(number):
    """(body, comments) of one GitHub issue through gh api, or raises ValueError. The one place that reads the network."""
    import subprocess
    repo = "{owner}/{repo}"

    def gh(args):  # every comment page goes through gh_pages, counted against the issue's own `comments` (M1-253)
        return subprocess.run(["gh", "api", *args], capture_output=True, text=True, check=True, timeout=300).stdout
    try:
        issue = json.loads(gh([f"repos/{repo}/issues/{number}"]))
        comments = gh_pages.fetch(gh, f"repos/{repo}/issues/{number}/comments", expected=issue["comments"])
        return issue["body"], comments
    except (OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError, gh_pages.PageError) as e:
        raise ValueError(f"#{number}: cannot read the issue ({str(e)[:100]})") from None


def chain_sources(newest, cutoff):
    """[(name, comments)] for the newest state issue and each 'replaces #N' predecessor until an issue whose comments are all
    older than cutoff; (sources, error strings)."""
    sources, seen, number = [], [], newest
    while True:
        if number in seen:
            return [], [f"state issue chain loop: #{number} is reached again after {' -> '.join(f'#{n}' for n in seen)}"]
        seen.append(number)
        try:
            body, comments = fetch_issue(number)
        except ValueError as e:
            return [], [str(e) if f"#{number}" in str(e) else f"#{number}: {e}"]
        sources.append((f"#{number}", comments))
        stamps = []
        for c in comments:
            try:
                stamps.append(_instant(str(c.get("created_at", "")).replace("Z", "+00:00"), "created_at"))
            except ValueError:
                stamps = [cutoff]  # an unusable stamp is reported by the row check; keep walking
                break
        if stamps and all(t < cutoff for t in stamps):
            return sources, []
        found = REPLACES.search(body or "")
        if not found:
            return sources, []  # the first state issue names no predecessor
        number = int(found.group(1))


METRICS_LABEL = "orchestrator-metrics"  # the issue new metrics rows are posted on (M1-289, #1026)


def metrics_issues(api=None, repo=None):
    """(open numbers, all numbers) of the issues labelled METRICS_LABEL that the owner opened; a ValueError when the list cannot be read or does not
    end, which is never the same as an empty list. The rules of merge_ready.find_state_issues, with its own loop: the guard pins merge_ready.py."""
    found = {}
    try:
        api, repo = api or merge_ready.GhApi(), repo or repo_slug.resolve(owner=merge_ready.OWNER)
        for page in range(1, merge_ready.STATE_MAX_PAGES + 1):
            items = api.get(f"repos/{repo}/issues?labels={METRICS_LABEL}&state=all&per_page=100&page={page}")
            if not isinstance(items, list):
                raise TypeError("not a list")
            if not items:  # only an empty page ends the list
                return sorted(n for n, state in found.items() if state == "open"), sorted(found)
            for item in items:
                mine = item["user"]["login"] == merge_ready.OWNER and item["author_association"] == "OWNER"
                if mine and "pull_request" not in item and METRICS_LABEL in [x["name"] for x in item["labels"]]:
                    if type(item["number"]) is not int or item["state"] not in ("open", "closed"):
                        raise ValueError(f"issue number {item['number']!r}, state {item['state']!r}")
                    found[item["number"]] = item["state"]
        raise ValueError(f"the list did not end after {merge_ready.STATE_MAX_PAGES} pages: truncated")
    except (merge_ready.ApiError, repo_slug.RepoSlugError, OSError, ValueError, KeyError, TypeError, AttributeError) as e:
        raise ValueError(f"the {METRICS_LABEL} issue cannot be told ({type(e).__name__}: {str(e)[:150]})") from None


def metrics_note(opened):
    """The line that says why no single metrics issue is there to post on, or "" when there is one."""
    if len(opened) == 1:
        return ""
    if not opened:
        return f"NOTE: no open issue labelled `{METRICS_LABEL}`: metrics rows go on the state issue until there is one"
    listed = ", ".join(f"#{n}" for n in opened)
    return f"NOTE: {len(opened)} open issues labelled `{METRICS_LABEL}` ({listed}): all are read; no row is posted until only one is open"


def metrics_sources():
    """[(name, comments)] of every metrics issue, open or closed; the note, if any, goes to stderr."""
    opened, numbers = metrics_issues()
    if note := metrics_note(opened):
        print(note, file=sys.stderr)
    return [(f"#{n}", fetch_issue(n)[1]) for n in numbers]


def row_sources(newest, cutoff):
    """(sources, error strings): the state-issue chain (chain_sources, rows posted before the metrics issue) and the metrics issues."""
    chain, errors = chain_sources(newest, cutoff)
    if errors:
        return [], errors
    try:
        return chain + metrics_sources(), []
    except ValueError as e:
        return [], [str(e)]


METRICS_ISSUE_HELP = """Where the metrics rows are (M1-289): the issue labelled orchestrator-metrics.

target --state-issue N   where to post a new block: the open metrics issue; with none, N and a note; with two, or an unread list, exit 1.
comments                 every comment of every metrics issue, open or closed, as one JSON list, for the commands that read saved files."""


def metrics_issue_main(argv):
    ap = argparse.ArgumentParser(prog="agent_metrics.py metrics-issue", description=METRICS_ISSUE_HELP,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="action", required=True)
    sub.add_parser("target").add_argument("--state-issue", type=int, required=True, help="the current state issue")
    sub.add_parser("comments")
    args = ap.parse_args(argv)
    try:
        if args.action == "comments":
            print(json.dumps([c for _, comments in metrics_sources() for c in comments]))
            return 0
        opened, _ = metrics_issues()
    except ValueError as e:
        print(e, file=sys.stderr)
        return 1
    if note := metrics_note(opened):
        print(note, file=sys.stderr)
    if len(opened) > 1:
        return 1
    print(opened[0] if opened else args.state_issue)
    return 0


def _fixed(x, places):
    """x (a Fraction) with the given decimals, rounded half away from zero."""
    scaled = math.floor(abs(x) * 10 ** places + Fraction(1, 2))
    whole, frac = divmod(scaled, 10 ** places)
    return f"{'-' if x < 0 and scaled else ''}{whole}" + (f".{frac:0{places}d}" if places else "")


def _usd(x, places, group=False):
    text = _fixed(abs(x), places)
    if group:
        whole, dot, frac = text.partition(".")
        text = f"{int(whole):,}{dot}{frac}"
    return f"{'-' if x < 0 and _fixed(x, places).startswith('-') else ''}${text}"


def pacing_compute(paths, resets_at, now, budget, orch_rate, worker_rate, live=Fraction(0), live_sessions=(), chain=(), ledger=()):
    """(exact figures as a dict, error strings) for the daily pacing rule. orch_rate None: O is the last 24 h of
    orchestrator cost (posted rows and live sessions) per hour. Live sessions that already have a posted row count once.
    chain: extra (name, comments) sources, the state-issue chain. ledger: the cost ledger's (name, comments) sources, read before
    the chain. A session_id twice with the same figures counts once; a later comment's row replaces the earlier row of a session
    when its cost and token counts are each at least the earlier row's (M1-268), a lower one is an error."""
    week_start = resets_at - datetime.timedelta(days=7)
    day_start = now - datetime.timedelta(hours=24)
    delta = resets_at - now
    seconds = Fraction(delta.days * 86400 + delta.seconds) + Fraction(delta.microseconds, 1000000)
    if seconds <= 0:
        return None, [f"now {_stamp(now)} is not before resetsAt {_stamp(resets_at)}"]
    if resets_at - now > datetime.timedelta(days=7):
        return None, [f"resetsAt {_stamp(resets_at)} is more than 7 days after now {_stamp(now)}: a weekly reset is never that far"]
    hours = seconds / 3600
    errors, posted, counted, seen = [], Fraction(0), 0, {}
    day = {"orchestrator": Fraction(0), "worker": Fraction(0)}
    sources = list(ledger)
    for path in paths:
        try:
            sources.append((path, _load_comments(path)))
        except ValueError as e:
            errors.append(str(e))
    sources += list(chain)
    rows_read = []  # (created, source order, comment name, row): folded oldest comment first (M1-268)
    for path, comments in sources:
        for c in comments:
            body = c.get("body") or ""
            if not any(MARKER.match(line) for line in body.splitlines()):
                continue
            name = f"{path}#{c.get('id', '?')}"
            try:
                created = _instant(str(c.get("created_at", "")).replace("Z", "+00:00"), "created_at")
            except ValueError as e:
                errors.append(f"{name}: comment has no usable created_at ({e})")
                continue
            rows, row_errors = build([body], [name], only=("session",))
            errors += row_errors
            rows_read += [(created, len(rows_read), name, row) for row in rows if row["row_type"] == "session"]
    for created, _, name, row in sorted(rows_read, key=lambda r: r[:2]):
        if not row["cost_usd"]:
            errors.append(f"{name}: session {row['session_id'] or '?'} has no cost_usd (never estimated, never zero)")
            continue
        entry = seen.get(row["session_id"])
        verdict = "new" if entry is None else rearchive(entry[4], row)
        if verdict == "later" and not row["session_id"]:
            verdict = "lower"  # rows with no session_id are not one session: only an identical one counts once, as before
        if verdict == "same":
            entry[2] = min(entry[2], created)  # an identical row posted twice counts once, at its earliest posting
        elif verdict == "lower":
            errors.append(f"{name}: duplicate session_id {row['session_id']!r} with a lower cost or token count than the "
                          f"earlier row (first in {entry[0]}); a re-archived session's row is cumulative")
        else:  # a new session, or the later cumulative row of a re-archive: it replaces the earlier one
            seen[row["session_id"]] = [name, row["cost_usd"], created, row["role"], (entry[4] if entry else []) + [session_figures(row)]]
    for _, cost, created, role, _ in seen.values():
        if week_start <= created <= now:
            posted += Fraction(cost)
            counted += 1
        if day_start < created <= now:  # its own window: the first day after a reset still holds last week's rows
            day["orchestrator" if role == "orchestrator" else "worker"] += Fraction(cost)
    if errors:
        return None, errors
    live_lump, live_count = live, 0
    for sid, role, cost in live_sessions:
        if sid not in seen:
            live += cost
            live_count += 1
            day["orchestrator" if role == "orchestrator" else "worker"] += cost
        elif cost > Fraction(seen[sid][1]):  # a re-archived session running again: its live cost is cumulative (M1-268)
            live += cost - Fraction(seen[sid][1])
            day["orchestrator" if role == "orchestrator" else "worker"] += cost - Fraction(seen[sid][1])
    spent = posted + live
    remaining = budget - spent
    per_hour = remaining / hours
    orch = day["orchestrator"] / 24 if orch_rate is None else orch_rate
    raw = math.ceil((per_hour - orch) / worker_rate)
    floor = 1 if spent * 10 < budget * 9 else 0
    return {"week_start": week_start, "now": now, "resets_at": resets_at, "hours": hours, "counted": counted, "posted": posted,
            "live": live, "live_lump": live_lump, "live_count": live_count, "spent": spent, "budget": budget, "remaining": remaining,
            "per_hour": per_hour, "orch": orch, "orch_given": orch_rate is not None, "worker_rate": worker_rate,
            "orch_24h": day["orchestrator"], "worker_24h": day["worker"], "raw": raw, "floor": floor,
            "cap": max(floor, min(10, raw))}, []


def _figures(v):
    """The figures of pacing_compute as ordered (name, value) text pairs."""
    return [("week_start", _stamp(v["week_start"])), ("now", _stamp(v["now"])), ("resets_at", _stamp(v["resets_at"])),
            ("hours_to_reset", _money(v["hours"])), ("sessions_counted", str(v["counted"])), ("live_usd", _money(v["live"])),
            ("spent_usd", _money(v["spent"])), ("weekly_pct", str(math.floor(v["spent"] * 100 / v["budget"]))),
            ("orchestrator_24h_usd", _money(v["orch_24h"])),
            ("worker_24h_usd", _money(v["worker_24h"])), ("orchestrator_rate_usd", _money(v["orch"])),
            ("worker_rate_usd", _money(v["worker_rate"])), ("remaining_usd", _money(v["remaining"])),
            ("budget_per_hour_usd", _money(v["per_hour"])), ("cap_unclamped", str(v["raw"])), ("cap", str(v["cap"]))]


def pacing_figures(*args, **kwargs):
    """(figures as ordered (name, value) pairs, error strings) for the daily pacing rule; the arguments of pacing_compute."""
    v, errors = pacing_compute(*args, **kwargs)
    return ([], errors) if errors else (_figures(v), [])


def pacing_line(v, worker_arg, worker_given):
    """The one-line pacing text of the state issue (the shape of 7464798328) from pacing_compute's figures."""
    stamp = lambda m: m.strftime("%Y-%m-%dT%H:%MZ")  # noqa: E731  # justified: a one-line local formatter
    s_n, l_n = v["counted"], v["live_count"]
    rate = f"${worker_arg}"
    if v["orch_given"]:
        o_text = f"O = {_usd(v['orch'], 2)}/h (given)"
    else:
        o_text = f"O \u2248 {_usd(v['orch'], 2)}/h (orchestrator {_usd(v['orch_24h'], 2)} over the last 24 h)"
    live_words = "live sessions" if v["live_lump"] and not l_n else f"{l_n} live session{'' if l_n == 1 else 's'}"
    result = f"{v['raw']} \u2192 "
    if v["cap"] == v["raw"]:
        result += f"cap **{v['cap']}**"
    else:
        why = "the maximum" if v["cap"] == 10 else "weekly below 90 %" if v["floor"] else "weekly at or above 90 %"
        result += f"clamped to **{v['cap']}** ({why})"
    total = (v["orch_24h"] + v["worker_24h"]) / 24
    return (f"pacing {stamp(v['now'])}: resetsAt {stamp(v['resets_at'])}; H = {_fixed(v['hours'], 1)} h. "
            f"S \u2248 {_usd(v['spent'], 0, True)} ({s_n} metrics:session row{'' if s_n == 1 else 's'} posted since "
            f"{stamp(v['week_start'])} = {_usd(v['posted'], 2, True)}, plus {live_words} \u2248 "
            f"{_usd(v['live'], 2)}). B = {_usd(v['budget'], 0, True)}. R = B \u2212 S \u2248 {_usd(v['remaining'], 0, True)}, "
            f"R/H \u2248 {_usd(v['per_hour'], 1)}/h; {o_text}; r = {rate} ({'given' if worker_given else 'default'}) "
            f"\u2192 formula cap = ceil(({_fixed(v['per_hour'], 2)} \u2212 {_fixed(v['orch'], 2)}) / {worker_arg}) = {result}. "
            f"Burn over the last 24 h \u2248 {_usd(total, 0)}/h (orchestrators {_usd(v['orch_24h'] / 24, 1)}/h, "
            f"workers {_usd(v['worker_24h'] / 24, 1)}/h{'; the live lump is not in it' if v['live_lump'] else ''}).\n")


LEDGER_FILE = ROOT / "docs/ledger/cost-ledger.txt"  # outside docs/metrics/*.txt: the CSV generator never reads it
LEDGER_PREAMBLE = """Cost ledger (ORCHESTRATION section 6.1, M1-226): every metrics:session row, once, never rotated.
Append only, through `python3 -I scripts/agent_metrics.py ledger-add COMMENTS_JSON...`; do not edit it by hand.
Each group below is the session rows of one state-issue comment: its group line carries the time the comment was created, which `pacing` counts it at.
A row already here (same session_id, cost and token counts) is skipped; a re-archived session (M1-268) whose cost and token counts are each at least its
latest row's is appended after it (both rows stay, the latest counts); a lower figure is an error. docs/agent-metrics.csv is not built from this file.

"""
GROUP = re.compile(r"^#[ \t]*ledger-group:(.*)$")
GROUP_FIELDS = re.compile(r"^[ \t]+created_at=([0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z)(?:[ \t]+comment=([A-Za-z0-9_.-]+))?[ \t]*$")


def parse_ledger(text, name):
    """([(first line, created_at text, group body padded with blank lines so row line numbers are the file's)], error strings)
    for the text of a cost ledger: prose, then groups, each a `# ledger-group: created_at=... comment=ID` line and one
    or more `# metrics:session` blocks. A metrics block outside a group, a block of another kind or a group line without
    a valid time is an error naming the line."""
    groups, errors, current = [], [], None
    for number, line in enumerate(text.splitlines(), 1):
        if (m := GROUP.match(line)):
            fields = GROUP_FIELDS.match(m.group(1))
            stamp = fields.group(1) if fields else None
            try:
                _instant(stamp.replace("Z", "+00:00"), "created_at") if stamp else None  # a date such as 2026-02-31 is not one
            except ValueError:
                stamp = None
            if stamp is None:
                errors.append(f"{name}:{number}: ledger group has no valid created_at (`# ledger-group: created_at=YYYY-MM-DDTHH:MM:SSZ`)")
            current = [number, stamp, []] if stamp else None
            if current:
                groups.append(current)
        elif (m := MARKER.match(line)):
            if current is None:
                errors.append(f"{name}:{number}: metrics:{m.group(1)} block outside a ledger group")
            elif m.group(1) != "session":
                errors.append(f"{name}:{number}: only metrics:session blocks belong in the cost ledger")
        if current is not None:
            current[2].append((number, line))
    return [(first, stamp, "\n" * (first - 1) + "".join(f"{line}\n" for _, line in lines)) for first, stamp, lines in groups], errors


def ledger_sources(path):
    """([(name, comments)] to read before the state-issue chain, error strings) for a cost ledger file."""
    try:
        text = Path(path).read_text(encoding="utf-8")
    except OSError as e:
        return [], [f"{path}: cannot read the cost ledger ({e.strerror})"]
    groups, errors = parse_ledger(text, str(path))
    comments = [{"id": f"group@{first}", "created_at": stamp, "body": body} for first, stamp, body in groups]
    return ([(str(path), comments)] if not errors else []), errors


LEDGER_ADD_HELP = """Append the metrics:session rows of saved (or, with no file, fetched) state and metrics issue comments to the cost ledger (M1-226).

COMMENTS_JSON are saved `gh api` comment lists (as for `pacing`; a `--paginate --slurp` list of pages is fine). Each comment
with a metrics:session block adds one group to the end of the ledger (default docs/ledger/cost-ledger.txt) with the comment's
created_at, the rows in the full 6.1 column order. The ledger is only ever appended to, never rewritten or rotated; commit the
result in a docs-only ledger PR. A session_id already in the ledger with the same figures is skipped (an identical row counts
once, as for `pacing`). A re-archived session (M1-268) whose cost_usd and token counts are each at least its latest ledger row's is
appended after it and both rows stay (the ledger is append-only; readers use the latest). The same session_id with a lower figure,
a malformed row (reported as file#comment:line), a row with no cost_usd, a comment with no usable created_at, an invalid ledger
or a missing ledger file is an error: exit 1 and nothing is written."""


def _csv_text(columns, rows):
    buf = io.StringIO()
    writer = csv.writer(buf, lineterminator="\n")
    writer.writerow(columns)
    writer.writerows([[row[c] for c in columns] for row in rows])
    return buf.getvalue()


def ledger_add_main(argv):
    ap = argparse.ArgumentParser(prog="agent_metrics.py ledger-add", description=LEDGER_ADD_HELP,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("comments", nargs="*", metavar="COMMENTS_JSON",
                    help="saved gh api comment lists; none: read the current and previous state issue and the metrics issues with gh api")
    ap.add_argument("--ledger", metavar="FILE", default=str(LEDGER_FILE), help="the ledger to append to (default docs/ledger/cost-ledger.txt)")
    args = ap.parse_args(argv)
    try:
        old = Path(args.ledger).read_bytes()
        text = old.decode("utf-8")
    except OSError as e:
        print(f"{args.ledger}: cannot read the cost ledger ({e.strerror}); it is never created here", file=sys.stderr)
        return 1
    except UnicodeDecodeError:
        print(f"{args.ledger}: not UTF-8 text", file=sys.stderr)
        return 1
    groups, errors = parse_ledger(text, args.ledger)
    known = {}  # session_id -> [figures of its rows so far, latest last; where the latest is; its cost; when it was posted]
    for first, stamp, body in groups:  # one group per comment, so a re-archive's two rows are not one comment's duplicate
        held, build_errors = build([body], [f"{args.ledger}@{first}"], only=("session",))
        errors += build_errors
        at = _instant(stamp.replace("Z", "+00:00"), "created_at")
        for r in held:
            where, sid = f"{args.ledger}:{first}", r["session_id"]
            if not r["cost_usd"]:
                errors.append(f"{where}: session {sid!r} has no cost_usd")
            elif sid not in known:
                known[sid] = [[session_figures(r)], where, r["cost_usd"], at]
            elif (verdict := rearchive(known[sid][0], r)) == "later":
                known[sid] = [[*known[sid][0], session_figures(r)], where, r["cost_usd"], at]
            elif verdict == "lower":
                errors.append(f"{where}: duplicate session_id {sid!r} with a lower cost or token count than the earlier row "
                              f"(latest in {known[sid][1]}: {known[sid][2]})")
    found = []
    for path in args.comments:
        try:
            found += [(path, c) for c in _load_comments(path)]
        except ValueError as e:
            errors.append(str(e))
    if not args.comments:
        try:
            numbers = _state_issues("pass saved comment files")
            sources = [(f"#{n}", fetch_issue(n)[1]) for n in numbers] + metrics_sources()
            found = [(name, c) for name, comments in sources for c in comments]
        except ValueError as e:
            errors.append(str(e))

    def posted(item):
        try:
            return (_instant(str(item[1].get("created_at", "")).replace("Z", "+00:00"), "created_at"), str(item[1].get("id", "")))
        except ValueError:
            return (datetime.datetime.min.replace(tzinfo=datetime.UTC), str(item[1].get("id", "")))
    out, added, skipped = [], 0, 0
    for path, c in sorted(found, key=posted):
        body = c.get("body") or ""
        if not any((m := MARKER.match(line)) and m.group(1) == "session" for line in body.splitlines()):
            continue
        name = f"{path}#{c.get('id', '?')}"
        try:
            created = _instant(str(c.get("created_at", "")).replace("Z", "+00:00"), "created_at")
        except ValueError as e:
            errors.append(f"{name}: comment has no usable created_at ({e})")
            continue
        rows, row_errors = build([body], [name], only=("session",))
        errors += row_errors
        new = []
        for row in rows:
            sid, cost = row["session_id"], row["cost_usd"]
            if not sid or not cost:
                errors.append(f"{name}: session {sid or '?'} has no {'session_id' if not sid else 'cost_usd'} "
                              f"(never estimated, never zero)")
            elif sid not in known:
                known[sid] = [[session_figures(row)], name, cost, created]
                new.append(row)
            elif (verdict := rearchive(known[sid][0], row)) == "same" or (verdict == "lower" and created < known[sid][3]):
                skipped += 1  # a row already in the ledger, or an older comment that a later row already supersedes
            elif verdict == "lower":
                errors.append(f"{name}: duplicate session_id {sid!r} with a lower cost or token count: cost {cost} "
                              f"(the latest row, in {known[sid][1]}: {known[sid][2]})")
            else:  # a cumulative re-archive: appended after the earlier row, which stays
                known[sid] = [[*known[sid][0], session_figures(row)], name, cost, created]
                new.append(row)
        if new:
            cid = re.sub(r"[^A-Za-z0-9_.-]", "", str(c.get("id", "")))
            out.append(f"# ledger-group: created_at={_stamp(created)}" + (f" comment={cid}" if cid else "") + "\n"
                       "# metrics:session\n" + _csv_text(SESSION_ROW_COLUMNS, new) + "\n")
            added += len(new)
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    if out:
        with open(args.ledger, "ab") as f:  # append only: the old bytes stay as they are
            f.write(("" if not old or old.endswith(b"\n") else "\n").encode() + "".join(out).encode("utf-8"))
    print(f"ledger-add: {added} added, {skipped} already in the ledger ({args.ledger})")
    return 0


def _state_issues(way_out="pass --state-issue"):
    """(current,) or (current, previous), found by their label (ORCHESTRATION 3.4); a ValueError when it cannot be told."""
    try:
        return merge_ready.find_state_issues(merge_ready.GhApi(), repo_slug.resolve(owner=merge_ready.OWNER))
    except (merge_ready.StateIssueError, repo_slug.RepoSlugError) as e:
        raise ValueError(f"the state issue cannot be told ({e}); {way_out}") from None


def pacing_main(argv):
    ap = argparse.ArgumentParser(prog="agent_metrics.py pacing", description=PACING_HELP,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("comments", nargs="*", metavar="COMMENTS_JSON",
                    help="saved gh api comment lists; none: read the metrics issues and the state-issue chain with gh api")
    ap.add_argument("--state-issue", type=int, help="the newest state issue the chain starts from (default: the open issue labelled orchestrator-state)")
    ap.add_argument("--ledger", metavar="FILE", help="the cost ledger to read first (default with no saved files: docs/ledger/cost-ledger.txt)")
    ap.add_argument("--resets-at", required=True, help="the weekly resetsAt (epoch seconds or ISO 8601 with a zone)")
    ap.add_argument("--now", required=True, help="the current time (epoch seconds or ISO 8601 with a zone)")
    ap.add_argument("--budget", required=True, help="B, the calibrated weekly budget in dollars")
    ap.add_argument("--orchestrator-rate", help="O, orchestrator dollars per hour (default: the last 24 h of orchestrator cost / 24)")
    ap.add_argument("--worker-rate", help=f"r, dollars per worker-hour (default {DEFAULT_WORKER_RATE})")
    live = ap.add_mutually_exclusive_group()
    live.add_argument("--live-usd", default="0", help="cost of the live sessions from get_session, added to S (default 0)")
    live.add_argument("--live-json", metavar="FILE", help="the live sessions as a JSON list of {session_id, role, cost_usd}")
    ap.add_argument("--line", action="store_true", help="print the one-line pacing text of the state issue instead of the figures")
    args = ap.parse_args(argv)
    if args.orchestrator_rate is None and MONEY.match(args.live_usd) and Fraction(args.live_usd) > 0:
        ap.error("--live-usd needs --orchestrator-rate: a lump of live cost has no role, so it cannot be part of the derived O "
                 "(or use --live-json)")
    worker_arg = args.worker_rate or DEFAULT_WORKER_RATE
    try:
        orch = None if args.orchestrator_rate is None else _fraction(args.orchestrator_rate, "--orchestrator-rate", positive=False)
        live_sessions = _load_live(args.live_json) if args.live_json else []
        resets, now = _instant(args.resets_at, "--resets-at"), _instant(args.now, "--now")
        ledger, ledger_errors = [], []
        if args.ledger or not args.comments:
            ledger, ledger_errors = ledger_sources(Path(args.ledger) if args.ledger else LEDGER_FILE)
        if ledger_errors:
            print("\n".join(ledger_errors), file=sys.stderr)
            return 1
        chain = []
        if not args.comments:
            chain, chain_errors = row_sources(_state_issues()[0] if args.state_issue is None else args.state_issue,
                                              min(resets - datetime.timedelta(days=7), now - datetime.timedelta(hours=24)))
            if chain_errors:
                print("\n".join(chain_errors), file=sys.stderr)
                return 1
        v, errors = pacing_compute(
            args.comments, resets, now, _fraction(args.budget, "--budget"), orch, _fraction(worker_arg, "--worker-rate"),
            _fraction(args.live_usd, "--live-usd", positive=False), live_sessions, chain, ledger)
    except ValueError as e:
        v, errors = None, [str(e)]
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    if args.line:
        print(pacing_line(v, worker_arg, args.worker_rate is not None), end="")
    else:
        print("\n".join(f"{k}: {n}" for k, n in _figures(v)))
    return 0


SESSION_ROW_HELP = """Print the metrics:session row (ORCHESTRATION section 6.1) for one session from the saved JSON of its get_session reply.

REPLY_JSON is the reply as returned (the object may sit under "ccr" or be bare). Read once the session is idle: cost and
tokens come from external_metadata.usage, the model from external_metadata.last_served_model, the session id from id and
the effort (unless --effort is given) from session_context.effort_level. Everything else is not in the reply and is given
as arguments; unknown values stay empty, nothing is estimated.

usage fields (the first name in each group that is present is used):
  cost_usd | total_cost_usd           a non-negative number (or a plain decimal string)
  input_tokens                        a whole number
  output_tokens                       a whole number
  cache_read_tokens | cache_read_input_tokens         a whole number
  cache_write_tokens | cache_creation_input_tokens    a whole number
A usage field that is missing or not a number is an error naming it. A session with no turns (no usage, an empty usage or
every figure zero) is an error: write no row. A served model that is not the configured one is noted on stderr (a bare
family alias such as opus pins no version, so only a change of family is seen then); log the model-fallback incident row
(6.3) yourself. The row is checked by the same parser that reads it back, then printed; on any error nothing is printed (exit 1)."""
SESSION_ROW_COLUMNS = (SESSION_REQ[:8] + ["env"] + SESSION_REQ[8:] + ["post_cap_commits", "owner_interventions"]
                       + HANDOVER_COLUMNS)  # the 6.1 order
HANDOVER_LINE = re.compile(r"^handover-metrics:[ \t]*(.*?)[ \t]*$")
HANDOVER_KEYS = (("first_checkin_pct", "context_pct_first_checkin"), ("handover_pct", "context_pct_handover"),
                 ("checkin_turns", "checkin_turns"))


def handover_figures(text: str) -> tuple[dict[str, str] | None, str | None]:
    """({column: value}, error) from the one `handover-metrics:` line of a handover comment (outside code fences):
    `handover-metrics: first_checkin_pct=16 handover_pct=47.5 checkin_turns=8`, each value a figure or `unknown`
    (an empty column). Checked later by the row parser."""
    found, fenced = [], False
    for line in text.splitlines():
        if line.lstrip().startswith("```"):
            fenced = not fenced
        elif not fenced and (m := HANDOVER_LINE.match(line)):
            found.append(m.group(1))
    if not found:
        return None, ("the handover comment has no `handover-metrics:` line (first_checkin_pct=N handover_pct=N checkin_turns=N), "
                      "on a line of its own, no bullet, indent or backticks")
    if len(set(found)) > 1:
        return None, "the handover comment has two different `handover-metrics:` lines"
    parts = found[0].split()
    want = [k for k, _ in HANDOVER_KEYS]
    pairs = [p.partition("=") for p in parts]
    if [k for k, _, _ in pairs] != want or any(not v for _, _, v in pairs):
        return None, f"the handover-metrics line must be exactly {' '.join(k + '=N' for k in want)} (N a figure or unknown), in that order"
    return {col: ("" if v == "unknown" else v) for (_, col), (_, _, v) in zip(HANDOVER_KEYS, pairs, strict=True)}, None
USAGE_FIELDS = {  # column -> accepted usage names, the first being the canonical one
    "cost_usd": ("cost_usd", "total_cost_usd"),
    "input_tokens": ("input_tokens",),
    "output_tokens": ("output_tokens",),
    "cache_read_tokens": ("cache_read_tokens", "cache_read_input_tokens"),
    "cache_write_tokens": ("cache_write_tokens", "cache_creation_input_tokens"),
}


def _usage_value(usage, column):
    """(value as text, error). Whole tokens as digits, cost as a plain decimal; floats are never formed."""
    names = USAGE_FIELDS[column]
    name = next((n for n in names if n in usage), None)
    if name is None:
        return None, f"usage.{column} is missing (also accepted: {', '.join(names[1:])})" if names[1:] else f"usage.{column} is missing"
    value = usage[name]
    if column == "cost_usd":
        if isinstance(value, str) and MONEY.match(value):
            value = Decimal(value)
        if isinstance(value, bool) or not isinstance(value, Decimal | int) or value < 0 or not Decimal(value).is_finite():
            return None, f"usage.{name} {value!r} is not a non-negative number"
        return format(Decimal(value), "f"), None
    if isinstance(value, bool) or not isinstance(value, int) or value < 0:
        return None, f"usage.{name} {value!r} is not a whole number of 0 or more"
    return str(value), None


def _same_model(configured, served):
    """True when the served model is the configured one: a bare family alias (opus, sonnet, haiku) pins no version, so it
    matches by family; a model id matches exactly, without its [1m]-style context suffix."""
    configured = re.sub(r"\[.*?\]$", "", configured)
    return configured in served.split("-") if re.fullmatch(r"[a-z]+", configured) else configured == served


def session_row(reply, meta):
    """(the row text, notes, errors) for a parsed get_session reply and the arguments the reply does not hold."""
    body = reply.get("ccr") if isinstance(reply.get("ccr"), dict) else reply
    session_id = body.get("id")
    if not isinstance(session_id, str) or not session_id:
        return None, [], ["the reply has no session id (id)"]
    em = body.get("external_metadata")
    em = em if isinstance(em, dict) else {}
    usage = em.get("usage")
    if not isinstance(usage, dict) or not usage:
        return None, [], [f"session {session_id} has no turns: external_metadata.usage is missing or empty"]
    figures, errors = {}, []
    for column in USAGE_FIELDS:
        figures[column], error = _usage_value(usage, column)
        if error:
            errors.append(error)
    if errors:
        return None, [], errors
    if all(Fraction(v) == 0 for v in figures.values()):
        return None, [], [f"session {session_id} has no turns: every usage figure is zero"]
    served = em.get("last_served_model")
    served = served if isinstance(served, str) else ""
    configured = body.get("configured_model")
    notes = []
    if served and isinstance(configured, str) and configured and not _same_model(configured, served):
        notes.append(f"note: served model {served!r} is not the configured {configured!r}: log a model-fallback incident row")
    context = body.get("session_context")
    effort = meta.get("effort") or (context.get("effort_level") if isinstance(context, dict) else "")
    row = {"date": meta["date"], "batch": meta["batch"], "pr": meta.get("pr", ""), "tasks": meta.get("tasks", ""),
           "role": meta["role"], "session_id": session_id, "model": served,
           "effort": effort if isinstance(effort, str) else "", "env": meta.get("env", ""), "result": meta["result"],
           **figures, **{k: meta.get(k, "") for k in ("handoffs", "verify_fails_before_push", "ci_red_runs",
                                                         "post_cap_commits", "owner_interventions", *HANDOVER_COLUMNS)}}
    columns = SESSION_ROW_COLUMNS
    buf = io.StringIO()
    writer = csv.writer(buf, lineterminator="\n")
    writer.writerow(columns)
    writer.writerow([row[c] for c in columns])
    text = "# metrics:session\n" + buf.getvalue()
    _, problems = build([text], ["row"])
    if problems:
        return None, notes, [re.sub(r"^row:\d+: ", "", p) for p in problems]
    return text, notes, []


def session_row_main(argv):
    ap = argparse.ArgumentParser(prog="agent_metrics.py session-row", description=SESSION_ROW_HELP,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("reply", metavar="REPLY_JSON", help="the saved get_session reply")
    ap.add_argument("--date", required=True, help="YYYY-MM-DD")
    ap.add_argument("--batch", required=True)
    ap.add_argument("--role", required=True)
    ap.add_argument("--result", required=True)
    ap.add_argument("--pr", default="")
    ap.add_argument("--tasks", default="", help="task ids, space-separated")
    ap.add_argument("--env", default="", help="the environment kind: normal or tooling")
    ap.add_argument("--effort", default="", help="default: session_context.effort_level of the reply")
    ap.add_argument("--handoffs", default="")
    ap.add_argument("--verify-fails", dest="verify_fails_before_push", default="")
    ap.add_argument("--ci-red-runs", dest="ci_red_runs", default="")
    ap.add_argument("--post-cap-commits", default="")
    ap.add_argument("--owner-interventions", default="")
    ap.add_argument("--context-pct-first-checkin", dest="context_pct_first_checkin", default="",
                    help="an orchestrator's context %% at its first check-in (0 to 100, one decimal at most)")
    ap.add_argument("--context-pct-handover", dest="context_pct_handover", default="",
                    help="an orchestrator's context %% at its handover")
    ap.add_argument("--checkin-turns", dest="checkin_turns", default="", help="an orchestrator's check-in turns")
    ap.add_argument("--handover-comment", metavar="FILE", default="",
                    help="the saved handover comment: its handover-metrics line fills the three figures above "
                         "(an argument wins)")
    args = ap.parse_args(argv)
    meta = vars(args)
    if args.handover_comment:
        try:
            figures, error = handover_figures(Path(args.handover_comment).read_text(encoding="utf-8"))
        except OSError as e:
            print(f"{args.handover_comment}: cannot read ({e.strerror})", file=sys.stderr)
            return 1
        if error:
            print(f"{args.handover_comment}: {error}", file=sys.stderr)
            return 1
        meta = {**figures, **{k: v for k, v in meta.items() if k in figures and v}, **{k: v for k, v in meta.items() if k not in figures}}
    try:
        reply = load_reply(args.reply)
    except OSError as e:
        print(f"{args.reply}: cannot read ({e.strerror})", file=sys.stderr)
        return 1
    except ValueError as e:
        print(f"{args.reply}: not JSON ({e})", file=sys.stderr)
        return 1
    if not isinstance(reply, dict):
        print(f"{args.reply}: expected a JSON object (a get_session reply)", file=sys.stderr)
        return 1
    text, notes, errors = session_row(reply, meta)
    for line in notes:
        print(line, file=sys.stderr)
    if errors:
        print("\n".join(f"{args.reply}: {e}" for e in errors), file=sys.stderr)
        return 1
    print(text, end="")
    return 0


READING_HELP = """Print the metrics:usage row (M1-225) for one owner reading of the weekly usage, for the orchestrator to post in the state issue.

  --percent N      the owner's reading, a whole number from 1 to 100
  --spent S        S when it was read: spent_usd of `agent_metrics.py pacing` at that time
  --resets-at T    the window's resetsAt (epoch seconds or ISO 8601 with a zone)
  --now T          when the reading was taken (the same forms)

The row is checked by the parser that reads it back, then printed; on any error nothing is printed (exit 1). Nothing is estimated."""

CALIBRATE_HELP = """Fit the weekly budget B from the owner's usage readings of one window and flag a reading that disagrees with S/B
(docs/DECISIONS.md PC2; owner decision 7610874705 item 3 on #778).

Reads the `usage` rows (M1-225, `agent_metrics.py reading`) of the window that resets at --resets-at, from saved `gh api` comment
lists or, with none, from the metrics issues and the state-issue chain like `pacing`. A reading from another window (another resets_at) is ignored; one
instant posted twice with the same figures counts once, with different figures it is an error.

  fitted B   = the median of S x 100 / percent over the readings, in whole dollars (exact fractions, rounded half up once; the mean
               of the two middle readings when the count is even)
  per reading: S/B in percent with B the given --budget (not the fitted one) and the gap in points between the reading and S/B;
               FLAG when the gap is 15 points or more (never rounded up to reach it)

Zero readings print a message, not a figure. The script never changes B: when it prints FLAG the orchestrator tells the owner, and B
changes only by a decisions PR (PC2). No judgement is made here."""
GAP_FLAG = 15  # points


def reading_main(argv):
    ap = argparse.ArgumentParser(prog="agent_metrics.py reading", description=READING_HELP,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--percent", required=True)
    ap.add_argument("--spent", required=True)
    ap.add_argument("--resets-at", required=True)
    ap.add_argument("--now", required=True)
    args = ap.parse_args(argv)
    try:
        read_at, resets = _stamp(_instant(args.now, "--now")), _stamp(_instant(args.resets_at, "--resets-at"))
    except ValueError as e:
        print(e, file=sys.stderr)
        return 1
    buf = io.StringIO()
    writer = csv.writer(buf, lineterminator="\n")
    writer.writerow(USAGE_REQ)
    writer.writerow([read_at, args.percent, args.spent, resets])
    text = "# metrics:usage\n" + buf.getvalue()
    _, problems = build([text], ["row"])
    if problems:
        print("\n".join(re.sub(r"^row:\d+: ", "", p) for p in problems), file=sys.stderr)
        return 1
    print(text, end="")
    return 0


def _truncated(x):
    """x (a Fraction, not negative) with one decimal, cut off, never rounded up: a shown 15.0 is always 15 or more."""
    tenths = math.floor(x * 10)
    return f"{tenths // 10}.{tenths % 10}"


def calibrate_readings(sources, resets):
    """(the window's readings as (read_at, percent, S as a Fraction) oldest first, error strings) from (name, comments) sources."""
    errors, seen = [], {}
    for path, comments in sources:
        for c in comments:
            body = c.get("body") or ""
            if not any(MARKER.match(line) for line in body.splitlines()):
                continue
            name = f"{path}#{c.get('id', '?')}"
            rows, row_errors = build([body], [name], only=("usage",))
            errors += row_errors
            for row in rows:
                if _instant(row["resets_at"], "resets_at") != resets:
                    continue
                figures = (int(row["percent"]), Fraction(row["spent_usd"]))
                first = seen.setdefault(row["read_at"], (name, figures))
                if first[1] != figures:
                    errors.append(f"{name}: usage reading at {row['read_at']} with different figures (first in {first[0]})")
    return ([] if errors else [(at, *figures) for at, (_, figures) in sorted(seen.items())]), errors


def calibrate_report(readings, budget, resets):
    """The text of the calibrate report for the window's readings and the given budget (a whole number of dollars)."""
    if not readings:
        return f"no usage readings for the window resetting at {_stamp(resets)}: nothing to fit\n"
    fits = sorted(Fraction(spent * 100, percent) for _, percent, spent in readings)
    middle = len(fits) // 2
    median = fits[middle] if len(fits) % 2 else (fits[middle - 1] + fits[middle]) / 2
    lines = [f"resets_at: {_stamp(resets)}", f"budget_usd: {budget}", f"readings: {len(readings)}",
             f"fitted_budget_usd: {math.floor(median + Fraction(1, 2))}"]
    for read_at, percent, spent in readings:
        share = spent * 100 / budget
        gap = abs(percent - share)
        lines.append(f"{read_at} percent={percent} spent_usd={_money(spent)} spent_pct={_truncated(share)} "
                     f"fitted_usd={math.floor(Fraction(spent * 100, percent) + Fraction(1, 2))} gap_points={_truncated(gap)}"
                     + (" FLAG" if gap >= GAP_FLAG else ""))
    return "\n".join(lines) + "\n"


def calibrate_main(argv):
    ap = argparse.ArgumentParser(prog="agent_metrics.py calibrate", description=CALIBRATE_HELP,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("comments", nargs="*", metavar="COMMENTS_JSON",
                    help="saved gh api comment lists; none: read the metrics issues and the state-issue chain with gh api")
    ap.add_argument("--state-issue", type=int, help="the newest state issue the chain starts from (default: the open issue labelled orchestrator-state)")
    ap.add_argument("--resets-at", required=True, help="the resetsAt of the window to calibrate (epoch seconds or ISO 8601 with a zone)")
    ap.add_argument("--budget", required=True, help="the current B in whole dollars (docs/DECISIONS.md PC2), used for every gap")
    args = ap.parse_args(argv)
    try:
        if not INT.match(args.budget) or int(args.budget) < 1:
            raise ValueError(f"--budget {args.budget!r} is not a positive whole number of dollars")
        resets = _instant(args.resets_at, "--resets-at")
        sources = [(path, _load_comments(path)) for path in args.comments]
        if not args.comments:
            sources, chain_errors = row_sources(_state_issues()[0] if args.state_issue is None else args.state_issue,
                                                resets - datetime.timedelta(days=7))
            if chain_errors:
                raise ValueError("\n".join(chain_errors))
        readings, errors = calibrate_readings(sources, resets)
        if errors:
            raise ValueError("\n".join(errors))
    except ValueError as e:
        print(e, file=sys.stderr)
        return 1
    print(calibrate_report(readings, int(args.budget), resets), end="")
    return 0


UNROWED_HELP = """List the idle or completed sessions that have no metrics:session row (a session archived or forgotten without its row).

REPLY_JSON is a saved get_session reply (an object, bare or under "ccr", or a JSON list of them); list_sessions rows hold no cost
and the sweep's lines hold no completed sessions, so neither is an input. Per reply it reads the id (id), the status
(session_status, without the SESSION_STATUS_ prefix), the role (the `role:` tag, `?` if none) and external_metadata.usage.cost_usd
(`?` if the usage field is missing; running sessions report it too, so it is no sign of an idle session). A running session is never
listed. An idle or completed (also archived or failed) session whose id is in no row is printed as `id | role | cost_usd`, one line
each, in the order given, the cost as reported; no line when every session has its row, and no row is read when there is no reply.

Rows are read as `pacing` reads them: the ledger files (--ledger, default docs/metrics/*.txt) and either the saved gh api comment
lists of --comments or, with none, the metrics issues and the state-issue chain (from --state-issue, default the open issue labelled orchestrator-state, back
through each 'replaces #N' line until an issue whose comments are all older than --since, default 7 days before --now, which
defaults to the current time). A row with no cost_usd still counts as the session's row. Malformed JSON, an input that is no reply,
an unknown status, a cost that is not a non-negative number or an unreadable row source is an error naming the file (exit 1, nothing
printed)."""
UNROWED_ACTIVE = {"RUNNING"}  # not listed: its row comes when it is idle
UNROWED_LISTED = {"IDLE", "COMPLETED", "ARCHIVED", "FAILED"}
ROLE_TAG = re.compile(r"^role:(.+)$")


def _load_replies(path):
    """[(id, status, role, cost text)] of one saved get_session reply file (an object or a list of them), or raises ValueError."""
    try:
        data = load_reply(path)
    except OSError as e:
        raise ValueError(f"{path}: cannot read ({e.strerror})") from None
    except ValueError as e:
        raise ValueError(f"{path}: not JSON ({e})") from None
    found = []
    for n, item in enumerate(data if isinstance(data, list) else [data], 1):
        where = f"{path}: item {n}" if isinstance(data, list) else path
        body = item.get("ccr") if isinstance(item, dict) and isinstance(item.get("ccr"), dict) else item
        if not isinstance(body, dict):
            raise ValueError(f"{where}: expected a get_session reply (a JSON object)")
        sid = body.get("id")
        if not isinstance(sid, str) or not sid:
            raise ValueError(f"{where}: the reply has no session id (id)")
        status = body.get("session_status")
        if not isinstance(status, str) or not status:
            raise ValueError(f"{where}: session {sid} has no session_status")
        status = status.removeprefix("SESSION_STATUS_")
        if status not in UNROWED_ACTIVE | UNROWED_LISTED:
            raise ValueError(f"{where}: session {sid} has an unknown session_status {body['session_status']!r}")
        tags = body.get("tags") if isinstance(body.get("tags"), list) else []
        roles = [m.group(1) for t in tags if isinstance(t, str) and (m := ROLE_TAG.match(t))]
        em = body.get("external_metadata")
        usage = em.get("usage") if isinstance(em, dict) else None
        cost = usage.get("cost_usd") if isinstance(usage, dict) else None
        if cost is None:
            cost_text = "?"
        else:
            if isinstance(cost, str) and MONEY.match(cost):
                cost = Decimal(cost)
            if isinstance(cost, bool) or not isinstance(cost, Decimal | int) or cost < 0:
                raise ValueError(f"{where}: session {sid} has usage.cost_usd {cost!r}, not a non-negative number")
            cost_text = str(cost) if isinstance(cost, int) else format(cost, "f")
        found.append((sid, status, roles[0] if roles else "?", cost_text))
    return found


def unrowed_main(argv):
    ap = argparse.ArgumentParser(prog="agent_metrics.py unrowed", description=UNROWED_HELP,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("replies", nargs="*", metavar="REPLY_JSON", help="saved get_session replies")
    ap.add_argument("--ledger", action="append", metavar="FILE", help="a metrics file (repeatable; default docs/metrics/*.txt)")
    ap.add_argument("--comments", action="append", metavar="COMMENTS_JSON",
                    help="a saved gh api comment list (repeatable); none: read the metrics issues and the state-issue chain with gh api")
    ap.add_argument("--state-issue", type=int, help="the newest state issue the chain starts from (default: the open issue labelled orchestrator-state)")
    ap.add_argument("--now", help="the current time, for --since (epoch seconds or ISO 8601 with a zone; default: the clock)")
    ap.add_argument("--since", help="the chain stops at the first issue whose comments are all older (default: 7 days before --now)")
    args = ap.parse_args(argv)
    errors, sessions = [], []
    for path in args.replies:
        try:
            sessions += _load_replies(path)
        except ValueError as e:
            errors.append(str(e))
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    wanted = [s for s in sessions if s[1] not in UNROWED_ACTIVE]
    if not wanted:
        return 0
    texts, names = [], []
    for path in args.ledger or sorted(str(p) for p in (ROOT / "docs/metrics").glob("*.txt")):
        try:
            texts.append(Path(path).read_text(encoding="utf-8"))
            names.append(path)
        except OSError as e:
            errors.append(f"{path}: cannot read ({e.strerror})")
    sources = []
    try:
        if args.comments is not None:
            for path in args.comments:
                try:
                    sources.append((path, _load_comments(path)))
                except ValueError as e:
                    errors.append(str(e))
        else:
            now = _instant(args.now, "--now") if args.now else datetime.datetime.now(datetime.UTC)
            since = _instant(args.since, "--since") if args.since else now - datetime.timedelta(days=7)
            chain, chain_errors = row_sources(_state_issues()[0] if args.state_issue is None else args.state_issue, since)
            sources, errors = chain, errors + chain_errors
    except ValueError as e:
        errors.append(str(e))
    for name, comments in sources:
        for c in comments:
            body = c.get("body") or ""
            if any(MARKER.match(line) for line in body.splitlines()):
                texts.append(body)
                names.append(f"{name}#{c.get('id', '?')}")
    have = set()
    for text, name in zip(texts, names, strict=True):
        rows, row_errors = build([text], [name], only=("session",))
        errors += row_errors
        have.update(r["session_id"] for r in rows if r["row_type"] == "session")
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    for sid, _, role, cost in wanted:
        if sid not in have:
            print(f"{sid} | {role} | {cost}")
    return 0


WEEK_ARG = re.compile(r"^([0-9]{4})-W(0[1-9]|[1-4][0-9]|5[0-3])$")
WEEK_CAP = Fraction(3)  # dollars a week (orchestrator.md R3)
DIGEST_MAX_LINES = 25
DIGEST_LIST = 6  # entries shown per "per PR" style line; the rest is "+N more"

DIGEST_HELP = """Print the body of the R3 weekly ops digest (M1-240) from docs/agent-metrics.csv: cost per role and per PR (session rows only,
never the review rows' cost_usd), rounds per PR, incidents by kind, owner interventions, escaped count, the running review counts and
the week's cost against the $3 cap, at most 25 lines. The week is the ISO week (Monday to Sunday) of the rows' date. With no session row in the
week it prints one skip line. The at most 3 proposals stay the orchestrator's."""
LEDGER_HELP = """List the open review runs and those past window_end (M1-240). --open FILE holds one run per line, `REVIEW_ID RUN_REF WINDOW_END`
(the runs #15 lists as open; `#` lines and blank lines are skipped). A run whose (review_id, run_ref) already has a review row in
the CSV is done and not listed. A run is past when window_end is before --today (default: today, UTC)."""


def _read_csv_rows(path):
    try:
        with open(path, encoding="utf-8", newline="") as f:
            return list(csv.DictReader(f)), None
    except OSError as e:
        return None, f"{path}: cannot read ({e.strerror})"


def _top(counts, label):
    """`label a x, b y, +N more` for a dict of name -> text, biggest first."""
    items = list(counts)[:DIGEST_LIST]
    text = ", ".join(items)
    if len(counts) > DIGEST_LIST:
        text += f", +{len(counts) - DIGEST_LIST} more"
    return f"{label}: {text}" if items else f"{label}: none"


def digest_lines(rows, week):
    """The digest body lines for ISO week `week` (YYYY-Www) from CSV rows (dicts), or the one skip line."""
    year, number = (int(x) for x in WEEK_ARG.match(week).groups())
    try:
        monday = datetime.date.fromisocalendar(year, number, 1)
    except ValueError:
        raise ValueError(f"{week} is not an ISO week (it has no such number)") from None
    days = {(monday + datetime.timedelta(d)).isoformat() for d in range(7)}
    mine = [r for r in rows if r.get("date") in days]
    sessions = [r for r in mine if r.get("row_type") == "session"]
    if not sessions:
        return [f"{week}: no session rows in the week, digest skipped"]
    total, per_role, per_pr = Fraction(0), {}, {}
    for r in sessions:
        cost = Fraction(r["cost_usd"]) if r.get("cost_usd") else Fraction(0)
        total += cost
        per_role[r.get("role") or "?"] = per_role.get(r.get("role") or "?", Fraction(0)) + cost
        if r.get("pr"):
            per_pr[r["pr"]] = per_pr.get(r["pr"], Fraction(0)) + cost
    rounds, incidents = {}, {}
    for r in mine:
        if r["row_type"] == "round":
            rounds[r["pr"]] = rounds.get(r["pr"], 0) + 1
        elif r["row_type"] == "incident":
            incidents[r["incident_kind"]] = incidents.get(r["incident_kind"], 0) + 1
    escaped = sum(1 for r in mine if r["row_type"] == "escaped")
    owner = sum(int(r["owner_interventions"]) for r in sessions if r.get("owner_interventions"))
    reviews = [r for r in rows if r.get("row_type") == "review"]
    counts = {f: sum(int(r[f]) for r in reviews if r.get(f)) for f in REVIEW_COUNTS}

    def by_cost(d):
        return dict(sorted(d.items(), key=lambda kv: (-kv[1], str(kv[0]))))

    cap = "over the cap" if total > WEEK_CAP else "within the cap"
    return [
        f"Weekly ops digest {week} (rows dated {monday.isoformat()} to {(monday + datetime.timedelta(6)).isoformat()})",
        _top({f"{k} ${_money(v)}": v for k, v in by_cost(per_role).items()}, "cost per role"),
        _top({f"#{k} ${_money(v)}": v for k, v in by_cost(per_pr).items()}, "cost per PR"),
        _top({f"#{k} {v}": v for k, v in sorted(rounds.items(), key=lambda kv: (-kv[1], int(kv[0])))}, "rounds per PR"),
        _top({f"{k} {v}": v for k, v in sorted(incidents.items(), key=lambda kv: (-kv[1], kv[0]))}, "incidents by kind"),
        f"owner interventions: {owner}; escaped: {escaped}",
        f"review ledger (all runs): {len(reviews)} runs, findings {counts['findings']}, acted on {counts['acted_on']}, "
        f"ignored {counts['ignored']}, disputed {counts['disputed']}, deferred {counts['deferred']}",
        f"week cost: ${_money(total)} of the ${WEEK_CAP} cap ({cap}); session rows only",
    ][:DIGEST_MAX_LINES]


def digest_main(argv):
    ap = argparse.ArgumentParser(prog="agent_metrics.py digest", description=DIGEST_HELP)
    ap.add_argument("--week", required=True, help="the ISO week, YYYY-Www")
    ap.add_argument("--csv", default=str(ROOT / "docs/agent-metrics.csv"), help="the metrics CSV (default docs/agent-metrics.csv)")
    args = ap.parse_args(argv)
    if not WEEK_ARG.match(args.week):
        print(f"--week {args.week!r} is not an ISO week (YYYY-Www, 01..53)", file=sys.stderr)
        return 1
    rows, error = _read_csv_rows(args.csv)
    if error:
        print(error, file=sys.stderr)
        return 1
    try:
        lines = digest_lines(rows, args.week)
    except ValueError as e:
        print(e, file=sys.stderr)
        return 1
    print("\n".join(lines))
    return 0


def parse_open_runs(text, name):
    """([(review_id, run_ref, window_end date)], error strings) for the open-runs file."""
    runs, errors = [], []
    for number, line in enumerate(text.splitlines(), 1):
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        parts = line.split()
        if len(parts) != 3:
            errors.append(f"{name}:{number}: expected `REVIEW_ID RUN_REF WINDOW_END`")
            continue
        review_id, run_ref, end = parts
        if not REVIEW_ID.match(review_id):
            errors.append(f"{name}:{number}: review_id {review_id!r} is not R1..R12 (R2 is not ledgered)")
        elif not RUN_REF.match(run_ref):
            errors.append(f"{name}:{number}: run_ref {run_ref!r} is not a PR number, an ISO week or a milestone")
        elif _parse_date(end) is None:
            errors.append(f"{name}:{number}: window_end {end!r} is not YYYY-MM-DD")
        else:
            runs.append((review_id, run_ref, _parse_date(end)))
    return runs, errors


def ledger_main(argv):
    ap = argparse.ArgumentParser(prog="agent_metrics.py ledger", description=LEDGER_HELP)
    ap.add_argument("--open", required=True, metavar="FILE", help="the open review runs, one `REVIEW_ID RUN_REF WINDOW_END` per line")
    ap.add_argument("--csv", default=str(ROOT / "docs/agent-metrics.csv"), help="the metrics CSV (default docs/agent-metrics.csv)")
    ap.add_argument("--today", help="YYYY-MM-DD (default: today, UTC)")
    args = ap.parse_args(argv)
    today = _parse_date(args.today) if args.today else datetime.datetime.now(datetime.UTC).date()
    if today is None:
        print(f"--today {args.today!r} is not YYYY-MM-DD", file=sys.stderr)
        return 1
    rows, error = _read_csv_rows(args.csv)
    if error:
        print(error, file=sys.stderr)
        return 1
    try:
        text = Path(args.open).read_text(encoding="utf-8")
    except OSError as e:
        print(f"{args.open}: cannot read ({e.strerror})", file=sys.stderr)
        return 1
    runs, errors = parse_open_runs(text, args.open)
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    done = {(r["review_id"], r["run_ref"]) for r in rows if r.get("row_type") == "review"}
    lines = []
    for review_id, run_ref, end in sorted((x for x in runs if x[:2] not in done), key=lambda x: (x[2], x[0], x[1])):
        word = "PAST window_end" if end < today else "open"
        tail = ": post its review row" if end < today else ""
        lines.append(f"{word}: {review_id} {run_ref} window_end {end.isoformat()}{tail}")
    print("\n".join(lines) if lines else "nothing open: every listed run has its review row")
    return 0


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    if argv[:1] == ["pacing"]:
        return pacing_main(argv[1:])
    if argv[:1] == ["session-row"]:
        return session_row_main(argv[1:])
    if argv[:1] == ["reading"]:
        return reading_main(argv[1:])
    if argv[:1] == ["calibrate"]:
        return calibrate_main(argv[1:])
    if argv[:1] == ["ledger-add"]:
        return ledger_add_main(argv[1:])
    if argv[:1] == ["unrowed"]:
        return unrowed_main(argv[1:])
    if argv[:1] == ["digest"]:
        return digest_main(argv[1:])
    if argv[:1] == ["ledger"]:
        return ledger_main(argv[1:])
    if argv[:1] == ["metrics-issue"]:
        return metrics_issue_main(argv[1:])
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("inputs", nargs="*", help="saved comment files (default docs/metrics/*.txt)")
    ap.add_argument("-o", "--output", default=str(ROOT / "docs/agent-metrics.csv"))
    ap.add_argument("--check", action="store_true", help="fail if the output file is not up to date")
    ap.add_argument("--caused-by", metavar="FILE", help="print N from the `Caused by: #N` line of an issue body file")
    args = ap.parse_args(argv)
    if args.caused_by:
        try:
            body = Path(args.caused_by).read_text(encoding="utf-8")
        except OSError as e:
            print(f"{args.caused_by}: cannot read ({e.strerror})", file=sys.stderr)
            return 1
        n = caused_by(body)
        if n is None:
            print(f"{args.caused_by}: no single 'Caused by: #N' line", file=sys.stderr)
            return 1
        print(n)
        return 0
    paths = args.inputs or sorted(str(p) for p in (ROOT / "docs/metrics").glob("*.txt"))
    texts, names, errors = [], [], []
    for p in paths:
        try:
            texts.append(Path(p).read_text(encoding="utf-8"))
            names.append(p)
        except OSError as e:
            errors.append(f"{p}: cannot read input ({e.strerror})")
    if not paths:
        errors.append("no input files")
    rows, parse_errors = build(texts, names)
    errors += parse_errors
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    text = render(rows)
    out = Path(args.output)
    if args.check:
        if not out.is_file() or out.read_text(encoding="utf-8") != text:
            print(f"{args.output} is out of date: rerun scripts/agent_metrics.py", file=sys.stderr)
            return 1
        return 0
    out.write_text(text, encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
