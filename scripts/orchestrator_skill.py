#!/usr/bin/env python3
"""The /orchestrator skill carries the ORCHESTRATION 8.1 bootstrap word for word (M1-190).

Section 8.1 of docs/ORCHESTRATION.md stays the one canonical text. The skill (.claude/skills/orchestrator/SKILL.md) holds the same
text with the two placeholders resolved by the session itself: {state_issue} -> <STATE_ISSUE>, {session_id} -> <PREDECESSOR>.
Usage: python3 -I scripts/orchestrator_skill.py [--doc FILE] [--skill FILE]   (exit 1 with PROBLEM: lines on stderr)
"""

import argparse
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import repo_slug as repo_slug  # noqa: E402  # justified: must follow the sys.path insert above; the repository comes from one place (M1-85)

ROOT = Path(__file__).resolve().parent.parent
DOC = ROOT / "docs" / "ORCHESTRATION.md"
SKILL = ROOT / ".claude" / "skills" / "orchestrator" / "SKILL.md"
RESOLVED = {"state_issue": "<STATE_ISSUE>", "session_id": "<PREDECESSOR>"}
# The state issue is the one open issue with this label that the owner opened (owner decision 7929668571 item 6, M2-143).
OWNER = "bondo"  # pinned, as in merge_ready.py
LOOKUP = (
    "gh api -X GET repos/{slug}/issues -f labels=orchestrator-state -f state=open -f creator={owner} -f per_page=100 "
    """--jq '[.[] | select(.pull_request == null and .user.login == "{owner}") | .number]'"""
)
FENCE = r"^```[^\n]*\n(.*?)^```[ \t]*$"


def read(path: str | Path) -> str | None:
    try:
        return Path(path).read_text(encoding="utf-8")
    except OSError as e:
        print(f"PROBLEM: cannot read {path}: {e.strerror}", file=sys.stderr)
        return None


def section(doc: str, number: str) -> str | None:
    m = re.search(rf"^### {re.escape(number)} .*?(?=^#{{1,3}} |\Z)", doc, re.S | re.M)
    return m.group(0) if m else None


def check(doc: str | Path = DOC, skill: str | Path = SKILL) -> list[str]:
    doc_text, skill_text = read(doc), read(skill)
    if doc_text is None or skill_text is None:
        return ["a file to compare is missing"]
    found = []
    sec = section(doc_text, "8.1")
    fence = re.search(FENCE, sec or "", re.S | re.M)
    if not sec:
        found.append("ORCHESTRATION.md: section 8.1 not found")
    elif not fence:
        found.append("ORCHESTRATION.md: section 8.1 has no fenced bootstrap")
    elif "/orchestrator" not in sec.replace(fence.group(0), ""):
        found.append("ORCHESTRATION.md 8.1: must point at /orchestrator as the owner's way to start one")
    out = section(doc_text, "5.1") or ""
    if not re.search(r"types `?/orchestrator", out):
        found.append("ORCHESTRATION.md 5.1: must point at /orchestrator (step 5)")
    if "does not carry the §8.1 prompt" not in out:
        found.append("ORCHESTRATION.md 5.1 step 4: the handover comment must say it does not carry the §8.1 prompt (owner decision 7388825967 item 4)")
    front = re.match(r"---\n(.*?)\n---\n", skill_text, re.S)
    if not front:
        found.append("SKILL.md: frontmatter missing")
    else:
        for key, want in (("name", "orchestrator"), ("description", None), ("disable-model-invocation", "true")):
            m = re.search(rf"^{key}:[ \t]*(\S.*)$", front.group(1), re.M)
            if not m or (want and m.group(1).strip() != want):
                found.append(f"SKILL.md: frontmatter {key}" + (f" must be {want}" if want else " missing"))
    try:
        lookup = LOOKUP.format(slug=repo_slug.resolve(owner=OWNER), owner=OWNER)
    except repo_slug.RepoSlugError as e:
        found.append(f"SKILL.md: cannot check the state issue lookup: {e}")
    else:
        if lookup not in skill_text:
            found.append(f"SKILL.md: the state issue lookup must be exactly: {lookup}")
    if "STATE_ISSUE = " in skill_text:
        found.append("SKILL.md: must not read a `STATE_ISSUE = ` pointer line: the state issue is found by its label (M2-138)")
    for need in ("none or more than one", "if the call fails", "say so and stop", "Orchestrator:", "first backticked id", 'not the one after "predecessor"'):
        if need not in skill_text:
            found.append(f"SKILL.md: must say where the values come from ({need})")
    head = re.search(r"^## Bootstrap[ \t]*$(.*)", skill_text, re.S | re.M)
    skill_fence = re.search(FENCE, head.group(1) if head else "", re.S | re.M)
    if not skill_fence:
        found.append("SKILL.md: no fenced bootstrap under '## Bootstrap'")
    if fence and skill_fence:
        want = fence.group(1)
        for name in re.findall(r"\{([^{}]+)\}", want):
            if name not in RESOLVED:
                found.append(f"ORCHESTRATION.md 8.1: unknown placeholder {{{name}}} (the skill resolves {', '.join(RESOLVED)})")
                return found
        for name, value in RESOLVED.items():
            want = want.replace("{" + name + "}", value)
        if skill_fence.group(1) != want:
            found.append("SKILL.md bootstrap differs from ORCHESTRATION.md 8.1 (placeholders resolved); change both together")
    return found


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--doc", default=str(DOC))
    ap.add_argument("--skill", default=str(SKILL))
    a = ap.parse_args(argv)
    found = check(a.doc, a.skill)
    for p in found:
        print(f"PROBLEM: {p}", file=sys.stderr)
    if not found:
        print("orchestrator skill: ok")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
