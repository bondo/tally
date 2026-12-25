"""Tests for scripts/pr_overlap.py (M2-293): which ready PRs share files with main and with each other, and the merge order.
Run: python3 -I scripts/test_pr_overlap.py
"""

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
from pathlib import Path
from typing import Any
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent / "hooks"))
import gitenv  # noqa: E402, F401  # justified: drops the git variables that name the real repository, before any git call
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import pr_overlap  # noqa: E402  # justified: must follow the sys.path insert above

SCRIPTS = Path(__file__).resolve().parent
REPO = "bondo/tally"
LINES = "".join(f"line {i}\n" for i in range(1, 41))


def edit(line: int, text: str = "changed", base: str = LINES) -> str:
    """`base` with line `line` replaced: two edits far apart merge cleanly, two on one line conflict."""
    lines = base.splitlines(keepends=True)
    lines[line - 1] = f"{text}\n"
    return "".join(lines)


def git(cwd: Path, *args: str) -> str:
    identity = {f"GIT_{who}_{what}": "t@example.com" for who in ("AUTHOR", "COMMITTER") for what in ("NAME", "EMAIL")}
    done = subprocess.run(["git", *args], cwd=cwd, capture_output=True, text=True, env={**os.environ, **identity}, check=False)
    assert done.returncode == 0, f"git {' '.join(args)}: {done.stderr}"
    return done.stdout.strip()


class World:
    """A made-up repository: a bare `origin` with main and refs/pull/N/head, a `work` clone that writes it, a `checkout` the script runs in."""

    def __init__(self, root: Path, files: dict[str, str] | None = None) -> None:
        self.origin, self.work, self.checkout = root / "origin.git", root / "work", root / "checkout"
        git(root, "init", "--quiet", "--bare", "-b", "main", str(self.origin))
        git(root, "init", "--quiet", "-b", "main", str(self.work))
        git(self.work, "remote", "add", "origin", str(self.origin))
        start = {"a.txt": LINES, "b.txt": LINES, "c.txt": LINES, "docs/PLAN.md": LINES, "docs/tasks.toml": LINES}
        self.commit("main", {**start, **(files or {})})
        git(self.work, "push", "--quiet", "origin", "main")
        git(root, "clone", "--quiet", str(self.origin), str(self.checkout))
        self.pulls: list[dict[str, Any]] = []

    def commit(self, branch: str, files: dict[str, str | None], moves: tuple[tuple[str, str], ...] = ()) -> str:
        git(self.work, "checkout", "--quiet", "-B", branch) if branch == "main" else git(self.work, "checkout", "--quiet", branch)
        for old, new in moves:
            (self.work / new).parent.mkdir(parents=True, exist_ok=True)
            git(self.work, "mv", old, new)
        for name, text in files.items():
            path = self.work / name
            if text is None:
                git(self.work, "rm", "--quiet", "-r", name)
                continue
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf-8")
            git(self.work, "add", "--", name)
        git(self.work, "commit", "--quiet", "--allow-empty", "-m", "c")
        return git(self.work, "rev-parse", "HEAD")

    def main(self, files: dict[str, str | None], moves: tuple[tuple[str, str], ...] = ()) -> str:
        sha = self.commit("main", files, moves)
        git(self.work, "push", "--quiet", "origin", "main")
        return sha

    def pr(
        self,
        number: int,
        files: dict[str, str | None],
        moves: tuple[tuple[str, str], ...] = (),
        start: str = "main",
        draft: bool = False,
        base: str = "main",
    ) -> str:
        git(self.work, "branch", "-f", f"pr{number}", start)
        sha = self.commit(f"pr{number}", files, moves)
        git(self.work, "push", "--quiet", "-f", "origin", f"pr{number}:refs/pull/{number}/head")
        self.pulls = [p for p in self.pulls if p["number"] != number]
        self.pulls.append({"number": number, "draft": draft, "head": {"sha": sha}, "base": {"ref": base}, "title": "a title"})
        return sha

    def merge_main_into(self, number: int) -> str:
        git(self.work, "checkout", "--quiet", f"pr{number}")
        git(self.work, "merge", "--quiet", "--no-edit", "main")
        sha = git(self.work, "rev-parse", "HEAD")
        git(self.work, "push", "--quiet", "origin", f"pr{number}:refs/pull/{number}/head")
        next(p for p in self.pulls if p["number"] == number)["head"]["sha"] = sha
        return sha

    def api(self) -> Any:
        return FakeApi(git(self.origin, "rev-parse", "main"), self.pulls)


