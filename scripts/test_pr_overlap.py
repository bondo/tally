"""Tests for scripts/pr_overlap.py (M2-293). Run: python3 -I scripts/test_pr_overlap.py"""

# trace: M2-293

from __future__ import annotations

import io
import itertools
import json
import os
import random
import re
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Mapping
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent / "hooks"))
import gitenv  # noqa: E402, F401  # justified: drops the git variables that name the real repository, before any git call
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import pr_overlap  # noqa: E402  # justified: must follow the sys.path insert above

REPO = "bondo/tally"
LINES = "".join(f"line {i}\n" for i in range(1, 41))
PLAN, TASKS = "docs/PLAN.md", "docs/tasks.toml"
Files = Mapping[str, str | None]  # name -> new text, None deletes


def edit(line: int, text: str = "changed", base: str = LINES) -> str:
    """`base` with one line replaced: edits far apart merge cleanly, two on one line conflict."""
    return base.replace(f"line {line}\n", f"{text}\n")


def git(cwd: Path, *args: str) -> str:
    identity = {f"GIT_{who}_{what}": "t@example.com" for who in ("AUTHOR", "COMMITTER") for what in ("NAME", "EMAIL")}
    done = subprocess.run(["git", *args], cwd=cwd, capture_output=True, text=True, env={**os.environ, **identity}, check=False)
    assert done.returncode == 0, f"git {' '.join(args)}: {done.stderr}"
    return done.stdout.strip()


class Base(unittest.TestCase):
    """A made-up repository: a bare `origin` with main and refs/pull/N/head, a `work` clone that writes it, a `checkout` the script runs in.
    It also answers, as merge_ready.GhApi does, the two calls the script makes."""

    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory(prefix="pr-overlap-")
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.origin, self.work, self.checkout = self.root / "origin.git", self.root / "work", self.root / "checkout"
        git(self.root, "init", "--quiet", "--bare", "-b", "main", str(self.origin))
        git(self.root, "init", "--quiet", "-b", "main", str(self.work))
        git(self.work, "remote", "add", "origin", str(self.origin))
        self.commit(dict.fromkeys(("a.txt", "b.txt", "c.txt", PLAN, TASKS), LINES))
        git(self.work, "push", "--quiet", "origin", "main")
        git(self.root, "clone", "--quiet", str(self.origin), str(self.checkout))
        self.pulls: list[Any] = []
        self.tip: Any = None  # the API's answer for main, when not the real one

    def commit(self, files: Files, move: tuple[str, str] | None = None) -> str:
        if move:
            git(self.work, "mv", *move)
        for name, text in files.items():
            if text is None:
                git(self.work, "rm", "--quiet", name)
                continue
            (self.work / name).parent.mkdir(parents=True, exist_ok=True)
            (self.work / name).write_text(text, encoding="utf-8")
            git(self.work, "add", "--", name)
        git(self.work, "commit", "--quiet", "--allow-empty", "-m", "c")
        return git(self.work, "rev-parse", "HEAD")

    def main(self, files: Files, move: tuple[str, str] | None = None) -> None:
        git(self.work, "checkout", "--quiet", "main")
        self.commit(files, move)
        git(self.work, "push", "--quiet", "origin", "main")

    def pr(self, number: int, files: Files, move: tuple[str, str] | None = None, start: str = "main", **listed: Any) -> str:
        git(self.work, "checkout", "--quiet", "-B", f"pr{number}", start)
        sha = self.commit(files, move)
        git(self.work, "push", "--quiet", "-f", "origin", f"pr{number}:refs/pull/{number}/head")
        self.pulls.append({"number": number, "draft": False, "head": {"sha": sha}, "base": {"ref": "main"}, "title": "a title", **listed})
        return sha

    def get(self, path: str) -> Any:
        assert path == f"repos/{REPO}/git/ref/heads/main", path
        if isinstance(self.tip, Exception):
            raise self.tip
        return {"object": {"sha": self.tip or git(self.origin, "rev-parse", "main")}}

    def _gh(self, args: list[str]) -> str:
        match = re.fullmatch(rf"repos/{REPO}/pulls\?state=open&base=main&per_page=(\d+)&page=(\d+)", args[-1])
        assert args[:2] == ["-X", "GET"] and match, args
        size, page = int(match.group(1)), int(match.group(2))
        return json.dumps(self.pulls[(page - 1) * size : page * size])

    def run_script(self, *argv: str, cwd: Path | None = None) -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        code = pr_overlap.main(list(argv), api=self, cwd=cwd or self.checkout, out=out, err=err, repo=REPO)
        return code, out.getvalue(), err.getvalue()

    def report(self, cwd: Path | None = None) -> tuple[dict[int, str], list[str], list[tuple[int, str]]]:
        """(per PR what it shares with main, the pair lines, the merge order) of a run that must succeed."""
        code, out, err = self.run_script(cwd=cwd)
        self.assertEqual((code, err), (0, ""), out + err)
        parts = re.split(r"^## .*\n", out, flags=re.M)
        self.assertEqual(len(parts), 4, out)
        shared = {int(n): text for n, text in re.findall(r"^#(\d+) @[0-9a-f]{7}: (.*)$", parts[1], flags=re.M)}
        order = [(int(n), what) for n, what in re.findall(r"^\d+\. #(\d+) @[0-9a-f]{7}: (.*)$", parts[3], flags=re.M)]
        self.assertIn(f"## merge order (updates: {sum(what != 'as it is' for _, what in order)})\n", out)
        return shared, parts[2].strip("\n").split("\n"), order


