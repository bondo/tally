"""R12-04 (#28): the hook-test runner fails when any test is skipped, however the skip was spelled.
Run: python3 -I -m unittest discover -s scripts/hooks

Skips are detected from the run's result (skipped, expected failures, unexpected successes), not from the source text,
so aliased modules (`import unittest as ut`) and call forms are caught like the plain decorators.
Fixture sources are built by concatenation so the skipped-python-test guard does not flag this file.
"""

import os
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Callable

import gitenv  # noqa: F401  # justified: imported for its side effect, drops GIT_DIR and friends (see gitenv.py)

HERE = os.path.dirname(os.path.abspath(__file__))
RUNNER = os.path.join(HERE, "run_hook_tests.py")
SK = "sk" + "ip"
PASSING = "def test_ok(self):\n        self.assertTrue(True)\n"


def case(body: str, header: str = "import unittest\n") -> str:
    return header + "\nclass T(unittest.TestCase):\n    " + body


def run_tree(files: dict[str, str], jobs: int | None = None) -> tuple[int, str]:
    """Like run_runner, but `files` maps relative paths (sub/test_c.py ...) to sources; sub-directories get an __init__.py."""
    with tempfile.TemporaryDirectory(prefix="hook-runner-tree-") as d:
        for rel, src in files.items():
            full = os.path.join(d, rel)
            os.makedirs(os.path.dirname(full), exist_ok=True)
            if os.path.dirname(rel):
                open(os.path.join(os.path.dirname(full), "__init__.py"), "a", encoding="utf-8").close()
            with open(full, "w", encoding="utf-8") as f:
                f.write(src)
        extra = ["--jobs", str(jobs)] if jobs else []
        r = subprocess.run([sys.executable, "-I", RUNNER, *extra, d], capture_output=True, text=True, cwd=d)
        return r.returncode, r.stdout + r.stderr


def run_runner(*sources: str, jobs: int | None = None) -> tuple[int, str]:
    """Writes each source as scripts/hooks-style test_n.py in a temp dir, runs the runner on it, returns (rc, output)."""
    with tempfile.TemporaryDirectory(prefix="hook-runner-test-") as d:
        for i, src in enumerate(sources):
            with open(os.path.join(d, f"test_n{i}.py"), "w", encoding="utf-8") as f:
                f.write(src)
        extra = ["--jobs", str(jobs)] if jobs else []
        r = subprocess.run([sys.executable, "-I", RUNNER, *extra, d], capture_output=True, text=True, cwd=d)
        return r.returncode, r.stdout + r.stderr


class RunnerFailsOnSkips(unittest.TestCase):
    def assertSkipFails(self, src: str, form: str) -> None:
        rc, out = run_runner(src)
        self.assertNotEqual(rc, 0, f"{form}: {out}")
        self.assertIn("skipped", out, form)

    def test_plain_decorator_fails(self) -> None:
        self.assertSkipFails(case(f"@unittest.{SK}('x')\n    " + PASSING), "plain")

    def test_aliased_module_decorator_fails(self) -> None:
        """The case from #28: import unittest as ut + @ut.skip."""
        self.assertSkipFails(case(f"@ut.{SK}('x')\n    " + PASSING, header="import unittest as ut\nimport unittest\n"), "aliased module")

    def test_call_form_decorator_fails(self) -> None:
        self.assertSkipFails(case(f"test_a = unittest.{SK}('x')(lambda self: None)\n"), "call form")

    def test_imported_name_under_another_name_fails(self) -> None:
        self.assertSkipFails(case("@s\n    " + PASSING, header=f"import unittest\nfrom unittest import {SK} as s\n"), "from-import alias")

    def test_runtime_skip_fails(self) -> None:
        self.assertSkipFails(case(f"def test_a(self):\n        self.{SK}Test('x')\n"), "runtime skip call")

    def test_conditional_skip_that_triggers_fails(self) -> None:
        self.assertSkipFails(case(f"@unittest.{SK}If(True, 'x')\n    " + PASSING), "conditional skip")

    def test_skip_in_one_of_two_files_fails(self) -> None:
        rc, out = run_runner(case(PASSING), case(f"@unittest.{SK}('x')\n    " + PASSING))
        self.assertNotEqual(rc, 0, out)

    def test_expected_failure_fails(self) -> None:
        rc, out = run_runner(case("@unittest.expected" + "Failure\n    def test_a(self):\n        self.fail('x')\n"))
        self.assertNotEqual(rc, 0, out)
        self.assertIn("expected failure", out)

    def test_unexpected_success_fails(self) -> None:
        rc, out = run_runner(case("@unittest.expected" + "Failure\n    " + PASSING))
        self.assertNotEqual(rc, 0, out)