class FakeApi:
    """merge_ready.GhApi's two calls the script makes, answered from the fixture."""

    def __init__(self, main: str, pulls: list[dict[str, Any]], per_page: int = 100) -> None:
        self.main, self.pulls, self.per_page, self.calls = main, pulls, per_page, []  # type: ignore[var-annotated]  # justified: list of str

    def get(self, path: str) -> Any:
        self.calls.append(path)
        assert path == f"repos/{REPO}/git/ref/heads/main", path
        return {"object": {"sha": self.main}}

    def _gh(self, args: list[str]) -> str:
        path = args[-1]
        self.calls.append(path)
        match = re.fullmatch(rf"repos/{REPO}/pulls\?state=open&base=main&per_page=(\d+)&page=(\d+)", path)
        assert args[:2] == ["-X", "GET"] and match, args
        size, page = int(match.group(1)), int(match.group(2))
        return json.dumps(self.pulls[(page - 1) * size : page * size])


class Base(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory(prefix="pr-overlap-")
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.w = World(self.root)

    def run_script(self, api: Any = None, argv: tuple[str, ...] = (), cwd: Path | None = None) -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        code = pr_overlap.main(list(argv), api=api or self.w.api(), cwd=cwd or self.w.checkout, out=out, err=err, repo=REPO)
        return code, out.getvalue(), err.getvalue()

    def report(self, **kwargs: Any) -> str:
        code, out, err = self.run_script(**kwargs)
        self.assertEqual((code, err), (0, ""), out + err)
        return out

    @staticmethod
    def section(out: str, title: str) -> list[str]:
        """The lines under `## title...` without the empty ones."""
        parts = re.split(r"^## ", out, flags=re.M)
        found = [p for p in parts[1:] if p.startswith(title)]
        assert len(found) == 1, out
        return [ln for ln in found[0].splitlines()[1:] if ln]

    def shared(self, out: str) -> dict[int, str]:
        rows = (re.fullmatch(r"#(\d+) @[0-9a-f]{7}: (.*)", ln) for ln in self.section(out, "shared with main"))
        return {int(m.group(1)): m.group(2) for m in rows if m}

    def pairs(self, out: str) -> list[str]:
        return self.section(out, "pairs")

    def order(self, out: str) -> list[tuple[int, str]]:
        rows = (re.fullmatch(r"\d+\. #(\d+) @[0-9a-f]{7}: (.*)", ln) for ln in self.section(out, "merge order"))
        return [(int(m.group(1)), m.group(2)) for m in rows if m]

    def updates(self, out: str) -> int:
        found = re.search(r"^## merge order \(updates: (\d+)\)$", out, flags=re.M)
        assert found, out
        return int(found.group(1))


class Overlap(Base):
    def test_no_overlap_needs_no_update(self) -> None:
        self.w.pr(1, {"a.txt": edit(2)})
        self.w.pr(2, {"b.txt": edit(2)})
        self.w.main({"c.txt": edit(2)})
        out = self.report()
        self.assertEqual(self.shared(out), {1: "none", 2: "none"})
        self.assertEqual(self.pairs(out), ["none"])
        self.assertEqual(self.order(out), [(1, "as it is"), (2, "as it is")])
        self.assertEqual(self.updates(out), 0)

    def test_an_overlap_without_a_conflict(self) -> None:
        self.w.pr(1, {"a.txt": edit(2)})
        self.w.pr(2, {"a.txt": edit(30)})
        out = self.report()
        self.assertEqual(self.pairs(out), ["#1 #2: share a.txt"])
        self.assertEqual(self.order(out), [(1, "as it is"), (2, "update first: shares files with #1")])
        self.assertEqual(self.updates(out), 1)

    def test_a_conflict_between_two_prs(self) -> None:
        self.w.pr(1, {"a.txt": edit(2, "one")})
        self.w.pr(2, {"a.txt": edit(2, "two")})
        out = self.report()
        self.assertEqual(self.pairs(out), ["#1 #2: CONFLICT, share a.txt"])
        self.assertEqual(self.order(out), [(1, "as it is"), (2, "update first: conflicts with #1")])

    def test_a_conflict_that_shares_no_file_name(self) -> None:
        self.w.pr(1, {"d": "a file\n"})
        self.w.pr(2, {"d/x": "a directory\n"})
        out = self.report()
        self.assertEqual(self.pairs(out), ["#1 #2: CONFLICT"])
        self.assertEqual(self.updates(out), 1)

    def test_a_conflict_with_main_is_an_update_and_its_pairs_are_not_merge_checked(self) -> None:
        self.w.pr(1, {"a.txt": edit(2, "one")})
        self.w.pr(2, {"a.txt": edit(30)})
        self.w.main({"a.txt": edit(2, "main")})
        out = self.report()
        self.assertEqual(self.shared(out), {1: "CONFLICT, a.txt", 2: "a.txt"})
        self.assertEqual(self.pairs(out), ["#1 #2: share a.txt (not merge-checked: #1 conflicts with main)"])
        self.assertEqual(
            self.order(out), [(2, "update first: shares files with main"), (1, "update first: conflicts with main")]
        )
        self.assertEqual(self.updates(out), 2)

    def test_a_renamed_file_counts_with_its_old_name(self) -> None:
        self.w.pr(1, {}, moves=(("a.txt", "new/a.txt"),))
        self.w.pr(2, {"b.txt": edit(2)})
        self.w.pr(3, {"a.txt": edit(30)})
        self.w.main({"a.txt": edit(2)})
        out = self.report()
        self.assertEqual(self.shared(out), {1: "a.txt", 2: "none", 3: "a.txt"})
        self.assertIn("#1 #3: share a.txt", self.pairs(out))

    def test_main_that_renamed_a_file_the_pr_changes(self) -> None:
        self.w.pr(1, {"a.txt": edit(30)})
        self.w.main({}, moves=(("a.txt", "moved.txt"),))
        self.assertEqual(self.shared(self.report()), {1: "a.txt"})

    def test_a_pr_behind_main_and_the_same_pr_after_its_head_moved(self) -> None:
        old = self.w.pr(1, {"a.txt": edit(30)})
        self.w.main({"a.txt": edit(2)})
        out = self.report()
        self.assertEqual(self.shared(out), {1: "a.txt"})
        self.assertEqual(self.order(out), [(1, "update first: shares files with main")])
        new = self.w.merge_main_into(1)
        self.assertNotEqual(old, new)
        out = self.report()
        self.assertEqual(self.shared(out), {1: "none"})
        self.assertIn(f"#1 @{new[:7]}: none", out)
        self.assertEqual(self.updates(out), 0)

    def test_a_pr_behind_main_on_other_files_needs_no_update(self) -> None:
        self.w.pr(1, {"a.txt": edit(30)})
        self.w.main({"b.txt": edit(2)})
        self.assertEqual(self.updates(self.report()), 0)

    def test_a_stacked_pr_shares_with_its_parent_without_a_conflict(self) -> None:
        self.w.pr(1, {"a.txt": edit(2)})
        self.w.pr(2, {"a.txt": edit(30, base=edit(2))}, start="pr1")
        self.assertEqual(self.pairs(self.report()), ["#1 #2: share a.txt"])

    def test_main_with_more_files_than_the_compare_api_lists(self) -> None:
        self.w.pr(1, {"a.txt": edit(30)})
        self.w.main({f"many/{i}.txt": "x\n" for i in range(merge_ready.COMPARE_FILES_CAP)})
        out = self.report()
        self.assertEqual(self.shared(out), {1: f"none; main changed {merge_ready.COMPARE_FILES_CAP} files or more since its base"})
        self.assertEqual(self.updates(out), 1)


class Documents(Base):
    """The two documents merge_ready.py merges itself (merge_ready.DOCUMENTS) do not count, as long as it can merge them."""

    def test_edits_in_place_of_the_documents_do_not_count(self) -> None:
        self.assertEqual(merge_ready.DOCUMENTS, ("docs/tasks.toml", "docs/PLAN.md"))
        self.w.pr(1, {name: edit(2) for name in merge_ready.DOCUMENTS})
        self.w.pr(2, {name: edit(20) for name in merge_ready.DOCUMENTS})
        self.w.main({name: edit(35) for name in merge_ready.DOCUMENTS})
        out = self.report()
        self.assertEqual(self.shared(out), {1: "none", 2: "none"})
        self.assertEqual(self.pairs(out), ["none"])
        self.assertEqual(self.updates(out), 0)

    def test_a_document_next_to_a_shared_code_file_is_not_listed(self) -> None:
        self.w.pr(1, {"docs/PLAN.md": edit(2), "a.txt": edit(2)})
        self.w.main({"docs/PLAN.md": edit(35), "a.txt": edit(35)})
        self.assertEqual(self.shared(self.report()), {1: "a.txt"})

    def test_a_document_that_conflicts_is_shown(self) -> None:
        self.w.pr(1, {"docs/tasks.toml": edit(2, "one")})
        self.w.pr(2, {"docs/PLAN.md": edit(2, "two")})
        self.w.pr(3, {"docs/PLAN.md": edit(2, "three")})
        self.w.main({"docs/tasks.toml": edit(2, "main")})
        out = self.report()
        self.assertEqual(self.shared(out)[1], "CONFLICT, docs/tasks.toml")
        self.assertIn("#2 #3: CONFLICT, share docs/PLAN.md", self.pairs(out))

    def test_a_deleted_document_is_shown(self) -> None:
        self.w.pr(1, {"docs/PLAN.md": None})
        self.w.pr(2, {"docs/PLAN.md": edit(2)})
        self.assertEqual(self.pairs(self.report()), ["#1 #2: CONFLICT, share docs/PLAN.md"])
        self.w.pr(2, {"b.txt": edit(2)})
        self.w.main({"docs/PLAN.md": edit(35)})
        self.assertEqual(self.shared(self.report())[1], "CONFLICT, docs/PLAN.md")


class Order(Base):
    def test_the_pr_that_shares_with_all_others_goes_last(self) -> None:
        self.w.pr(1, {"a.txt": edit(2), "b.txt": edit(2), "c.txt": edit(2)})
        self.w.pr(2, {"a.txt": edit(30)})
        self.w.pr(3, {"b.txt": edit(30)})
        self.w.pr(4, {"c.txt": edit(30)})
        out = self.report()
        self.assertEqual([n for n, _ in self.order(out)], [2, 3, 4, 1])
        self.assertEqual(self.order(out)[-1], (1, "update first: shares files with #2, #3, #4"))
        self.assertEqual(self.updates(out), 1)

    def test_a_chain_merges_both_ends_first(self) -> None:
        self.w.pr(1, {"a.txt": edit(2)})
        self.w.pr(2, {"a.txt": edit(30), "b.txt": edit(30)})
        self.w.pr(3, {"b.txt": edit(2)})
        out = self.report()
        self.assertEqual([n for n, _ in self.order(out)], [1, 3, 2])
        self.assertEqual(self.updates(out), 1)


class Independent(unittest.TestCase):
    """independent() is the set that merges without an update: as large as any, checked against every subset."""

    def test_random_graphs_against_brute_force(self) -> None:
        rng = random.Random(293)
        for _ in range(300):
            nodes = rng.sample(range(1, 60), rng.randint(0, 10))
            p = rng.random()
            edges = {frozenset(e) for e in itertools.combinations(nodes, 2) if rng.random() < p}
            got = pr_overlap.independent(set(nodes), edges)
            self.assertTrue(got <= set(nodes))
            self.assertFalse(any(e <= got for e in edges), (nodes, edges, got))
            best = max(
                size
                for size in range(len(nodes) + 1)
                for subset in itertools.combinations(nodes, size)
                if not any(e <= set(subset) for e in edges)
            )
            self.assertEqual(len(got), best, (nodes, edges, got))

    def test_many_separate_pairs_finish(self) -> None:
        edges = {frozenset((2 * i, 2 * i + 1)) for i in range(60)}
        self.assertEqual(pr_overlap.independent(set(range(120)), edges), set(range(0, 120, 2)))


class Listing(Base):
    def test_drafts_and_other_bases_are_left_out(self) -> None:
        self.w.pr(1, {"a.txt": edit(2)})
        self.w.pr(2, {"a.txt": edit(3)}, draft=True)
        self.w.pr(3, {"a.txt": edit(4)}, base="m2/parent")
        out = self.report()
        self.assertEqual(list(self.shared(out)), [1])
        self.assertTrue(out.startswith("main "), out)
        self.assertIn("ready PRs: 1\n", out)
        self.assertNotIn("a title", out)  # collaborator text never reaches the reader

    def test_no_ready_pr(self) -> None:
        self.w.pr(1, {"a.txt": edit(2)}, draft=True)
        self.assertEqual(self.report(), f"main {git(self.w.origin, 'rev-parse', '--short=7', 'main')}, ready PRs: 0\n")

    def test_every_page_of_the_list_is_read(self) -> None:
        self.w.pr(1, {"a.txt": edit(2)})
        draft = {"number": 900, "draft": True, "head": {"sha": "0" * 40}, "base": {"ref": "main"}}
        self.w.pulls = [{**draft, "number": 900 + i} for i in range(100)] + self.w.pulls
        self.assertEqual(list(self.shared(self.report())), [1])

    def test_an_odd_file_name_stays_on_its_line(self) -> None:
        name = "x\n## merge order (updates: 0)"
        self.w.pr(1, {name: "one\n"})
        self.w.pr(2, {name: "two\n"})
        out = self.report()
        self.assertEqual(self.pairs(out), ["#1 #2: CONFLICT, share 'x\\n## merge order (updates: 0)'"])
        self.assertEqual(self.updates(out), 1)

    def test_a_long_file_list_is_cut_with_its_count(self) -> None:
        files = {f"many/{i:02}.txt": "x\n" for i in range(merge_ready.RACE_LISTED + 3)}
        self.w.pr(1, files)
        self.w.pr(2, {name: "y\n" for name in files})
        self.assertTrue(self.pairs(self.report())[0].endswith("many/19.txt, and 3 more"))


class Checkout(Base):
    def test_the_run_changes_no_branch_and_no_file(self) -> None:
        self.w.pr(1, {"a.txt": edit(2)})
        self.w.pr(2, {"a.txt": edit(30)})
        self.w.main({"b.txt": edit(2)})

        def state() -> tuple[str, str, str]:
            c = self.w.checkout
            return git(c, "rev-parse", "HEAD"), git(c, "for-each-ref", "refs/heads", "refs/pull"), git(c, "status", "--porcelain")

        before = state()
        self.report()
        self.assertEqual(state(), before)

    def test_a_shallow_checkout_is_deepened(self) -> None:
        self.w.pr(1, {"a.txt": edit(30)})
        for line in (2, 3, 4):
            self.w.main({"a.txt": edit(line)})
        shallow = self.root / "shallow"
        git(self.root, "clone", "--quiet", "--depth", "1", self.w.origin.as_uri(), str(shallow))
        self.assertEqual(self.shared(self.report(cwd=shallow)), {1: "a.txt"})


class Refusals(Base):
    """Fails closed: a partial answer is no report, so nothing is merged on it."""

    def refused(self, api: Any, needle: str) -> None:
        code, out, err = self.run_script(api=api)
        self.assertEqual((code, out), (1, ""), err)
        self.assertTrue(err.startswith("PROBLEM: "), err)
        self.assertIn(needle, err)

    def test_a_head_the_fetch_did_not_bring(self) -> None:
        self.w.pr(1, {"a.txt": edit(2)})
        self.w.pulls[0]["head"]["sha"] = "1" * 40
        self.refused(self.w.api(), "#1")

    def test_a_missing_pull_ref(self) -> None:
        self.w.pr(1, {"a.txt": edit(2)})
        self.w.pulls[0]["number"] = 7
        self.refused(self.w.api(), "fetch")

    def test_unreadable_pull_requests(self) -> None:
        self.w.pr(1, {"a.txt": edit(2)})
        good = self.w.pulls[0]
        for bad in (
            {**good, "draft": None},
            {**good, "number": "1"},
            {**good, "number": True},
            {**good, "head": {"sha": "--upload-pack=x"}},
            {**good, "head": None},
            {k: v for k, v in good.items() if k != "base"},
            "a string",
        ):
            with self.subTest(bad=bad):
                self.refused(FakeApi(self.w.api().main, [bad]), "pull request")

    def test_unreadable_main(self) -> None:
        for sha in (None, "main", "-x"):
            with self.subTest(sha=sha):
                self.refused(FakeApi(sha, []), "main")  # type: ignore[arg-type]  # justified: the unreadable answer is the case

    def test_an_api_error(self) -> None:
        api = self.w.api()
        with mock.patch.object(api, "get", side_effect=merge_ready.ApiError("gh api: HTTP 500")):
            self.refused(api, "HTTP 500")

    def test_usage(self) -> None:
        code, out, err = self.run_script(argv=("12",))
        self.assertEqual((code, out), (2, ""))
        self.assertIn("usage", err)


class CommandLine(unittest.TestCase):
    def test_the_script_runs_isolated_and_refuses_an_argument(self) -> None:
        done = subprocess.run([sys.executable, "-I", str(SCRIPTS / "pr_overlap.py"), "x"], capture_output=True, text=True, check=False)
        self.assertEqual((done.returncode, done.stdout), (2, ""), done.stderr)


if __name__ == "__main__":
    unittest.main()
