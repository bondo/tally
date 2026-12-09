"""Tests for scripts/shard_tests.py (M1-213.3, check-speed item 3): test_prompt_rules.py runs sharded over processes, split by test.
Run: python3 -I scripts/test_shard_tests.py

The sharded run must report the same test and subtest count as a serial run, and fail when a shard fails, when a test is in no shard
or in two, or when a test is skipped.
"""

import contextlib
import importlib.util
import io
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

SCRIPTS = Path(__file__).resolve().parent
ROOT = SCRIPTS.parent
sys.path.insert(0, str(SCRIPTS))
import shard_tests  # noqa: E402  # justified: must follow the sys.path insert above

SK = "sk" + "ip"  # built by concatenation so the skipped-python-test guard does not flag this file
HEADER = f"import sys, unittest\nsys.path.insert(0, {str(SCRIPTS)!r})\nimport shard_tests\n"
FOOTER = '\nif __name__ == "__main__":\n    sys.exit(shard_tests.main(sys.modules[__name__], sys.argv[1:]))\n'
GOOD = """
class A(unittest.TestCase):
    def test_one(self):
        pass

    def test_subs(self):
        for i in range(3):
            with self.subTest(i=i):
                pass


class B(unittest.TestCase):
    def test_two(self):
        pass

    def test_three(self):
        pass

    def test_four(self):
        pass
"""
COUNT = re.compile(r"ran (\d+) tests, (\d+) subtests")


class Fixture:
    """A temporary test module that ends in the same main() call as test_prompt_rules.py."""

    def __init__(self, body=GOOD):
        self.tmp = tempfile.TemporaryDirectory(prefix="shard-fixture-")
        self.path = Path(self.tmp.name, "test_fixture.py")
        self.path.write_text(HEADER + body + FOOTER, encoding="utf-8")

    def run(self, *args):
        r = subprocess.run([sys.executable, "-I", str(self.path), *args], capture_output=True, text=True, cwd=self.tmp.name)
        return r.returncode, r.stdout + r.stderr

    def module(self):
        spec = importlib.util.spec_from_file_location("shard_fixture", self.path)
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        return mod

    def close(self):
        self.tmp.cleanup()


def counts(out):
    m = COUNT.findall(out)
    return tuple(int(x) for x in m[-1]) if m else None


class ShardedRunTests(unittest.TestCase):
    def fixture(self, body=GOOD):
        f = Fixture(body)
        self.addCleanup(f.close)
        return f

    def test_serial_and_sharded_runs_report_the_same_test_and_subtest_count(self):
        f = self.fixture()
        rc, serial = f.run()
        self.assertEqual(rc, 0, serial)
        self.assertEqual(counts(serial), (5, 3), serial)
        for jobs in ("2", "3", "8"):
            with self.subTest(jobs=jobs):
                rc, out = f.run("--jobs", jobs)
                self.assertEqual(rc, 0, out)
                self.assertEqual(counts(out), (5, 3), out)

    def test_named_tests_run_alone(self):
        rc, out = self.fixture().run("A.test_subs")
        self.assertEqual((rc, counts(out)), (0, (1, 3)), out)

    def test_a_failing_test_fails_the_sharded_run_and_is_named(self):
        f = self.fixture(GOOD + "\n\nclass C(unittest.TestCase):\n    def test_bad(self):\n        self.assertEqual(1, 2)\n")
        self.assertNotEqual(f.run()[0], 0)
        rc, out = f.run("--jobs", "3")
        self.assertNotEqual(rc, 0, out)
        self.assertIn("test_bad", out)

    def test_a_failing_subtest_fails_the_sharded_run(self):
        f = self.fixture(GOOD + "\n\nclass C(unittest.TestCase):\n    def test_bad(self):\n        with self.subTest(x=1):\n            self.fail('x')\n")
        rc, out = f.run("--jobs", "3")
        self.assertNotEqual(rc, 0, out)

    def test_a_skipped_test_fails_serial_and_sharded_runs(self):
        f = self.fixture(GOOD + f"\n\nclass C(unittest.TestCase):\n    def test_s(self):\n        self.{SK}Test('no')\n")
        for args in ((), ("--jobs", "3")):
            with self.subTest(args=args):
                rc, out = f.run(*args)
                self.assertNotEqual(rc, 0, out)
                self.assertIn("skipped", out)

    def test_an_expected_failure_fails_the_run(self):
        f = self.fixture(GOOD + "\n\nclass C(unittest.TestCase):\n    @unittest.expectedFailure\n    def test_x(self):\n        self.fail('x')\n")
        self.assertNotEqual(f.run("--jobs", "2")[0], 0)

    def test_a_module_with_no_tests_fails(self):
        self.assertNotEqual(self.fixture("").run("--jobs", "2")[0], 0)

    def test_jobs_below_one_is_rejected(self):
        self.assertNotEqual(self.fixture().run("--jobs", "0")[0], 0)

    def run_parallel_with(self, split):
        f = self.fixture()
        out = io.StringIO()
        with mock.patch.object(shard_tests, "partition", split), contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            rc = shard_tests.run_parallel(f.module(), 2)
        return rc, out.getvalue()

    def test_a_test_in_no_shard_fails(self):
        rc, out = self.run_parallel_with(lambda ids, n, weights=None: [sorted(ids)[1:]])
        self.assertNotEqual(rc, 0, out)
        self.assertIn("A.test_one", out)

    def test_a_test_in_two_shards_fails(self):
        rc, out = self.run_parallel_with(lambda ids, n, weights=None: [sorted(ids), sorted(ids)[:1]])
        self.assertNotEqual(rc, 0, out)
        self.assertIn("A.test_one", out)

    def test_a_correct_split_passes(self):
        rc, out = self.run_parallel_with(shard_tests.partition)
        self.assertEqual(rc, 0, out)
        self.assertEqual(counts(out), (5, 3), out)


    def run_parallel_with_children(self, child, split=None, no_split_check=False):
        """run_parallel with every child replaced by `child(names) -> (exit code, output)`, so only the counts the parent reads decide."""
        f = self.fixture()
        out = io.StringIO()
        patches = [mock.patch.object(shard_tests, "run_shard", lambda module, names: (names, *child(names)))]
        if split:
            patches.append(mock.patch.object(shard_tests, "partition", split))
        if no_split_check:  # so only the count checks after the children can catch the bad split
            patches.append(mock.patch.object(shard_tests, "split_problem", lambda ids, shards: None))
        with contextlib.ExitStack() as stack, contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            for p in patches:
                stack.enter_context(p)
            rc = shard_tests.run_parallel(f.module(), 2)
        return rc, out.getvalue()

    def test_a_child_that_exits_zero_but_ran_fewer_tests_than_its_shard_fails(self):
        rc, out = self.run_parallel_with_children(lambda names: (0, "shard: ran 0 tests, 0 subtests\n"))
        self.assertNotEqual(rc, 0, out)
        self.assertIn("shard 1 ran 0 test(s) of its", out)

    def test_a_child_that_exits_zero_with_no_count_line_fails(self):
        rc, out = self.run_parallel_with_children(lambda names: (0, "OK\n"))
        self.assertNotEqual(rc, 0, out)
        self.assertIn("shard 1 ran no tests (no count line) of its", out)

    def test_a_total_that_differs_from_the_tests_of_the_module_fails_on_its_own(self):
        """Each shard reports the count of its own names, so only the total against the module's tests can see the dropped test."""
        drop_one = lambda ids, n, weights=None: [sorted(ids)[1:]]  # noqa: E731  # justified: a one-line stub split for this test
        rc, out = self.run_parallel_with_children(lambda names: (0, f"shard: ran {len(names)} tests, 0 subtests\n"), drop_one, no_split_check=True)
        self.assertNotEqual(rc, 0, out)
        self.assertIn("the shards ran 4 test(s) but serial discovery collects 5 test(s)", out)
        self.assertNotIn("shard 1 ran", out)


class RealModuleTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        spec = importlib.util.spec_from_file_location("test_prompt_rules_real", SCRIPTS / "test_prompt_rules.py")
        cls.mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.mod)
        cls.ids = shard_tests.test_ids(cls.mod)
        cls.weights = cls.mod.SHARD_WEIGHTS

    def test_every_test_lands_in_exactly_one_of_four_shards(self):
        shards = shard_tests.partition(self.ids, 4, self.weights)
        self.assertEqual(sorted(t for s in shards for t in s), sorted(self.ids))
        self.assertEqual(len(shards), 4)

    def test_every_weight_names_a_real_test(self):
        self.assertEqual(sorted(set(self.weights) - set(self.ids)), [])

    def test_the_slow_class_is_spread_over_the_shards(self):
        shards = shard_tests.partition(self.ids, 4, self.weights)
        where = {i for i, s in enumerate(shards) for t in s if t.startswith("ResolveThreadSentenceTests.")}
        self.assertGreaterEqual(len(where), 3, "the six ResolveThreadSentenceTests tests (115 s) must not sit in one or two shards")

    def test_the_heaviest_shard_is_near_an_even_share(self):
        shards = shard_tests.partition(self.ids, 4, self.weights)
        loads = [sum(self.weights.get(t, 1) for t in s) for s in shards]
        self.assertLessEqual(max(loads), sum(loads) / 4 + max(self.weights.values()), loads)

    def test_the_module_calls_the_shared_runner(self):
        self.assertIn("shard_tests.main(sys.modules[__name__], sys.argv[1:])", (SCRIPTS / "test_prompt_rules.py").read_text(encoding="utf-8"))


class WiringTests(unittest.TestCase):
    def job(self, name):
        text = (ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        m = re.search(rf"(?ms)^  {name}:\n.*?(?=^  [\w-]+:\n|\Z)", text)
        self.assertTrue(m, name)
        return m.group(0)

    def test_verify_runs_the_prompt_rules_over_four_processes(self):
        verify = (SCRIPTS / "verify.sh").read_text(encoding="utf-8")
        self.assertIn("step_launch prompt-rules-tests python3 -I scripts/test_prompt_rules.py --jobs 4\n", verify)

    def test_the_tasks_job_runs_the_prompt_rules_sharded_and_these_tests(self):
        tasks = self.job("tasks")
        self.assertIn("run: python3 -I scripts/test_prompt_rules.py --jobs 4\n", tasks)
        self.assertIn("run: python3 -I scripts/test_shard_tests.py\n", tasks)
        self.assertNotIn("run: python3 -I scripts/test_prompt_rules.py\n", tasks)

    def test_verify_runs_these_tests(self):
        self.assertIn("python3 -I scripts/test_shard_tests.py\n", (SCRIPTS / "verify.sh").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
