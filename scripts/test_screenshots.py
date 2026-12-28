"""Tests for scripts/screenshots.sh and the wiring of the screenshot gate (M1-03).

Run: python3 -I scripts/test_screenshots.py

screenshots.sh runs against a fake ./gradlew in a temporary tree, so no Gradle build is needed. The wiring check
(scripts/check_screenshots.py) runs against the real files and against mutated copies, which must each be reported.
"""

import contextlib
import io
import os
import shutil
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs_fixture as fixture  # noqa: E402  # justified: must follow the sys.path insert above
import check_screenshots as c  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
DIFF_DIR = Path("app/build/outputs/roborazzi")
FAKE_GRADLEW = """#!/usr/bin/env bash
printf '%s\\n' "$*" >> "$FAKE_LOG"
if [ -n "${FAKE_WRITE_DIFF:-}" ]; then
  mkdir -p app/build/outputs/roborazzi && : > app/build/outputs/roborazzi/new_compare.png
fi
exit "${FAKE_EXIT:-0}"
"""


class Script(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        (self.root / "scripts").mkdir()
        shutil.copy(ROOT / "scripts" / "screenshots.sh", self.root / "scripts" / "screenshots.sh")
        shutil.copy(ROOT / "scripts" / "failing_tests.py", self.root / "scripts" / "failing_tests.py")
        gradlew = self.root / "gradlew"
        gradlew.write_text(FAKE_GRADLEW)
        gradlew.chmod(gradlew.stat().st_mode | stat.S_IXUSR)
        self.log = self.root / "gradlew.log"

    def run_script(self, *args: str, **env: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [str(self.root / "scripts" / "screenshots.sh"), *args],
            capture_output=True,
            text=True,
            env={**os.environ, "FAKE_LOG": str(self.log), **env},
        )

    def gradle_calls(self) -> list[str]:
        return self.log.read_text().splitlines() if self.log.exists() else []

    def test_script_is_executable_in_the_repository(self) -> None:
        self.assertTrue(os.access(ROOT / "scripts" / "screenshots.sh", os.X_OK))

    # trace: M2-209
    def test_verify_compares_and_runs_only_the_screenshot_tests(self) -> None:
        # M2-209: verifyRoborazziDebug takes no test filter, so the test task itself runs, in verify mode.
        got = self.run_script("verify")
        self.assertEqual(got.returncode, 0, got.stderr)
        self.assertEqual(len(self.gradle_calls()), 1)
        for want in (":app:testDebugUnitTest", "-Proborazzi.test.verify=true", "--tests *ScreenshotTest", "--tests *.LauncherIconRenderTest"):
            self.assertIn(want, self.gradle_calls()[0])
        self.assertNotIn("record", self.gradle_calls()[0].lower())

    def test_record_runs_the_roborazzi_record_task(self) -> None:
        got = self.run_script("record")
        self.assertEqual(got.returncode, 0, got.stderr)
        self.assertEqual(len(self.gradle_calls()), 1)
        self.assertIn(":app:recordRoborazziDebug", self.gradle_calls()[0])

    def test_a_failing_verify_fails_the_script_and_says_where_the_diffs_are(self) -> None:
        got = self.run_script("verify", FAKE_EXIT="1")
        self.assertEqual(got.returncode, 1)
        self.assertIn(str(DIFF_DIR), got.stdout + got.stderr)

    def test_a_failing_verify_names_the_failing_test_and_a_passing_one_adds_no_noise(self) -> None:
        # M1-137, see #436: the ci.yml screenshots job may not gain steps (check_screenshots.py, check_ci_hardening.py), so the script names them.
        bad = '<testsuite><testcase classname="a.ShotTest" name="homeLight"><failure message="px"/></testcase></testsuite>'
        results = self.root / "app" / "build" / "test-results" / "testDebugUnitTest"
        results.mkdir(parents=True)
        (results / "TEST-a.ShotTest.xml").write_text(bad)
        failed = self.run_script("verify", FAKE_EXIT="1")
        self.assertIn("a.ShotTest.homeLight", failed.stdout + failed.stderr)
        self.assertEqual(self.run_script("verify").stdout, "")

    def test_a_failing_verify_writes_the_names_to_the_job_summary(self) -> None:
        bad = '<testsuite><testcase classname="a.ShotTest" name="homeDark"><error message="x"/></testcase></testsuite>'
        results = self.root / "app" / "build" / "test-results" / "testDebugUnitTest"
        results.mkdir(parents=True)
        (results / "TEST-a.ShotTest.xml").write_text(bad)
        summary = self.root / "summary.md"
        self.run_script("verify", FAKE_EXIT="1", GITHUB_STEP_SUMMARY=str(summary))
        self.assertIn("a.ShotTest.homeDark", summary.read_text())

    def test_a_failing_record_fails_the_script(self) -> None:
        self.assertEqual(self.run_script("record", FAKE_EXIT="1").returncode, 1)

    def test_no_argument_prints_usage_and_runs_no_build(self) -> None:
        got = self.run_script()
        self.assertEqual(got.returncode, 2)
        self.assertIn("Usage:", got.stdout + got.stderr)
        self.assertEqual(self.gradle_calls(), [])

    def test_unknown_mode_prints_usage_and_runs_no_build(self) -> None:
        for mode in ("bogus", "--help", "VERIFY", "verify extra"):
            with self.subTest(mode=mode):
                got = self.run_script(*mode.split())
                self.assertEqual(got.returncode, 2)
                self.assertEqual(self.gradle_calls(), [])

    def test_stale_diffs_are_removed_before_verify(self) -> None:
        stale = self.root / DIFF_DIR / "stale_compare.png"
        stale.parent.mkdir(parents=True)
        stale.write_bytes(b"old")
        self.assertEqual(self.run_script("verify").returncode, 0)
        self.assertFalse(stale.exists())

    def test_diffs_of_a_failing_verify_stay_for_the_ci_artifact(self) -> None:
        got = self.run_script("verify", FAKE_EXIT="1", FAKE_WRITE_DIFF="1")
        self.assertEqual(got.returncode, 1)
        self.assertTrue((self.root / DIFF_DIR / "new_compare.png").exists())


class Wiring(unittest.TestCase):
    """check_screenshots.py on the real repository, then on copies with one defect each."""

    FILES = ("scripts/verify.sh", ".github/workflows/ci.yml")

    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for name in self.FILES:
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)
        fixture.single(ROOT, self.root)

    def mutated(self, name: str, old: str, new: str, count: int = 1, last: bool = False) -> list[str]:
        """Replace `count` occurrences of old; with last=True the last one (the unit job's M1-164 report upload also has `if: failure()`)."""
        path = self.root / name
        text = path.read_text()
        self.assertIn(old, text, f"{name} no longer contains {old!r}: update the test")
        if last:
            head, _, tail = text.rpartition(old)
            path.write_text(head + new + tail)
        else:
            path.write_text(text.replace(old, new, count))
        return c.wiring_problems(self.root)

    def test_the_repository_wiring_is_complete(self) -> None:
        self.assertEqual(c.wiring_problems(ROOT), [])

    def test_the_screenshots_job_may_be_in_ci_slow_yml_and_never_in_both(self) -> None:  # trace: M2-206
        fixture.move(self.root, "screenshots")
        self.assertEqual(c.wiring_problems(self.root), [])
        got = self.mutated(fixture.SLOW, f"run: {c.GATE_CMD}", "run: true")
        self.assertEqual(got, [f"ci-slow.yml screenshots job has no step running: {c.GATE_CMD}"])
        fixture.copy_job(self.root, "screenshots")
        self.assertIn("job screenshots is in both ci.yml and ci-slow.yml: it must be in exactly one", c.wiring_problems(self.root))

    # M2-278: the gate step may skip on the documents-only answer, and on nothing else.
    def test_the_gate_may_skip_only_on_the_documents_answer(self) -> None:  # trace: M2-278
        ci = ".github/workflows/ci.yml"
        text = (self.root / ci).read_text()
        skip = f"        if: {c.SKIP_IF}\n"
        gate = "      - name: screenshots match the goldens exactly, light and dark, en and da (M1-03)\n"
        answer = c.SCOPE_STEP
        self.assertIn(gate + skip, text)
        self.assertIn(answer, text)
        self.assertEqual(c.wiring_problems(self.root), [])
        for what, old, new in (
            ("a missing answer would skip", gate + skip, gate + "        if: steps.scope.outputs.documents == 'run'\n"),
            ("another condition", gate + skip, gate + "        if: false\n"),
            ("a folded line adds to the condition", gate + skip, gate + skip + "          && false\n"),
            ("no answer step", answer, ""),
            ("another command", "ci_scope.py documents >>", "ci_scope.py emulator >>"),
            ("the answer may fail", answer, answer + "        continue-on-error: true\n"),
            ("the answer itself skips", answer, answer + "        if: false\n"),
            ("a second step takes the id", answer, answer + "      - id: scope\n        run: true\n"),
            ("no first parent", "          fetch-depth: 2\n", ""),
        ):
            with self.subTest(what):
                head, job, tail = text.partition("  screenshots:\n")
                self.assertIn(old, tail)
                (self.root / ci).write_text(head + job + tail.replace(old, new, 1))
                self.assertNotEqual(c.wiring_problems(self.root), [])

    def test_the_answer_must_come_before_the_gate(self) -> None:  # trace: M2-278
        ci = ".github/workflows/ci.yml"
        head, job, tail = (self.root / ci).read_text().partition("  screenshots:\n")
        self.assertIn(c.SCOPE_STEP, tail)
        upload = "      - name: screenshot diffs\n"
        tail = tail.replace(c.SCOPE_STEP, "", 1).replace(upload, c.SCOPE_STEP + upload, 1)
        (self.root / ci).write_text(head + job + tail)
        self.assertNotEqual(c.wiring_problems(self.root), [])

    def test_verify_sh_must_run_the_screenshot_gate(self) -> None:
        got = self.mutated("scripts/verify.sh", "step screenshots ./scripts/screenshots.sh verify\n", "")
        self.assertEqual(got, ["verify.sh has no active step: step screenshots ./scripts/screenshots.sh verify"])

    def test_a_commented_out_verify_step_does_not_count(self) -> None:
        got = self.mutated("scripts/verify.sh", "step screenshots ./scripts/screenshots.sh", "# step screenshots ./scripts/screenshots.sh")
        self.assertEqual(got, ["verify.sh has no active step: step screenshots ./scripts/screenshots.sh verify"])

    def test_verify_sh_must_run_the_wiring_tests(self) -> None:
        got = self.mutated("scripts/verify.sh", "step screenshots-tests python3 -I scripts/test_screenshots.py\n", "")
        self.assertEqual(got, ["verify.sh has no active step: step screenshots-tests python3 -I scripts/test_screenshots.py"])

    def test_ci_must_run_the_screenshot_gate_in_the_screenshots_job(self) -> None:
        got = self.mutated(".github/workflows/ci.yml", "run: ./scripts/screenshots.sh verify", "run: ./gradlew :app:testDebugUnitTest")
        self.assertEqual(got, ["ci.yml screenshots job has no step running: ./scripts/screenshots.sh verify"])

    def test_ci_must_upload_the_diffs(self) -> None:
        old = "if: failure()\n        uses: actions/upload-artifact@"
        got = self.mutated(".github/workflows/ci.yml", old, "if: failure()\n        uses: actions/cache@", last=True)
        self.assertEqual(got, ["ci.yml screenshots job has no actions/upload-artifact step"])

    def test_the_upload_must_run_when_the_gate_failed(self) -> None:
        got = self.mutated(".github/workflows/ci.yml", "if: failure()", "if: success()", last=True)
        self.assertEqual(got, ["ci.yml screenshot-diffs upload must have if: failure()"])

    def test_the_upload_must_come_after_the_gate(self) -> None:
        text = (self.root / ".github/workflows/ci.yml").read_text()
        step = text[text.index("      - name: screenshot diffs") :]
        step = step[: step.index("\n\n") if "\n\n" in step else len(step)]
        gate = "      - name: screenshots match the goldens"
        path = self.root / ".github/workflows/ci.yml"
        moved = text.replace(step + "\n", "", 1).replace(gate, step + "\n" + gate, 1)
        path.write_text(moved)
        self.assertEqual(c.wiring_problems(self.root), ["ci.yml screenshot-diffs upload must come after the screenshot gate step"])

    def test_the_upload_must_collect_the_roborazzi_output(self) -> None:
        got = self.mutated(".github/workflows/ci.yml", "path: app/build/outputs/roborazzi", "path: app/build/reports")
        self.assertEqual(got, ["ci.yml screenshot-diffs upload must have path: app/build/outputs/roborazzi"])

    def test_the_upload_action_must_be_pinned_to_a_commit(self) -> None:
        pinned = "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9"
        old = f"if: failure()\n        uses: {pinned}"
        got = self.mutated(".github/workflows/ci.yml", old, "if: failure()\n        uses: actions/upload-artifact@v7", last=True)
        self.assertEqual(got, ["ci.yml upload-artifact must be pinned to a 40-character commit SHA"])

    def test_the_gate_step_must_not_be_allowed_to_fail(self) -> None:
        gate = "run: ./scripts/screenshots.sh verify"
        got = self.mutated(".github/workflows/ci.yml", gate, f"continue-on-error: true\n        {gate}")
        self.assertEqual(got, ["ci.yml screenshot gate step has continue-on-error"])

    def test_the_gate_and_check_steps_must_not_be_skipped_by_an_if(self) -> None:
        for cmd in (c.GATE_CMD, c.TESTS_CMD, c.CHECK_CMD):
            for condition in ("if: false", "if: github.event_name == 'push'"):
                with self.subTest(cmd=cmd, condition=condition):
                    self.setUp()
                    got = self.mutated(".github/workflows/ci.yml", f"run: {cmd}", f"{condition}\n        run: {cmd}")
                    self.assertEqual(got, [f"ci.yml step running {cmd} has if:"])

    def test_a_folded_continuation_line_after_a_run_command_is_reported(self) -> None:
        # YAML folds a more-indented line into the run value, so `|| true` neuters the step without changing its first line.
        for cmd in (c.GATE_CMD, c.TESTS_CMD, c.CHECK_CMD):
            with self.subTest(cmd=cmd):
                self.setUp()
                got = self.mutated(".github/workflows/ci.yml", f"run: {cmd}\n", f"run: {cmd}\n          || true\n")
                self.assertEqual(got, [f"ci.yml step running {cmd} is followed by a more-indented line (a folded `|| true` or extra arguments)"])

    def test_verify_sh_must_run_the_wiring_check(self) -> None:
        got = self.mutated("scripts/verify.sh", "step screenshots-wiring python3 -I scripts/check_screenshots.py\n", "")
        self.assertEqual(got, ["verify.sh has no active step: step screenshots-wiring python3 -I scripts/check_screenshots.py"])

    def test_the_tasks_job_must_run_the_wiring_check(self) -> None:
        got = self.mutated(".github/workflows/ci.yml", "run: python3 -I scripts/check_screenshots.py", "run: true")
        self.assertEqual(got, ["ci.yml tasks job has no step running: python3 -I scripts/check_screenshots.py"])

    def test_the_wiring_tests_must_run_in_ci(self) -> None:
        got = self.mutated(".github/workflows/ci.yml", "run: python3 -I scripts/test_screenshots.py", "run: true")
        self.assertEqual(got, ["ci.yml tasks job has no step running: python3 -I scripts/test_screenshots.py"])