class RunnerStaysPlainOtherwise(unittest.TestCase):
    def test_passing_suite_exits_zero(self) -> None:
        rc, out = run_runner(case(PASSING), case(PASSING))
        self.assertEqual(rc, 0, out)
        self.assertIn("OK", out)

    def test_failing_test_exits_nonzero(self) -> None:
        rc, out = run_runner(case("def test_a(self):\n        self.fail('x')\n"))
        self.assertNotEqual(rc, 0, out)

    def test_import_error_exits_nonzero(self) -> None:
        rc, out = run_runner("import no_such_module_for_runner_test\n")
        self.assertNotEqual(rc, 0, out)

    def test_zero_tests_found_exits_nonzero(self) -> None:
        rc, out = run_runner()
        self.assertNotEqual(rc, 0, out)
        self.assertIn("no tests", out)

    def test_a_mention_of_skip_in_prose_is_not_a_skip(self) -> None:
        rc, out = run_runner(case(PASSING) + f"\n# tests are never {SK}ped here\n")
        self.assertEqual(rc, 0, out)

    def test_the_real_hook_suite_discovery_defaults_to_the_script_directory(self) -> None:
        self.assertTrue(os.path.isfile(RUNNER))


FAILING = case("def test_a(self):\n        self.fail('x')\n")
SKIPPING = case(f"@unittest.{SK}('x')\n    " + PASSING)
XFAIL = case("@unittest.expected" + "Failure\n    def test_a(self):\n        self.fail('x')\n")


