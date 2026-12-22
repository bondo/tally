"""Prints ORCHESTRATION §1.1 or §7.5 as the approver reads it (M1-277, #1022): the document's own text, without the blocks that hold no rule the
approver applies. Usage: python3 -I scripts/approver_rules.py 1.1|7.5 [--doc PATH]  (or `--blocks` instead of a section: every block's digest)

A block is left out only while its text is exactly the one pinned in LEFT_OUT, so an edited or new block is printed: this fails toward reading
more. Each left-out block is named by its first words. Exit status: 0 printed, 1 the section is not found, 2 bad usage.
"""

import argparse
import hashlib
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SECTIONS = {"1.1": ("### 1.1 ", "## "), "7.5": ("### 7.5 ", "### ")}
# A line this long is a paragraph of its own; shorter lines are hard-wrapped and continue the one above.
LONG_LINE = 300

# digest of the block: what it is. Pin a block here only if no approval condition uses it (`--blocks` prints the digests).
LEFT_OUT = {
    "1.1": {
        "c21250f7c5b801db": "the orchestrator's check-in cadence",
        "149b1827065f4a6f": "the records the orchestrator posts for the owner",
        "00338db5bcff12f6": "the orchestrator's stop condition",
        "d2f2018f34a36438": "collaborator tiers and the accident check (orchestrator); the approver prompt has the data rule",
        "13149156ad7ddc94": "where owner tasks and orchestrator state live",
    },
    "7.5": {
        "5818c569f3cfe8f8": "how the orchestrator makes its merges",
        "ef71baed047e4f60": "the records the orchestrator posts for the owner",
        "3e5eeb77163af745": "marking a PR ready",
        "dc98af9733ccaebb": "updating a branch",
        "d8e2ef8f34b83d91": "when the orchestrator updates a branch",
        "0c0fe8336f5a7936": "the merge call and how merge_ready.py works",
        "ba50eda676cf512f": "attaching the repository",
        "f24102eb07e5a39f": "the weekly Dependabot routine",
        "944b750272aceded": "the linter permission rules",
        "b161f120fffcf2e0": "owner-run push tests",
    },
}


def digest(block):
    return hashlib.sha256(block.encode("utf-8")).hexdigest()[:16]


def lead(block):
    return block.split("\n", 1)[0][:70]


def section_lines(doc, section):
    start, stop = SECTIONS[section]
    lines = doc.split("\n")
    for first, line in enumerate(lines):
        if line.startswith(start):
            end = next((i for i in range(first + 1, len(lines)) if lines[i].startswith((stop, "## "))), len(lines))
            return lines[first:end]
    raise ValueError(f"section {section} not found")


def blocks(doc, section):
    """The section's blocks after its heading: a bullet with its indented lines, a long paragraph, or wrapped lines."""
    out, previous = [], ""
    for line in section_lines(doc, section)[1:]:
        if line and (not previous or line.startswith("* ") or (not line.startswith(" ") and max(len(line), len(previous)) >= LONG_LINE)):
            out.append([line])
        elif line:
            out[-1].append(line)
        previous = line
    return ["\n".join(b) for b in out]


def excerpt(doc, section, left_out):
    heading = section_lines(doc, section)[0]
    shown = [f"[left out: {lead(b)} ...]" if digest(b) in left_out else b for b in blocks(doc, section)]
    return "\n\n".join([heading, *shown]) + "\n"


def main(argv):
    ap = argparse.ArgumentParser(description="Print ORCHESTRATION §1.1 or §7.5 as the approver reads it.")
    group = ap.add_mutually_exclusive_group(required=True)
    group.add_argument("section", nargs="?", choices=sorted(SECTIONS))
    group.add_argument("--blocks", action="store_true")
    ap.add_argument("--doc", default=ROOT / "docs" / "ORCHESTRATION.md", type=Path)
    args = ap.parse_args(argv)
    try:
        doc = args.doc.read_text(encoding="utf-8")
        if args.blocks:
            for section in SECTIONS:
                for block in blocks(doc, section):
                    print(section, digest(block), len(block.encode("utf-8")), lead(block))
        else:
            sys.stdout.write(excerpt(doc, args.section, LEFT_OUT[args.section]))
    except (OSError, ValueError) as e:
        print(f"approver_rules: {e}; read the section in docs/ORCHESTRATION.md yourself", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