PNG = b"\x89PNG\r\n\x1a\n"


# trace: M2-209
class Selection(unittest.TestCase):
    """M2-209: every screenshot test is run by the screenshots job, every app test by the unit job (check_screenshots.selection_problems)."""

    TESTS = "app/src/test/kotlin/x"
    FILES = ("scripts/screenshots.sh", ".github/workflows/ci.yml", "app/build.gradle.kts", "build.gradle.kts")

    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for rel in self.FILES:
            (self.root / rel).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / rel, self.root / rel)
        self.source("HomeScreenshotTest", self.kotlin_class("HomeScreenshotTest"))

    def source(self, name: str, body: str, folder: str | None = None) -> None:
        path = self.root / (folder or self.TESTS) / f"{name}.kt"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f"package x\n\n{body}")

    @staticmethod
    def kotlin_class(name: str, body: str = 'compose.onRoot().captureGolden("A.png")') -> str:
        return f"class {name} {{\n    @Test\n    fun a() {{\n        {body}\n    }}\n}}\n"

    def edit(self, rel: str, old: str, new: str) -> None:
        path = self.root / rel
        text = path.read_text()
        self.assertIn(old, text)
        path.write_text(text.replace(old, new, 1))

    def problems(self) -> str:
        return "\n".join(c.selection_problems(self.root))

    HELPER = "app/src/test/kotlin/dk/bjarkebjarke/tally"

    def test_a_wrapper_in_the_capture_helper_is_reported(self) -> None:
        for extra in ("fun assertGolden(f: String) = captureGolden(f)\n", "fun Node.captureGoldenCase(f: String) = Unit\n", "object Shots\n"):
            with self.subTest(extra=extra):
                self.source("GoldenCapture", "fun goldenBitmap() = Unit\n\nfun captureGolden(f: String) = Unit\n" + extra, folder=self.HELPER)
                self.assertIn("GoldenCapture.kt", self.problems())

    def test_the_repository_capture_helper_is_fine(self) -> None:
        shutil.copytree(ROOT / self.HELPER, self.root / self.HELPER, ignore=lambda _, names: [n for n in names if n != "GoldenCapture.kt"])
        self.assertEqual(self.problems(), "")

    def test_a_capture_under_another_name_or_form_is_reported(self) -> None:
        for name, body in (
            ("AliasTest", "import x.captureGolden as shoot\n\n" + self.kotlin_class("AliasTest", 'shoot("B.png")')),
            ("ReferenceTest", self.kotlin_class("ReferenceTest", 'listOf("B.png").forEach(node::captureGolden)')),
            ("UrlTest", self.kotlin_class("UrlTest", 'open("https://x"); node.captureGolden("B.png")')),
        ):
            with self.subTest(name=name):
                self.source(name, body)
                self.assertIn(f"{name}.kt", self.problems())
                (self.root / self.TESTS / f"{name}.kt").unlink()

    def test_a_shared_class_or_interface_beside_a_screenshot_test_is_reported(self) -> None:
        for extra in ("internal class Shots {\n    fun shot() = Unit\n}\n", "interface Shots {\n    @Test\n    fun shot() = Unit\n}\n"):
            with self.subTest(extra=extra):
                self.source("SharingScreenshotTest", self.kotlin_class("SharingScreenshotTest") + extra)
                self.assertIn("SharingScreenshotTest.kt", self.problems())

    def test_a_private_helper_class_beside_a_screenshot_test_is_fine(self) -> None:
        self.source("OwnScreenshotTest", "private data class Case(val name: String)\n\n" + self.kotlin_class("OwnScreenshotTest"))
        self.assertEqual(self.problems(), "")

    def test_an_excluded_task_in_the_unit_job_is_reported(self) -> None:
        self.edit(".github/workflows/ci.yml", " -x :core:domain:pitest", " -x :core:domain:pitest --exclude-task testDebugUnitTest")
        self.assertIn("unit job", self.problems())

    def test_a_filter_in_the_convention_plugins_is_reported(self) -> None:
        for line in ('setExcludes(listOf("**/*ScreenshotTest*"))', 'filter.excludeTestsMatching("*ScreenshotTest")'):
            with self.subTest(line=line):
                self.source("Conventions", line, folder="build-logic/convention/src/main/kotlin")
                self.assertIn("build-logic", self.problems())

    def test_the_repository_selects_every_screenshot_test(self) -> None:
        self.assertEqual(c.selection_problems(ROOT), [])

    def test_matching_screenshot_tests_and_other_tests_are_fine(self) -> None:
        self.source("LauncherIconRenderTest", self.kotlin_class("LauncherIconRenderTest", 'bitmap.captureRoboImage("B.png")'))
        self.source("OtherTest", self.kotlin_class("OtherTest", "compose.onRoot().goldenBitmap()\n        captureFreshFrame()"))
        self.source("NoteTest", self.kotlin_class("NoteTest", '// captureGolden("C.png") is not a call here'))
        self.assertEqual(self.problems(), "")

    def test_a_screenshot_test_added_under_another_name_is_reported(self) -> None:
        for name, call in (
            ("BannerTest", 'compose.onRoot().captureGolden("B.png")'),
            ("BannerShotTest", 'bitmap.captureRoboImage("B.png")'),
            ("BannerScreenshotsTest", 'captureScreenRoboImage("B.png")'),
        ):
            with self.subTest(name=name):
                self.source(name, self.kotlin_class(name, call))
                self.assertIn(f"{name}.kt", self.problems())
                (self.root / self.TESTS / f"{name}.kt").unlink()

    def test_a_second_unselected_class_in_a_screenshot_file_is_reported(self) -> None:
        self.source("TwoScreenshotTest", self.kotlin_class("TwoScreenshotTest") + self.kotlin_class("StrayTest"))
        self.assertIn("StrayTest", self.problems())

    def test_a_capture_that_another_class_could_share_is_reported(self) -> None:
        capture = 'compose.onRoot().captureGolden("B.png")'
        for name, body in (
            ("Shots", f"internal fun shot() {{\n    {capture}\n}}\n"),
            ("BaseScreenshotTest", "abstract " + self.kotlin_class("BaseScreenshotTest")),
            ("OpenScreenshotTest", "open " + self.kotlin_class("OpenScreenshotTest")),
            ("HelperScreenshotTest", self.kotlin_class("HelperScreenshotTest") + f"fun shot() {{\n    {capture}\n}}\n"),
        ):
            with self.subTest(name=name):
                self.source(name, body)
                self.assertIn(f"{name}.kt", self.problems())
                (self.root / self.TESTS / f"{name}.kt").unlink()

    def test_a_shared_property_or_object_beside_a_screenshot_test_is_reported(self) -> None:
        capture = 'node.captureGolden("B.png")'
        for extra in (
            f"internal val shoot: (Node) -> Unit = {{ {capture} }}\n",
            f"internal data object Shots {{\n    private fun shot() = {capture}\n}}\n",
            f"var shoot = {{ {capture} }}\n",
            "public const val NAME = 1\n",
            "typealias Shot = () -> Unit\n",
        ):
            with self.subTest(extra=extra):
                self.source("SharingScreenshotTest", self.kotlin_class("SharingScreenshotTest") + extra)
                self.assertIn("SharingScreenshotTest.kt", self.problems())

    def test_members_of_a_screenshot_test_file_are_not_judged(self) -> None:
        """R2-01: an override, a @Before, a local fun and a private companion's fun are valid, and some can never be private.
        So the check judges top-level declarations only; a member helper another class calls is not covered (selection_problems)."""
        capture = 'node.captureGolden("B.png")'
        for member in (
            "    private val repo = object : Repo {\n        override fun lists() = emptyList<String>()\n    }\n",
            "    @Before\n    fun setUp() = Unit\n",
            f"    @Test\n    fun b() {{\n        fun shot() = {capture}\n        val again = {{ {capture} }}\n    }}\n",
            "    private companion object {\n        fun names() = listOf(1)\n    }\n",
            "    @ParameterizedRobolectricTestRunner.Parameters\n    fun cases() = listOf(1)\n",
        ):
            with self.subTest(member=member):
                body = self.kotlin_class("OwnScreenshotTest").removesuffix("}\n") + member + "}\n"
                self.source("OwnScreenshotTest", "private class FakeRepo : Repo {\n    override fun lists() = 1\n}\n\n" + body)
                self.assertEqual(self.problems(), "")

    def test_a_screenshot_test_in_another_test_source_set_is_seen(self) -> None:
        self.source("BannerTest", self.kotlin_class("BannerTest"), folder="app/src/testDebug/kotlin/x")
        self.assertIn("BannerTest", self.problems())

    def test_the_screenshot_run_must_compare(self) -> None:
        self.edit("scripts/screenshots.sh", " -Proborazzi.test.verify=true", "")
        self.assertIn("compare", self.problems())

    def test_the_screenshot_run_must_be_filtered(self) -> None:
        self.edit("scripts/screenshots.sh", " --tests '*ScreenshotTest' --tests '*.LauncherIconRenderTest'", "")
        self.assertIn("--tests", self.problems())

    def test_a_filter_that_no_longer_matches_is_reported(self) -> None:
        self.edit("scripts/screenshots.sh", "'*ScreenshotTest'", "'*ScreenshotTests'")
        self.assertIn("HomeScreenshotTest", self.problems())

    def test_the_unit_job_must_run_every_app_test(self) -> None:
        for old, new in (
            (" testDebugUnitTest ", " "),
            (" testDebugUnitTest ", " testDebugUnitTest --tests '*ScreenshotTest' "),
            (" -x :core:domain:pitest", " -x :core:domain:pitest -x testDebugUnitTest"),
            (" -x :core:domain:pitest", " -x :core:domain:pitest -x :app:testDebugUnitTest"),
        ):
            with self.subTest(new=new):
                self.edit(".github/workflows/ci.yml", old, new)
                self.assertIn("unit job", self.problems())
                shutil.copy(ROOT / ".github/workflows/ci.yml", self.root / ".github/workflows/ci.yml")

    def test_the_build_must_not_filter_the_tests(self) -> None:
        for line in (
            'filter { excludeTestsMatching("*ScreenshotTest") }',
            'filter.includeTestsMatching("*ScreenshotTest")',
            'exclude("**/*ScreenshotTest*")',
            'useJUnit { excludeCategories("x.Shot") }',
        ):
            for rel in ("app/build.gradle.kts", "build.gradle.kts"):
                with self.subTest(line=line, rel=rel):
                    path = self.root / rel
                    path.write_text(path.read_text() + f"tasks.withType<Test>().configureEach {{\n    {line}\n}}\n")
                    self.assertIn(rel, self.problems())
                    shutil.copy(ROOT / rel, path)


