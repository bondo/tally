"""scripts/format_same_tree.py, the proof a formatting PR of M2-294 carries: the same syntax tree and comments, and nothing else changed.
Run: python3 -I scripts/test_format_same_tree.py"""

import contextlib
import io
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Mapping
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent / "hooks"))
import format_same_tree  # noqa: E402  # justified: must follow the sys.path insert above
import gitenv  # noqa: E402, F401  # justified: imported to drop the git variables a hook exports

ROOT = Path(__file__).resolve().parents[1]
COMMAND = "python3 -I scripts/test_format_same_tree.py"

BEFORE = """#!/usr/bin/env python3
#a note
import os


def f(a,
      b):
    \"\"\"Doc.\"\"\"
    x = {'a':a, 'b':b}  # noqa: E501  # justified: an example line
    return os.path.join(
        "a" "b", x
    )
"""
AFTER = """#!/usr/bin/env python3
# a note
import os


def f(a, b):
    \"\"\"Doc.\"\"\"
    x = {"a": a, "b": b}  # noqa: E501  # justified: an example line
    return os.path.join("a" "b", x)
"""


class Repo:
    """A repository with one commit on main and a branch for the change."""

    def __init__(self, path: str, files: dict[str, str]) -> None:
        self.path = path
        self.git("init", "-q", "-b", "main")
        self.commit(files, "base")
        self.git("checkout", "-q", "-b", "work")

    def git(self, *args: str) -> str:
        identity = ["-c", "user.name=t", "-c", "user.email=t@t"]
        return subprocess.run(["git", *identity, *args], cwd=self.path, capture_output=True, text=True, check=True).stdout

    def commit(self, files: Mapping[str, str | None], message: str = "change") -> None:
        for name, text in files.items():
            target = Path(self.path) / name
            if text is None:
                target.unlink()
                continue
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(text, encoding="utf-8")
        self.git("add", "-A")
        self.git("commit", "-q", "-m", message)

    def run(self, *args: str) -> tuple[int, str]:
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = format_same_tree.main(["--base", "main", *args], cwd=self.path)
        return code, out.getvalue() + err.getvalue()


