"""Tests for scripts/pr_size.py (M1-237): the counted PR size with the CI guard's pathspec, and the foreign-commit check pre-push runs.
Run: python3 -I scripts/test_pr_size.py"""

import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Mapping

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import approve_facts  # noqa: E402  # justified: must follow the sys.path insert above
import pr_size  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = os.path.dirname(HERE)
OWNER = "andersen.bjarke@gmail.com"
AGENT = "noreply@anthropic.com"
WEB = "noreply@github.com"


def ident(author: str, committer: str) -> dict[str, str]:
    return {"GIT_AUTHOR_NAME": "a", "GIT_AUTHOR_EMAIL": author, "GIT_COMMITTER_NAME": "c", "GIT_COMMITTER_EMAIL": committer}


class Repo:
    """A throwaway repo whose main is origin/main; commit() takes the author and committer emails."""

    def __init__(self) -> None:
        self.dir = tempfile.mkdtemp(prefix="pr-size-test-")
        self.git("init", "-q", "-b", "work")
        self.commit({"README.txt": "hello\n"}, OWNER, OWNER, "base")
        self.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def git(self, *args: str, env: dict[str, str] | None = None) -> str:
        r = subprocess.run(["git", *args], cwd=self.dir, capture_output=True, text=True, env=dict(os.environ, **(env or {})))
        assert r.returncode == 0, (args, r.stderr)
        return r.stdout.strip()

    def commit(self, files: Mapping[str, int | str], author: str = OWNER, committer: str = OWNER, msg: str = "c") -> None:
        for rel, n in files.items():
            path = os.path.join(self.dir, rel)
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "w") as f:
                f.write(n if isinstance(n, str) else "line\n" * n)
        self.git("add", "-A")
        self.git("commit", "-q", "-m", msg, env=ident(author, committer))

    def run(self, *args: str) -> tuple[int, str, str]:
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "pr_size.py"), *args], cwd=self.dir, capture_output=True, text=True)
        return r.returncode, r.stdout, r.stderr


class Case(unittest.TestCase):
    def setUp(self) -> None:
        self.repo = Repo()
        self.addCleanup(shutil.rmtree, self.repo.dir, True)


class CountTests(Case):
    def test_counts_added_and_deleted_lines_docs_included(self) -> None:
        self.repo.commit({"app/A.kt": 10, "docs/a.md": 5})
        self.assertEqual(pr_size.count("origin/main", cwd=self.repo.dir), 15)

    def test_generated_and_binary_files_are_excluded(self) -> None:
        self.repo.commit(
            {
                "app/A.kt": 3,
                "x.png": 900,
                "app/a.lock": 900,
                "gradle/wrapper/g.jar": 900,
                "gradle/wrapper/p.properties": 900,
                "gradlew": 900,
                "gradlew.bat": 900,
                "gradle/verification-metadata.xml": 900,
                "web/package-lock.json": 900,
                "lib/b.jar": 900,
            }
        )
        self.assertEqual(pr_size.count("origin/main", cwd=self.repo.dir), 3)

    def test_only_the_branch_counts_when_main_has_moved(self) -> None:
        self.repo.commit({"app/A.kt": 4})
        self.repo.git("branch", "side", "origin/main")
        self.repo.git("checkout", "-q", "side")
        self.repo.commit({"app/Other.kt": 50})
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.repo.git("checkout", "-q", "work")
        self.assertEqual(pr_size.count("origin/main", cwd=self.repo.dir), 4)

    def test_cli_prints_the_size_and_warns_only_above_500(self) -> None:
        self.repo.commit({"app/A.kt": 500})
        rc, out, err = self.repo.run()
        self.assertEqual(rc, 0, err)
        self.assertIn("500 counted lines", out)
        self.assertNotIn("warning", out + err)
        self.repo.commit({"app/B.kt": 1})
        rc, out, err = self.repo.run()
        self.assertEqual(rc, 0, err)  # a warning, not a failure: the guard fails at 600 in CI
        self.assertIn("501 counted lines", out)
        self.assertRegex(out + err, r"warning: .*500")

    def test_a_path_that_is_not_utf8_does_not_stop_the_count(self) -> None:
        self.repo.git("config", "core.quotePath", "false")  # git then prints the raw bytes
        with open(os.fsencode(self.repo.dir) + b"/\xff.txt", "w") as f:
            f.write("a\n")
        self.repo.commit({})
        self.assertEqual(self.repo.run("--count"), (0, "1\n", ""))

    def test_count_flag_prints_the_bare_number(self) -> None:
        self.repo.commit({"app/A.kt": 7})
        self.assertEqual(self.repo.run("--count"), (0, "7\n", ""))

    def test_a_missing_base_fails_closed(self) -> None:
        self.repo.commit({"app/A.kt": 7})
        for args in (("--base", "origin/nope"), ("--count", "--base", "origin/nope"), ("--foreign", "--base", "origin/nope")):
            with self.subTest(args=args):
                rc, out, err = self.repo.run(*args)
                self.assertEqual(rc, 2)
                self.assertEqual(out, "")
                self.assertIn("origin/nope", err)