class Goldens(unittest.TestCase):
    """The golden set: light and dark x en and da, plus the one 200 % font-scale Danish light golden (Q3 A, #15 comment 7058176190)."""

    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.dir = self.root / c.GOLDEN_DIR
        self.dir.mkdir(parents=True)
        for i, name in enumerate(c.GOLDENS):
            (self.dir / name).write_bytes(PNG + bytes([i]))

    def test_the_repository_goldens_are_complete(self) -> None:
        self.assertEqual(c.golden_problems(ROOT), [])

    def test_the_expected_set_is_light_and_dark_in_both_languages_plus_one_font_scale_golden(self) -> None:
        want = [f"TallyApp_{lang}_{mode}.png" for lang in ("en", "da") for mode in ("light", "dark")] + [
            "TallyApp_da_light_font200.png",
            "TallyApp_en_dark_font200.png",  # M2-75
        ]
        self.assertEqual(sorted(c.GOLDENS), sorted(want))

    def test_an_offline_screen_takes_english_dark_200_offline_and_adds_danish_light_offline(self) -> None:
        online = set(c.screen_goldens("Other"))
        offline = set(c.screen_goldens("ListsScreen"))
        self.assertEqual(len(online), 6)
        self.assertEqual(len(offline), 7)
        renamed = {n.replace("Other", "ListsScreen") for n in online}
        self.assertEqual(offline - renamed, {"ListsScreen_en_dark_font200_offline.png", "ListsScreen_da_light_offline.png"})
        self.assertEqual({n.replace("Other", "ListsScreen") for n in online} - offline, {"ListsScreen_en_dark_font200.png"})

    def test_the_offline_screens_are_the_lists_archived_and_open_list_screens(self) -> None:
        self.assertEqual(
            sorted(c.OFFLINE_SCREENS), ["ArchivedLists", "ArchivedListsFiltered", "ListsScreen", "OpenListCollection", "OpenListEmpty", "OpenListPlain"]
        )

    def test_an_offline_screen_with_the_online_english_dark_200_golden_is_reported(self) -> None:
        for name in c.screen_goldens("ListsScreen"):
            (self.dir / name).write_bytes(PNG + name.encode())
        (self.dir / "ListsScreen_en_dark_font200_offline.png").unlink()
        (self.dir / "ListsScreen_en_dark_font200.png").write_bytes(PNG + b"online")
        self.assertEqual(
            c.golden_problems(self.root),
            [f"missing golden {c.GOLDEN_DIR}/ListsScreen_en_dark_font200_offline.png", f"unexpected file {c.GOLDEN_DIR}/ListsScreen_en_dark_font200.png"],
        )

    def test_an_online_screen_with_an_offline_golden_is_reported(self) -> None:
        for name in c.screen_goldens("Other"):
            (self.dir / name).write_bytes(PNG + name.encode())
        (self.dir / "Other_da_light_offline.png").write_bytes(PNG + b"x")
        self.assertEqual(c.golden_problems(self.root), [f"unexpected file {c.GOLDEN_DIR}/Other_da_light_offline.png"])

    def test_a_complete_synthetic_set_has_no_problems(self) -> None:
        self.assertEqual(c.golden_problems(self.root), [])

    def test_every_screen_needs_the_four_light_dark_en_da_goldens_and_the_two_200_percent_ones(self) -> None:
        for name in c.screen_goldens("Lists")[:-1]:  # all but the English dark font200 golden
            (self.dir / name).write_bytes(PNG + name.encode())
        self.assertEqual(c.golden_problems(self.root), [f"missing golden {c.GOLDEN_DIR}/Lists_en_dark_font200.png"])

    def test_a_second_screen_with_its_full_set_has_no_problems(self) -> None:
        for name in c.screen_goldens("Lists"):
            (self.dir / name).write_bytes(PNG + name.encode())
        self.assertEqual(c.golden_problems(self.root), [])

    def test_the_launcher_icon_goldens_are_a_fixed_set_of_four_layers(self) -> None:
        self.assertEqual(
            sorted(c.ICON_GOLDENS),
            [f"LauncherIcon_{layer}.png" for layer in ("adaptive", "background", "foreground", "monochrome")],
        )

    def test_a_complete_launcher_icon_set_has_no_problems(self) -> None:
        for name in c.ICON_GOLDENS:
            (self.dir / name).write_bytes(PNG + name.encode())
        self.assertEqual(c.golden_problems(self.root), [])

    def test_a_partial_launcher_icon_set_reports_the_missing_layers(self) -> None:
        (self.dir / "LauncherIcon_foreground.png").write_bytes(PNG + b"f")
        want = [f"missing golden {c.GOLDEN_DIR}/{n}" for n in c.ICON_GOLDENS if n != "LauncherIcon_foreground.png"]
        self.assertEqual(c.golden_problems(self.root), want)

    def test_an_unknown_launcher_icon_file_is_reported(self) -> None:
        (self.dir / "LauncherIcon_round.png").write_bytes(PNG + b"r")
        problems = c.golden_problems(self.root)
        self.assertIn(f"unexpected file {c.GOLDEN_DIR}/LauncherIcon_round.png", problems)

    def test_a_golden_that_does_not_follow_the_naming_scheme_is_reported(self) -> None:
        (self.dir / "Lists_en.png").write_bytes(PNG + b"x")
        self.assertEqual(c.golden_problems(self.root), [f"unexpected file {c.GOLDEN_DIR}/Lists_en.png"])

    def test_an_extra_font_scale_variant_is_reported(self) -> None:
        (self.dir / "TallyApp_en_light_font200.png").write_bytes(b"not a png")
        self.assertEqual(c.golden_problems(self.root), [f"unexpected file {c.GOLDEN_DIR}/TallyApp_en_light_font200.png"])

    def test_an_empty_golden_directory_reports_the_five_tally_app_goldens(self) -> None:
        for path in self.dir.glob("*.png"):
            path.unlink()
        self.assertEqual(c.golden_problems(self.root), [f"missing golden {c.GOLDEN_DIR}/{name}" for name in c.GOLDENS])

    def test_a_missing_golden_is_reported(self) -> None:
        (self.dir / "TallyApp_da_dark.png").unlink()
        self.assertEqual(c.golden_problems(self.root), [f"missing golden {c.GOLDEN_DIR}/TallyApp_da_dark.png"])

    def test_an_unexpected_png_is_reported(self) -> None:
        (self.dir / "TallyApp_fr_light.png").write_bytes(PNG + b"x")
        self.assertEqual(c.golden_problems(self.root), [f"unexpected file {c.GOLDEN_DIR}/TallyApp_fr_light.png"])

    def test_a_compare_or_actual_image_left_in_the_golden_directory_is_reported(self) -> None:
        (self.dir / "TallyApp_en_light_compare.png").write_bytes(PNG + b"x")
        self.assertEqual(c.golden_problems(self.root), [f"unexpected file {c.GOLDEN_DIR}/TallyApp_en_light_compare.png"])

    def test_a_file_that_is_not_a_png_is_reported(self) -> None:
        (self.dir / "TallyApp_en_dark.png").write_bytes(b"not a png")
        self.assertEqual(c.golden_problems(self.root), [f"{c.GOLDEN_DIR}/TallyApp_en_dark.png is not a PNG"])

    def test_a_golden_over_300_kb_is_reported(self) -> None:
        (self.dir / "TallyApp_en_dark.png").write_bytes(PNG + bytes(300 * 1024))
        self.assertEqual(c.golden_problems(self.root), [f"{c.GOLDEN_DIR}/TallyApp_en_dark.png is over 300 KB"])

    def test_two_identical_goldens_are_reported_because_a_variant_did_not_take_effect(self) -> None:
        (self.dir / "TallyApp_en_dark.png").write_bytes(PNG + bytes([0]))
        self.assertEqual(c.golden_problems(self.root), [f"{c.GOLDEN_DIR}/TallyApp_en_dark.png and TallyApp_en_light.png are identical"])


