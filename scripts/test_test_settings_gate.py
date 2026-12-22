"""Tests for the per-module checkTestSettings Gradle gate (M1-68 part B, PR 320 R2-01). Run: python3 -I scripts/test_test_settings_gate.py

Needs a JDK and the Gradle wrapper, so it is a verify.sh / CI gate self-test (scripts/ci_scope.py), not part of scripts/hooks.
The convention plugins put every Test task on the JUnit Platform with failOnNoDiscoveredTests on, and register checkTestSettings in
every module; every Test task depends on it. The check reads the settings each Test task ends up with, so a module (or a later
configuration block) that turns one off again fails the build, which the guards script's text rule for the move cannot see.
M2-119 (review T-02): JUnit skips a @Test function that returns a value and only warns, so the same check holds every Test task to
failing on that warning, and a probe test shows that the build really fails.
Each bad setting is injected with a Gradle init script (-I) after the module is configured, so no source file changes.
"""

# trace: M2-119

import glob
import os
import subprocess
import tempfile
import time
import unittest
from collections.abc import Callable

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
# M1-213.1 (check-speed item 1): one warm daemon for every build of this test; a cold --no-daemon build is 11 to 22 s, a warm one 1.4 s.
# --daemon wins over CI's GRADLE_OPTS=-Dorg.gradle.daemon=false and the daemon stops itself a minute after the last build, as in
# scripts/test_release_build_gate.py; scripts/test_ci_scope.py WarmDaemonWiring holds every gate script to this definition.
DAEMON = ("--daemon", "-Dorg.gradle.daemon.idletimeout=60000")
MODULES = (":app", ":core:data", ":core:domain", ":core:testing")
# Release unit tests are off (AGP: enableUnitTest = false for release), so each module has these Test tasks.
TEST_TASKS = (":app:testDebugUnitTest", ":core:data:testDebugUnitTest", ":core:domain:test", ":core:testing:test")
GATE_MESSAGE = "must run on the JUnit Platform with failOnNoDiscoveredTests"

# Groovy init script; after each project is configured (so after the convention plugin), %s is applied to the task with that path.
# M1-98: gradle.lifecycle.afterProject, not allprojects/afterEvaluate, which Gradle's isolated projects mode rejects
# (gradle.properties turns it on once M1-124 lands).
INIT = """
gradle.lifecycle.afterProject { p ->
    p.tasks.matching { it.path == '%s' }.configureEach { %s }
}
"""

BAD = {
    "fail-on-no-tests-off": (":core:domain:test", "failOnNoDiscoveredTests.set(false)"),
    "junit4-runner-android-app": (":app:testDebugUnitTest", "useJUnit()"),
    "junit4-runner-android-library": (":core:data:testDebugUnitTest", "useJUnit()"),
    "testng-runner": (":core:testing:test", "useTestNG()"),
    "fail-on-no-tests-off-android-app": (":app:testDebugUnitTest", "failOnNoDiscoveredTests.value(false)"),
    "junit4-runner-jvm-library": (":core:domain:test", "useJUnit()"),
}

# M2-119: the lowest severity of a JUnit discovery issue that fails the run.
CRITICAL = "junit.platform.discovery.issue.severity.critical"
DISCOVERY_MESSAGE = "must fail on JUnit discovery warnings"
LENIENT = {
    "discovery-issues-android-app": (":app:testDebugUnitTest", f"systemProperty('{CRITICAL}', 'ERROR')"),
    "discovery-issues-only-errors-fail": (":core:data:testDebugUnitTest", f"systemProperty('{CRITICAL}', 'ERROR')"),
    "discovery-issues-setting-removed": (":core:testing:test", f"systemProperties.remove('{CRITICAL}')"),
}

# A probe test class compiled into :core:domain's tests from a temporary directory. %s is the rest of the second function; the
# first one always runs, as the class in T-02 did: the skipped function alone would not be noticed.
PROBE = """package probe

import org.junit.jupiter.api.Test

class DiscoveryProbeTest {
    @Test
    fun runs() {}

    @Test
    fun probe()%s
}
"""
PROBE_INIT = """
gradle.lifecycle.afterProject { p ->
    if (p.path == ':core:domain') {
        p.extensions.getByName('kotlin').sourceSets.getByName('test').kotlin.srcDir('%s')
    }
}
"""