class SharedCountingTests(Case):
    def test_approve_facts_uses_the_same_excludes(self) -> None:
        self.assertIs(approve_facts.SIZE_EXCLUDES, pr_size.EXCLUDES)

    def test_guards_sh_has_no_pathspec_of_its_own_and_calls_pr_size(self) -> None:
        text = pathlib.Path(HERE, "guards.sh").read_text(encoding="utf-8")
        self.assertIn("scripts/pr_size.py", text)
        self.assertNotRegex(text, r"numstat[^\n]*\n?[^\n]*':!\*\.lock'")

    def test_guard_and_pr_size_agree_on_a_fixture(self) -> None:
        fixture = {"app/A.kt": 40, "docs/a.md": 12, "x.png": 500, "app/a.lock": 500, "web/package-lock.json": 500}
        self.repo.commit(fixture)
        shutil.copy(os.path.join(HERE, "guards.sh"), os.path.join(self.repo.dir, "scripts-guards.sh"))
        os.makedirs(os.path.join(self.repo.dir, "scripts"), exist_ok=True)
        for f in ("guards.sh", "pr_size.py"):
            shutil.copy(os.path.join(HERE, f), os.path.join(self.repo.dir, "scripts", f))
        os.remove(os.path.join(self.repo.dir, "scripts-guards.sh"))
        self.repo.git("add", "-A")
        self.repo.git("commit", "-q", "-m", "tools", env=ident(OWNER, OWNER))
        n = pr_size.count("origin/main", cwd=self.repo.dir)
        env = {k: v for k, v in os.environ.items() if k not in ("GUARD_BASE", "GOLDEN_UPDATE")}

        def run(limit: int) -> subprocess.CompletedProcess[str]:
            return subprocess.run(
                ["bash", "scripts/guards.sh"],
                cwd=self.repo.dir,
                capture_output=True,
                text=True,
                env=dict(env, CI="true", GUARD_MAX_DIFF=str(limit)),
            )

        bad = run(n - 1)
        self.assertNotEqual(bad.returncode, 0, bad.stdout)
        self.assertIn(f"diff is {n} changed lines", bad.stdout + bad.stderr)
        ok = run(n)
        self.assertNotRegex(ok.stdout + ok.stderr, r"changed lines \(limit")


