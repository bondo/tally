"""Checks the two things of the agent prompts that a machine holds (M2-135); reviewers read the rest of a prompt change.

* agents/prompts/orchestrator.md has exactly one Tier 0 label list and one never-apply list, each exactly the decided one (owner decision D4,
  docs/reviews/collaborator-workflow.md section 4), and names no never-apply label in its Tier 0 and Tier 1 bullets or after "apply".
* No prompt names a state file that is gone (docs/ORCHESTRATION.md F14): the state is the state issue and the handover comment.

HTML comments are removed and whitespace is collapsed first.

Usage: python3 -I scripts/check_prompt_labels.py [--prompts agents/prompts]
Exit status: 0 ok, 1 problems (one line each on stdout), 2 bad usage.
"""

import argparse
import re
import sys
from pathlib import Path

TIER0_LABELS = ("feedback", "idea", "decision", "needs-collaborator", "needs-owner")
NEVER_LABELS = ("golden-update", "big-pr", "owner-todo", "orchestrator-state", "follow-up", "severity:*", "target:*", "owner-ok", "area:*")
LISTS = (("Tier 0 labels (only these):", TIER0_LABELS), ("Never apply:", NEVER_LABELS))
# Each bullet that must name no never-apply label, as (its start, the start of the next one, which ends it).
TIER_BULLETS = (("tier 0, no ask:", "tier 1, no ask:"), ("tier 1, no ask:", "tier 2 needs"))
STALE_NAMES = ("docs/status.md", "handoff/orchestrator.md")
ORCHESTRATOR = "orchestrator.md"

_HTML_COMMENT = re.compile(r"<!--.*?(?:-->|\Z)", re.S)


def normalize(text: str) -> str:
    return " ".join(_HTML_COMMENT.sub(" ", text).split())


def never_labels_in_use(norm: str) -> list[str]:
    """Never-apply labels named in the Tier 0 and Tier 1 bullets or within 80 characters after "apply", the never list itself aside."""
    rest = re.sub(r"never apply:[^.]*\.", " never-list ", norm, flags=re.I)
    segments = [m for start, end in TIER_BULLETS for m in re.findall(rf"{start}.*?(?={end}|$)", rest, re.I)]
    segments += re.findall(r"\bapply\b[^.]{0,80}", rest, re.I)
    found = []
    for label in NEVER_LABELS:
        token = label.removesuffix("*")
        end = "" if token.endswith(":") else r"(?![\w-])"
        if any(re.search(rf"(?<![\w-]){re.escape(token)}{end}", segment, re.I) for segment in segments):
            found.append(label)
    return found


def label_problems(text: str) -> list[str]:
    norm = normalize(text)
    problems = []
    for marker, want in LISTS:
        lists = [
            sorted(label.strip().strip("`").lower() for label in m.split(",")) for m in re.findall(rf"{re.escape(marker)}\s*([^.]*)\.", norm, re.I)
        ]
        if lists != [sorted(want)]:
            problems.append(f"`{marker}` must be there once with exactly: {', '.join(want)}; found {lists}")
    problems += [f"no bullet starts with `{start}`" for start, _ in TIER_BULLETS if start not in norm.lower()]
    used = never_labels_in_use(norm)
    if used:
        problems.append(f"a never-apply label is named in a Tier 0 or Tier 1 bullet or after `apply`: {', '.join(used)}")
    return problems


def stale_problems(text: str) -> list[str]:
    norm = normalize(text).lower()
    return [f"names {name}, which is gone (ORCHESTRATION F14)" for name in STALE_NAMES if name in norm]


def check(prompts: Path) -> list[str]:
    paths = sorted(set(prompts.glob("*.md")) | {prompts / ORCHESTRATOR})
    problems = []
    for path in paths:
        try:
            text = path.read_text(encoding="utf-8")
        except OSError as e:
            problems.append(f"{path.name}: cannot read ({e.strerror})")
            continue
        found = stale_problems(text) + (label_problems(text) if path.name == ORCHESTRATOR else [])
        problems.extend(f"{path.name}: {p}" for p in found)
    return problems


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="Check the label lists and stale state files of the agent prompts.")
    ap.add_argument("--prompts", default=str(Path(__file__).resolve().parent.parent / "agents" / "prompts"), help="directory with the role prompts")
    prompts = Path(ap.parse_args(argv).prompts)
    if not prompts.is_dir():
        print(f"error: {prompts} is not a directory", file=sys.stderr)
        return 2
    problems = check(prompts)
    print("\n".join(problems) if problems else "prompt-labels: ok")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
