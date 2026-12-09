"""Tests for the tally.pitest convention plugin of build-logic (M1-124). Run: python3 -I scripts/test_pit_task.py

Needs a JDK and the Gradle wrapper, so it is its own verify.sh step (not part of scripts/hooks). gradle-pitest-plugin 1.19.0 reads
rootProject.buildscript, which Gradle's isolated projects mode rejects (M1-98), so :core:domain:pitest is our own task. It runs
PIT on a module's classes and test runtime classpath, fails the build below the mutation threshold, and writes XML and HTML reports.
Each fixture is a throwaway module :fakes in a temp directory, added to this build only (settings init script), as in test_jdk_release_gate.py.
"""

import os
import re
import shutil
import subprocess
import tempfile
import time
import unittest

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
SETTINGS_INIT = """
settingsEvaluated { s ->
    if (s.rootDir.canonicalPath == new File('%s').canonicalPath) {
        s.include(':fakes')
        s.project(':fakes').projectDir = new File('%s')
    }
}
"""
BUILD = """
plugins {
    id("tally.jvm.library")
    id("tally.pitest")
}
dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
pitest {
    targetClasses.set(listOf("fixture.*"))
    targetTests.set(listOf("fixture.*"))
    mutators.set(listOf("CONDITIONALS_BOUNDARY", "NEGATE_CONDITIONALS", "MATH", "PRIMITIVE_RETURNS"))
    mutationThreshold.set(%d)
    outputFormats.set(listOf("XML", "HTML"))
    timestampedReports.set(false)
}
"""
MAIN = """package fixture

fun isAdult(age: Int): Boolean = age >= 18

fun twice(x: Int): Int = x * 2
"""
# Pins every mutant of MAIN: the boundary (17, 18), the negation, the arithmetic and the primitive return.
STRONG_TEST = """package fixture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FixtureTest {
    // A branch in the test class itself: PIT mutates it (and the score drops) when test classes are not kept out of the mutable code.
    private fun same(x: Int): Int = if (x > 0) x else x

    @Test
    fun adult() {
        assertEquals(3, same(3))
        assertTrue(isAdult(18))
        assertFalse(isAdult(17))
        assertTrue(isAdult(40))
        assertFalse(isAdult(0))
    }

    @Test
    fun twiceDoubles() {
        assertEquals(6, twice(3))
        assertEquals(-4, twice(-2))
    }
}
"""
# Full line coverage, no assertion: every mutant survives, so the score is 0.
WEAK_TEST = """package fixture

import org.junit.jupiter.api.Test

class FixtureTest {
    @Test
    fun runsWithoutChecking() {
        isAdult(18)
        twice(3)
    }
}
"""


def gradle(*args, init=None, env=None, quiet=True):
    cmd = [os.path.join(ROOT, "gradlew"), *(["-q"] if quiet else []), "--console=plain", "--no-daemon", *(["-I", init] if init else []), *args]
    # Retry only Maven/Gradle 429 (rate limit) so a throttled download is not read as a test failure.
    for attempt in range(5):
        r = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, env=env)
        out = r.stdout + r.stderr
        if "429" in out and "Too Many Requests" in out and attempt < 4:
            time.sleep(10 * (attempt + 1))
            continue
        return r.returncode, out


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)


class PitTaskTest(unittest.TestCase):
    def run_fixture(self, test_source, threshold, task=":fakes:pitest"):
        with tempfile.TemporaryDirectory() as d:
            write(os.path.join(d, "build.gradle.kts"), BUILD % threshold)
            write(os.path.join(d, "src", "main", "kotlin", "fixture", "Main.kt"), MAIN)
            write(os.path.join(d, "src", "test", "kotlin", "fixture", "FixtureTest.kt"), test_source)
            with tempfile.NamedTemporaryFile("w", suffix=".init.gradle", delete=False) as init:
                init.write(SETTINGS_INIT % (ROOT, d))
            try:
                rc, out = gradle(task, init=init.name)
            finally:
                os.unlink(init.name)
            reports = os.path.join(d, "build", "reports", "pitest")
            names = sorted(os.listdir(reports)) if os.path.isdir(reports) else []
            xml = os.path.join(reports, "mutations.xml")
            xml_text = ""
            if os.path.exists(xml):
                with open(xml, encoding="utf-8") as f:
                    xml_text = f.read()
            return rc, out, names, xml_text

    def test_tests_that_kill_every_mutant_pass_and_write_xml_and_html_reports(self):
        rc, out, names, xml = self.run_fixture(STRONG_TEST, 80)
        self.assertEqual(rc, 0, out)
        self.assertIn("mutations.xml", names)
        self.assertIn("index.html", names)  # timestampedReports is off: the reports sit directly in the report directory
        self.assertIn("status='KILLED'", xml)
        self.assertNotIn("status='SURVIVED'", xml)
        # Only the module's main classes are mutated (mutableCodePaths); targetClasses fixture.* also matches the test classes.
        self.assertIn("<mutatedClass>fixture.MainKt</mutatedClass>", xml)
        self.assertNotIn("<mutatedClass>fixture.FixtureTest", xml)

    def test_a_surviving_mutant_below_the_threshold_fails_the_task(self):
        rc, out, _, xml = self.run_fixture(WEAK_TEST, 80)
        self.assertNotEqual(rc, 0, out)
        self.assertIn("status='SURVIVED'", xml, "the task failed before PIT ran, not on the threshold:\n" + out)
        self.assertIn("threshold", out.lower())
        self.assertIn("80", out)

    def test_the_threshold_decides(self):
        # The same weak tests pass when the threshold is 0, so the failure above is the threshold and nothing else.
        rc, out, _, xml = self.run_fixture(WEAK_TEST, 0)
        self.assertEqual(rc, 0, out)
        self.assertIn("status='SURVIVED'", xml)

    def test_a_test_that_fails_fails_the_task(self):
        failing = STRONG_TEST.replace("assertEquals(6, twice(3))", "assertEquals(7, twice(3))")
        rc, out, _, _ = self.run_fixture(failing, 0)
        self.assertNotEqual(rc, 0, out)


