"""Behaviour tests for .githooks/pre-push (R10-52): the real hook runs in a throwaway repo with stub guards.sh and gradlew.
Owner decision 7075952806 item 1 on #15: the hook tests run (with --jobs 4) only when the push changes a hook-suite input
(prepush_scope.py --hook-tests); guards.sh runs on every push. Run: python3 -I -m unittest discover -s scripts/hooks"""

import os
import shutil
import stat
import subprocess
import tempfile
import unittest

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
ZERO = "0" * 40


class PrePushHook(unittest.TestCase):
    def setUp(self) -> None:
        self.repo = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.repo, True)
        os.makedirs(os.path.join(self.repo, ".githooks"))
        os.makedirs(os.path.join(self.repo, "scripts", "hooks"))
        shutil.copy(os.path.join(ROOT, ".githooks", "pre-push"), os.path.join(self.repo, ".githooks", "pre-push"))
        shutil.copy(os.path.join(ROOT, "scripts", "hooks", "prepush_scope.py"), os.path.join(self.repo, "scripts", "hooks"))
        shutil.copy(os.path.join(ROOT, "scripts", "hooks", "run_hook_tests.py"), os.path.join(self.repo, "scripts", "hooks"))
        shutil.copy(os.path.join(ROOT, "scripts", "pr_size.py"), os.path.join(self.repo, "scripts", "pr_size.py"))  # M1-237
        self.stub("scripts/guards.sh", "exit ${STUB_GUARDS:-0}")
        self.stub("gradlew", 'echo called >> "$STUB_LOG"; exit ${STUB_GRADLE:-0}')
        self.hook_test(passes=True)
        self.doc_checks(passes=True)
        self.run_git("init", "-q", "-b", "main")
        self.run_git("config", "user.email", "andersen.bjarke@gmail.com")  # the owner: the foreign-commit check passes it (M1-237)
        self.run_git("config", "user.name", "t")
        self.commit("README.md", "a")
        self.base = self.rev()
        self.run_git("update-ref", "refs/remotes/origin/main", self.base)
        self.log = os.path.join(self.repo, "gradle.log")

    def stub(self, rel: str, body: str) -> None:
        path = os.path.join(self.repo, rel)
        with open(path, "w") as f:
            f.write("#!/usr/bin/env bash\n" + body + "\n")
        os.chmod(path, os.stat(path).st_mode | stat.S_IXUSR)

    def hook_test(self, passes: bool) -> None:
        with open(os.path.join(self.repo, "scripts", "hooks", "test_stub.py"), "w") as f:
            f.write(f"import unittest\n\nclass T(unittest.TestCase):\n    def test_x(self):\n        self.assertTrue({passes})\n")

    def doc_checks(self, passes: bool) -> None:
        with open(os.path.join(self.repo, "scripts", "test_process_docs.py"), "w") as f:
            f.write(f"import sys\nprint('doc checks ran')\nsys.exit({0 if passes else 1})\n")

    def run_git(self, *a: str) -> str:
        return subprocess.run(["git", *a], cwd=self.repo, capture_output=True, text=True, check=True).stdout.strip()

    def rev(self) -> str:
        return self.run_git("rev-parse", "HEAD")

    def commit(self, path: str, content: str) -> None:
        full = os.path.join(self.repo, path)
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "w") as f:
            f.write(content)
        self.run_git("add", "-A")
        self.run_git("commit", "-q", "-m", "c")

    def push(self, stdin: str | None = None, **env: str) -> tuple[int, str]:
        stdin = f"refs/heads/b {self.rev()} refs/heads/b {self.base}\n" if stdin is None else stdin
        e = dict(os.environ, STUB_LOG=self.log, **env)
        r = subprocess.run(["bash", os.path.join(self.repo, ".githooks", "pre-push")], input=stdin, cwd=self.repo, env=e, capture_output=True, text=True)
        return r.returncode, r.stdout + r.stderr

    def gradle_called(self) -> bool:
        return os.path.exists(self.log)

    def foreign_commit(self, author: str, committer: str = "noreply@github.com") -> None:
        with open(os.path.join(self.repo, "f.txt"), "w") as f:
            f.write(author)
        self.run_git("add", "-A")
        subprocess.run(
            ["git", "commit", "-q", "-m", "their edit"],
            cwd=self.repo,
            check=True,
            env=dict(os.environ, GIT_AUTHOR_NAME="a", GIT_AUTHOR_EMAIL=author, GIT_COMMITTER_NAME="c", GIT_COMMITTER_EMAIL=committer),
        )

    def test_push_prints_the_counted_size(self) -> None:
        self.commit("docs/a.md", "x\ny\n")
        rc, out = self.push()
        self.assertEqual(rc, 0, out)
        self.assertRegex(out, r"pre-push: .*2 counted lines")

    def test_foreign_commit_refuses_the_push_before_guards_and_gradle(self) -> None:
        self.foreign_commit("friend@example.com")
        rc, out = self.push()
        self.assertNotEqual(rc, 0)
        self.assertIn("friend@example.com", out)
        self.assertFalse(self.gradle_called())

    def test_the_pushed_branch_is_judged_not_the_checked_out_one(self) -> None:  # R1-01 of #974
        self.run_git("checkout", "-q", "-b", "a")
        self.foreign_commit("friend@example.com")
        bad = self.rev()
        self.run_git("checkout", "-q", "-b", "c", "main")
        clean = self.rev()
        self.assertEqual(clean, self.base)
        self.commit("docs/ok.md", "x")
        clean = self.rev()
        rc, out = self.push(stdin=f"refs/heads/a {bad} refs/heads/a {ZERO}\n")  # HEAD (c) is clean, the pushed a is not
        self.assertNotEqual(rc, 0, out)
        self.assertIn("friend@example.com", out)
        self.run_git("checkout", "-q", "a")  # HEAD carries the foreign commit, the pushed c does not
        rc, out = self.push(stdin=f"refs/heads/c {clean} refs/heads/c {ZERO}\n")
        self.assertEqual(rc, 0, out)

    def test_unreadable_stdin_still_judges_head(self) -> None:  # R2-01 of #974: the fallback is fail-closed, only a delete is skipped
        self.foreign_commit("friend@example.com")
        for stdin in ("", "nonsense\n"):
            with self.subTest(stdin=stdin):
                rc, out = self.push(stdin=stdin)
                self.assertNotEqual(rc, 0, out)
                self.assertIn("friend@example.com", out)
                self.assertFalse(self.gradle_called())

    def test_a_delete_push_is_not_judged(self) -> None:
        self.foreign_commit("friend@example.com")
        rc, out = self.push(stdin=f"(delete) {ZERO} refs/heads/b {self.base}\n")
        self.assertEqual(rc, 0, out)

    def test_owner_web_flow_commit_passes(self) -> None:
        self.foreign_commit("andersen.bjarke@gmail.com")
        self.assertEqual(self.push()[0], 0)

    def test_a_missing_origin_main_fails_closed(self) -> None:
        self.run_git("update-ref", "-d", "refs/remotes/origin/main")
        self.commit("docs/a.md", "x")
        rc, out = self.push()
        self.assertNotEqual(rc, 0)
        self.assertIn("origin/main", out)

    def test_docs_only_push_passes_without_gradle(self) -> None:
        self.commit("docs/a.md", "x")
        rc, out = self.push()
        self.assertEqual(rc, 0, out)
        self.assertFalse(self.gradle_called())
        self.assertIn("skipping Gradle", out)

    def test_android_push_runs_gradle_and_passes_its_exit_code_through(self) -> None:
        self.commit("app/src/main/A.kt", "x")
        self.assertEqual(self.push()[0], 0)
        self.assertTrue(self.gradle_called())
        os.remove(self.log)
        rc, _ = self.push(STUB_GRADLE="3")
        self.assertEqual(rc, 3)
        self.assertTrue(self.gradle_called())

    def test_failing_hook_tests_block_a_hook_change_push_and_skip_gradle(self) -> None:
        self.commit("scripts/hooks/note.md", "x")
        self.hook_test(passes=False)
        rc, _ = self.push()
        self.assertNotEqual(rc, 0)
        self.assertFalse(self.gradle_called())

    def test_a_skipped_hook_test_blocks_the_push_and_skips_gradle(self) -> None:
        """R12-04 (#28): the pre-push hook runs the skip gate, not a bare discover."""
        self.commit("scripts/hooks/note.md", "x")
        with open(os.path.join(self.repo, "scripts", "hooks", "test_stub.py"), "w") as f:
            f.write("import unittest as ut\n\nclass T(ut.TestCase):\n    @ut.sk" + "ip('later')\n    def test_x(self):\n        pass\n")
        rc, out = self.push()
        self.assertNotEqual(rc, 0, out)
        self.assertFalse(self.gradle_called())

    def test_failing_guards_block_before_anything_else(self) -> None:
        self.commit("docs/a.md", "x")
        rc, _ = self.push(STUB_GUARDS="1")
        self.assertEqual(rc, 1)
        self.assertFalse(self.gradle_called())

    def test_guards_get_pre_push_with_the_push_url_and_git_s_input(self) -> None:
        """M1-126: guards.sh --pre-push <url> reads the pushed refs to look up the golden-update label of the branch's PR."""
        self.stub("scripts/guards.sh", 'printf "%s\\n" "$@" > "$STUB_LOG.args"; cat > "$STUB_LOG.in"')
        self.commit("docs/a.md", "x")
        stdin = f"refs/heads/b {self.rev()} refs/heads/b {self.base}\n"
        r = subprocess.run(
            ["bash", os.path.join(self.repo, ".githooks", "pre-push"), "origin", "https://github.com/o/r.git"],
            input=stdin,
            cwd=self.repo,
            env=dict(os.environ, STUB_LOG=self.log),
            capture_output=True,
            text=True,
        )
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        with open(self.log + ".args") as f:
            self.assertEqual(f.read(), "--pre-push\nhttps://github.com/o/r.git\n")
        with open(self.log + ".in") as f:
            self.assertEqual(f.read(), stdin)

    def test_garbage_stdin_builds(self) -> None:
        self.commit("docs/a.md", "x")
        self.assertEqual(self.push(stdin="nonsense\n")[0], 0)
        self.assertTrue(self.gradle_called())

    def test_missing_scope_script_builds(self) -> None:
        self.commit("docs/a.md", "x")
        os.remove(os.path.join(self.repo, "scripts", "hooks", "prepush_scope.py"))
        self.assertEqual(self.push()[0], 0)
        self.assertTrue(self.gradle_called())

    def test_hook_does_not_leak_git_dir_into_what_it_runs(self) -> None:
        """R11-51: git exports GIT_DIR when pushing from a linked worktree; the guards and tests the hook runs must not inherit it."""
        sentinel = tempfile.mkdtemp()
        subprocess.run(["git", "init", "-q", sentinel], check=True)
        # The runner starts the tests in an empty cwd (R2-01), so the probe names its own throwaway repo as cwd: without a leaked
        # GIT_DIR it writes there, with one it writes to the sentinel.
        probe = (
            "import os, subprocess, unittest\n\nclass T(unittest.TestCase):\n    def test_x(self):\n"
            "        subprocess.run(['git', 'config', 'leak.probe', '1'], check=True, cwd=os.path.dirname(os.path.abspath(__file__)))\n"
        )
        with open(os.path.join(self.repo, "scripts", "hooks", "test_stub.py"), "w") as f:
            f.write(probe)
        self.commit(".githooks/note.md", "x")
        rc, out = self.push(GIT_DIR=os.path.join(sentinel, ".git"))
        self.assertEqual(rc, 0, out)
        self.assertIn("shards", out)  # the probe ran
        sentinel_cfg = subprocess.run(["git", "config", "--local", "--list"], cwd=sentinel, capture_output=True, text=True).stdout
        self.assertNotIn("leak.probe", sentinel_cfg)

    def test_new_branch_builds(self) -> None:  # a missing origin/main no longer reaches the scope: the hook refuses first (M1-237)
        self.commit("app/src/main/A.kt", "x")
        self.assertEqual(self.push(stdin=f"refs/heads/b {self.rev()} refs/heads/b {ZERO}\n")[0], 0)
        self.assertTrue(self.gradle_called())

    def hook_tests_ran(self, out: str) -> bool:
        return "hook tests: ran" in out

    def test_app_only_push_skips_the_hook_tests_but_not_guards_or_gradle(self) -> None:
        self.commit("app/src/main/A.kt", "x")
        self.commit("docs/product/a.md", "x")
        self.hook_test(passes=False)
        rc, out = self.push()
        self.assertEqual(rc, 0, out)
        self.assertFalse(self.hook_tests_ran(out), out)
        self.assertIn("skipping the hook tests", out)
        self.assertTrue(self.gradle_called())
        self.assertEqual(self.push(STUB_GUARDS="1")[0], 1)  # guards.sh still runs on every push

    def test_a_failing_document_check_refuses_every_push(self) -> None:  # M2-207: it runs also when the hook tests are skipped
        self.commit("app/src/main/A.kt", "x")
        self.doc_checks(passes=False)
        rc, out = self.push()
        self.assertNotEqual(rc, 0, out)
        self.assertIn("doc checks ran", out)
        self.assertFalse(self.gradle_called())

    def test_docs_only_push_with_a_failing_hook_test_passes(self) -> None:
        self.commit("docs/product/a.md", "x")
        self.hook_test(passes=False)
        rc, out = self.push()
        self.assertEqual(rc, 0, out)
        self.assertFalse(self.gradle_called())

    def test_hook_inputs_run_the_hook_tests_in_four_jobs(self) -> None:
        for i in range(2, 6):  # five units, so the shard count shows the job count
            with open(os.path.join(self.repo, "scripts", "hooks", f"test_stub{i}.py"), "w") as f:
                f.write("import unittest\n\nclass T(unittest.TestCase):\n    def test_y(self):\n        pass\n")
        for path in ("scripts/hooks/x.py", "scripts/verify.sh", ".githooks/pre-commit", ".claude/settings.json", "agents/roles.yaml"):
            with self.subTest(path):  # .githooks/pre-push and scripts/guards.sh are the hook and stub under test, so not rewritten here
                self.base = self.rev()
                self.commit(path, "#" + path)
                rc, out = self.push()
                self.assertEqual(rc, 0, out)
                self.assertIn("hook tests: ran 5 tests in 4 shards", out)  # serial mode prints no shard line

    # trace: M2-207.1
    def test_a_push_of_only_the_shared_documents_skips_the_hook_tests(self) -> None:
        for path in ("docs/tasks.toml", "docs/PLAN.md", "docs/ORCHESTRATION.md"):
            self.commit(path, "x")
        self.hook_test(passes=False)
        rc, out = self.push()
        self.assertEqual(rc, 0, out)
        self.assertIn("hook-tests=skip", out)

    def test_a_deleted_hook_file_runs_the_hook_tests(self) -> None:
        self.commit("scripts/hooks/old_helper.py", "x")
        self.base = self.rev()
        self.run_git("rm", "-q", "scripts/hooks/old_helper.py")
        self.run_git("commit", "-q", "-m", "rm")
        self.hook_test(passes=False)
        self.assertNotEqual(self.push()[0], 0)

    def test_unknown_or_empty_ranges_run_the_hook_tests(self) -> None:
        self.commit("app/src/main/A.kt", "x")
        self.hook_test(passes=False)
        for stdin in (
            "nonsense\n",
            "",
            f"refs/heads/b {self.rev()} refs/heads/b {'1' * 40}\n",
            f"refs/heads/b {self.rev()} refs/heads/b {self.rev()}\n",
        ):
            with self.subTest(stdin):
                rc, out = self.push(stdin=stdin)
                self.assertNotEqual(rc, 0, out)
                self.assertTrue(self.hook_tests_ran(out), out)

    def test_missing_scope_script_runs_the_hook_tests(self) -> None:
        self.commit("app/src/main/A.kt", "x")
        self.hook_test(passes=False)
        os.remove(os.path.join(self.repo, "scripts", "hooks", "prepush_scope.py"))
        self.assertNotEqual(self.push()[0], 0)


if __name__ == "__main__":
    unittest.main()