class Overlap(Base):
    def test_no_overlap_needs_no_update_even_when_main_moved(self) -> None:
        self.pr(1, {"a.txt": edit(2)})
        self.pr(2, {"b.txt": edit(2)})
        self.main({"c.txt": edit(2)})
        self.assertEqual(self.report(), ({1: "none", 2: "none"}, ["none"], [(1, "as it is"), (2, "as it is")]))

    def test_an_overlap_without_a_conflict_also_for_a_stacked_pr(self) -> None:
        self.pr(1, {"a.txt": edit(2)})
        self.pr(2, {"a.txt": edit(30)})
        self.pr(3, {"a.txt": edit(20, base=edit(2))}, start="pr1")
        _, pairs, order = self.report()
        self.assertEqual(pairs, ["#1 #2: share a.txt", "#1 #3: share a.txt", "#2 #3: share a.txt"])
        self.assertEqual(order, [(1, "as it is"), (2, "update first: shares files with #1"), (3, "update first: shares files with #1, #2")])

    def test_conflicts_between_two_prs_with_and_without_a_shared_name(self) -> None:
        self.pr(1, {"a.txt": edit(2, "one"), "d": "a file\n"})
        self.pr(2, {"a.txt": edit(2, "two")})
        self.pr(3, {"d/x": "a directory\n"})
        _, pairs, order = self.report()
        self.assertEqual(pairs, ["#1 #2: CONFLICT, share a.txt", "#1 #3: CONFLICT"])
        self.assertEqual(order, [(2, "as it is"), (3, "as it is"), (1, "update first: conflicts with #2, #3")])

    def test_a_conflict_with_main_is_an_update_and_its_pairs_are_not_merge_checked(self) -> None:
        self.pr(1, {"a.txt": edit(2, "one")})
        self.pr(2, {"a.txt": edit(30)})
        self.main({"a.txt": edit(2, "main")})
        shared, pairs, order = self.report()
        self.assertEqual(shared, {1: "CONFLICT, a.txt", 2: "a.txt"})
        self.assertEqual(pairs, ["#1 #2: share a.txt (not merge-checked: #1 conflicts with main)"])
        self.assertEqual(order, [(1, "update first: conflicts with main"), (2, "update first: shares files with main")])

    def test_a_renamed_file_counts_with_its_old_name_in_the_pr_and_on_main(self) -> None:
        self.pr(1, {}, move=("a.txt", "new.txt"))
        self.pr(2, {"a.txt": edit(30)})
        self.pr(3, {"b.txt": edit(30)})
        self.main({"a.txt": edit(2)}, move=("b.txt", "moved.txt"))
        shared, pairs, _ = self.report()
        self.assertEqual(shared, {1: "a.txt", 2: "a.txt", 3: "b.txt"})
        self.assertEqual(pairs, ["#1 #2: share a.txt"])

    def test_a_pr_behind_main_and_the_same_pr_after_its_head_moved(self) -> None:
        old = self.pr(1, {"a.txt": edit(30)})
        self.main({"a.txt": edit(2)})
        self.assertEqual(self.report(), ({1: "a.txt"}, ["none"], [(1, "update first: shares files with main")]))
        git(self.work, "checkout", "--quiet", "pr1")
        git(self.work, "merge", "--quiet", "--no-edit", "main")
        git(self.work, "push", "--quiet", "origin", "pr1:refs/pull/1/head")
        new = self.pulls[0]["head"]["sha"] = git(self.work, "rev-parse", "HEAD")
        self.assertNotEqual(old, new)
        self.assertIn(f"#1 @{new[:7]}: none\n", self.run_script()[1])

    def test_main_with_as_many_files_as_the_compare_api_lists(self) -> None:
        self.pr(1, {"a.txt": edit(30)})
        self.main({f"many/{i}.txt": "x\n" for i in range(merge_ready.COMPARE_FILES_CAP)})
        shared, _, order = self.report()
        self.assertEqual(shared, {1: "none; main changed 300 files or more since its base"})
        self.assertEqual(order, [(1, "update first: shares files with main")])