class WholeDeletionTests(Case):
    """M2-135.3: no path is exempt. A whole-file deletion of the two files M2-144 exempted is counted, and the check settings it removes are
    refused, like any other change. The fixtures hold settings so that the refusal is asserted."""

    CHECKER, ITS_TEST = "scripts/prompt_rules.py", "scripts/test_prompt_rules.py"
    BODY = "".join(f"line_{i} = {i}\n" for i in range(400)) + "min_threshold = 80\n"  # 401 lines, one check setting
    LINES = 401

    def setUp(self) -> None:
        super().setUp()
        tools = {f"scripts/{f}": pathlib.Path(HERE, f).read_text(encoding="utf-8") for f in ("guards.sh", "pr_size.py")}
        same = dict.fromkeys((self.CHECKER, self.ITS_TEST, "scripts/other.py", "tools/prompt_rules.py"), self.BODY)
        self.repo.commit({**tools, **same, "gate.toml": "fail_under = 90\n"})
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")

    def path(self, *rel: str) -> pathlib.Path:
        return pathlib.Path(self.repo.dir, *rel)

    def check(self, counted: int, refused: list[str]) -> None:
        """The count, and the settings guards.sh refuses, of the committed change."""
        self.repo.commit({})
        self.assertEqual(self.repo.run("--count"), (0, f"{counted}\n", ""))
        env = {k: v for k, v in os.environ.items() if k not in ("GUARD_BASE", "GOLDEN_UPDATE", "GUARD_MAX_DIFF")}
        r = subprocess.run(["bash", "scripts/guards.sh"], cwd=self.repo.dir, capture_output=True, text=True, env=dict(env, CI="true"))
        self.assertEqual(re.findall(r"removed check setting: (.*)", r.stdout), refused, r.stdout + r.stderr)
        self.assertEqual(r.returncode == 0, not refused and counted <= 600, r.stdout + r.stderr)
        if counted > 600:
            self.assertIn(f"diff is {counted} changed lines", r.stdout + r.stderr)

    def test_the_deleted_flag_is_gone(self) -> None:
        rc, out, err = self.repo.run("--deleted")
        self.assertEqual((rc, out), (2, ""), err)

    def test_deleting_both_files_counts_them(self) -> None:
        self.repo.git("rm", "-q", self.CHECKER, self.ITS_TEST)
        self.path("new.txt").write_text("a\nb\n")
        self.check(2 * self.LINES + 2, ["min_threshold = 80"] * 2)

    def test_deleting_one_file_counts_it(self) -> None:
        self.repo.git("rm", "-q", self.CHECKER)
        self.check(self.LINES, ["min_threshold = 80"])

    def test_an_edit_counts(self) -> None:
        self.path(self.CHECKER).write_text(self.BODY.replace("min_threshold = 80\n", ""))
        self.check(1, ["min_threshold = 80"])

    def test_a_stub_counts(self) -> None:
        self.path(self.CHECKER).write_text("pass\n")
        self.check(self.LINES + 1, ["min_threshold = 80"])

    def test_a_symlink_counts(self) -> None:
        self.path(self.CHECKER).unlink()
        self.path(self.CHECKER).symlink_to("other.py")
        self.check(self.LINES + 1, ["min_threshold = 80"])

    def test_a_mode_change_with_an_edit_counts(self) -> None:
        self.path(self.CHECKER).write_text(self.BODY.replace("min_threshold = 80\n", ""))
        self.path(self.CHECKER).chmod(0o755)
        self.check(1, ["min_threshold = 80"])

    def test_a_directory_in_its_place_counts_with_its_content(self) -> None:
        self.path(self.CHECKER).unlink()
        self.path(self.CHECKER).mkdir()
        self.path(self.CHECKER, "new.py").write_text("x = 1\n" * 3)
        self.check(self.LINES + 3, ["min_threshold = 80"])

    def test_a_move_counts_whatever_the_rename_config(self) -> None:
        for to in ("scripts/renamed.py", "tools/moved/prompt_rules.py"):
            for renames in ("true", "false"):
                with self.subTest(to=to, renames=renames):
                    self.repo.git("checkout", "-q", "-B", "work", "origin/main")
                    self.repo.git("config", "diff.renames", renames)
                    self.path(to).parent.mkdir(exist_ok=True)
                    self.repo.git("mv", self.CHECKER, to)
                    self.path(to).write_text(self.BODY.replace("min_threshold = 80\n", ""))
                    self.check(1 if renames == "true" else 2 * self.LINES - 1, ["min_threshold = 80"])

    def test_a_move_beyond_the_configured_rename_limit_counts(self) -> None:
        self.repo.git("config", "diff.renameLimit", "1")
        for old, new in ((self.CHECKER, "scripts/a.py"), (self.ITS_TEST, "scripts/b.py")):
            self.repo.git("mv", old, new)
            self.path(new).write_text(self.BODY.replace("min_threshold = 80\n", f"{pathlib.Path(new).stem} = 1\n"))
        self.check(4 * self.LINES, ["min_threshold = 80"] * 2)

    def test_another_file_or_the_same_name_in_another_folder_counts(self) -> None:
        for rel in ("scripts/other.py", "tools/prompt_rules.py"):
            with self.subTest(rel=rel):
                self.repo.git("checkout", "-q", "-B", "work", "origin/main")
                self.repo.git("rm", "-q", rel)
                self.check(self.LINES, ["min_threshold = 80"])