class Build(unittest.TestCase):
    """The Gradle and test-source side: plugin applied, exact comparison (changeThreshold 0), no tolerance anywhere."""

    FILES = ("app/build.gradle.kts", "app/src/test/kotlin/dk/bjarkebjarke/tally/ScreenshotOptions.kt", "gradle/libs.versions.toml")

    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for name in self.FILES:
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)

    def mutated(self, name: str, old: str, new: str) -> list[str]:
        path = self.root / name
        text = path.read_text()
        self.assertIn(old, text, f"{name} no longer contains {old!r}: update the test")
        path.write_text(text.replace(old, new, 1))
        return c.build_problems(self.root)

    def test_the_repository_build_is_set_up(self) -> None:
        self.assertEqual(c.build_problems(ROOT), [])

    def test_the_roborazzi_plugin_must_be_applied_to_app(self) -> None:
        got = self.mutated("app/build.gradle.kts", "alias(libs.plugins.roborazzi)", "")
        self.assertEqual(got, ["app/build.gradle.kts does not apply the Roborazzi plugin"])

    def test_the_plugin_must_be_in_the_version_catalog(self) -> None:
        got = self.mutated("gradle/libs.versions.toml", "roborazzi = { id =", "roborazziX = { id =")
        self.assertIn("libs.versions.toml has no roborazzi plugin", got)

    def test_the_goldens_must_be_an_input_of_the_test_task(self) -> None:
        # Without it Gradle reports testDebugUnitTest UP-TO-DATE (or takes it from the build cache) after a golden changed,
        # and the verify gate passes without comparing anything.
        got = self.mutated("app/build.gradle.kts", 'fileTree("src/test/screenshots")', 'fileTree("src/test/other")')
        self.assertEqual(got, [c.INPUT_PROBLEM])

    def test_the_tokens_file_must_be_a_tracked_input_passed_without_its_absolute_path(self) -> None:
        # M1-04 R1-02: ThemeTokensTest reads design/tokens.json. As an @InputFile argument provider the content is the cache key and
        # the checkout path is not; a plain systemProperty puts the absolute path into the key and tracks nothing by itself.
        self.assertEqual(c.build_problems(ROOT), [])
        tokens = "@get:InputFile @get:PathSensitive(PathSensitivity.NONE) val tokensFile"  # TokensArgs', not the file's first one
        got = self.mutated("app/build.gradle.kts", tokens, tokens.replace("@get:InputFile", "@get:Internal"))
        self.assertEqual(got, [c.TOKENS_PROBLEM])

    def test_a_plain_system_property_for_the_tokens_file_is_reported(self) -> None:
        got = self.mutated("app/build.gradle.kts", "TokensArgs(", 'systemProperty("tally.tokensFile", "x"); TokensArgs(')
        self.assertEqual(got, [c.TOKENS_PROBLEM])

    def test_the_tokens_provider_must_be_added_to_the_test_tasks(self) -> None:
        got = self.mutated("app/build.gradle.kts", "jvmArgumentProviders.add(\n        TokensArgs(", "jvmArgumentProviders.add(\n        Other(")
        self.assertEqual(got, [c.TOKENS_PROBLEM])

    def test_the_comparison_must_be_exact(self) -> None:
        want = ["ScreenshotOptions.kt must compare exactly: ThresholdValidator(0f), maxDistance = 0f, hShift = 0, vShift = 0"]
        for old, new in (
            ("ThresholdValidator(0f)", "ThresholdValidator(0.01f)"),
            ("maxDistance = 0f", "maxDistance = 0.007f"),
            ("hShift = 0", "hShift = 2"),
            ("vShift = 0", "vShift = 2"),
        ):
            with self.subTest(old=old):
                self.setUp()
                self.assertEqual(self.mutated("app/src/test/kotlin/dk/bjarkebjarke/tally/ScreenshotOptions.kt", old, new), want)

    def test_a_capture_without_the_exact_options_is_reported(self) -> None:
        other = self.root / "app/src/test/kotlin/dk/bjarkebjarke/tally/ListsScreenshotTest.kt"
        calls = (
            'onRoot().captureRoboImage("src/test/screenshots/Lists_en_light.png")',
            "captureRoboImage(path, roborazziOptions = RoborazziOptions())",
            'captureScreenRoboImage("src/test/screenshots/Dialog_en_light.png")',
            "captureRoboLastImage()",
            "captureRoboGif(path)",
            "captureRoboAllImage()",
            "captureRoboImage(path, roborazziOptions = ScreenshotOptions.exact.copy(compareOptions = RoborazziOptions.CompareOptions()))",
            "RoborazziRule(options = RoborazziRule.Options())",
        )
        for call in calls:
            with self.subTest(call=call):
                other.write_text(f"fun capture() {{ {call} }}\n")
                want = "app/src/test/kotlin/dk/bjarkebjarke/tally/ListsScreenshotTest.kt captures without roborazziOptions = ScreenshotOptions.exact"
                self.assertEqual(c.build_problems(self.root), [want])

    def test_a_second_threshold_validator_in_the_options_file_is_reported(self) -> None:
        got = self.mutated(
            "app/src/test/kotlin/dk/bjarkebjarke/tally/ScreenshotOptions.kt", "ThresholdValidator(0f)", "ThresholdValidator(0f) + ThresholdValidator(0.5f)"
        )
        self.assertEqual(got, ["ScreenshotOptions.kt must compare exactly: ThresholdValidator(0f), maxDistance = 0f, hShift = 0, vShift = 0"])

    def test_a_capture_with_the_exact_options_is_accepted(self) -> None:
        other = self.root / "app/src/test/kotlin/dk/bjarkebjarke/tally/ListsScreenshotTest.kt"
        for call in (
            "node.captureRoboImage(f(a, (b)), roborazziOptions = ScreenshotOptions.exact)",
            'captureScreenRoboImage("x.png", roborazziOptions = ScreenshotOptions.exact)',
            "RoborazziRule(options = RoborazziRule.Options(roborazziOptions = ScreenshotOptions.exact))",
        ):
            with self.subTest(call=call):
                other.write_text(f"fun capture() {{ {call} }}\n")
                self.assertEqual(c.build_problems(self.root), [])

    def test_a_tolerance_in_any_other_test_source_is_reported(self) -> None:
        tolerances = ("CompareOptions(changeThreshold = 0.5f)", "ThresholdValidator(0.5f)", "SimpleImageComparator()")
        for tolerance in (*tolerances, "resultValidator = { true }", "imageComparator = null"):
            with self.subTest(tolerance=tolerance):
                other = self.root / "app/src/test/kotlin/dk/bjarkebjarke/tally/OtherTest.kt"
                other.write_text(f"val o = {tolerance}\n")
                self.assertEqual(c.build_problems(self.root), ["app/src/test/kotlin/dk/bjarkebjarke/tally/OtherTest.kt sets a comparison tolerance"])


