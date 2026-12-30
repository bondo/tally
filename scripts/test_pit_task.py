"""Tests for the tally.pitest convention plugin of build-logic (M1-124). Run: python3 -I scripts/test_pit_task.py

Needs a JDK and the Gradle wrapper, so it is its own verify.sh step (not part of scripts/hooks). gradle-pitest-plugin 1.19.0 reads
rootProject.buildscript, which Gradle's isolated projects mode rejects (M1-98), so :core:domain:pitest is our own task. It runs
PIT on a module's classes and test runtime classpath, fails the build below the mutation threshold, and writes XML and HTML reports.
Each fixture is a throwaway module :fakes in a temp directory, added to this build only (settings init script), as in test_jdk_release_gate.py.
"""

import base64
import os
import re
import shutil
import subprocess
import tempfile
import time
import unittest
from collections.abc import Mapping
from xml.etree import ElementTree

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
# M1-213.1 (check-speed item 1): one warm daemon for every build of this test; a cold --no-daemon build is 11 to 22 s, a warm one 1.4 s.
# --daemon wins over CI's GRADLE_OPTS=-Dorg.gradle.daemon=false and the daemon stops itself a minute after the last build, as in
# scripts/test_release_build_gate.py; scripts/test_ci_scope.py WarmDaemonWiring holds every gate script to this definition.
DAEMON = ("--daemon", "-Dorg.gradle.daemon.idletimeout=60000")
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
# Only the history tests add this: it prints the verdict of the plugin's own check on each file of shapes/ (R1-03).
SHAPES_TASK = """
tasks.register("historyShapes") {
    val shapes = layout.projectDirectory.dir("shapes").asFile
    doLast { shapes.listFiles()!!.forEach { println("SHAPE " + it.nameWithoutExtension + "=" + looksLikePitHistory(it)) } }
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

# Kotest runs a test body as a suspend lambda, which compiles to a class of its own: weakening a body leaves FixtureTest.class as it was
# (R1-01 of PR 735). The same checks as STRONG_TEST and WEAK_TEST, only inside such lambdas.
LAMBDA_TEST = """package fixture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

class FixtureTest {
    private fun same(x: Int): Int = if (x > 0) x else x

    private fun runBody(body: suspend () -> Unit) {
        val done = ArrayList<Result<Unit>>()
        body.startCoroutine(Continuation(EmptyCoroutineContext) { done.add(it) })
        done.single().getOrThrow()
    }

    @Test
    fun adult() {
        runBody {
%s
        }
    }