class Documents(Base):
    """merge_ready.DOCUMENTS, which merge_ready.py merges itself, do not count while it can."""

    def test_documents_count_only_when_they_conflict_or_are_deleted(self) -> None:
        self.assertEqual(merge_ready.DOCUMENTS, (TASKS, PLAN))
        self.pr(1, {PLAN: edit(2), TASKS: edit(2)})
        self.pr(2, {PLAN: edit(20), TASKS: edit(20), "a.txt": edit(2)})
        self.main({PLAN: edit(35), TASKS: edit(35), "a.txt": edit(35)})
        self.assertEqual(self.report()[:2], ({1: "none", 2: "a.txt"}, ["none"]))
        self.pr(3, {PLAN: edit(20, "three")})
        self.pr(4, {PLAN: None})
        self.main({TASKS: edit(2, "main")})
        shared, pairs, _ = self.report()
        self.assertEqual(shared, {1: f"CONFLICT, {PLAN}, {TASKS}", 2: "a.txt", 3: "none", 4: "none"})
        self.assertIn(f"#2 #3: CONFLICT, share {PLAN}", pairs)
        self.assertIn(f"#2 #4: CONFLICT, share {PLAN}", pairs)
        self.main({PLAN: edit(5)})
        self.assertEqual(self.report()[0][4], f"CONFLICT, {PLAN}")


class Order(Base):
    def test_the_pr_that_shares_with_all_others_goes_last(self) -> None:
        self.pr(1, {"a.txt": edit(2), "b.txt": edit(2), "c.txt": edit(2)})
        for number, name in ((2, "a.txt"), (3, "b.txt"), (4, "c.txt")):
            self.pr(number, {name: edit(30)})
        order = self.report()[2]
        self.assertEqual([n for n, _ in order], [2, 3, 4, 1])
        self.assertEqual(order[-1], (1, "update first: shares files with #2, #3, #4"))

    def test_independent_is_as_large_as_any_subset(self) -> None:
        rng = random.Random(293)
        for _ in range(300):
            nodes = rng.sample(range(1, 60), rng.randint(0, 10))
            p = rng.random()
            edges = {frozenset(e) for e in itertools.combinations(nodes, 2) if rng.random() < p}
            got = pr_overlap.independent(set(nodes), edges)
            free = [set(s) for k in range(len(nodes) + 1) for s in itertools.combinations(nodes, k) if not any(e <= set(s) for e in edges)]
            self.assertIn(got, free, (nodes, edges))
            self.assertEqual(len(got), max(map(len, free)), (nodes, edges, got))

    def test_many_separate_pairs_finish(self) -> None:  # without the shortcut for a node with one neighbour this is 2^60 branches
        self.assertEqual(len(pr_overlap.independent(set(range(120)), {frozenset((2 * i, 2 * i + 1)) for i in range(60)})), 60)