HISTORY = os.path.join("build", "pit-history", "history.bin")
REDUCED = re.compile(r"Incremental analysis reduced number of mutations by (\d+)")


def ci_env(event):
    """The process environment of a CI run of the given GitHub event (None: a local run, no GITHUB_EVENT_NAME at all)."""
    env = {k: v for k, v in os.environ.items() if k != "GITHUB_EVENT_NAME"}
    if event:
        env["GITHUB_EVENT_NAME"] = event
    return env


class Fixture:
    """One throwaway :fakes module that several PIT runs share, so a later run can find the history an earlier one wrote."""

    def __init__(self, test_source):
        self.dir = tempfile.mkdtemp()
        self.write_tests(test_source)
        write(os.path.join(self.dir, "build.gradle.kts"), BUILD % 80)
        write(os.path.join(self.dir, "src", "main", "kotlin", "fixture", "Main.kt"), MAIN)
        with tempfile.NamedTemporaryFile("w", suffix=".init.gradle", delete=False) as init:
            init.write(SETTINGS_INIT % (ROOT, self.dir))
        self.init = init.name

    def write_tests(self, test_source):
        write(os.path.join(self.dir, "src", "test", "kotlin", "fixture", "FixtureTest.kt"), test_source)

    def history(self):
        return os.path.join(self.dir, HISTORY)

    def run(self, event):
        # Not quiet: PIT's own log line says how many mutations the history removed. --rerun: Gradle would skip an unchanged task.
        rc, out = gradle(":fakes:pitest", "--rerun", init=self.init, env=ci_env(event), quiet=False)
        reduced = sum(int(n) for n in REDUCED.findall(out))
        return rc, out, reduced

    def close(self):
        os.unlink(self.init)
        shutil.rmtree(self.dir, ignore_errors=True)


class PitHistoryTest(unittest.TestCase):
    """M1-213.4 (check-speed item 4): a pull request reuses the mutation results of its unchanged classes and tests from the history
    that main saved; main always runs every mutant. The history is PIT's own (pitest 1.22.1 is the last version that has one)."""

    def fixture(self, test_source):
        f = Fixture(test_source)
        self.addCleanup(f.close)
        return f

    def test_a_pull_request_reuses_unchanged_results_and_a_changed_test_still_fails_the_threshold(self):
        f = self.fixture(STRONG_TEST)
        rc, out, reduced = f.run("pull_request")  # no history yet: a full run that writes it
        self.assertEqual(rc, 0, out)
        self.assertEqual(reduced, 0, out)
        self.assertTrue(os.path.isfile(f.history()), "the first run wrote no history file")
        rc, out, reduced = f.run("pull_request")
        self.assertEqual(rc, 0, out)
        self.assertGreater(reduced, 0, "the second run did not reuse the first run's results:\n" + out)
        # The threshold still decides: weaker tests make the reused results stale, so mutants run again and survive.
        f.write_tests(WEAK_TEST)
        rc, out, _ = f.run("pull_request")
        self.assertNotEqual(rc, 0, out)
        self.assertIn("threshold", out.lower())

    def test_main_and_a_local_run_never_read_the_history_and_a_corrupt_one_falls_back_to_a_full_run(self):
        f = self.fixture(STRONG_TEST)
        for event in ("push", None):
            rc, out, reduced = f.run(event)
            self.assertEqual(rc, 0, out)
            self.assertEqual(reduced, 0, f"event {event}: a run on main or local reused results of the history:\n" + out)
            self.assertTrue(os.path.isfile(f.history()), f"event {event}: the run wrote no history file")
        with open(f.history(), "wb") as h:
            h.write(b"not a PIT history file")
        rc, out, reduced = f.run("pull_request")
        self.assertEqual(rc, 0, "a corrupt history file must fall back to a full run:\n" + out)
        self.assertEqual(reduced, 0, out)


class DomainWiring(unittest.TestCase):
    def test_koverVerify_still_depends_on_domain_pitest(self):
        rc, out = gradle("koverVerify", "--dry-run")
        self.assertEqual(rc, 0, out)
        self.assertIn(":core:domain:pitest", out)


if __name__ == "__main__":
    unittest.main()