class Accessibility(unittest.TestCase):
    """Every Compose UI test in androidTest runs with ATF accessibility checks on (P15); a test that turns them off is reported."""

    TEST = "app/src/androidTest/kotlin/dk/bjarkebjarke/tally/TallyAppTest.kt"

    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        # Every androidTest source, so that moving or adding a test file cannot break these tests again (R1-01).
        names = ["app/build.gradle.kts", *(str(p.relative_to(ROOT)) for p in ROOT.glob("**/src/androidTest/**/*.kt"))]
        self.assertIn(self.TEST, names)
        for name in names:
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)

    def mutated(self, name: str, old: str, new: str) -> list[str]:
        path = self.root / name
        text = path.read_text()
        self.assertIn(old, text, f"{name} no longer contains {old!r}: update the test")
        path.write_text(text.replace(old, new))
        return c.accessibility_problems(self.root)

    def test_the_repository_ui_tests_run_with_accessibility_checks(self) -> None:
        self.assertEqual(c.accessibility_problems(ROOT), [])

    def test_a_compose_ui_test_without_the_checks_is_reported(self) -> None:
        got = self.mutated(self.TEST, "enableAccessibilityChecks()", "doNothing()")
        self.assertEqual(got, [f"{self.TEST} uses a Compose test rule but never calls enableAccessibilityChecks()"])

    def test_a_compose_ui_test_that_never_runs_the_checks_is_reported(self) -> None:
        # enableAccessibilityChecks() alone checks nothing until an action runs; assertions and captureToImage() run no check (R1-03).
        got = self.mutated(self.TEST, "tryPerformAccessibilityChecks()", "assertExists()")
        self.assertEqual(got, [f"{self.TEST} never calls tryPerformAccessibilityChecks(), so the checks never evaluate the screen"])

    def test_a_new_compose_ui_test_file_without_the_checks_is_reported(self) -> None:
        extra = self.root / "app/src/androidTest/kotlin/NewScreenTest.kt"
        extra.write_text("class NewScreenTest { val rule = createAndroidComposeRule<ComponentActivity>() }\n")
        want = "app/src/androidTest/kotlin/NewScreenTest.kt uses a Compose test rule but never calls enableAccessibilityChecks()"
        self.assertEqual(c.accessibility_problems(self.root), [want])

    def test_every_way_to_start_a_compose_ui_test_needs_the_checks(self) -> None:
        starters = (
            "createEmptyComposeRule()",
            "createAndroidComposeRule<ComponentActivity>()",
            "runAndroidComposeUiTest<MainActivity> { }",
            "runComposeUiTest { }",
        )
        for starter in starters:
            with self.subTest(starter=starter):
                extra = self.root / "app/src/androidTest/kotlin/StartTest.kt"
                extra.write_text(f"fun t() {{ {starter} }}\n")
                want = "app/src/androidTest/kotlin/StartTest.kt uses a Compose test rule but never calls enableAccessibilityChecks()"
                self.assertEqual(c.accessibility_problems(self.root), [want])

    def test_a_rule_that_enables_the_checks_but_never_runs_them_is_reported_for_every_rule_kind(self) -> None:
        extra = self.root / "app/src/androidTest/kotlin/EnableOnlyTest.kt"
        extra.write_text("fun t() { val r = createAndroidComposeRule<ComponentActivity>(); r.enableAccessibilityChecks() }\n")
        want = "app/src/androidTest/kotlin/EnableOnlyTest.kt never calls tryPerformAccessibilityChecks(), so the checks never evaluate the screen"
        self.assertEqual(c.accessibility_problems(self.root), [want])

    def test_turning_the_checks_off_is_reported(self) -> None:
        extra = self.root / "app/src/androidTest/kotlin/OffTest.kt"
        extra.write_text("fun off() { rule.enableAccessibilityChecks(); rule.disableAccessibilityChecks() }\n")
        self.assertEqual(c.accessibility_problems(self.root), ["app/src/androidTest/kotlin/OffTest.kt calls disableAccessibilityChecks()"])

    def test_the_accessibility_test_library_must_be_on_the_android_test_classpath(self) -> None:
        got = self.mutated("app/build.gradle.kts", "androidTestImplementation(libs.compose.ui.test.junit4.accessibility)", "")
        self.assertEqual(got, ["app/build.gradle.kts does not add compose.ui.test.junit4.accessibility to androidTestImplementation"])