class ForeignTests(Case):
    def foreign(self) -> tuple[int, str, str]:
        return self.repo.run("--foreign")

    def test_owner_and_agent_commits_pass(self) -> None:
        self.repo.commit({"a.txt": 1}, OWNER, OWNER)
        self.repo.commit({"b.txt": 1}, AGENT, AGENT)
        rc, out, err = self.foreign()
        self.assertEqual(rc, 0, out + err)

    def test_owner_web_flow_commit_and_update_branch_merge_pass(self) -> None:
        self.repo.commit({"a.txt": 1}, OWNER, WEB)
        self.repo.commit({"b.txt": 1}, AGENT, WEB)
        self.assertEqual(self.foreign()[0], 0)

    def test_owner_noreply_address_passes(self) -> None:
        self.repo.commit({"a.txt": 1}, "12345+bondo@users.noreply.github.com", WEB)
        self.assertEqual(self.foreign()[0], 0)

    def test_collaborator_web_edit_is_refused_and_named(self) -> None:
        self.repo.commit({"a.txt": 1}, "friend@example.com", WEB, "their edit")
        rc, out, err = self.foreign()
        self.assertEqual(rc, 1)
        self.assertIn("friend@example.com", out + err)
        self.assertIn("their edit", out + err)

    def test_foreign_committer_alone_is_refused(self) -> None:
        self.repo.commit({"a.txt": 1}, OWNER, "friend@example.com")
        self.assertEqual(self.foreign()[0], 1)

    def test_web_flow_committer_does_not_excuse_a_foreign_author(self) -> None:
        self.repo.commit({"a.txt": 1}, "friend@example.com", WEB)
        self.assertEqual(self.foreign()[0], 1)

    def test_lookalike_addresses_are_refused(self) -> None:
        for who in ("x" + OWNER, OWNER + ".evil", "noreply@anthropic.com.evil", "bondo@users.noreply.github.com.evil.io"):
            with self.subTest(who=who):
                self.repo.commit({"a.txt": who}, who, who)
                self.assertEqual(self.foreign()[0], 1)

    def test_commits_already_on_main_are_not_judged(self) -> None:
        self.repo.commit({"a.txt": 1}, "friend@example.com", WEB)
        self.repo.git("update-ref", "refs/remotes/origin/main", "HEAD")
        self.assertEqual(self.foreign()[0], 0)


class HeadTests(Case):
    """R1-01: the hook judges the pushed sha, not the checked-out HEAD."""

    def test_head_option_judges_that_commit_not_head(self) -> None:
        self.repo.git("branch", "clean")
        self.repo.commit({"a.txt": 1}, "friend@example.com", WEB, "their edit")
        bad = self.repo.git("rev-parse", "HEAD")
        self.repo.git("checkout", "-q", "clean")
        self.assertEqual(self.repo.run("--foreign")[0], 0)  # HEAD is clean
        rc, out, err = self.repo.run("--foreign", "--head", bad)
        self.assertEqual(rc, 1)
        self.assertIn("friend@example.com", out + err)
        self.assertEqual(self.repo.run("--foreign", "--head", "clean")[0], 0)

    def test_head_option_sizes_that_commit(self) -> None:
        self.repo.commit({"a.txt": 6})
        sha = self.repo.git("rev-parse", "HEAD")
        self.repo.git("checkout", "-q", "-b", "other", "origin/main")
        self.assertEqual(self.repo.run("--count", "--head", sha), (0, "6\n", ""))
        self.assertEqual(self.repo.run("--count"), (0, "0\n", ""))

    def test_an_unreadable_head_fails_closed(self) -> None:
        for args in (("--foreign", "--head", "nope"), ("--count", "--head", "nope")):
            with self.subTest(args=args):
                rc, out, err = self.repo.run(*args)
                self.assertEqual((rc, out), (2, ""))
                self.assertIn("nope", err)


class WiringTests(unittest.TestCase):
    def test_wired_into_verify_and_ci(self) -> None:
        for rel in ("scripts/verify.sh", ".github/workflows/ci.yml"):
            text = pathlib.Path(ROOT, rel).read_text(encoding="utf-8")
            self.assertTrue(re.search(r"scripts/test_pr_size\.py", text), rel)


if __name__ == "__main__":
    unittest.main()
