#!/usr/bin/env python3
"""The NEXT line of an open PR (M1-263, owner decision 7861921972 on #1088; the refusal handler is M1-263.2).

Encodes orchestrator-card.md steps 8 to 11, ORCHESTRATION 7.2.3 and 7.5, agents/roles.yaml (reviewer or recheck-reviewer) and
docs/DECISIONS.md MG4 and MG7, so the orchestrator reads one line instead of re-deriving them. It only reports: no spawn, label or merge.
It fails closed: whatever it cannot decide (no round, an unparsed comment, an unknown verdict, an unreadable compare, a merge commit in the
range, unknown CI or files) is a full reviewer.

Usage:
  python3 -I scripts/pr_next.py next FACTS.json                 prints `NEXT: <step>` (M1-263.1: orch_wake.py prints these in its `## PR next` section)
Exit status: 0, 2 for unreadable facts or bad usage.

FACTS (one PR): number, head (full sha), draft, labels, ci (green|red|pending|null), round (null when no round comment is in the
window), verdicts (`R:ready_nits_only`, `S:changes_requested`, ...), above_nit (count), progress, unparsed, reviewed (the head the last
round covered, a sha or prefix, null if unknown), goldens (intended|not_intended|null), holder (session writing the branch or null),
needs_owner (list), files (the PR's changed files, null if unknown), delta (reviewed..head: {lines, files, merge}, null if unknown),
approvals (`batch approval:` records naming the PR: [{id, head}]), batch_round (the round's number within its batch, null: `round`; the
cap is per batch, 6.2), escalation (null, or the escalation reviewer's ruling {ruling: fix|split|owner, round: the PR round, never
batch-relative}: one per PR, 7.2.2), accepted
(null, or the head an `accepted:` comment of the decider names: every finding above nit deferred, REVIEW.md Loop and cap item 3).
`above_nit` counts only findings that are not deferred; disputed counts those of them the author disputed after the reviewed round (REVIEW.md item 5).
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above

MAX_ROUNDS = 4  # agents/roles.yaml review.max_rounds (a test compares them)
SMALL_CODE, SMALL_TESTS_DOCS = 30, 150  # ORCHESTRATION 7.2.3 item 2: changed lines of a fix a recheck-reviewer may take
SENSITIVE = {"area:security-rules", "area:sync-merge", "area:release"}  # a second reviewer pass first (7.2.2)
KEYS = ("number", "head", "draft", "labels", "ci", "round", "verdicts", "above_nit", "progress", "unparsed", "reviewed", "goldens", "holder",
        "needs_owner", "files", "delta", "approvals", "batch_round", "escalation", "accepted", "disputed")
TEST_RE = re.compile(r"(^|/)src/(test|androidTest)/|(^|/)test_[^/]*\.py$|Test\.kt$|^firebase/test/|(^|/)test/")


def _process_text(name):
    """A path on merge_ready's explicit owner-only lists (process files); its fail-closed fallback would make handoff/ and README.md process text."""
    n = name.casefold()
    return n in merge_ready.OWNER_ONLY_FILES or n.startswith(merge_ready.OWNER_ONLY_PREFIXES) or n.rsplit("/", 1)[-1] in merge_ready.OWNER_ONLY_BASENAMES


def _kind(name):
    if TEST_RE.search(name):
        return "tests"
    return "docs" if name.endswith(".md") and not _process_text(name) else "code"


def _full(why):
    return f"reviewer (full): {why}"


def _same(head, reviewed):
    return len(reviewed) >= 7 and (head.startswith(reviewed) or reviewed.startswith(head))


def _delta_step(f):
    """The review of a head that moved past the reviewed one: recheck-reviewer for a small fix, else a full reviewer."""
    d = f["delta"]
    if not isinstance(d, dict) or not isinstance(d.get("lines"), int) or not isinstance(d.get("files"), list):
        return _full("the compare reviewed..head is unavailable, so the new commits cannot be sized")
    if d.get("merge"):
        return _full("a merge commit is in reviewed..head (a main merge or update-branch), so the change cannot be sized")
    limit = SMALL_TESTS_DOCS if d["files"] and all(_kind(n) != "code" for n in d["files"]) else SMALL_CODE
    if d["lines"] <= limit:
        return f"recheck-reviewer (delta of {d['lines']} lines, limit {limit}): reviewed {f['reviewed'][:7]}..{f['head'][:7]}"
    return _full(f"reviewed..head is {d['lines']} lines, above the {limit} a recheck-reviewer takes")


def _approved(f):
    return next((a["id"] for a in f["approvals"] if len(a["head"]) >= 7 and f["head"].startswith(a["head"])), None)


def _owner_step(f):
    """The step of a clean, ready PR whose paths are not all `general` ones, or None when `general` may merge it."""
    names = [x for fl in f["files"] for x in (fl["filename"], fl.get("previous_filename")) if x]
    record = _approved(f)
    if any(n.startswith(".claude/") for n in names) and record is None:
        return "owner: the PR touches .claude/ (owner-retained, 1.1): ask the owner for the batch approval"
    if all(merge_ready.allowed("general", n) for n in names):
        return None
    if record is not None:  # for a .claude/ PR merge_ready.py refuses a record that is not the owner's
        return f"merge: python3 -I scripts/merge_ready.py --wait --approval {record} {f['number']} {f['head']} owner-batch"
    if not merge_ready.low_risk_scope(f["files"], f["labels"]):
        return (f"low-risk record: python3 -I scripts/approve_facts.py --pr {f['number']} --sha {f['head']} --low-risk --record <your session id>; "
                "post its line on the state issue only when every fact passes, else the approver")
    return "approver: owner-only paths beyond the low-risk scope (7680868799), or a risk:high or area label"


