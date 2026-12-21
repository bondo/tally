"""Tests for scripts/gh_pages.py: the one page loop, the one flattener and the count checks, all failing closed (M1-253).
Run: python3 -I scripts/test_gh_pages.py"""

import json
import sys
import unittest
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import gh_pages  # noqa: E402  # justified: must follow the sys.path insert above


class Server:
    """A fake `gh api` runner over a list: answers the page named by `page=N` (100 per page); `drop_from` ends the list early (a truncated read)."""

    def __init__(self, items: list[Any], key: str | None, total: int | None, drop_from: int | None) -> None:
        self.items, self.key, self.total, self.drop_from = items, key, total, drop_from
        self.calls: list[list[str]] = []

    def __call__(self, args: list[str]) -> str:
        self.calls.append(args)
        query = dict(p.split("=") for p in args[-1].split("?", 1)[1].split("&"))
        n, size = int(query["page"]), int(query["per_page"])
        shown = self.items if self.drop_from is None else self.items[: self.drop_from]
        chunk = shown[(n - 1) * size : n * size]
        if self.key is None:
            return json.dumps(chunk)
        return json.dumps({"total_count": len(self.items) if self.total is None else self.total, self.key: chunk})


def server(items: list[Any], key: str | None = None, total: int | None = None, drop_from: int | None = None) -> Server:
    return Server(items, key, total, drop_from)


class Flatten(unittest.TestCase):
    def test_pages_of_lists_and_bare_objects(self) -> None:
        self.assertEqual(gh_pages.flatten([[1, 2], [3], {"n": 4}]), [1, 2, 3, {"n": 4}])

    def test_pages_of_keyed_objects(self) -> None:
        pages = [{"total_count": 3, "check_runs": [1, 2]}, {"total_count": 3, "check_runs": [3]}]
        self.assertEqual(gh_pages.flatten(pages, "check_runs"), [1, 2, 3])

    def test_empty_stays_empty(self) -> None:
        self.assertEqual(gh_pages.flatten([]), [])
        self.assertEqual(gh_pages.flatten([[]]), [])

    def test_a_non_list_is_refused(self) -> None:
        for bad in ({"message": "Bad credentials"}, "x", None, 3):
            with self.assertRaises(gh_pages.PageError):
                gh_pages.flatten(bad)

    def test_a_keyed_page_without_its_list_is_refused(self) -> None:
        for bad in ({"message": "API rate limit"}, {"check_runs": "x"}, [1]):
            with self.assertRaises(gh_pages.PageError):
                gh_pages.flatten([bad], "check_runs")


class CheckCount(unittest.TestCase):
    def test_matching_and_unknown_counts_pass(self) -> None:
        self.assertEqual(gh_pages.check_count([1, 2], 2, "x"), [1, 2])
        self.assertEqual(gh_pages.check_count([1, 2], None, "x"), [1, 2])

    def test_fewer_or_more_fail(self) -> None:
        for expected in (1, 3, 0):
            with self.assertRaises(gh_pages.PageError):
                gh_pages.check_count([1, 2], expected, "comments")

    def test_an_unreadable_count_fails(self) -> None:
        for bad in ("2", 2.0, True, -1):
            with self.assertRaises(gh_pages.PageError):
                gh_pages.check_count([1, 2], bad, "comments")


class Fetch(unittest.TestCase):
    def test_reads_every_page_until_a_short_one(self) -> None:
        items = list(range(250))
        run = server(items)
        self.assertEqual(gh_pages.fetch(run, "repos/o/r/x", expected=250), items)
        self.assertEqual(len(run.calls), 3)

    def test_a_full_last_page_needs_one_more_call(self) -> None:
        run = server(list(range(200)))
        self.assertEqual(len(gh_pages.fetch(run, "repos/o/r/x")), 200)
        self.assertEqual(len(run.calls), 3)

    def test_the_path_may_carry_a_query(self) -> None:
        run = server([1])
        gh_pages.fetch(run, "repos/o/r/pulls?state=open")
        self.assertIn("?state=open&per_page=100&page=1", run.calls[0][-1])

    def test_empty_list(self) -> None:
        self.assertEqual(gh_pages.fetch(server([]), "repos/o/r/x", expected=0), [])

    def test_truncated_read_fails_the_count(self) -> None:
        with self.assertRaises(gh_pages.PageError):
            gh_pages.fetch(server(list(range(250)), drop_from=200), "repos/o/r/x", expected=250)

    def test_keyed_pages_check_total_count(self) -> None:
        items = [{"i": i} for i in range(130)]
        self.assertEqual(gh_pages.fetch(server(items, key="check_runs"), "repos/o/r/c", key="check_runs"), items)
        with self.assertRaises(gh_pages.PageError):
            gh_pages.fetch(server(items, key="check_runs", drop_from=100), "repos/o/r/c", key="check_runs")

    def test_a_given_count_wins_over_total_count(self) -> None:
        with self.assertRaises(gh_pages.PageError):
            gh_pages.fetch(server([1, 2], key="k"), "repos/o/r/c", key="k", expected=3)

    def test_too_many_pages_fails_closed(self) -> None:
        with self.assertRaises(gh_pages.PageError):
            gh_pages.fetch(server(list(range(500))), "repos/o/r/x", max_pages=3)

    def test_an_error_body_or_bad_json_fails(self) -> None:
        for text in ('{"message": "Not Found"}', "not json", ""):

            def reply(args: list[str], t: str = text) -> str:
                return t

            with self.assertRaises(gh_pages.PageError):
                gh_pages.fetch(reply, "repos/o/r/x")


class FromSlurp(unittest.TestCase):
    def test_flattens_and_checks(self) -> None:
        self.assertEqual(gh_pages.from_slurp("[[1,2],[3]]", expected=3), [1, 2, 3])
        with self.assertRaises(gh_pages.PageError):
            gh_pages.from_slurp("[[1,2],[3]]", expected=4)

    def test_keyed_total_count_is_checked(self) -> None:
        pages = [{"total_count": 3, "check_runs": [1, 2]}]
        with self.assertRaises(gh_pages.PageError):
            gh_pages.from_slurp(json.dumps(pages), key="check_runs")

    def test_incomplete_search_results_fail(self) -> None:
        pages = [{"total_count": 1, "incomplete_results": True, "items": [1]}]
        with self.assertRaises(gh_pages.PageError):
            gh_pages.from_slurp(json.dumps(pages), key="items")

    def test_bad_text_fails(self) -> None:
        for text in ("", "nope", '{"message": "x"}'):
            with self.assertRaises(gh_pages.PageError):
                gh_pages.from_slurp(text)

    def test_ci_runs_this_test_file(self) -> None:
        ci = Path(__file__).resolve().parent.parent / ".github" / "workflows" / "ci.yml"
        self.assertRegex(ci.read_text(), r"(?m)^\s+run: python3 -I scripts/test_gh_pages\.py$")


if __name__ == "__main__":
    unittest.main()
