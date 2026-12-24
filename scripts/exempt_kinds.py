"""The kinds of commit that need no failing test first (ORCHESTRATION §2.0, M2-219), proven from a diff; approve_facts.py calls it.
It fails closed: what it cannot prove raises Unproven. Stub: the failing tests come first.
"""

from __future__ import annotations

from collections.abc import Sequence
from pathlib import Path


class Unproven(Exception):
    """The script cannot prove that the commit is one of the kinds."""


def git_search(root: Path, sha: str, names: Sequence[str]) -> list[str]:
    """The files of the commit, outside docs/ and handoff/, that mention one of `names` as a word."""
    raise Unproven("not implemented")