def _open_step(f):
    """Findings above nit are open on the reviewed head: the fix round, the one escalation per PR, or the owner (REVIEW.md Loop and cap item 4)."""
    esc, rnd = f["escalation"], f["batch_round"] or f["round"]
    owner = "owner: the escalation ruling was already given, so anything above nit still open goes to the owner (no second escalation, 7.2.2)"
    if esc is not None and isinstance(esc.get("round"), int) and esc["round"] < f["round"] - rnd + 1:  # a ruling of an earlier batch: fresh 4 (6.2)
        if rnd >= MAX_ROUNDS:
            return owner
    elif esc is None:
        if rnd >= MAX_ROUNDS:  # the cap is per batch (6.2)
            return f"escalation reviewer: round {rnd} of the batch still has findings above nit (7.2.2)"
    elif esc.get("ruling") == "split":
        return "split: the escalation reviewer ruled split, the work moves to a new PR from main with merge commits (7.2.2)"
    elif esc.get("ruling") not in ("fix", "owner") or not isinstance(esc.get("round"), int) or f["round"] > esc["round"]:  # both PR rounds
        return owner
    if f["disputed"] >= f["above_nit"] > 0:
        return _full(f"every open finding above nit is disputed by the author ({f['disputed']}); a fresh reviewer withdraws or restates it (item 5)")
    who = f["holder"] or "no session holds the branch: spawn a fix-round implementer from handoff/<branch>.md"
    why = "the goldens are not intended" if f["goldens"] == "not_intended" else f"{f['above_nit']} finding(s) above nit open"
    return f"fix round ({why}): {who}"


def next_step(f):
    """The next step of one open PR as text (no `NEXT: ` prefix)."""
    if f["needs_owner"]:
        return "owner: " + "; ".join(str(x) for x in f["needs_owner"])
    if f["progress"]:
        return "wait: a reviewer round is in progress"
    if f["unparsed"]:
        return _full("a round comment cannot be read (unparsed)")
    if f["round"] is None or not f["verdicts"]:
        return _full("round 1, no round comment found" if not f["reviewed"] else "no round comment in the window, so the verdict is unknown")
    kinds = {v.split(":", 1)[-1] for v in f["verdicts"]}
    if not kinds <= {"changes_requested", "ready_nits_only", "ready_deferred"}:
        return _full(f"unknown verdict {sorted(kinds)}")
    if not f["reviewed"]:
        return _full("the reviewed head is unknown")
    if not _same(f["head"], f["reviewed"]):
        return _delta_step(f)
    open_ = f["above_nit"] > 0 or f["goldens"] == "not_intended"
    if open_:
        return _open_step(f)
    accepted = f["accepted"] and _same(f["reviewed"], f["accepted"])
    if "changes_requested" in kinds and not accepted:  # nothing open: every finding above nit was deferred, the decider accepts (7.2.1)
        return (f"accept: every finding above nit of round {f['round']} is deferred; post `accepted: all findings above nit deferred (#a, #b)` "
                "for the reviewed head, then mark ready")
    if f["labels"] and SENSITIVE & set(f["labels"]) and not any(v.startswith("S:") for v in f["verdicts"]):
        return "second-reviewer: a security-rules, sync-merge or release PR needs the second pass before ready (7.2.2)"
    if f["goldens"] == "intended" and "golden-update" not in f["labels"]:
        return f"label golden-update on #{f['number']} with the note \"#{f['number']}@{f['head'][:7]}, round {f['round']}, goldens intended\""
    if f["ci"] not in ("green", "red", "pending"):
        return _full("CI state unknown")
    if f["files"] is None:
        return _full("the PR's file list is unavailable (files)")
    if f["ci"] == "red":
        return "ci-red-check (7.3a): a check is red on the head"
    if f["ci"] == "pending":
        return "wait: CI is pending on the head"
    if f["draft"]:
        return f"mark ready: scripts/mark-ready.sh {f['number']}"
    return _owner_step(f) or f"merge: python3 -I scripts/merge_ready.py --wait {f['number']} {f['head']} general"


def load_facts(path):
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as e:
        raise ValueError(f"facts {path}: {e}") from None
    missing = [k for k in KEYS if not isinstance(data, dict) or k not in data]
    if missing:
        raise ValueError(f"facts {path}: missing {', '.join(missing)}")
    return data


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    if len(argv) != 2 or argv[0] != "next":
        print("usage: pr_next.py next FACTS.json", file=sys.stderr)
        return 2
    try:
        f = load_facts(argv[1])
    except ValueError as e:
        print(f"pr_next: {e}", file=sys.stderr)
        return 2
    print("NEXT: " + next_step(f))
    return 0


if __name__ == "__main__":
    sys.exit(main())
