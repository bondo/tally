#!/usr/bin/env python3
"""The NEXT line of an open PR (M1-263, owner decision 7861921972 on #1088; the refusal handler is M1-263.2).

Encodes orchestrator-card.md steps 8 to 11, ORCHESTRATION 7.2.3 and 7.5, agents/roles.yaml (reviewer or recheck-reviewer) and
docs/DECISIONS.md MG4 and MG7, so the orchestrator reads one line instead of re-deriving them. It only reports: no spawn, label or merge.
It fails closed: whatever it cannot decide (no round, an unparsed comment, an unknown verdict, an unreadable compare, a merge commit beside
new work, unknown CI or files) is a full reviewer.

A merge_ready.py refusal is read the same way (`refusal`): one `NEXT:` line per action, and `NEXT: read the refusal` for a reason it does not know,
one of another PR, or a mix with an unknown one (M1-263.2).

A `general` merge line needs more than allowed paths (M2-415): merge_ready.py's `general` content checks (`refusals`) must refuse nothing.

A `batch approval:` record for the PR's current head (`approvals`) on a ready, non-draft PR whose CI is not red is the merge line even while CI is
pending or the file list or CI state is unknown (M1-271): with `--wait` merge_ready.py waits for a pending check and checks the rest
itself. A record for an older head counts in the same way when it stands (only update-branch merges of main followed, ORCHESTRATION 7.5 D2;
M2-295.2), else it changes nothing. It skips no review step: a head that moved past the reviewed one is reviewed first.

Usage:
  python3 -I scripts/pr_next.py next FACTS.json                 prints `NEXT: <step>` (M1-263.1: orch_wake.py prints these in its `## PR next` section)
  python3 -I scripts/pr_next.py refusal FACTS.json STDERR|-     prints one `NEXT:` line per action for the stderr of a refused merge_ready.py call
FACTS.json may be replaced by `--digest DIR --pr N`: the facts of open PR N from the saved wake digest in DIR (orch_wake.py `digest_facts`, offline:
the file list and the compare are unknown there, so an owner-only path says `read the refusal`).
Exit status: 0, 2 for unreadable facts or bad usage.

FACTS (one PR): number, head (full sha), draft, labels, ci (green|red|pending|null),
round (null when the PR has no round comment: orch_wake.py reads all its comments when the inbox window has none, M2-292), verdicts
(`R:ready_nits_only`, `S:changes_requested`, ...), above_nit (count), progress, unparsed, reviewed (the head the last
round covered, a sha or prefix, null if unknown), goldens (intended|not_intended|null), holder (session writing the branch or null),
needs_owner (list), files (the PR's changed files, null if unknown), refusals ({content: [...], tasks: [...]}: what merge_ready.py's general content
checks and its tasks_problems say against the head; null if not run: a read failed, or the PR is a draft or its CI not green), delta
(reviewed..head: {lines, files, merge, only_main}, null if unknown), approvals (`batch approval:` records naming the PR: [{id, head, stands}]; `stands` true when the record covers the PR head although it names an
older one (the head is `head` plus update-branch merges of main only, by merge_ready.py's rule, and the record is not the orchestrator's low-risk
one), false or absent when that is not shown, always offline), batch_round (the round's number within its batch, null: `round`; the
cap is per batch, 6.2), escalation (null, or the escalation reviewer's ruling {ruling: fix|split|owner, round: the PR round, never
batch-relative}: one per PR, 7.2.2), accepted
(null, or the head an `accepted:` comment of the decider names: every finding above nit deferred, REVIEW.md Loop and cap item 3),
held ({progress|unparsed: [comment id]}, or {}: the comments behind that flag that a finished round comment followed, named on the line).
`above_nit` counts only findings that are not deferred; disputed counts those of them the author disputed after the reviewed round (REVIEW.md item 5).
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above

MAX_ROUNDS = 4  # agents/roles.yaml review.max_rounds (a test compares them)
SMALL_CODE, SMALL_TESTS_DOCS = 30, 150  # ORCHESTRATION 7.2.3 item 2: changed lines of a fix a recheck-reviewer may take
SENSITIVE = {"area:security-rules", "area:sync-merge", "area:release"}  # a second reviewer pass first (7.2.2)
KEYS = (
    "number",
    "head",
    "draft",
    "labels",
    "ci",
    "round",
    "verdicts",
    "above_nit",
    "progress",
    "unparsed",
    "reviewed",
    "goldens",
    "holder",
    "needs_owner",
    "files",
    "delta",
    "approvals",
    "batch_round",
    "escalation",
    "accepted",
    "disputed",
    "held",
    "refusals",
)
TEST_RE = re.compile(r"(^|/)src/(test|androidTest)/|(^|/)test_[^/]*\.py$|Test\.kt$|^firebase/test/|(^|/)test/")


def _process_text(name: str) -> bool:
    """A path on merge_ready's explicit owner-only lists (process files); its fail-closed fallback would make handoff/ and README.md process text."""
    n = name.casefold()
    return n in merge_ready.OWNER_ONLY_FILES or n.startswith(merge_ready.OWNER_ONLY_PREFIXES) or n.rsplit("/", 1)[-1] in merge_ready.OWNER_ONLY_BASENAMES