class CaptureReceiver(unittest.TestCase):
    """#506: a golden is captured from a fresh-frame Bitmap (GoldenCapture.kt), never from a node or the root (the stale window frame of #448, #501)."""

    TEST = "app/src/test/kotlin/dk/bjarkebjarke/tally/ListsScreenshotTest.kt"
    FILES = ("app/src/test/kotlin/dk/bjarkebjarke/tally/GoldenCapture.kt", "app/src/test/kotlin/dk/bjarkebjarke/tally/launcher/LauncherIconRenderTest.kt")

    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for name in self.FILES:
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)

    def problems_for(self, source: str) -> list[str]:
        path = self.root / self.TEST
        path.write_text(source)
        return c.capture_problems(self.root)

    def want(self) -> list[str]:
        return [f"{self.TEST} calls captureRoboImage on a receiver that is not a Bitmap (use captureGolden or goldenBitmap() from GoldenCapture.kt)"]

    def test_the_repository_captures_only_from_bitmaps(self) -> None:
        self.assertEqual(c.capture_problems(ROOT), [])

    def test_a_capture_on_a_node_or_the_root_is_reported(self) -> None:
        calls = (
            'onRoot().captureRoboImage("src/test/screenshots/Lists_en_light.png", roborazziOptions = ScreenshotOptions.exact)',
            'onNodeWithTag("list").captureRoboImage(path, roborazziOptions = ScreenshotOptions.exact)',
            "node.captureRoboImage(path, roborazziOptions = ScreenshotOptions.exact)",
            "composeRule.onRoot()\n    .captureRoboImage(path, roborazziOptions = ScreenshotOptions.exact)",
            "captureRoboImage(path, roborazziOptions = ScreenshotOptions.exact)",
            "fun SemanticsNodeInteraction.shot() = captureRoboImage(path, roborazziOptions = ScreenshotOptions.exact)",
            # R1-01: the window's last frame (captureToImage) turned into a Bitmap is still the stale frame
            "onRoot().captureToImage().asAndroidBitmap().captureRoboImage(path, roborazziOptions = ScreenshotOptions.exact)",
            'composeRule.onNodeWithTag("list")\n    .captureToImage()\n    .asAndroidBitmap()\n    .captureRoboImage(path)',
            "node.captureToImage().toBitmap().captureRoboImage(path, roborazziOptions = ScreenshotOptions.exact)",
        )
        for call in calls:
            with self.subTest(call=call):
                self.assertEqual(self.problems_for(f"fun capture() {{ {call} }}\n"), self.want())

    def test_a_capture_on_a_bitmap_is_accepted(self) -> None:
        calls = (
            "node.goldenBitmap().captureRoboImage(path, roborazziOptions = ScreenshotOptions.exact)",
            "bitmap.captureRoboImage(path, roborazziOptions = ScreenshotOptions.exact)",
            "Bitmap.createBitmap(1, 1, config).captureRoboImage(path, roborazziOptions = ScreenshotOptions.exact)",
            "fun Bitmap.golden(name: String) = captureRoboImage(name, roborazziOptions = ScreenshotOptions.exact)",
        )
        for call in calls:
            with self.subTest(call=call):
                self.assertEqual(self.problems_for(f"{call}\n"), [])

    def test_a_function_on_a_node_after_a_bitmap_function_is_still_reported(self) -> None:
        source = "fun Bitmap.ok() = captureRoboImage(a, roborazziOptions = ScreenshotOptions.exact)\nfun SemanticsNodeInteraction.bad() = captureRoboImage(b)\n"
        self.assertEqual(self.problems_for(source), self.want())

    def test_other_text_is_not_a_capture_call(self) -> None:
        for text in ("// onRoot().captureRoboImage(path)", "import com.github.takahirom.roborazzi.captureRoboImage", "val captureRoboImageCount = 1"):
            with self.subTest(text=text):
                self.assertEqual(self.problems_for(f"{text}\n"), [])