    @Test
    fun twiceDoubles() {
        runBody {
%s
        }
    }
}
"""
LAMBDA_STRONG = LAMBDA_TEST % (
    "            assertEquals(3, same(3))\n            assertTrue(isAdult(18))\n            assertFalse(isAdult(17))\n"
    "            assertTrue(isAdult(40))\n            assertFalse(isAdult(0))",
    "            assertEquals(6, twice(3))\n            assertEquals(-4, twice(-2))",
)
LAMBDA_WEAK = LAMBDA_TEST % (
    "            same(3)\n            isAdult(18)\n            isAdult(17)\n            isAdult(40)\n            isAdult(0)",
    "            twice(3)\n            twice(-2)",
)


def gradle(*args: str, init: str | None = None, env: Mapping[str, str] | None = None, quiet: bool = True) -> tuple[int, str]:
    cmd = [os.path.join(ROOT, "gradlew"), *(["-q"] if quiet else []), "--console=plain", *DAEMON, *(["-I", init] if init else []), *args]
    # Retry only Maven/Gradle 429 (rate limit) so a throttled download is not read as a test failure.
    for attempt in range(5):
        r = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, env=env)
        out = r.stdout + r.stderr
        if "429" in out and "Too Many Requests" in out and attempt < 4:
            time.sleep(10 * (attempt + 1))
            continue
        return r.returncode, out
    raise AssertionError("unreachable: the last attempt returns")


def write(path: str, text: str) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)


class PitTaskTest(unittest.TestCase):
    def run_fixture(self, test_source: str, threshold: int, task: str = ":fakes:pitest") -> tuple[int, str, list[str], str]:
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

    def test_tests_that_kill_every_mutant_pass_and_write_xml_and_html_reports(self) -> None:
        rc, out, names, xml = self.run_fixture(STRONG_TEST, 80)
        self.assertEqual(rc, 0, out)
        self.assertIn("mutations.xml", names)
        self.assertIn("index.html", names)  # timestampedReports is off: the reports sit directly in the report directory
        self.assertIn("status='KILLED'", xml)
        self.assertNotIn("status='SURVIVED'", xml)
        # Only the module's main classes are mutated (mutableCodePaths); targetClasses fixture.* also matches the test classes.
        self.assertIn("<mutatedClass>fixture.MainKt</mutatedClass>", xml)
        self.assertNotIn("<mutatedClass>fixture.FixtureTest", xml)

    def test_a_surviving_mutant_below_the_threshold_fails_the_task(self) -> None:
        rc, out, _, xml = self.run_fixture(WEAK_TEST, 80)
        self.assertNotEqual(rc, 0, out)
        self.assertIn("status='SURVIVED'", xml, "the task failed before PIT ran, not on the threshold:\n" + out)
        self.assertIn("threshold", out.lower())
        self.assertIn("80", out)

    def test_the_threshold_decides(self) -> None:
        # The same weak tests pass when the threshold is 0, so the failure above is the threshold and nothing else.
        rc, out, _, xml = self.run_fixture(WEAK_TEST, 0)
        self.assertEqual(rc, 0, out)
        self.assertIn("status='SURVIVED'", xml)

    def test_a_test_that_fails_fails_the_task(self) -> None:
        failing = STRONG_TEST.replace("assertEquals(6, twice(3))", "assertEquals(7, twice(3))")
        rc, out, _, _ = self.run_fixture(failing, 0)
        self.assertNotEqual(rc, 0, out)


HISTORY = os.path.join("build", "pit-history", "history.bin")
REDUCED = re.compile(r"Incremental analysis reduced number of mutations by (\d+)")


def ci_env(event: str | None) -> dict[str, str]:
    """The process environment of a CI run of the given GitHub event (None: a local run, no GITHUB_EVENT_NAME at all)."""
    env = {k: v for k, v in os.environ.items() if k != "GITHUB_EVENT_NAME"}
    if event:
        env["GITHUB_EVENT_NAME"] = event
    return env


class Fixture:
    """One throwaway :fakes module that several PIT runs share, so a later run can find the history an earlier one wrote."""

    def __init__(self, test_source: str) -> None:
        self.dir = tempfile.mkdtemp()
        self.write_tests(test_source)
        write(os.path.join(self.dir, "build.gradle.kts"), BUILD % 80 + SHAPES_TASK)
        write(os.path.join(self.dir, "src", "main", "kotlin", "fixture", "Main.kt"), MAIN)
        with tempfile.NamedTemporaryFile("w", suffix=".init.gradle", delete=False) as init:
            init.write(SETTINGS_INIT % (ROOT, self.dir))
        self.init = init.name

    def write_tests(self, test_source: str) -> None:
        write(os.path.join(self.dir, "src", "test", "kotlin", "fixture", "FixtureTest.kt"), test_source)

    def history(self) -> str:
        return os.path.join(self.dir, HISTORY)

    def trust(self) -> str:
        return os.path.join(self.dir, "build", "pit-history", "history.tests.sha256")

    def run(self, event: str | None, *args: str) -> tuple[int, str, int]:
        # Not quiet: PIT's own log line says how many mutations the history removed. --rerun: Gradle would skip an unchanged task.
        rc, out = gradle(":fakes:pitest", "--rerun", *args, init=self.init, env=ci_env(event), quiet=False)
        reduced = sum(int(n) for n in REDUCED.findall(out))
        return rc, out, reduced

    def close(self) -> None:
        os.unlink(self.init)
        shutil.rmtree(self.dir, ignore_errors=True)


class PitHistoryTest(unittest.TestCase):
    """M1-213.4 (check-speed item 4): a pull request reuses the mutation results of its unchanged classes and tests from the history
    that main saved; main always runs every mutant. The history is PIT's own (pitest 1.22.1 is the last version that has one)."""

    def test_history_is_reused_by_pull_requests_only_and_only_while_the_tests_are_unchanged(self) -> None:
        f = Fixture(LAMBDA_STRONG)
        self.addCleanup(f.close)
        rc, out, reduced = f.run("pull_request")  # no history yet: a full run that writes it
        self.assertEqual(rc, 0, out)
        self.assertEqual(reduced, 0, out)
        self.assertTrue(os.path.isfile(f.history()), "the first run wrote no history file")
        rc, out, reduced = f.run("pull_request")
        self.assertEqual(rc, 0, out)
        self.assertGreater(reduced, 0, "the second run did not reuse the first run's results:\n" + out)
        # R1-02: the history above is valid and reusable (it was just reused), so a run on main or a local run that read it would reduce.
        for event in ("push", None):
            rc, out, reduced = f.run(event)
            self.assertEqual(rc, 0, out)
            self.assertEqual(reduced, 0, f"event {event}: a run on main or local reused results of the history:\n" + out)
            self.assertTrue(os.path.isfile(f.history()), f"event {event}: the run wrote no history file")
        self.history_shapes(f)
        # R2-01: a damaged history falls back to a full run (PIT 1.22.1 itself crashes on it). The last runs passed, so the trust file
        # matches the tests and only the shape check can stop the damaged file: without it PIT would read it and fail.
        self.assertTrue(os.path.isfile(f.trust()), "a passing run left no trust file")
        with open(f.history(), "wb") as h:
            h.write(b"not a PIT history file")
        rc, out, reduced = f.run("pull_request")
        self.assertEqual(rc, 0, "a corrupt history file must fall back to a full run:\n" + out)
        self.assertEqual(reduced, 0, out)
        # R1-01: weaken a test body inside its suspend lambda; the test class itself is unchanged, the threshold must still fail.
        f.write_tests(LAMBDA_WEAK)
        rc, out, reduced = f.run("pull_request")
        self.assertNotEqual(rc, 0, "weaker tests passed on a pull request run with history:\n" + out)
        self.assertIn("threshold", out.lower())
        self.assertEqual(reduced, 0, "results were reused although the test classes changed:\n" + out)
        self.assertFalse(os.path.isfile(f.trust()), "a failed run left the history trusted")

    # trace: M2-390.3
    def test_results_found_with_another_plugin_of_ours_are_not_reused(self) -> None:
        """The plugin decides which tests run and how long each may take, so results found with another one may not hold now."""
        f = Fixture(LAMBDA_STRONG)
        self.addCleanup(f.close)
        for _ in range(2):
            rc, out, reduced = f.run("pull_request")
            self.assertEqual(rc, 0, out)
        self.assertGreater(reduced, 0, "nothing was reused, so this test would prove nothing:\n" + out)
        # The same plugin compiled without debug information: other bytes, as after a change of its source.
        with open(os.path.join(f.dir, "build.gradle.kts"), "a", encoding="utf-8") as b:
            b.write('tasks.named<JavaCompile>("pitestPlugin") { options.compilerArgs.add("-g:none") }\n')
        rc, out, reduced = f.run("pull_request")
        self.assertEqual(rc, 0, out)
        self.assertEqual(reduced, 0, "results of another plugin were reused:\n" + out)

    def history_shapes(self, f: Fixture) -> None:
        """R1-03: which files the plugin passes to PIT as history. PIT 1.22.1 crashes on the ones that are refused here."""
        with open(f.history(), encoding="utf-8") as h:
            lines = h.read().splitlines()
        count = int(lines[0])
        classes, results = lines[1 : 1 + count], lines[1 + count :]
        self.assertGreaterEqual(count, 2)
        self.assertGreater(len(results), 0)

        def join(*parts: str) -> str:
            return "\n".join(parts) + "\n"

        no_magic = base64.b64encode(b"hello world").decode()
        shapes = {
            "ok-whole": (True, join(*lines)),
            "ok-no-results": (True, join(str(count), *classes)),
            "ok-no-classes-listed": (True, join("0", *results)),
            "empty": (False, ""),
            "text": (False, join("not a PIT history file")),
            "negative-count": (False, join("-1", *classes, *results)),
            "count-above-the-lines": (False, join(str(count + len(results) + 1), *classes, *results)),
            "cut-in-the-classes": (False, join(str(count), classes[0])),
            "count-above-the-classes": (False, join(str(count + 1), *classes, *results)),
            "count-below-the-classes": (False, join(str(count - 1), *classes, *results)),
            "not-base64": (False, join(*lines, "!!! not base64")),
            "no-serialization-magic": (False, join(*lines, no_magic)),
            "blank-line": (False, join(*lines[:2], "", *lines[2:])),
        }
        for name, (_ok, text) in shapes.items():
            write(os.path.join(f.dir, "shapes", name + ".bin"), text)
        rc, out = gradle(":fakes:historyShapes", init=f.init, env=ci_env(None))
        self.assertEqual(rc, 0, out)
        got = dict(re.findall(r"^SHAPE (\S+)=(true|false)$", out, re.M))
        for name, (ok, _text) in shapes.items():
            self.assertEqual(got.get(name), "true" if ok else "false", f"{name}: the plugin's verdict on this history file\n" + out)