def _kind(name: str) -> str:
    if TEST_RE.search(name):
        return "tests"
    return "docs" if name.endswith(".md") and not _process_text(name) else "code"


def _full(why: str) -> str:
    return f"reviewer (full): {why}"


def _same(head: str, reviewed: str) -> bool:
    return len(reviewed) >= 7 and (head.startswith(reviewed) or reviewed.startswith(head))


def _only_main(f: dict[str, Any]) -> bool:
    """Every commit after the reviewed head is an update-branch merge of main: orch_wake.py judges it by merge_ready.py's rule (M2-295.1)."""
    return isinstance(f["delta"], dict) and f["delta"].get("only_main") is True


def _delta_step(f: dict[str, Any]) -> str:
    """The review of a head that moved past the reviewed one: recheck-reviewer for a small fix or only merges of main, else a full reviewer."""
    d = f["delta"]
    if not isinstance(d, dict) or not isinstance(d.get("lines"), int) or not isinstance(d.get("files"), list):
        return _full("the compare reviewed..head is unavailable, so the new commits cannot be sized")
    if _only_main(f):  # nothing of the PR is new, so main's lines are not sized
        return f"recheck-reviewer (only merges of main since the reviewed head): reviewed {f['reviewed'][:7]}..{f['head'][:7]}"
    if d.get("merge"):
        return _full("a merge commit not shown to be only an update-branch merge of main is in reviewed..head, so the change cannot be sized")
    limit = SMALL_TESTS_DOCS if d["files"] and all(_kind(n) != "code" for n in d["files"]) else SMALL_CODE
    if d["lines"] <= limit:
        return f"recheck-reviewer (delta of {d['lines']} lines, limit {limit}): reviewed {f['reviewed'][:7]}..{f['head'][:7]}"
    return _full(f"reviewed..head is {d['lines']} lines, above the {limit} a recheck-reviewer takes")


def _approved(f: dict[str, Any]) -> str | None:
    """The id of the batch approval record that covers the head: one that names it, else the newest one (highest comment id) that stands (D2)."""
    records = [a for a in f["approvals"] if len(a["head"]) >= 7]
    exact = next((a["id"] for a in records if f["head"].startswith(a["head"])), None)
    return exact if exact is not None else max((a["id"] for a in records if a.get("stands") is True), default=None)


def _owner_step(f: dict[str, Any]) -> str | None:
    """The step of a clean, ready PR whose paths are not all `general` ones, or None when `general` may merge it."""
    names = [x for fl in f["files"] for x in (fl["filename"], fl.get("previous_filename")) if x]
    record = _approved(f)
    if any(n.startswith(".claude/") for n in names) and record is None:
        return "owner: the PR touches .claude/ (owner-retained, 1.1): ask the owner for the batch approval"
    plain = all(merge_ready.allowed("general", n) for n in names)
    refusals = f["refusals"]
    if plain and refusals == {"content": [], "tasks": []}:
        return None
    if record is not None:  # for a .claude/ PR merge_ready.py refuses a record that is not the owner's
        return f"merge: python3 -I scripts/merge_ready.py --wait --approval {record} {f['number']} {f['head']} owner-batch"
    if plain and refusals is None:  # an owner-only path goes on: the approver, and merge_ready.py at a low-risk record, read the content themselves
        return "rerun orch_wake.py: merge_ready.py's general content checks could not be run on the PR (refusals)"
    content = (refusals or {}).get("content")
    if content:  # a low-risk record runs these checks again at merge, so it cannot carry the PR
        return f"approver: merge_ready.py's general content checks refuse it ({content[0]})"
    if not merge_ready.low_risk_scope(f["files"], f["labels"]):
        return (
            f"low-risk record: python3 -I scripts/approve_facts.py --pr {f['number']} --sha {f['head']} --low-risk --record <your session id>; "
            "post its line on the state issue only when every fact passes, else the approver"
        )
    return "approver: owner-only paths beyond the low-risk scope (7680868799), or a risk:high or area label"