def gradle(*args: str, init: tuple[str, str] | None = None, script: str | None = None) -> tuple[int, str]:
    cmd = [os.path.join(ROOT, "gradlew"), "-q", "--console=plain", *DAEMON, *args]
    tmp = None
    if init is not None:
        script = INIT % init
    if script is not None:
        with tempfile.NamedTemporaryFile("w", suffix=".init.gradle", delete=False) as tmp:
            tmp.write(script)
        cmd += ["-I", tmp.name]
    try:
        # Retry only Maven/Gradle 429 (rate limit) so a throttled download is not read as a test failure.
        for attempt in range(5):
            r = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True)
            out = r.stdout + r.stderr
            if "429" in out and "Too Many Requests" in out and attempt < 4:
                time.sleep(10 * (attempt + 1))
                continue
            return r.returncode, out
        raise AssertionError("unreachable: the last attempt returns")
    finally:
        if tmp is not None:
            os.unlink(tmp.name)


def domain_report_paths() -> list[str]:
    return glob.glob(os.path.join(ROOT, "core", "domain", "build", "test-results", "test", "*.xml"))


def domain_reports() -> str:
    """The :core:domain result files: JUnit writes why discovery failed there, not to Gradle's quiet output."""
    text = ""
    for path in domain_report_paths():
        with open(path) as f:
            text += f.read()
    return text


def module_of(task: str) -> str:
    return task.rsplit(":", 1)[0]


class TestSettingsGateTest(unittest.TestCase):
    def test_clean_build_passes_in_every_module(self) -> None:
        rc, out = gradle(*(m + ":checkTestSettings" for m in MODULES))
        self.assertEqual(rc, 0, out)

    def test_every_test_task_depends_on_its_module_check(self) -> None:
        for task in TEST_TASKS:
            with self.subTest(task=task):
                rc, out = gradle(task, "--dry-run")
                self.assertEqual(rc, 0, out)
                self.assertIn(module_of(task) + ":checkTestSettings SKIPPED", out)

    def test_broken_injection_is_not_mistaken_for_gate_rejection(self) -> None:
        # An injection that fails on its own (rc != 0, task path in the error) must not satisfy the negative tests.
        rc, out = gradle(":core:domain:checkTestSettings", init=(":core:domain:test", "failOnNoDiscoveredTests.nope()"))
        self.assertNotEqual(rc, 0, out)
        self.assertNotIn(GATE_MESSAGE, out)
        self.assertNotIn(DISCOVERY_MESSAGE, out)

    def run_probe(self, rest: str) -> tuple[int, str]:
        for path in domain_report_paths():
            os.remove(path)  # an earlier run's reason must not satisfy this one
        with tempfile.TemporaryDirectory() as src:
            with open(os.path.join(src, "DiscoveryProbeTest.kt"), "w") as f:
                f.write(PROBE % rest)
            return gradle(":core:domain:test", "--tests", "probe.DiscoveryProbeTest", script=PROBE_INIT % src)

    def test_a_test_function_that_returns_a_value_fails_the_build(self) -> None:
        rc, out = self.run_probe(": Int = 1")
        self.assertNotEqual(rc, 0, f"the build passed with a test that JUnit skips:\n{out}")
        self.assertIn("must not return a value", domain_reports(), out)

    def test_the_same_probe_without_a_return_value_passes(self) -> None:
        rc, out = self.run_probe(" {}")
        self.assertEqual(rc, 0, out)


def _make(name: str, task: str, statement: str, message: str = GATE_MESSAGE) -> Callable[[unittest.TestCase], None]:
    def test(self: unittest.TestCase) -> None:
        rc, out = gradle(module_of(task) + ":checkTestSettings", init=(task, statement))
        self.assertNotEqual(rc, 0, f"gate accepted {name}:\n{out}")
        self.assertIn(message, out, f"{name} failed for another reason, the gate did not reject it:\n{out}")
        self.assertIn(task, out)

    return test


for _name, (_task, _stmt) in BAD.items():
    setattr(TestSettingsGateTest, "test_fails_on_" + _name.replace("-", "_"), _make(_name, _task, _stmt))
for _name, (_task, _stmt) in LENIENT.items():
    setattr(TestSettingsGateTest, "test_fails_on_" + _name.replace("-", "_"), _make(_name, _task, _stmt, DISCOVERY_MESSAGE))

if __name__ == "__main__":
    unittest.main()