# M2-309: a second file of main classes. Java's hash puts fixture.Box (with its nested Lid) in part 1 of 2 and fixture.MainKt in part 2.
BOX = """package fixture

class Box(private val size: Int) {
    fun fits(x: Int): Boolean = x <= size

    class Lid(private val n: Int) {
        fun twiceN(): Int = n * 2
    }
}
"""
# Kills every mutant of BOX; STRONG_TEST kills MainKt's.
BOX_STRONG = """package fixture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BoxTest {
    @Test
    fun boundary() {
        assertTrue(Box(3).fits(3))
        assertFalse(Box(3).fits(4))
        assertEquals(6, Box.Lid(3).twiceN())
    }
}
"""
BOX_WEAK = """package fixture

import org.junit.jupiter.api.Test

class BoxTest {
    @Test
    fun runs() {
        Box(3).fits(3)
        Box.Lid(3).twiceN()
    }
}
"""

THIRD = """package fixture

fun thrice(x: Int): Int = x * 3
"""
THIRD_TEST = """package fixture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ThirdTest {
    @Test
    fun thrices() {
        assertEquals(9, thrice(3))
    }
}
"""


# trace: M2-309
# trace: M2-390
class PitPartTest(unittest.TestCase):
    """M2-309: `-Ptally.pitest.part=i/n` mutates part i of n of the classes, so CI runs the parts side by side. A class belongs to the
    part its outer class's name hashes to, unless the module gives it a weight (M2-390), so the parts share no mutant and together
    they are the whole run's."""

    def setUp(self) -> None:
        self.f = Fixture(STRONG_TEST)
        self.addCleanup(self.f.close)
        write(os.path.join(self.f.dir, "src", "main", "kotlin", "fixture", "Box.kt"), BOX)
        self.box_tests(BOX_STRONG)

    def box_tests(self, source: str) -> None:
        write(os.path.join(self.f.dir, "src", "test", "kotlin", "fixture", "BoxTest.kt"), source)

    def part(self, value: str | None) -> tuple[int, str, set[tuple[str, ...]]]:
        xml = os.path.join(self.f.dir, "build", "reports", "pitest", "mutations.xml")
        shutil.rmtree(os.path.dirname(xml), ignore_errors=True)
        rc, out, _ = self.f.run(None, *([f"-Ptally.pitest.part={value}"] if value is not None else []))
        if not os.path.isfile(xml):
            return rc, out, set()
        fields = ("mutatedClass", "mutatedMethod", "lineNumber", "mutator", "index")
        return rc, out, {tuple(m.findtext(n, "") for n in fields) for m in ElementTree.parse(xml).getroot()}

    def test_the_parts_share_no_mutant_and_together_they_are_the_whole_run(self) -> None:
        rc, out, whole = self.part(None)
        self.assertEqual(rc, 0, out)
        rc, out, first = self.part("1/2")
        self.assertEqual(rc, 0, out)
        rc, out, second = self.part("2/2")
        self.assertEqual(rc, 0, out)
        self.assertEqual({m[0] for m in first}, {"fixture.Box", "fixture.Box$Lid"})  # a nested class goes with its outer class
        self.assertEqual({m[0] for m in second}, {"fixture.MainKt"})
        self.assertEqual(first & second, set())
        self.assertEqual(first | second, whole)

    def test_the_threshold_holds_in_each_part(self) -> None:
        self.box_tests(BOX_WEAK)
        rc, out, _ = self.part("1/2")
        self.assertNotEqual(rc, 0, out)
        self.assertIn("threshold", out.lower())
        rc, out, _ = self.part("2/2")
        self.assertEqual(rc, 0, out)

    def test_a_part_that_is_not_one_of_the_parts_or_holds_no_class_fails(self) -> None:
        for value, why in (
            ("3/2", "tally.pitest.part"),
            ("0/2", "tally.pitest.part"),
            ("1/2/3", "tally.pitest.part"),
            ("", "tally.pitest.part"),
            ("1/999", "no class"),
        ):
            with self.subTest(value=value):
                rc, out, mutants = self.part(value)
                self.assertNotEqual(rc, 0, out)
                self.assertIn(why, out)
                self.assertEqual(mutants, set())

    def weigh(self, weights: str) -> None:
        with open(os.path.join(self.f.dir, "build.gradle.kts"), "a", encoding="utf-8") as b:
            b.write(f"pitest {{ partWeights.set(mapOf({weights})) }}\n")

    def mutated(self, value: str) -> set[str]:
        rc, out, mutants = self.part(value)
        self.assertEqual(rc, 0, out)
        return {m[0] for m in mutants}

    def test_weighted_classes_go_heaviest_first_to_the_lightest_part_so_far(self) -> None:
        # M2-390: by hash Box is in part 1 and MainKt in part 2. Round-robin would give Third to part 1; the lightest part is 2.
        write(os.path.join(self.f.dir, "src", "main", "kotlin", "fixture", "Third.kt"), THIRD)
        write(os.path.join(self.f.dir, "src", "test", "kotlin", "fixture", "ThirdTest.kt"), THIRD_TEST)
        self.weigh('"fixture.Box" to 5, "fixture.ThirdKt" to 4, "fixture.MainKt" to 10')
        self.assertEqual(self.mutated("1/2"), {"fixture.MainKt"})
        self.assertEqual(self.mutated("2/2"), {"fixture.Box", "fixture.Box$Lid", "fixture.ThirdKt"})

    def test_a_weight_for_a_class_that_is_not_there_moves_nothing(self) -> None:
        self.weigh('"fixture.Gone" to 100')
        rc, out, first = self.part("1/2")
        self.assertEqual(rc, 0, out)
        self.assertIn("partWeights: no class fixture.Gone", out)  # a renamed class must not lose its weight unseen
        self.assertEqual({m[0] for m in first}, {"fixture.Box", "fixture.Box$Lid"})
        self.assertEqual(self.mutated("2/2"), {"fixture.MainKt"})

    def test_equal_weights_are_dealt_by_name_to_the_first_of_equal_parts(self) -> None:
        self.weigh('"fixture.MainKt" to 5, "fixture.Box" to 5')
        self.assertEqual(self.mutated("1/2"), {"fixture.Box", "fixture.Box$Lid"})
        self.assertEqual(self.mutated("2/2"), {"fixture.MainKt"})

    def test_a_weight_that_is_not_positive_fails(self) -> None:
        self.weigh('"fixture.Box" to 0')
        rc, out, mutants = self.part("1/2")
        self.assertNotEqual(rc, 0, out)
        self.assertIn("partWeights: every weight must be positive", out)
        self.assertEqual(mutants, set())


