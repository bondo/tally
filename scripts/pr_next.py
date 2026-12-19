#!/usr/bin/env python3
"""The NEXT line of an open PR and the merge_ready.py refusal handler (M1-263, owner decision 7861921972 on #1088).

Encodes orchestrator-card.md steps 8 to 11, ORCHESTRATION 7.2.3 and 7.5, agents/roles.yaml (reviewer or recheck-reviewer) and
docs/DECISIONS.md MG4 and MG7, so the orchestrator reads one line instead of re-deriving them. It only reports: no spawn, label or merge.
It fails closed: whatever it cannot decide (no round, an unparsed comment, an unknown verdict, an unreadable compare, a merge commit in the
range, unknown CI or files) is a full reviewer, and a refusal it does not know is `NEXT: read the refusal`.

Usage:
  python3 -I scripts/pr_next.py next FACTS.json                 prints `NEXT: <step>` (orch_wake.py prints these in its `## PR next` section)
  python3 -I scripts/pr_next.py refusal FACTS.json STDERR|-     prints one `NEXT:` line per action for the stderr of a refused merge_ready.py call
Exit status: 0, 2 for unreadable facts or bad usage.

FACTS (one PR): number, head (full sha), draft, labels, ci (green|red|pending|null), round (null when no round comment is in the
window), verdicts (`R:ready_nits_only`, `S:changes_requested`, ...), above_nit (count), progress, unparsed, reviewed (the head the last
round covered, a sha or prefix, null if unknown), goldens (intended|not_intended|null), holder (session writing the branch or null),
needs_owner (list), files (the PR's changed files, null if unknown), delta (reviewed..head: {lines, files, merge}, null if unknown),
approvals (`batch approval:` records naming the PR: [{id, head}]).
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
        "needs_owner", "files", "delta", "approvals")
TEST_RE = re.compile(r"(^|/)src/(test|androidTest)/|(^|/)test_[^/]*\.py$|Test\.kt$|^firebase/test/|(^|/)test/")
PROCESS_MD = re.compile(r"^(CLAUDE|REVIEW)\.md$|^(agents|\.claude|\.github)/")


def _kind(name):
    if TEST_RE.search(name):
        return "tests"
    return "docs" if name.endswith(".md") and not PROCESS_MD.match(name) else "code"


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
    if any(n.startswith(".claude/") for n in names):
        return "owner: the PR touches .claude/ (owner-retained, 1.1): ask the owner for the batch approval"
    if all(merge_ready.allowed("general", n) for n in names):
        return None
    if (record := _approved(f)) is not None:
        return f"merge: python3 -I scripts/merge_ready.py --wait --approval {record} {f['number']} {f['head']} owner-batch"
    if not merge_ready.low_risk_scope(f["files"], f["labels"]):
        return (f"low-risk record: python3 -I scripts/approve_facts.py --pr {f['number']} --sha {f['head']} --low-risk --record <your session id>; "
                "post its line on the state issue only when every fact passes, else the approver")
    return "approver: owner-only paths beyond the low-risk scope (7680868799), or a risk:high or area label"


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
    if not kinds <= {"changes_requested", "ready_nits_only"}:
        return _full(f"unknown verdict {sorted(kinds)}")
    if not f["reviewed"]:
        return _full("the reviewed head is unknown")
    if not _same(f["head"], f["reviewed"]):
        return _delta_step(f)
    open_ = f["above_nit"] > 0 or "changes_requested" in kinds or f["goldens"] == "not_intended"
    if open_ and f["round"] >= MAX_ROUNDS:
        return f"escalation reviewer: round {f['round']} still has findings above nit (7.2.2)"
    if open_:
        who = f["holder"] or "no session holds the branch: spawn a fix-round implementer from handoff/<branch>.md"
        why = "the goldens are not intended" if f["goldens"] == "not_intended" else f"{f['above_nit']} finding(s) above nit open"
        return f"fix round ({why}): {who}"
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


REASON_RE = re.compile(r"^merge_ready: refused PR (\d+): (.*)$", re.M)
REASONS = (  # (pattern of one reason, tag)
    (r"head is [0-9a-f]+, not [0-9a-f]+", "moved"),
    (r"mergeable_state is behind\b|.*merge main into the PR and let CI run", "behind"),
    (r"mergeable_state is dirty\b", "dirty"),
    (r"required check .*: (pending|missing)", "wait"),
    (r"required check .*: ", "red"),
    (r"mergeable_state is (blocked|unknown|unstable),", "blocked"),
    (r"PR \d+ comes earlier in the batch", "earlier"),
    (r"approval comment|the batch approval|approved sha|PR \d+ is not in the batch approval", "approval"),
    (r"head [0-9a-f]+ does not descend|commit [0-9a-f]+ after the approved", "approval"),
    (r"path outside kind", "owner"),
)


def refusal_steps(text, f):
    """`NEXT:` lines for the stderr of a refused merge_ready.py call on this PR (7.5 refusal rules, MG4, MG7)."""
    n = f["number"]
    reasons = [r for num, r in REASON_RE.findall(text) if int(num) == n]
    tags = {}
    for r in reasons:
        tag = next((t for p, t in REASONS if re.match(p, r)), None)
        if tag is None:
            return ["NEXT: read the refusal"]
        tags.setdefault(tag, r)
    if not tags:
        return ["NEXT: read the refusal"]
    if "moved" in tags:  # every other reason is about a head that is gone
        actual, asked = re.match(r"head is ([0-9a-f]+), not ([0-9a-f]+)", tags["moved"]).groups()
        parts = [f"head moved to {actual}: rerun orch_wake.py and follow its NEXT line for #{n}"]
        record = next((a["id"] for a in f["approvals"] if len(a["head"]) >= 7 and asked.startswith(a["head"][:7])), None)
        if record is not None:
            parts.append(f"approval {record} names {asked}: it stands only if the new head is that commit plus update-branch merges of main "
                         "(merge_ready.py checks it), else a fresh approver")
        if "golden-update" in f["labels"]:
            parts.append("re-note golden-update at the new head after the re-check round (MG7)")
        return ["NEXT: " + "; ".join(parts)]
    if "blocked" in tags and not ({"wait", "red"} & tags.keys()):
        return ["NEXT: read the refusal"]
    out = []
    if "behind" in tags:
        out.append(f"NEXT: ask {f['holder']} (writer of the branch) to merge main into #{n} and push, then merge_ready.py --wait (MG4)" if f["holder"]
                   else f"NEXT: scripts/update-branch.sh {n} {f['head']}, then merge_ready.py --wait (MG4)")
    if "dirty" in tags:
        out.append(f"NEXT: conflicts: {f['holder'] or 'a fix-round implementer'} merges main and resolves them (a server-side merge cannot)")
    if "red" in tags:
        out.append("NEXT: ci-red-check (7.3a) on the failed check; MG6: one re-run per head for a flake, else the implementer")
    elif "wait" in tags:
        out.append("NEXT: wait for CI: repeat the same merge_ready.py call with --wait")
    if "earlier" in tags:
        out.append(f"NEXT: merge #{re.search(r'PR (\d+)', tags['earlier']).group(1)} first (a batch is merged in order)")
    if "approval" in tags:
        out.append(f"NEXT: approver: a fresh `batch approval:` record for #{n}@{f['head']}")
    if "owner" in tags:
        step = f["files"] is not None and _owner_step(f)
        out.append(f"NEXT: {step}" if step else "NEXT: read the refusal")
    return out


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
    if len(argv) not in (2, 3) or argv[0] not in ("next", "refusal") or (argv[0] == "refusal") != (len(argv) == 3):
        print("usage: pr_next.py next FACTS.json | pr_next.py refusal FACTS.json STDERR|-", file=sys.stderr)
        return 2
    try:
        f = load_facts(argv[1])
    except ValueError as e:
        print(f"pr_next: {e}", file=sys.stderr)
        return 2
    if argv[0] == "next":
        print("NEXT: " + next_step(f))
        return 0
    text = sys.stdin.read() if argv[2] == "-" else Path(argv[2]).read_text(encoding="utf-8", errors="replace")
    print("\n".join(refusal_steps(text, f)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