class Main(unittest.TestCase):
    """main(root) is what verify.sh and CI run, and they read only its exit code: it must be 1 with one printed line per problem."""

    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        names = [
            "scripts/verify.sh",
            "scripts/screenshots.sh",
            ".github/workflows/ci.yml",
            "app/build.gradle.kts",
            "build.gradle.kts",
            "gradle/libs.versions.toml",
            *(str(p.relative_to(ROOT)) for p in ROOT.glob("app/src/*/kotlin/**/*.kt")),
            *(str(p.relative_to(ROOT)) for p in (ROOT / c.GOLDEN_DIR).glob("*.png")),
        ]
        for name in names:
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)
        fixture.single(ROOT, self.root)

    def run_main(self) -> tuple[int, list[str]]:
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = c.main(self.root)
        return code, out.getvalue().splitlines()

    def edit(self, name: str, old: str, new: str) -> None:
        path = self.root / name
        text = path.read_text()
        self.assertIn(old, text)
        path.write_text(text.replace(old, new, 1))

    def test_a_complete_tree_exits_0_and_prints_nothing(self) -> None:
        self.assertEqual(self.run_main(), (0, []))

    def test_the_repository_exits_0(self) -> None:
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            self.assertEqual(c.main(ROOT), 0)

    def test_each_group_of_problems_makes_it_exit_1_with_one_line_each(self) -> None:
        defects = {
            "wiring": (
                "scripts/verify.sh",
                "step screenshots ./scripts/screenshots.sh verify\n",
                "",
                "verify.sh has no active step: step screenshots ./scripts/screenshots.sh verify",
            ),
            "goldens": (f"{c.GOLDEN_DIR}/TallyApp_da_dark.png", None, None, f"missing golden {c.GOLDEN_DIR}/TallyApp_da_dark.png"),
            "build": ("app/build.gradle.kts", "alias(libs.plugins.roborazzi)", "", "app/build.gradle.kts does not apply the Roborazzi plugin"),
            "capture": (
                "app/src/test/kotlin/dk/bjarkebjarke/tally/GoldenCapture.kt",
                "goldenBitmap().captureRoboImage(",
                "captureRoboImage(",
                "app/src/test/kotlin/dk/bjarkebjarke/tally/GoldenCapture.kt calls captureRoboImage on a receiver that is not a Bitmap "
                "(use captureGolden or goldenBitmap() from GoldenCapture.kt)",
            ),
            "accessibility": (
                "app/build.gradle.kts",
                "androidTestImplementation(libs.compose.ui.test.junit4.accessibility)",
                "",
                "app/build.gradle.kts does not add compose.ui.test.junit4.accessibility to androidTestImplementation",
            ),
        }
        for group, (name, old, new, message) in defects.items():
            with self.subTest(group=group):
                self.setUp()
                if old is None:
                    (self.root / name).unlink()
                else:
                    assert new is not None
                    self.edit(name, old, new)
                self.assertEqual(self.run_main(), (1, [f"check_screenshots: {message}"]))

    def test_problems_of_several_groups_are_all_printed(self) -> None:
        self.edit("scripts/verify.sh", "step screenshots ./scripts/screenshots.sh verify\n", "")
        (self.root / c.GOLDEN_DIR / "TallyApp_da_dark.png").unlink()
        code, lines = self.run_main()
        self.assertEqual(code, 1)
        self.assertEqual(len(lines), 2)


if __name__ == "__main__":
    unittest.main()