# M2-390.3: one function per question, so that each mutant's line in the report answers it.
SPEC_MAIN = """package fixture

fun unchecked(x: Int): Int = x * 2

fun checkedLast(x: Int): Int = x * 3

fun checkedBySecondSpec(x: Int): Int = x * 5

fun jupiterUnchecked(x: Int): Int = x * 7

fun jupiterCheckedLast(x: Int): Int = x * 9

fun besideASlowTest(x: Int): Int = x * 11

fun slowOnly(x: Int): Int = x * 13

fun caughtByTheCheapSpec(x: Int): Int = x * 17
"""
# The sleeps put the test with the only assertion last in PIT's order (fastest first).
SPEC_TESTS = """package fixture

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class FirstSpec :
    FunSpec({
        test("a") {
            unchecked(3)
            checkedLast(3)
            checkedBySecondSpec(3)
        }
        test("b") {
            unchecked(3)
            checkedLast(3)
        }
        test("c, the only one that checks") {
            unchecked(3)
            Thread.sleep(50)
            checkedLast(3) shouldBe 9
        }
    })

class SecondSpec :
    FunSpec({
        test("d") { unchecked(3) }
        test("e") {
            unchecked(3)
            Thread.sleep(100)
            checkedBySecondSpec(3) shouldBe 15
        }
    })

// The dearer spec has the fastest test, the cheaper one finds the mutant: the cheaper spec runs first, and then nothing else.
class DearSpec :
    FunSpec({
        test("quick") { caughtByTheCheapSpec(3) }
        test("dear") {
            Thread.sleep(500)
            caughtByTheCheapSpec(3)
        }
    })

class CheapSpec :
    FunSpec({
        test("checks") {
            Thread.sleep(50)
            caughtByTheCheapSpec(3) shouldBe 51
        }
    })

// The quick test's mutant runs the slow test too: PIT's timeout must be that of the whole spec, not of one test (4 s and a bit).
class SlowSpec :
    FunSpec({
        test("quick") { besideASlowTest(3) }
        test("slow") {
            slowOnly(3)
            Thread.sleep(5000)
        }
    })
"""
# Jupiter runs exactly the method it is asked for, so none of its units may be left out.
SPEC_JUPITER_TESTS = """package fixture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class JupiterTest {
    @Test
    fun first() {
        jupiterUnchecked(3)
        jupiterCheckedLast(3)
    }

    @Test
    fun second() {
        jupiterUnchecked(3)
        Thread.sleep(50)
        assertEquals(27, jupiterCheckedLast(3))
    }
}
"""