def _open_step(f: dict[str, Any]) -> str:
    """Findings above nit are open on the reviewed head: the fix round, the one escalation per PR, or the owner (REVIEW.md Loop and cap item 4)."""
    esc, rnd = f["escalation"], f["batch_round"] or f["round"]
    owner = "owner: the escalation ruling was already given, so anything above nit still open goes to the owner (no second escalation, 7.2.2)"
    start = f["round"] - rnd + 1
    # #1157: a ruling `?` of an earlier batch is orch_wake.py's guess that one may have run unseen. It also fires when the earlier 4-round batch
    # ended clean without an escalation: that cannot be decided without the old ruling, so it asks the owner early rather than escalate twice.
    if esc is not None and isinstance(esc.get("round"), int) and esc["round"] < start:  # a ruling of an earlier batch: fresh 4 (6.2)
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


def _held(f: dict[str, Any], kind: str) -> str:
    """The comments to read when the `kind` flag may come from a dead reviewer's comment (R1-01 of #1561), else nothing."""
    ids = f["held"].get(kind)
    return f" (comment {', '.join(map(str, ids))}, a finished round comment followed it: read it)" if ids else ""


def next_step(f: dict[str, Any]) -> str:
    """The next step of one open PR as text (no `NEXT: ` prefix)."""
    if f["needs_owner"]:
        return "owner: " + "; ".join(str(x) for x in f["needs_owner"])
    if f["progress"]:
        return "wait: a reviewer round is in progress" + _held(f, "progress")
    if f["unparsed"]:
        return _full("a round comment cannot be read (unparsed)") + _held(f, "unparsed")
    if f["round"] is None or not f["verdicts"]:
        return _full("round 1, no round comment found" if not f["reviewed"] else "no round comment on the PR, so the verdict is unknown")
    kinds = {v.split(":", 1)[-1] for v in f["verdicts"]}
    if not kinds <= {"changes_requested", "ready_nits_only", "ready_deferred"}:
        return _full(f"unknown verdict {sorted(kinds)}")
    if not f["reviewed"]:
        return _full("the reviewed head is unknown")
    open_ = f["above_nit"] > 0 or f["goldens"] == "not_intended"
    if not _same(f["head"], f["reviewed"]) and not (open_ and _only_main(f)):  # merging main fixes no finding: the reviewed head's step stands
        return _delta_step(f)
    if open_:
        step = _open_step(f)
        if step.startswith("fix round") and _only_main(f):  # a finding may have asked for main; only a round can close it
            step += "; the head only took main since the review: if that was the fix, spawn_msg.py recheck"
        return step
    accepted = f["accepted"] and _same(f["reviewed"], f["accepted"])
    if "changes_requested" in kinds and not accepted:  # nothing open: every finding above nit was deferred, the decider accepts (7.2.1)
        return (
            f"accept: every finding above nit of round {f['round']} is deferred; post `accepted: all findings above nit deferred (#a, #b)` "
            "for the reviewed head, then mark ready"
        )
    if f["labels"] and SENSITIVE & set(f["labels"]) and not any(v.startswith("S:") for v in f["verdicts"]):
        return "second-reviewer: a security-rules, sync-merge or release PR needs the second pass before ready (7.2.2)"
    if f["goldens"] == "intended" and "golden-update" not in f["labels"]:
        note = f"golden-update: #{f['number']} at {f['head'][:7]}, round {f['round']}: goldens intended"
        return f'label golden-update on #{f["number"]} and comment on that PR with the note "{note}"'
    record = _approved(f)
    if record is not None and not f["draft"] and f["ci"] != "red" and (f["ci"] != "green" or f["files"] is None):
        # M1-271: a ready PR with a `batch approval:` for this head is merged now; merge_ready.py checks CI, the file list and the paths itself and refuses
        # (its refusal has its own NEXT line) where this is too early. Otherwise a pending CI or an unknown file list hid the approval for 80 minutes.
        return f"merge: python3 -I scripts/merge_ready.py --wait --approval {record} {f['number']} {f['head']} owner-batch"
    if f["ci"] not in ("green", "red", "pending"):
        return _full("CI state unknown")
    if f["files"] is None:
        return _full("the PR's file list is unavailable (files)")
    if f["ci"] == "red":
        return "ci-red-check (7.3a): a check is red on the head"
    if f["ci"] == "pending":
        stuck = "" if f["draft"] else "; if every run has finished and a slow job is still skipped: docs/BRANCH-PROTECTION.md, escape hatch 2"
        return f"wait: CI is pending on the head{stuck}"
    if f["draft"]:
        return f"mark ready: scripts/mark-ready.sh {f['number']}"
    return _owner_step(f) or f"merge: python3 -I scripts/merge_ready.py --wait {f['number']} {f['head']} general"


