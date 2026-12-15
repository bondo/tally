#!/usr/bin/env python3
"""The one page loop, the one flattener and the count checks for GitHub REST list reads (M1-253; #937 M4, ORCHESTRATION 7.8: REST only,
paginate with &page=N). Every read fails closed: a short list, an error body, a page cap hit or a count that disagrees with the API's own
count (an object's `.comments`, `.commits`, `.changed_files`, or a search/check-runs `total_count`) raises PageError, never a partial list.

fetch(run, path, key=None, expected=None): `run(args)` is one `gh api` call answering the text of one page (args end with the path and query).
from_slurp(text, key=None, expected=None): the same checks over saved `gh api --paginate --slurp` output.
"""

from __future__ import annotations

import json
from collections.abc import Callable
from typing import Any

PER_PAGE = 100
MAX_PAGES = 100  # 10,000 items: more is a bug or an attack, not a list to read in one go


class PageError(Exception):
    pass


def _items(page: Any, key: str | None) -> list[Any]:
    if key is None:
        if isinstance(page, list):
            return page
        if isinstance(page, dict) and "message" not in page:
            return [page]  # a bare object (a one-object slurp)
        raise PageError(f"a page is {'an API error body' if isinstance(page, dict) else type(page).__name__}, not data")
    if isinstance(page, dict) and isinstance(page.get(key), list):
        return page[key]
    raise PageError(f"a page has no list {key!r} (an API error body or another shape)")


def flatten(pages: Any, key: str | None = None) -> list[Any]:
    """One list from a list of pages (each a list, a bare object, or with `key` an object holding the list under that key)."""
    if not isinstance(pages, list):
        raise PageError(f"expected a list of pages, got {type(pages).__name__}")
    return [x for page in pages for x in _items(page, key)]


def check_count(items: list[Any], expected: Any, what: str) -> list[Any]:
    """items when len(items) == expected (None: no count to check); PageError when it differs or the count is not a whole number >= 0."""
    if expected is None:
        return items
    if isinstance(expected, bool) or not isinstance(expected, int) or expected < 0:
        raise PageError(f"{what}: the API's count {expected!r} is not a whole number")
    if len(items) != expected:
        raise PageError(f"{what}: read {len(items)} of {expected} (a truncated read is not used)")
    return items


def _total(page: Any) -> int | None:
    total = page.get("total_count") if isinstance(page, dict) else None
    return total if isinstance(total, int) and not isinstance(total, bool) else None


def from_slurp(text: str, key: str | None = None, expected: int | None = None) -> list[Any]:
    try:
        pages = json.loads(text)
    except (json.JSONDecodeError, TypeError):
        raise PageError("the answer is not JSON") from None
    if isinstance(pages, list) and any(isinstance(p, dict) and p.get("incomplete_results") is True for p in pages):
        raise PageError("the search answered incomplete_results (a timed-out search is not a list)")
    if expected is None and key is not None and isinstance(pages, list) and pages:
        expected = _total(pages[-1])
    return check_count(flatten(pages, key), expected, key or "list")


def fetch(run: Callable[[list[str]], str], path: str, key: str | None = None, expected: int | None = None,
          per_page: int = PER_PAGE, max_pages: int = MAX_PAGES) -> list[Any]:
    """Every item of a list endpoint, page by page until a short page. `expected` defaults to the pages' total_count when `key` is given."""
    sep = "&" if "?" in path else "?"
    items: list[Any] = []
    for n in range(1, max_pages + 1):
        text = run(["-X", "GET", f"{path}{sep}per_page={per_page}&page={n}"])
        try:
            page = json.loads(text)
        except (json.JSONDecodeError, TypeError):
            raise PageError(f"{path} page {n}: the answer is not JSON") from None
        got = _items(page, key)
        items.extend(got)
        total = _total(page) if key else None
        if len(got) < per_page:
            return check_count(items, expected if expected is not None else total, path)
    raise PageError(f"{path}: more than {max_pages} pages; not read")