class SameTree(unittest.TestCase):
    def repo(self, files: dict[str, str]) -> Repo:
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        return Repo(directory.name, files)

    def result(self, before: str, after: str) -> tuple[int, str]:
        repo = self.repo({"scripts/a.py": before})
        repo.commit({"scripts/a.py": after})
        return repo.run()

    def refused(self, before: str, after: str, why: str) -> None:
        code, output = self.result(before, after)
        self.assertEqual(code, 1, output)
        self.assertIn(why, output)
        self.assertIn("scripts/a.py", output)

    def test_a_reformat_passes_and_says_how_many_files_were_compared(self) -> None:
        code, output = self.result(BEFORE, AFTER)
        self.assertEqual(code, 0, output)
        self.assertIn("1 Python file", output)

    def test_a_changed_value_fails(self) -> None:
        self.refused("x = 1\n", "x = 2\n", "syntax tree")

    def test_a_tuple_made_by_a_trailing_comma_fails(self) -> None:
        self.refused("x = (1)\n", "x = (1,)\n", "syntax tree")

    def test_a_string_joined_with_another_text_fails(self) -> None:
        self.refused('x = "a " "b"\n', 'x = "ab"\n', "syntax tree")

    def test_a_changed_docstring_fails(self) -> None:
        self.refused('def f():\n    """Doc.  """\n', 'def f():\n    """Doc."""\n', "syntax tree")

    def test_a_removed_comment_fails(self) -> None:
        self.refused("x = 1  # why\n", "x = 1\n", "comments")

    def test_a_changed_comment_fails(self) -> None:
        self.refused("x = 1  # type: int\n", "x = 1  # type: str\n", "comments")

    def test_swapped_comments_fail(self) -> None:
        self.refused("# one\n# two\nx = 1\n", "# two\n# one\nx = 1\n", "comments")

    def test_a_broken_shebang_fails(self) -> None:
        self.refused("#!/bin/sh\nx = 1\n", "# !/bin/sh\nx = 1\n", "comments")

    def test_a_comment_moved_back_to_its_line_passes(self) -> None:
        # A reformat can move a linter's line comment off the line it belongs to; moving it back changes no comment and no code.
        code, output = self.result("x = [1,  # why\n     2]\n", "x = [\n    1,\n    2,  # why\n]\n")
        self.assertEqual(code, 0, output)

    def test_a_file_that_does_not_parse_fails(self) -> None:
        self.refused("x = 1\n", "x = (\n", "cannot be parsed")

    def test_an_added_python_file_fails(self) -> None:
        repo = self.repo({"scripts/a.py": "x = 1\n"})
        repo.commit({"scripts/b.py": "y = 1\n"})
        code, output = repo.run()
        self.assertEqual(code, 1, output)
        self.assertIn("scripts/b.py", output)

    def test_a_deleted_python_file_fails(self) -> None:
        repo = self.repo({"scripts/a.py": "x = 1\n", "scripts/b.py": "y = 1\n"})
        repo.commit({"scripts/a.py": "x = 1\n\n", "scripts/b.py": None})
        code, output = repo.run()
        self.assertEqual(code, 1, output)
        self.assertIn("scripts/b.py", output)

    def test_a_renamed_python_file_fails(self) -> None:
        repo = self.repo({"scripts/a.py": "x = 1\n"})
        repo.commit({"scripts/a.py": None, "scripts/b.py": "x = 1\n"})
        code, output = repo.run()
        self.assertEqual(code, 1, output)
        self.assertIn("scripts/a.py", output)
        self.assertIn("scripts/b.py", output)

    def test_a_changed_file_mode_fails(self) -> None:
        repo = self.repo({"scripts/a.py": "x = 1\n"})
        (Path(repo.path) / "scripts/a.py").chmod(0o755)
        repo.commit({"scripts/a.py": "x = 1\n\n"})
        code, output = repo.run()
        self.assertEqual(code, 1, output)
        self.assertIn("mode", output)

    def test_another_file_fails(self) -> None:
        for name in ("ruff.toml", "scripts/verify.sh", "docs/PLAN.md", "scripts/hooks/guard.pins.bak", "handoff.md"):
            with self.subTest(name=name):
                repo = self.repo({"scripts/a.py": BEFORE, name: "one\n"})
                repo.commit({"scripts/a.py": AFTER, name: "two\n"})
                code, output = repo.run()
                self.assertEqual(code, 1, output)
                self.assertIn(name, output)

    def test_the_status_the_pin_and_a_handoff_may_change_with_the_format(self) -> None:
        repo = self.repo({"scripts/a.py": BEFORE, "docs/tasks.toml": "one\n", "scripts/hooks/guard.pins": "one\n", "handoff/old.md": "one\n"})
        repo.commit({"scripts/a.py": AFTER, "docs/tasks.toml": "two\n", "scripts/hooks/guard.pins": "two\n", "handoff/new.md": "one\n", "handoff/old.md": None})
        code, output = repo.run()
        self.assertEqual(code, 0, output)

    def test_no_python_change_proves_nothing(self) -> None:
        repo = self.repo({"docs/tasks.toml": "one\n"})
        repo.commit({"docs/tasks.toml": "two\n"})
        code, output = repo.run()
        self.assertEqual(code, 1, output)
        self.assertIn("no Python file", output)

    def test_what_main_gained_since_the_branch_started_does_not_count(self) -> None:
        repo = self.repo({"scripts/a.py": BEFORE, "scripts/b.py": "y = 1\n"})
        repo.commit({"scripts/a.py": AFTER})
        repo.git("checkout", "-q", "main")
        repo.commit({"scripts/b.py": "y = 2\n"}, "main moves")
        repo.git("checkout", "-q", "work")
        code, output = repo.run()
        self.assertEqual(code, 0, output)

    def test_head_names_the_commit_that_is_judged(self) -> None:
        repo = self.repo({"scripts/a.py": "x = 1\n"})
        repo.commit({"scripts/a.py": "x = 1\n\n"})
        good = repo.git("rev-parse", "HEAD").strip()
        repo.commit({"scripts/a.py": "x = 2\n"})
        self.assertEqual(repo.run("--head", good)[0], 0)
        self.assertEqual(repo.run()[0], 1)

    def test_an_unreadable_base_fails_closed(self) -> None:
        repo = self.repo({"scripts/a.py": "x = 1\n"})
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = format_same_tree.main(["--base", "origin/nowhere"], cwd=repo.path)
        self.assertEqual(code, 2)
        self.assertEqual(out.getvalue(), "")
        self.assertIn("PROBLEM", err.getvalue())


class Wiring(unittest.TestCase):
    """These tests run in verify.sh and in CI."""

    def test_verify_sh_runs_them(self) -> None:
        lines = (ROOT / "scripts" / "verify.sh").read_text(encoding="utf-8").splitlines()
        self.assertIn(f"step format-same-tree-tests {COMMAND}", lines)

    def test_ci_runs_them(self) -> None:
        lines = (ROOT / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8").splitlines()
        self.assertIn(COMMAND, [line.strip() for line in lines])


if __name__ == "__main__":
    unittest.main()