# trace: M2-390.3
class PitOncePerSpecTest(unittest.TestCase):
    """M2-390.3: Kotest answers a request for one test with the whole spec, so PIT ran a spec once per test of it that covers the
    mutant. The plugin now runs each spec once per mutant; what runs, and so each verdict, stays."""

    def test_each_mutant_runs_each_covering_spec_once_and_loses_no_kill(self) -> None:
        f = Fixture(SPEC_TESTS)
        self.addCleanup(f.close)
        with open(os.path.join(f.dir, "build.gradle.kts"), "a", encoding="utf-8") as b:
            b.write("dependencies { testImplementation(libs.kotest.runner); testImplementation(libs.kotest.assertions) }\n")
            b.write("pitest { mutationThreshold.set(0) }\n")
        write(os.path.join(f.dir, "src", "main", "kotlin", "fixture", "Main.kt"), SPEC_MAIN)
        write(os.path.join(f.dir, "src", "test", "kotlin", "fixture", "JupiterTest.kt"), SPEC_JUPITER_TESTS)
        rc, out, _ = f.run(None)
        self.assertEqual(rc, 0, out)
        verdicts: dict[str, set[tuple[str, int]]] = {}
        for m in ElementTree.parse(os.path.join(f.dir, "build", "reports", "pitest", "mutations.xml")).getroot():
            found = (m.get("status", ""), int(m.get("numberOfTestsRun", "0")))
            verdicts.setdefault(m.findtext("mutatedMethod", ""), set()).add(found)
        statuses = {name: {s for s, _ in found} for name, found in verdicts.items()}
        runs = {name: {n for _, n in found} for name, found in verdicts.items()}
        # PIT counts the tests it ran. All 3 tests of one spec and 2 of the other cover it: each once is 5, a run per test 3*3 + 2*2.
        self.assertEqual((statuses["unchecked"], runs["unchecked"]), ({"SURVIVED"}, {5}), out)
        self.assertEqual((statuses["checkedLast"], runs["checkedLast"]), ({"KILLED"}, {3}), out)
        self.assertEqual(statuses["checkedBySecondSpec"], {"KILLED"}, out)
        self.assertEqual((statuses["jupiterUnchecked"], runs["jupiterUnchecked"]), ({"SURVIVED"}, {2}), out)
        self.assertEqual(statuses["jupiterCheckedLast"], {"KILLED"}, out)
        # 1 test, not 3: by their fastest tests the dearer spec would have run first.
        self.assertEqual((statuses["caughtByTheCheapSpec"], runs["caughtByTheCheapSpec"]), ({"KILLED"}, {1}), out)
        # Counted from the quick test alone, the timeout would end the spec and count the mutant as found.
        self.assertEqual(statuses["besideASlowTest"], {"SURVIVED"}, out)


class DomainWiring(unittest.TestCase):
    def test_koverVerify_still_depends_on_domain_pitest(self) -> None:
        rc, out = gradle("koverVerify", "--dry-run")
        self.assertEqual(rc, 0, out)
        self.assertIn(":core:domain:pitest", out)


if __name__ == "__main__":
    unittest.main()