class ParallelRunnerKeepsEveryGate(unittest.TestCase):
    """--jobs N runs the test files in child processes (issue 229). It fails for everything the serial run fails for, and
    (R1-01, PR 232 round 1) collects what serial discovery collects: test*.py files and sub-packages."""

    def test_passing_trees_run_every_test_once_in_every_mode(self) -> None:
        files = {"test_a.py": case(PASSING), "testb.py": case(PASSING), "sub/test_c.py": case(PASSING), "sub/testd.py": case(PASSING)}
        for jobs in (None, 2, 4, 8):
            rc, out = run_tree(files, jobs=jobs)
            self.assertEqual(rc, 0, out)
        self.assertIn("hook tests: ran 4 tests in 2 shards", run_tree(files, jobs=2)[1])
        self.assertIn("ran 5 tests in 3 shards", run_runner(*[case(PASSING)] * 5, jobs=3)[1])

    def test_every_failure_form_fails_serial_and_parallel(self) -> None:
        ok = {"test_a.py": case(PASSING)}
        bad = {
            "skip": {"test_b.py": SKIPPING},
            "expected failure": {"test_b.py": XFAIL},
            "failing test": {"test_b.py": FAILING},
            "import error": {"test_b.py": "import no_such_module_for_runner_test\n"},
            "crash": {"test_b.py": "import os\nos._exit(3)\n"},
            "file named testb.py (no underscore)": {"testb.py": FAILING},
            "test in a sub-package": {"sub/test_c.py": FAILING},
            "test*.py in a sub-package": {"sub/testd.py": FAILING},
            "skip in a sub-package": {"sub/test_c.py": SKIPPING},
        }
        for what, extra in bad.items():
            files = {**ok, **extra}
            if what != "crash":  # a crash of the whole process is not a serial-mode form
                self.assertNotEqual(run_tree(files)[0], 0, f"serial: {what}")
            rc, out = run_tree(files, jobs=2)
            self.assertNotEqual(rc, 0, f"parallel: {what}: {out}")

    def test_a_test_hidden_from_name_loading_is_caught_by_the_count_check(self) -> None:
        """R2-01: load_tests hides a failing test from loadTestsFromName but not from discovery; only the count check sees it."""
        hidden = FAILING + "\n\ndef load_tests(loader, tests, pattern):\n    return tests if pattern else unittest.TestSuite()\n"
        files = {"test_a.py": case(PASSING), "test_b.py": case(PASSING), "test_lt.py": hidden}
        self.assertNotEqual(run_tree(files)[0], 0)
        rc, out = run_tree(files, jobs=2)
        self.assertNotEqual(rc, 0, out)
        self.assertIn("serial discovery collects", out)

    def test_skip_is_reported_by_name(self) -> None:
        self.assertIn("skipped", run_runner(case(PASSING), SKIPPING, case(PASSING), jobs=3)[1])

    def test_zero_tests_found_fails(self) -> None:
        rc, out = run_runner(jobs=2)
        self.assertNotEqual(rc, 0, out)
        self.assertIn("no tests", out)

    def test_bad_job_counts_fail(self) -> None:
        for bad in ("0", "-1", "x"):
            r = subprocess.run([sys.executable, "-I", RUNNER, "--jobs", bad], capture_output=True, text=True)
            self.assertNotEqual(r.returncode, 0, bad)

    def test_count_check_and_units(self) -> None:
        import run_hook_tests

        with tempfile.TemporaryDirectory(prefix="hook-runner-units-") as d:
            for rel in ("test_a.py", "testb.py", "helper.py", "sub/__init__.py", "sub/test_c.py", "nopkg/test_d.py"):
                os.makedirs(os.path.dirname(os.path.join(d, rel)), exist_ok=True)
                with open(os.path.join(d, rel), "w", encoding="utf-8") as f:
                    f.write(case(PASSING) if rel.startswith("test") else "")
            self.assertEqual(run_hook_tests.units(d), ["sub", "test_a.py", "testb.py"])
            self.assertIsNone(run_hook_tests.count_problem(d, 2))  # test_a.py and testb.py; sub has no tests
            self.assertIn("2 test", run_hook_tests.count_problem(d, 3) or "")


class TestsRunOutsideTheRepo(unittest.TestCase):
    """R2-01 (PR 302): the tests run in an empty temporary cwd, so a relative path, os.getcwd() or git without cwd= cannot reach
    the repository the runner was started in (pre-push, verify.sh and CI all start it in the repo root)."""

    PROBE = case(
        "def test_cwd(self):\n        import os\n        self.assertFalse(os.path.exists('marker.txt'), os.getcwd())\n"
        "        self.assertFalse(os.path.exists(os.path.join(os.environ.get('PWD', ''), 'marker.txt')), 'PWD')\n"
    )  # R3-01

    def test_serial_and_sharded_runs_do_not_see_the_start_directory(self) -> None:
        for jobs in (None, 2):
            with self.subTest(jobs=jobs), tempfile.TemporaryDirectory(prefix="hook-runner-cwd-") as d:
                for rel, src in (("test_a.py", self.PROBE), ("test_b.py", case(PASSING)), ("marker.txt", "x")):
                    with open(os.path.join(d, rel), "w", encoding="utf-8") as f:
                        f.write(src)
                extra = ["--jobs", str(jobs)] if jobs else []
                # A shell `cd` (pre-push, verify.sh, CI) also sets PWD to the start directory.
                r = subprocess.run([sys.executable, "-I", RUNNER, *extra, d], capture_output=True, text=True, cwd=d, env=dict(os.environ, PWD=d))
                self.assertEqual(r.returncode, 0, r.stdout + r.stderr)

    def test_the_probe_fails_when_the_cwd_is_the_start_directory(self) -> None:
        """Negative case: plain unittest in the same tree keeps the start directory as cwd, and the probe sees the marker."""
        with tempfile.TemporaryDirectory(prefix="hook-runner-cwd-") as d:
            for rel, src in (("test_a.py", self.PROBE), ("marker.txt", "x")):
                with open(os.path.join(d, rel), "w", encoding="utf-8") as f:
                    f.write(src)
            r = subprocess.run([sys.executable, "-I", "-m", "unittest", "discover", "-s", d], capture_output=True, text=True, cwd=d)
            self.assertNotEqual(r.returncode, 0, r.stdout + r.stderr)


