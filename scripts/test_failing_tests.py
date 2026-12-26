"""Tests for scripts/failing_tests.py and its wiring in ci.yml and verify.sh (M1-137, see #436).
Run: python3 -I scripts/test_failing_tests.py"""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any, cast

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "failing_tests.py"

PASS = '<testcase name="ok" classname="a.b.GoodTest" time="0.1"/>'
FAIL = '<testcase name="breaks" classname="a.b.BadTest" time="0.1"><failure message="boom" type="AssertionError">trace</failure></testcase>'
ERROR = '<testcase name="crashes" classname="a.b.BadTest" time="0.1"><error message="npe" type="NPE">trace</error></testcase>'
SKIP = '<testcase name="later" classname="a.b.SkipTest" time="0"><skipped/></testcase>'


def suite(*cases: str) -> str:
    return f'<?xml version="1.0"?><testsuite name="s" tests="{len(cases)}">{"".join(cases)}</testsuite>'


class Cli(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)

    def xml(self, rel: str, *cases: str) -> None:
        path = self.dir / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(suite(*cases))

    def run_cli(self, *args: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run([sys.executable, "-I", str(SCRIPT), *args], capture_output=True, text=True)


class Names(Cli):
    def test_failure_is_named_by_class_and_method(self) -> None:
        self.xml("TEST-a.b.BadTest.xml", PASS, FAIL)
        r = self.run_cli(str(self.dir))
        self.assertEqual(r.returncode, 0)
        self.assertIn("a.b.BadTest.breaks", r.stdout)
        self.assertNotIn("a.b.GoodTest", r.stdout)

    def test_error_counts_as_failing(self) -> None:
        self.xml("TEST-a.b.BadTest.xml", ERROR)
        self.assertIn("a.b.BadTest.crashes", self.run_cli(str(self.dir)).stdout)

    def test_every_failing_test_in_every_file_is_named(self) -> None:
        self.xml("one/TEST-a.b.BadTest.xml", FAIL, ERROR)
        self.xml("two/deep/TEST-a.b.OtherTest.xml", FAIL.replace("a.b.BadTest", "a.b.OtherTest"))
        out = self.run_cli(str(self.dir)).stdout
        for name in ("a.b.BadTest.breaks", "a.b.BadTest.crashes", "a.b.OtherTest.breaks"):
            self.assertIn(name, out)

    def test_same_test_in_two_result_files_is_named_once(self) -> None:
        self.xml("debug/TEST-a.b.BadTest.xml", FAIL)
        self.xml("release/TEST-a.b.BadTest.xml", FAIL)
        self.assertEqual(self.run_cli(str(self.dir)).stdout.count("a.b.BadTest.breaks"), 1)

    def test_parameterized_name_is_kept_whole(self) -> None:
        self.xml("TEST-a.b.BadTest.xml", FAIL.replace('"breaks"', '"adds[3 + 4]"'))
        self.assertIn("a.b.BadTest.adds[3 + 4]", self.run_cli(str(self.dir)).stdout)

    def test_several_directories_are_all_read(self) -> None:
        other = self.dir / "other"
        self.xml("TEST-a.b.BadTest.xml", FAIL)
        other.mkdir()
        (other / "TEST-a.b.BadTest.xml").write_text(suite(ERROR))
        out = self.run_cli(str(self.dir / "TEST-a.b.BadTest.xml"), str(other)).stdout
        self.assertIn("a.b.BadTest.breaks", out)
        self.assertIn("a.b.BadTest.crashes", out)


class AndroidTestResults(Cli):
    """M2-84: the AGP layout of the connected (instrumented) results, as the ui job reads it."""

    def test_failures_under_both_modules_outputs_are_named(self) -> None:
        self.xml("app/build/outputs/androidTest-results/connected/debug/TEST-Pixel-app.xml", FAIL)
        self.xml("core/data/build/outputs/androidTest-results/connected/debug/TEST-Pixel-data.xml", ERROR, PASS)
        out = self.run_cli(str(self.dir / "app/build/outputs"), str(self.dir / "core/data/build/outputs")).stdout
        self.assertIn("a.b.BadTest.breaks", out)
        self.assertIn("a.b.BadTest.crashes", out)

    def test_agp_failure_text_is_printed_since_it_has_no_message_attribute(self) -> None:
        """R1-01: AGP writes the assertion and trace as the <failure> element text, with no message attribute."""
        agp = (
            '<testcase name="breaks" classname="a.b.BadTest" time="0.1">'
            "<failure>java.lang.AssertionError: expected:&lt;1&gt; but was:&lt;2&gt;\n\tat a.b.BadTest.breaks(BadTest.kt:9)</failure></testcase>"
        )
        path = self.dir / "core/data/build/outputs/androidTest-results/connected/debug/TEST-Pixel-data.xml"
        path.parent.mkdir(parents=True)
        path.write_text(f'<?xml version="1.0"?><testsuites><testsuite name="s" tests="1">{agp}</testsuite></testsuites>')
        lines = self.run_cli(str(self.dir / "core/data/build/outputs")).stdout.splitlines()
        self.assertEqual(lines[0], "failing test: a.b.BadTest.breaks")
        self.assertEqual(lines[1], "    java.lang.AssertionError: expected:<1> but was:<2>")
        self.assertEqual(lines[2], "    \tat a.b.BadTest.breaks(BadTest.kt:9)")

    def agp_failure(self, trace: list[str]) -> list[str]:
        body = "\n".join(trace).replace("<", "&lt;")
        path = self.dir / "app/build/outputs/androidTest-results/connected/debug/TEST-Pixel-app.xml"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(
            f'<?xml version="1.0"?><testsuites><testsuite name="s" tests="1">'
            f'<testcase name="breaks" classname="a.b.BadTest" time="0.1"><failure>{body}</failure></testcase></testsuite></testsuites>'
        )
        return self.run_cli(str(self.dir / "app/build/outputs")).stdout.splitlines()

    def test_the_test_source_frame_is_printed_when_assert_frames_fill_the_first_lines(self) -> None:
        """R2-01: a bare assertFalse trace is 5 org.junit.Assert lines before the test's own frame."""
        asserts = [f"\tat org.junit.Assert.f{i}(Assert.java:{i})" for i in range(5)]
        lines = self.agp_failure(["java.lang.AssertionError", *asserts[:4], "\tat a.b.BadTest.breaks(BadTest.kt:9)", "\tat other.Runner.run(R.kt:1)"])
        self.assertEqual(lines[0], "failing test: a.b.BadTest.breaks")
        self.assertEqual(len(lines), 7)
        self.assertEqual(lines[-1], "    \tat a.b.BadTest.breaks(BadTest.kt:9)")

    def test_a_suspend_lambda_frame_of_the_test_class_is_its_own_frame(self) -> None:
        """R3-01: the real shape: the assertion is in a.b.BadTest$breaks$1.invokeSuspend, and a harness frame a.b.BadTest.fixture follows."""
        asserts = [f"\tat org.junit.Assert.f{i}(Assert.java:{i})" for i in range(4)]
        trace = ["java.lang.AssertionError", *asserts, "\tat a.b.BadTest$breaks$1.invokeSuspend(BadTest.kt:9)", "\tat kotlin.Cor.run(C.kt:1)"]
        lines = self.agp_failure([*trace, "\tat a.b.BadTest.fixture(BadTest.kt:3)"])
        self.assertEqual(lines[-1], "    \tat a.b.BadTest$breaks$1.invokeSuspend(BadTest.kt:9)")

    def test_a_frame_of_another_class_with_the_same_prefix_is_not_the_tests_own(self) -> None:
        asserts = [f"\tat org.junit.Assert.f{i}(Assert.java:{i})" for i in range(5)]
        lines = self.agp_failure(["java.lang.AssertionError", *asserts, "\tat a.b.BadTestHelper.x(H.kt:1)"])
        self.assertEqual(len(lines), 6)

    def test_the_test_frame_is_not_repeated_when_it_is_already_printed(self) -> None:
        lines = self.agp_failure(["java.lang.AssertionError", "\tat a.b.BadTest.breaks(BadTest.kt:9)", "\tat x.Y.z(Y.kt:1)"])
        self.assertEqual(len(lines), 4)

    def test_a_trace_without_a_test_frame_prints_only_the_first_lines(self) -> None:
        lines = self.agp_failure(["java.lang.AssertionError", *[f"\tat org.junit.Assert.f{i}(Assert.java:{i})" for i in range(9)]])
        self.assertEqual(len(lines), 6)

    def test_the_caused_by_lines_are_printed_when_the_first_lines_cut_them_off(self) -> None:
        """#1074: the Firestore panic's cause is a `Caused by:` line far below the first 5 lines."""
        frames = [f"\tat com.google.firebase.firestore.util.AsyncQueue.f{i}(AsyncQueue.java:{i})" for i in range(9)]
        trace = ["java.lang.RuntimeException: Internal error in Cloud Firestore (27.2.0).", *frames]
        trace += ["Caused by: java.lang.IllegalStateException: INTERNAL ASSERTION FAILED: x", *frames, "Caused by: java.io.IOException: root"]
        lines = self.agp_failure(trace)
        self.assertIn("    Caused by: java.lang.IllegalStateException: INTERNAL ASSERTION FAILED: x", lines)
        self.assertEqual(lines[-1], "    Caused by: java.io.IOException: root")

    def test_a_caused_by_line_already_printed_is_not_repeated(self) -> None:
        lines = self.agp_failure(["java.lang.RuntimeException: a", "Caused by: java.io.IOException: b", "\tat x.Y.z(Y.kt:1)"])
        self.assertEqual(lines.count("    Caused by: java.io.IOException: b"), 1)

    def test_at_most_four_caused_by_lines_are_added(self) -> None:
        trace = ["java.lang.RuntimeException: a", *[f"\tat x.Y.f{i}(Y.kt:{i})" for i in range(6)]]
        trace += [f"Caused by: java.io.IOException: c{i}" for i in range(9)]
        lines = self.agp_failure(trace)
        self.assertEqual(len([ln for ln in lines if "Caused by" in ln]), 4)

    def test_a_passing_connected_run_prints_nothing(self) -> None:
        self.xml("app/build/outputs/androidTest-results/connected/debug/TEST-Pixel-app.xml", PASS)
        self.assertEqual(self.run_cli(str(self.dir / "app/build/outputs")).stdout, "")


class Quiet(Cli):
    def test_passing_and_skipped_tests_print_nothing(self) -> None:
        self.xml("TEST-a.b.GoodTest.xml", PASS, SKIP)
        r = self.run_cli(str(self.dir))
        self.assertEqual((r.returncode, r.stdout, r.stderr), (0, "", ""))

    def test_missing_directory_prints_nothing(self) -> None:
        r = self.run_cli(str(self.dir / "nope"))
        self.assertEqual((r.returncode, r.stdout, r.stderr), (0, "", ""))

    def test_no_arguments_is_a_usage_error(self) -> None:
        self.assertEqual(self.run_cli().returncode, 2)

    def test_unparseable_xml_is_named_and_the_other_files_are_still_read(self) -> None:
        (self.dir / "TEST-a.b.Torn.xml").write_text("<testsuite><testcase")
        self.xml("TEST-a.b.BadTest.xml", FAIL)
        r = self.run_cli(str(self.dir))
        self.assertEqual(r.returncode, 0)
        self.assertIn("TEST-a.b.Torn.xml", r.stdout)
        self.assertIn("a.b.BadTest.breaks", r.stdout)


class Messages(Cli):
    """Issue 448: a red run must show the assertion text in the CI log, not only the test name."""

    def failure(self, message: str) -> str:
        return f'<testcase name="breaks" classname="a.b.BadTest" time="0.1"><failure message="{message}" type="AssertionError">trace</failure></testcase>'

    def test_message_is_printed_indented_under_the_test_name(self) -> None:
        self.xml("TEST-a.b.BadTest.xml", self.failure("the roof at (34.5, 32.5): sampled ARGB 0xFF0000FF"))
        lines = self.run_cli(str(self.dir)).stdout.splitlines()
        self.assertEqual(lines[0], "failing test: a.b.BadTest.breaks")
        self.assertEqual(lines[1], "    the roof at (34.5, 32.5): sampled ARGB 0xFF0000FF")

    def test_error_message_is_printed_too(self) -> None:
        self.xml("TEST-a.b.BadTest.xml", ERROR)
        self.assertIn("    npe", self.run_cli(str(self.dir)).stdout.splitlines())

    def test_only_the_first_five_lines_of_a_message_are_printed(self) -> None:
        self.xml("TEST-a.b.BadTest.xml", self.failure("&#10;".join(f"line{i}" for i in range(1, 9))))
        out = self.run_cli(str(self.dir)).stdout
        self.assertIn("line5", out)
        self.assertNotIn("line6", out)

    def test_a_long_line_is_cut(self) -> None:
        self.xml("TEST-a.b.BadTest.xml", self.failure("x" * 1000))
        longest = max(len(line) for line in self.run_cli(str(self.dir)).stdout.splitlines())
        self.assertLessEqual(longest, 304)

    def test_a_failure_without_a_message_or_text_prints_only_its_name(self) -> None:
        self.xml("TEST-a.b.BadTest.xml", FAIL.replace(' message="boom"', "").replace(">trace<", "><"))
        self.assertEqual(self.run_cli(str(self.dir)).stdout, "failing test: a.b.BadTest.breaks\n")


class Summary(Cli):
    def test_names_are_appended_to_the_summary_file(self) -> None:
        self.xml("TEST-a.b.BadTest.xml", FAIL)
        summary = self.dir / "summary.md"
        summary.write_text("earlier\n")
        self.run_cli("--summary", str(summary), str(self.dir))
        text = summary.read_text()
        self.assertTrue(text.startswith("earlier\n"))
        self.assertIn("a.b.BadTest.breaks", text)

    def test_passing_run_leaves_the_summary_untouched(self) -> None:
        self.xml("TEST-a.b.GoodTest.xml", PASS)
        summary = self.dir / "summary.md"
        self.run_cli("--summary", str(summary), str(self.dir))
        self.assertFalse(summary.exists())


class Wiring(unittest.TestCase):
    """The unit job names its failing tests (screenshots.sh does it for the screenshots job); the tasks job and verify.sh run these tests."""

    jobs: dict[str, Any]

    @classmethod
    def setUpClass(cls) -> None:
        cls.jobs = yaml_load.safe_load(ci_jobs.expand((ROOT / ".github/workflows/ci.yml").read_text()))["jobs"]

    def steps(self, job: str) -> list[dict[str, Any]]:
        return cast("list[dict[str, Any]]", self.jobs[job]["steps"])

    def test_unit_job_names_failing_tests_inside_the_gradle_step_without_an_if(self) -> None:
        # scripts/test_ci_scope.py forbids any `if:` on unit steps (a skipped step must not hide a failure), so the names come from the step itself.
        steps = [s for s in self.steps("unit") if "testDebugUnitTest" in s.get("run", "")]
        self.assertEqual(len(steps), 1)
        lines = steps[0]["run"].splitlines()
        self.assertNotIn("if", steps[0])
        # An ERR trap before the gradle line (bash -e): the failing gradle status is kept, and the gradle line stays a plain command line.
        self.assertRegex(lines[0], r"^trap 'python3 -I scripts/failing_tests\.py --summary \"\$GITHUB_STEP_SUMMARY\" [^;&|]*build/test-results[^;&|]*' ERR$")
        # M1-213.5: PIT has its own jobs, so the unit job's Gradle line ends by excluding it.
        self.assertTrue(lines[1].startswith("./gradlew ") and lines[1].endswith(":app:assembleDebugAndroidTest -x :core:domain:pitest"))
        self.assertEqual(len(lines), 2)
        self.assertEqual(sum("failing_tests.py" in s.get("run", "") for s in self.steps("unit")), 1)

    def test_tasks_job_and_verify_run_these_tests(self) -> None:
        cmd = "python3 -I scripts/test_failing_tests.py"
        self.assertTrue(any(s.get("run") == cmd for s in self.steps("tasks")))
        self.assertRegex((ROOT / "scripts/verify.sh").read_text(), r"(?m)^step \S+ python3 -I scripts/test_failing_tests\.py$")


if __name__ == "__main__":
    unittest.main()
