"""The one-line records of the CI-steering labels (ORCHESTRATION 1.1, 7.6 item 2(c)), read on the PR they label (M1-291, #1027).

A note is the owner account's unedited comment whose first line opens with the label: `golden-update: #N at <head>, round R: ...` or
`big-pr: #N ...`. A PR's thread is full of findings and results that name both labels, so a mention anywhere else records nothing.
"""

from __future__ import annotations

import re
from collections.abc import Mapping
from typing import Any

# A golden note's first line: `golden-update: #N at <head>` or `golden-update: #N@<head>`, the head 7 to 40 hex digits (#983).
NOTE_RE = re.compile(r"golden-update: #(\d+)(?:\s+at\s+|\s*@\s*)([0-9a-f]{7,40})(?!\w)")
ROUND_RE = re.compile(r"\bround\s*\d+|\bR\d+\b", re.I)
BIG_RE = re.compile(r"big-pr: #(\d+)(?!\w)")


def _first_line(comment: Mapping[str, Any]) -> str:
    return str(comment.get("body") or "").split("\n", 1)[0]


def _owners_unedited(comment: Mapping[str, Any]) -> bool:
    return comment.get("author_association") == "OWNER" and comment.get("created_at") == comment.get("updated_at")


def golden_note(comment: Mapping[str, Any], n: int, sha: str) -> bool:
    """Whether a comment is the owner account's unedited golden note for PR n at sha: its first line names both and the round (#983).
    A comment that only mentions `golden-update` (a handover), names an older head, or was edited since (void) is none."""
    line = _first_line(comment)
    m = NOTE_RE.match(line)
    return (
        m is not None
        and m.group(1) == str(n)  # as written: int() would also read `#007`, which the earlier rule refused
        and sha.startswith(m.group(2))
        and bool(ROUND_RE.search(line))
        and _owners_unedited(comment)
    )


def golden_head(comment: Mapping[str, Any], n: int) -> str | None:
    """The head a golden note for PR n names, or None when the comment is no golden note for it."""
    m = NOTE_RE.match(_first_line(comment))
    return m.group(2) if m and golden_note(comment, n, m.group(2)) else None


def big_note(comment: Mapping[str, Any], n: int) -> bool:
    m = BIG_RE.match(_first_line(comment))
    return m is not None and m.group(1) == str(n) and _owners_unedited(comment)


def note_label(comment: Mapping[str, Any]) -> str | None:
    """The label a comment is a note for, whatever PR it names, or None."""
    line = _first_line(comment)
    if (m := NOTE_RE.match(line)) and golden_note(comment, int(m.group(1)), m.group(2)):
        return "golden-update"
    if (m := BIG_RE.match(line)) and big_note(comment, int(m.group(1))):
        return "big-pr"
    return None