REASON_RE = re.compile(r"^merge_ready: refused PR (\d+): (.*)$", re.M)
REASONS = (  # (pattern of one reason, tag): the first match wins, so the conflict reasons come before the `merge main into the PR` suffix
    (r"head is [0-9a-f]+, not [0-9a-f]+", "moved"),
    (r"mergeable_state is dirty\b|the merge with the change of main conflicts in git|.* merged with main: scripts/\S+ fails on the merged tree: ", "dirty"),
    (r"mergeable_state is behind\b|.*merge main into the PR and let CI run", "behind"),
    (r"required check .*: (pending|missing)|timed out after \d+s waiting for the required checks", "wait"),
    (rf"required check (?:{'|'.join(merge_ready.SLOW_JOBS)}): skipped", "notrun"),
    (r"required check .*: ", "red"),
    (r"mergeable_state is (blocked|unknown|unstable),", "blocked"),
    (r"PR \d+ comes earlier in the batch", "earlier"),
    (r"approval comment|PR \d+ is not in the batch approval|approved sha|head [0-9a-f]+ does not descend|commit [0-9a-f]+ after the approved", "approval"),
    (r"path outside kind", "owner"),
)


def _moved(f: dict[str, Any], reason: str) -> str:
    heads = re.match(r"head is ([0-9a-f]+), not ([0-9a-f]+)", reason)
    assert heads is not None  # the `moved` pattern of REASONS matched this reason
    actual, asked = heads.groups()
    parts = [f"head moved to {actual}: rerun orch_wake.py and follow its NEXT line for #{f['number']}"]
    record = next((a["id"] for a in f["approvals"] if len(a["head"]) >= 7 and asked.startswith(a["head"][:7])), None)
    if record is not None:
        parts.append(
            f"approval {record} names {asked}: it stands only if the new head is that commit plus update-branch merges of main "
            "(merge_ready.py checks it, D2), else a fresh approver"
        )
    if "golden-update" in f["labels"]:
        parts.append("re-note golden-update at the new head after the re-check round (MG7)")
    return "NEXT: " + "; ".join(parts)


def _behind(f: dict[str, Any]) -> str:
    n = f["number"]
    if f["holder"]:
        return f"NEXT: ask {f['holder']} (writer of the branch) to merge main into #{n} and push; then rerun orch_wake.py for the new head (MG4)"
    record = _approved(f)  # only a record that covers the current head stands (R1-01)
    stands = f"; approval {record} stands for an update-branch merge of main (D2)" if record is not None else ""
    return f"NEXT: scripts/update-branch.sh {n} {f['head']}; the head moves, so rerun orch_wake.py and merge at the new head (MG4){stands}"