class Partition(unittest.TestCase):
    def test_every_file_lands_in_exactly_one_shard(self) -> None:
        import run_hook_tests

        files = [f"test_{i}.py" for i in range(10)] + ["test_gitenv_isolation.py", "test_guards_sh.py"]
        for n in (1, 2, 3, 4, 7, 20):
            shards = run_hook_tests.partition(files, n)
            flat = [f for shard in shards for f in shard]
            self.assertEqual(sorted(flat), sorted(files), n)
            self.assertTrue(all(shards), f"no empty shard for {n}")
            self.assertLessEqual(len(shards), n)

    def test_partition_takes_no_weights_from_its_caller(self) -> None:
        """M2-135.2: the hook suite is the one thing split, so WEIGHTS is the one table and a third argument is refused."""
        import run_hook_tests

        partition: Callable[..., object] = run_hook_tests.partition  # loosely typed: the wrong call is the test
        with self.assertRaises(TypeError):
            partition(["test_a.py"], 1, {})

    def test_count_problem_takes_no_expected_count_from_its_caller(self) -> None:
        """M2-135.2: the count is always what serial discovery collects, so a caller cannot give one."""
        import run_hook_tests

        count_problem: Callable[..., object] = run_hook_tests.count_problem  # loosely typed: the wrong call is the test
        with self.assertRaises(TypeError):
            count_problem("", 2, 2)

    def test_the_known_slow_files_do_not_share_a_shard(self) -> None:
        import run_hook_tests

        shards = run_hook_tests.partition(["test_a.py", "test_gitenv_isolation.py", "test_guards_cli_flags.py", "test_guards_sh.py"], 3)
        for shard in shards:
            self.assertLessEqual(sum(f in run_hook_tests.WEIGHTS for f in shard), 1, shards)

    def test_the_heavy_files_each_get_their_own_shard_at_eight_jobs(self) -> None:
        """Owner decision 7075952806 item 3 on #15: CI runs 8 shards; the slow files must not share one. There were four until
        M2-223 joined the two isolation files into one (7996694984 on #1088), so there are three."""
        import run_hook_tests

        heavy = sorted(run_hook_tests.WEIGHTS, key=lambda f: -run_hook_tests.WEIGHTS[f])[:3]
        shards = run_hook_tests.partition(run_hook_tests.units(HERE), 8)
        for f in heavy:
            self.assertEqual([s for s in shards if f in s], [[f]], shards)

    def test_every_weighted_name_is_a_unit_of_the_real_suite(self) -> None:
        """A renamed or deleted file left in WEIGHTS silently unbalances the shards."""
        import run_hook_tests

        self.assertEqual(run_hook_tests.stale_weights(HERE), [])
        with tempfile.TemporaryDirectory(prefix="hook-runner-weights-") as d:
            with open(os.path.join(d, "test_guards_sh.py"), "w", encoding="utf-8") as f:
                f.write(case(PASSING))
            self.assertEqual(run_hook_tests.stale_weights(d), sorted(set(run_hook_tests.WEIGHTS) - {"test_guards_sh.py"}))


if __name__ == "__main__":
    unittest.main()