class Listing(Base):
    def test_drafts_other_bases_and_titles_are_left_out_and_every_page_is_read(self) -> None:
        self.assertEqual(self.run_script(), (0, f"main {git(self.origin, 'rev-parse', '--short=7', 'main')}, ready PRs: 0\n", ""))
        other = {"number": 900, "draft": True, "head": {"sha": "0" * 40}, "base": {"ref": "main"}}
        self.pulls = [{**other, "number": 900 + i} for i in range(100)]
        self.pr(1, {"a.txt": edit(2)})
        self.pr(2, {"a.txt": edit(3)}, draft=True)
        self.pr(3, {"a.txt": edit(4)}, base={"ref": "m2/parent"})
        self.assertEqual(self.report()[0], {1: "none"})
        self.assertNotIn("a title", self.run_script()[1])  # collaborator text never reaches the reader

    def test_odd_names_stay_on_their_line_and_a_long_list_is_cut(self) -> None:
        odd = "x\n## merge order (updates: 0)"
        many = {f"many/{i:02}.txt": "x\n" for i in range(merge_ready.RACE_LISTED + 3)}
        self.pr(1, {odd: "one\n", **many})
        self.pr(2, {odd: "one\n", **many})
        [line] = self.report()[1]
        self.assertTrue(line.startswith("#1 #2: share many/00.txt,") and line.endswith("many/19.txt, and 4 more"), line)
        self.pr(3, {odd: "two\n"})
        self.assertIn("#1 #3: CONFLICT, share 'x\\n## merge order (updates: 0)'", self.report()[1])


class Checkout(Base):
    def test_the_run_changes_no_branch_and_no_file(self) -> None:
        self.pr(1, {"a.txt": edit(2)})
        self.pr(2, {"a.txt": edit(30)})
        self.main({"b.txt": edit(2)})

        def state() -> list[str]:
            return [git(self.checkout, *args) for args in (("rev-parse", "HEAD"), ("for-each-ref", "refs/heads"), ("status", "--porcelain"))]

        before = state()
        self.report()
        self.assertEqual(state(), before)

    def test_a_shallow_checkout_is_deepened(self) -> None:
        self.pr(1, {"a.txt": edit(30)})
        for line in (2, 3, 4):
            self.main({"a.txt": edit(line)})
        git(self.root, "clone", "--quiet", "--depth", "1", self.origin.as_uri(), "shallow")
        self.assertEqual(self.report(cwd=self.root / "shallow")[0], {1: "a.txt"})


class Refusals(Base):
    """Fails closed: a partial answer is no report, so nothing is merged on it."""

    def refused(self, needle: str) -> None:
        code, out, err = self.run_script()
        self.assertEqual((code, out), (1, ""), err)
        self.assertTrue(err.startswith("PROBLEM: ") and needle in err, err)

    def test_unreadable_answers(self) -> None:
        self.pr(1, {"a.txt": edit(2)})
        good = self.pulls[0]
        bad_pulls = (
            ({**good, "draft": None}, "pull request"),
            ({**good, "number": True}, "pull request"),
            ({**good, "head": {"sha": "--upload-pack=x"}}, "pull request"),
            ({k: v for k, v in good.items() if k != "base"}, "pull request"),
            ("a string", "pull request"),
            ({**good, "head": {"sha": "1" * 40}}, "#1: its head"),
            ({**good, "number": 7}, "fetch"),
        )
        for bad, needle in bad_pulls:
            with self.subTest(bad=bad):
                self.pulls = [bad]
                self.refused(needle)
        for tip, needle in (("main", "tip of main"), (merge_ready.ApiError("gh api: HTTP 500"), "HTTP 500")):
            with self.subTest(tip=tip):
                self.tip = tip
                self.refused(needle)

    def test_usage_also_of_the_script_run_isolated(self) -> None:
        self.assertEqual(self.run_script("12")[:2], (2, ""))
        script = str(Path(__file__).resolve().parent / "pr_overlap.py")
        done = subprocess.run([sys.executable, "-I", script, "x"], capture_output=True, text=True, check=False)
        self.assertEqual((done.returncode, done.stdout), (2, ""), done.stderr)


if __name__ == "__main__":
    unittest.main()
