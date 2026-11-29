"""Tests for scripts/failing_tests.py and its wiring in ci.yml and verify.sh (M1-137, see #436).
Run: python3 -I scripts/test_failing_tests.py"""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "failing_tests.py"

PASS = '<testcase name="ok" classname="a.b.GoodTest" time="0.1"/>'
FAIL = '<testcase name="breaks" classname="a.b.BadTest" time="0.1"><failure message="boom" type="AssertionError">trace</failure></testcase>'
ERROR = '<testcase name="crashes" classname="a.b.BadTest" time="0.1"><error message="npe" type="NPE">trace</error></testcase>'
SKIP = '<testcase name="later" classname="a.b.SkipTest" time="0"><skipped/></testcase>'


def suite(*cases):
    return f'<?xml version="1.0"?><testsuite name="s" tests="{len(cases)}">{"".join(cases)}</testsuite>'


class Cli(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)

    def xml(self, rel, *cases):
        path = self.dir / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(suite(*cases))

    def run_cli(self, *args):
        return subprocess.run([sys.executable, "-I", str(SCRIPT), *args], capture_output=True, text=True)


class Names(Cli):
    def test_failure_is_named_by_class_and_method(self):
        self.xml("TEST-a.b.BadTest.xml", PASS, FAIL)
        r = self.run_cli(str(self.dir))
        self.assertEqual(r.returncode, 0)
        self.assertIn("a.b.BadTest.breaks", r.stdout)
        self.assertNotIn("a.b.GoodTest", r.stdout)

    def test_error_counts_as_failing(self):
        self.xml("TEST-a.b.BadTest.xml", ERROR)
        self.assertIn("a.b.BadTest.crashes", self.run_cli(str(self.dir)).stdout)

    def test_every_failing_test_in_every_file_is_named(self):
        self.xml("one/TEST-a.b.BadTest.xml", FAIL, ERROR)
        self.xml("two/deep/TEST-a.b.OtherTest.xml", FAIL.replace("a.b.BadTest", "a.b.OtherTest"))
        out = self.run_cli(str(self.dir)).stdout
        for name in ("a.b.BadTest.breaks", "a.b.BadTest.crashes", "a.b.OtherTest.breaks"):
            self.assertIn(name, out)

    def test_same_test_in_two_result_files_is_named_once(self):
        self.xml("debug/TEST-a.b.BadTest.xml", FAIL)
        self.xml("release/TEST-a.b.BadTest.xml", FAIL)
        self.assertEqual(self.run_cli(str(self.dir)).stdout.count("a.b.BadTest.breaks"), 1)

    def test_parameterized_name_is_kept_whole(self):
        self.xml("TEST-a.b.BadTest.xml", FAIL.replace('"breaks"', '"adds[3 + 4]"'))
        self.assertIn("a.b.BadTest.adds[3 + 4]", self.run_cli(str(self.dir)).stdout)

    def test_several_directories_are_all_read(self):
        other = self.dir / "other"
        self.xml("TEST-a.b.BadTest.xml", FAIL)
        other.mkdir()
        (other / "TEST-a.b.BadTest.xml").write_text(suite(ERROR))
        out = self.run_cli(str(self.dir / "TEST-a.b.BadTest.xml"), str(other)).stdout
        self.assertIn("a.b.BadTest.breaks", out)
        self.assertIn("a.b.BadTest.crashes", out)


class Quiet(Cli):
    def test_passing_and_skipped_tests_print_nothing(self):
        self.xml("TEST-a.b.GoodTest.xml", PASS, SKIP)
        r = self.run_cli(str(self.dir))
        self.assertEqual((r.returncode, r.stdout, r.stderr), (0, "", ""))

    def test_missing_directory_prints_nothing(self):
        r = self.run_cli(str(self.dir / "nope"))
        self.assertEqual((r.returncode, r.stdout, r.stderr), (0, "", ""))

    def test_no_arguments_is_a_usage_error(self):
        self.assertEqual(self.run_cli().returncode, 2)

    def test_unparseable_xml_is_named_and_the_other_files_are_still_read(self):
        (self.dir / "TEST-a.b.Torn.xml").write_text("<testsuite><testcase")
        self.xml("TEST-a.b.BadTest.xml", FAIL)
        r = self.run_cli(str(self.dir))
        self.assertEqual(r.returncode, 0)
        self.assertIn("TEST-a.b.Torn.xml", r.stdout)
        self.assertIn("a.b.BadTest.breaks", r.stdout)


class Summary(Cli):
    def test_names_are_appended_to_the_summary_file(self):
        self.xml("TEST-a.b.BadTest.xml", FAIL)
        summary = self.dir / "summary.md"
        summary.write_text("earlier\n")
        self.run_cli("--summary", str(summary), str(self.dir))
        text = summary.read_text()
        self.assertTrue(text.startswith("earlier\n"))
        self.assertIn("a.b.BadTest.breaks", text)

    def test_passing_run_leaves_the_summary_untouched(self):
        self.xml("TEST-a.b.GoodTest.xml", PASS)
        summary = self.dir / "summary.md"
        self.run_cli("--summary", str(summary), str(self.dir))
        self.assertFalse(summary.exists())


class Wiring(unittest.TestCase):
    """The unit and screenshots jobs name their failing tests, screenshots also keeps the JUnit XML; the tasks job and verify.sh run these tests."""

    @classmethod
    def setUpClass(cls):
        cls.jobs = yaml.safe_load((ROOT / ".github/workflows/ci.yml").read_text())["jobs"]

    def steps(self, job):
        return self.jobs[job]["steps"]

    def test_unit_job_names_failing_tests_inside_the_gradle_step_without_an_if(self):
        # scripts/test_ci_scope.py forbids any `if:` on unit steps (a skipped step must not hide a failure), so the names come from the step itself.
        steps = [s for s in self.steps("unit") if "testDebugUnitTest" in s.get("run", "")]
        self.assertEqual(len(steps), 1)
        run = steps[0]["run"]
        self.assertNotIn("if", steps[0])
        self.assertRegex(run, r"\|\| \{ python3 -I scripts/failing_tests\.py --summary \"\$GITHUB_STEP_SUMMARY\" [^;]*build/test-results[^;]*; exit 1; \}")
        self.assertEqual(sum("failing_tests.py" in s.get("run", "") for s in self.steps("unit")), 1)

    def test_screenshots_job_names_failing_tests_and_uploads_the_junit_xml_only_on_failure(self):
        named = [s for s in self.steps("screenshots") if "scripts/failing_tests.py" in s.get("run", "")]
        self.assertEqual(len(named), 1)
        self.assertEqual(named[0].get("if"), "failure()")
        self.assertIn("GITHUB_STEP_SUMMARY", named[0]["run"])
        self.assertIn("build/test-results", named[0]["run"])
        ups = [s for s in self.steps("screenshots") if str(s.get("uses", "")).startswith("actions/upload-artifact@") and "junit" in s["with"]["name"]]
        self.assertEqual(len(ups), 1)
        self.assertEqual(ups[0].get("if"), "failure()")
        self.assertIn("build/test-results", ups[0]["with"]["path"])
        self.assertEqual(ups[0]["with"].get("if-no-files-found"), "ignore")

    def test_tasks_job_and_verify_run_these_tests(self):
        cmd = "python3 -I scripts/test_failing_tests.py"
        self.assertTrue(any(s.get("run") == cmd for s in self.steps("tasks")))
        self.assertRegex((ROOT / "scripts/verify.sh").read_text(), r"(?m)^step \S+ python3 -I scripts/test_failing_tests\.py$")


if __name__ == "__main__":
    unittest.main()