def refusal_steps(text: str, f: dict[str, Any]) -> list[str]:
    """`NEXT:` lines for the stderr of a refused merge_ready.py call on this PR (7.5 refusal rules, MG4, MG6, MG7)."""
    n = f["number"]
    tags: dict[str, str] = {}
    for r in (r for num, r in REASON_RE.findall(text) if int(num) == n):
        tag = next((t for p, t in REASONS if re.match(p, r)), None)
        if tag is None:
            return ["NEXT: read the refusal"]
        tags.setdefault(tag, r)
    if not tags:
        return ["NEXT: read the refusal"]
    if "moved" in tags:  # every other reason is about a head that is gone
        return [_moved(f, tags["moved"])]
    if "blocked" in tags and not ({"wait", "red"} & tags.keys()):
        return ["NEXT: read the refusal"]
    out = []
    if "dirty" in tags:  # a conflict beats the race suffix: update-branch cannot resolve it
        out.append(f"NEXT: conflicts: {f['holder'] or 'a fix-round implementer'} merges main and resolves them (a server-side merge cannot)")
    elif "behind" in tags:
        out.append(_behind(f))
    if "red" in tags:
        out.append("NEXT: ci-red-check (7.3a) on the failed check; MG6: one re-run per head for a flake, else the implementer")
    elif "wait" in tags:
        out.append("NEXT: wait for CI: repeat the same merge_ready.py call with --wait")
    if "notrun" in tags:
        redraft = "" if f["draft"] else f"wait for a running ci-slow.yml run; if none runs, POST pulls/{n}/ccr/convert_to_draft, then "
        out.append(f"NEXT: the slow jobs have not run on this head: {redraft}scripts/mark-ready.sh {n} (keeps the head and its approval)")
    if "earlier" in tags:
        earlier = re.search(r"PR (\d+)", tags["earlier"])
        assert earlier is not None  # the `earlier` pattern of REASONS matched this reason
        out.append(f"NEXT: merge #{earlier.group(1)} first (a batch is merged in order)")
    if "approval" in tags:
        out.append(f"NEXT: approver: a fresh `batch approval:` record for #{n}@{f['head']}")
    if "owner" in tags:
        step = f["files"] is not None and _owner_step(f)
        out.append(f"NEXT: {step}" if step else "NEXT: read the refusal")
    return out


def load_facts(path: str) -> dict[str, Any]:
    try:
        data: dict[str, Any] = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as e:
        raise ValueError(f"facts {path}: {e}") from None
    missing = [k for k in KEYS if not isinstance(data, dict) or k not in data]
    if missing:
        raise ValueError(f"facts {path}: missing {', '.join(missing)}")
    return data


def digest_facts(dest: str, number: int) -> dict[str, Any]:
    import orch_wake  # noqa: PLC0415  # justified: orch_wake imports this module, so a top-level import would be circular

    facts: dict[str, Any] = orch_wake.digest_facts(dest, number)
    return facts


USAGE = "usage: pr_next.py next (FACTS.json | --digest DIR --pr N) | pr_next.py refusal (FACTS.json | --digest DIR --pr N) STDERR|-"


def parse(argv: list[str]) -> tuple[str, str | None, str | None, int | None, str | None] | None:
    """(mode, facts path or None, digest dir or None, PR number or None, stderr path or None), or None for bad usage."""
    if not argv or argv[0] not in ("next", "refusal"):
        return None
    mode, rest, digest, pr, plain = argv[0], argv[1:], None, None, []
    while rest:
        if rest[0] in ("--digest", "--pr") and len(rest) > 1 and not rest[1].startswith("--"):
            if rest[0] == "--digest":
                digest = rest[1]
            elif rest[1].isdecimal() and not rest[1].startswith("0"):
                pr = int(rest[1])
            else:
                return None
            rest = rest[2:]
        elif rest[0].startswith("--"):
            return None
        else:
            plain.append(rest.pop(0))
    want = 1 if mode == "refusal" else 0  # the STDERR argument
    if (digest is None) != (pr is None) or len(plain) != want + (digest is None):
        return None
    return mode, None if digest else plain[0], digest, pr, plain[-1] if mode == "refusal" else None


def main(argv: list[str] | None = None) -> int:
    got = parse(sys.argv[1:] if argv is None else argv)
    if got is None:
        print(USAGE, file=sys.stderr)
        return 2
    mode, path, digest, pr, stderr = got
    try:
        if path:
            f = load_facts(path)
        else:
            assert digest is not None and pr is not None  # parse() gives both unless a facts path was given
            f = digest_facts(digest, pr)
        text = ""
        if mode == "refusal":
            assert stderr is not None  # parse() gives it in refusal mode
            text = sys.stdin.read() if stderr == "-" else Path(stderr).read_text(encoding="utf-8", errors="replace")
    except OSError as e:
        print(f"pr_next: stderr {stderr}: {e}", file=sys.stderr)
        return 2
    except ValueError as e:
        print(f"pr_next: {e}", file=sys.stderr)
        return 2
    print("NEXT: " + next_step(f) if mode == "next" else "\n".join(refusal_steps(text, f)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
