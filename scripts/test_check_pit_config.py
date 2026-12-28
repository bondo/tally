"""Tests for scripts/check_pit_config.py (M1-05, PLAN P16). Run: python3 -I scripts/test_check_pit_config.py

PIT runs on core/domain with a mutation score floor of 80 (owner decision, issue 15; raise later, never lower), through the tally.pitest
plugin of build-logic (M1-124; gradle-pitest-plugin is incompatible with isolated projects).
The checker reads the build files, so a removed plugin, a lowered or commented-out threshold, or a dropped verify.sh step fails.
"""

import os
import runpy
import types
import unittest
from typing import Any

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, ".."))
c = types.SimpleNamespace(**runpy.run_path(os.path.join(HERE, "check_pit_config.py")))


def read(*parts: str) -> str:
    with open(os.path.join(ROOT, *parts), encoding="utf-8") as f:
        return f.read()


MUTATORS = (
    "CONDITIONALS_BOUNDARY", "INCREMENTS", "INVERT_NEGS", "MATH", "NEGATE_CONDITIONALS",
    "EMPTY_RETURNS", "FALSE_RETURNS", "TRUE_RETURNS", "NULL_RETURNS", "PRIMITIVE_RETURNS",
)  # PIT defaults minus VOID_METHOD_CALLS
GOOD_MUTATORS = "    mutators.set(listOf(" + ", ".join(f'"{m}"' for m in MUTATORS) + "))\n"

GOOD_DOMAIN = (
    "plugins {\n    alias(libs.plugins.tally.pitest)\n}\n"
    "pitest {\n"
    + GOOD_MUTATORS +
    '    targetClasses.set(listOf("dk.bjarkebjarke.tally.domain.*"))\n    mutationThreshold.set(80)\n}\n'
)
GOOD_ROOT = "tasks.named(\"koverVerify\") { dependsOn(\":core:domain:pitest\") }\n"
GOOD_VERIFY = (
    "if [ x ]; then\n  step pit-task-tests python3 -I scripts/test_pit_task.py\n  step mutation gradle :core:domain:pitest\nfi\n"
)
GOOD_PLUGIN = (
    'mainClass.set("org.pitest.mutationtest.commandline.MutationCoverageReport")\n'
    'libs.findLibrary("pitest-command-line").get()\nlibs.findLibrary("pitest-junit5-plugin").get()\n'
    '"--mutators=${mutators.get().joinToString(",")}",\n"--mutationThreshold=${mutationThreshold.get()}",\n"--testPlugin=junit5",\n'
    'providers.environmentVariable("GITHUB_EVENT_NAME").orNull == "pull_request"\n'
    '"--historyInputLocation=${historyFile.get().asFile}",\n"--historyOutputLocation=${historyFile.get().asFile}",\n'
    'doFirst { arguments.prepareHistory() }\ndoLast { arguments.trustHistory() }\n"history.tests.sha256"\n'
    'val trusted = reuseHistory.get() && same && looksLikePitHistory(file)\n'
    '"--mutationUnitSize=$UNIT_SIZE",\nconst val UNIT_SIZE = 20\n'
)
GOOD_DEPENDABOT = (
    "updates:\n  - package-ecosystem: gradle\n    directory: /\n    schedule: { interval: weekly }\n"
    "    ignore:\n      - dependency-name: \"org.pitest:pitest-command-line\"\n        versions: [\">1.22.1\"]\n"
    "  - package-ecosystem: npm\n    directory: /firebase\n"
)
GOOD_CATALOG = (
    '[versions]\npitest = "1.22.1"\n'
    '[libraries]\npitest-command-line = { module = "org.pitest:pitest-command-line", version.ref = "pitest" }\n'
    'pitest-junit5-plugin = { module = "org.pitest:pitest-junit5-plugin", version.ref = "pitestJunit5" }\n'
    '[plugins]\ntally-pitest = { id = "tally.pitest" }\n'
)
GOOD_CI = (
    "  tasks:\n    steps:\n"
    "      - name: pit config tests\n        run: python3 -I scripts/test_check_pit_config.py\n"
    "      - name: pit config\n        run: python3 -I scripts/check_pit_config.py\n"
    "      - name: pit task\n        run: python3 -I scripts/test_pit_task.py\n"
)


class RealFiles(unittest.TestCase):
    def test_repository_is_wired(self) -> None:
        problems = c.problems(
            read("core", "domain", "build.gradle.kts"),
            read("build.gradle.kts"),
            read("scripts", "verify.sh"),
            read(".github", "workflows", "ci.yml"),
            read("build-logic", "src", "main", "kotlin", "PitestPlugin.kt"),
            read("gradle", "libs.versions.toml"),
        )
        self.assertEqual(problems, [])


class Negative(unittest.TestCase):
    def check(
        self, domain: str | None = None, root: str | None = None, verify: str | None = None, ci: str | None = None,
        plugin: str | None = None, catalog: str | None = None,
    ) -> Any:
        return c.problems(
            domain or GOOD_DOMAIN, root or GOOD_ROOT, verify or GOOD_VERIFY, GOOD_CI if ci is None else ci,
            GOOD_PLUGIN if plugin is None else plugin, GOOD_CATALOG if catalog is None else catalog,
        )

    def test_good_fixture_passes(self) -> None:
        self.assertEqual(self.check(), [])

    def test_threshold_below_80_fails(self) -> None:
        for t in ("79", "0", "50"):
            with self.subTest(t=t):
                self.assertTrue(self.check(domain=GOOD_DOMAIN.replace("set(80)", f"set({t})")))

    def test_threshold_above_80_is_allowed(self) -> None:
        self.assertEqual(self.check(domain=GOOD_DOMAIN.replace("set(80)", "set(85)")), [])

    def test_missing_or_commented_threshold_fails(self) -> None:
        self.assertTrue(self.check(domain=GOOD_DOMAIN.replace("    mutationThreshold.set(80)\n", "")))
        self.assertTrue(self.check(domain=GOOD_DOMAIN.replace("mutationThreshold.set(80)", "// mutationThreshold.set(80)")))

    def test_non_literal_threshold_fails(self) -> None:
        self.assertTrue(self.check(domain=GOOD_DOMAIN.replace("set(80)", "set(thr)")))

    def test_missing_plugin_fails(self) -> None:
        self.assertTrue(self.check(domain=GOOD_DOMAIN.replace("alias(libs.plugins.tally.pitest)", "")))
        self.assertTrue(self.check(domain=GOOD_DOMAIN.replace("alias(", "// alias(")))

    def test_gradle_pitest_plugin_is_refused(self) -> None:
        # M1-98: gradle-pitest-plugin 1.19.0 reads rootProject.buildscript, which isolated projects mode rejects.
        old = GOOD_DOMAIN.replace("libs.plugins.tally.pitest", "libs.plugins.pitest")
        self.assertTrue(self.check(domain=old))
        self.assertTrue(self.check(domain=GOOD_DOMAIN + 'plugins { id("info.solidsoft.pitest") }\n'))
        self.assertTrue(self.check(catalog=GOOD_CATALOG + 'pitest = { id = "info.solidsoft.pitest", version.ref = "pitestPlugin" }\n'))

    def test_plugin_must_keep_pit_command_line_junit5_and_the_modules_settings(self) -> None:
        # The task is only as strict as what it passes to PIT: a dropped threshold flag would turn the gate off unseen.
        for needle in (
            "MutationCoverageReport", '"--testPlugin=junit5"', '"--mutationThreshold=${mutationThreshold.get()}"',
            '"--mutators=${mutators.get().joinToString(",")}"', '"pitest-command-line"', '"pitest-junit5-plugin"',
        ):
            with self.subTest(needle=needle):
                self.assertIn(needle, GOOD_PLUGIN)
                self.assertTrue(self.check(plugin=GOOD_PLUGIN.replace(needle, "x")))
                self.assertTrue(self.check(plugin="// " + GOOD_PLUGIN.replace("\n", "\n// ")))
        self.assertTrue(self.check(plugin="--mutationThreshold=0"))

    def test_plugin_must_split_a_class_into_units(self) -> None:
        # M2-390.1: without it one thread gets all the mutants of the largest class, and its part nears the 30-minute limit.
        needle = '"--mutationUnitSize=$UNIT_SIZE"'
        self.assertIn(needle, GOOD_PLUGIN)
        self.assertTrue(self.check(plugin=GOOD_PLUGIN.replace(needle, "x")))
        self.assertTrue(self.check(plugin=GOOD_PLUGIN.replace(needle, "// " + needle)))
        # 0 is PIT's default (a whole class), and a huge unit is the same in effect.
        for value in ("0", "51", "100000"):
            with self.subTest(value=value):
                self.assertTrue(self.check(plugin=GOOD_PLUGIN.replace("UNIT_SIZE = 20", f"UNIT_SIZE = {value}")))
        for value in ("1", "50"):
            with self.subTest(value=value):
                self.assertEqual(self.check(plugin=GOOD_PLUGIN.replace("UNIT_SIZE = 20", f"UNIT_SIZE = {value}")), [])

    def test_catalog_must_list_pit_and_its_junit5_plugin(self) -> None:
        for lib in ("pitest-command-line", "pitest-junit5-plugin"):
            with self.subTest(lib=lib):
                self.assertTrue(self.check(catalog=GOOD_CATALOG.replace(f"{lib} = ", f"{lib}-x = ")))
                self.assertTrue(self.check(catalog=GOOD_CATALOG.replace(f"org.pitest:{lib}", "org.other:" + lib)))
                self.assertTrue(self.check(catalog=GOOD_CATALOG.replace(f"{lib} = ", f"# {lib} = ")))

    def test_kotest_pitest_extension_is_refused(self) -> None:
        # kotest-extensions-pitest 1.2.0 needs Kotest 5 classes (io.kotest.mpp) and crashes the PIT minion on Kotest 6.
        self.assertTrue(self.check(domain=GOOD_DOMAIN + "dependencies { testImplementation(libs.kotest.pitest) }\n"))

    def test_target_must_be_domain_package(self) -> None:
        self.assertTrue(self.check(domain=GOOD_DOMAIN.replace("tally.domain.*", "tally.other.*")))

    def test_avoid_calls_and_exclusions_are_refused(self) -> None:
        # avoidCallsTo drops every mutant on a line that calls the class, so it empties the gate (review R1-02).
        for extra in (
            '    avoidCallsTo.set(setOf("kotlin.jvm.internal.Intrinsics"))\n',
            '    avoidCallsTo.set(setOf("kotlin"))\n',
            '    excludedClasses.set(listOf("dk.bjarkebjarke.tally.domain.*"))\n',
            '    excludedMethods.set(listOf("of"))\n',
            '    excludedTestClasses.set(listOf("*Test"))\n',
        ):
            with self.subTest(extra=extra):
                self.assertTrue(self.check(domain=GOOD_DOMAIN.replace("}\n", extra + "}\n")))

    def test_mutators_are_pinned_and_keep_conditionals(self) -> None:
        no_mutators = GOOD_DOMAIN.replace(GOOD_MUTATORS, "")
        self.assertTrue(self.check(domain=no_mutators))
        self.assertTrue(self.check(domain=GOOD_DOMAIN.replace('"CONDITIONALS_BOUNDARY", ', "")))
        self.assertTrue(self.check(domain=GOOD_DOMAIN.replace('"NEGATE_CONDITIONALS"', '"NEGATE_CONDITIONALS", "VOID_METHOD_CALLS"')))

    def test_every_pinned_mutator_is_required(self) -> None:
        # R2-01: a shrunk list would silently drop arithmetic and return-value mutants.
        for name in MUTATORS:
            with self.subTest(name=name):
                shrunk = GOOD_DOMAIN.replace(f'"{name}", ', "").replace(f', "{name}"', "")
                self.assertNotEqual(shrunk, GOOD_DOMAIN)
                self.assertTrue(self.check(domain=shrunk))

    def test_second_mutators_or_threshold_assignment_is_refused(self) -> None:
        # R3-01: Gradle's Property.set keeps the last value, so a later assignment would override the pinned one unseen.
        shrunk = '    mutators.set(listOf("CONDITIONALS_BOUNDARY"))\n'
        lowered = "    mutationThreshold.set(10)\n"
        for name, bad in (("mutators", GOOD_MUTATORS + shrunk), ("threshold", "    mutationThreshold.set(80)\n" + lowered)):
            with self.subTest(name=name):
                good = GOOD_MUTATORS if name == "mutators" else "    mutationThreshold.set(80)\n"
                self.assertTrue(self.check(domain=GOOD_DOMAIN.replace(good, bad)))

    def test_only_two_conditionals_fails(self) -> None:
        two = GOOD_DOMAIN.replace(GOOD_MUTATORS, '    mutators.set(listOf("CONDITIONALS_BOUNDARY", "NEGATE_CONDITIONALS"))\n')
        self.assertTrue(self.check(domain=two))

    def test_extra_stronger_mutators_are_allowed(self) -> None:
        extra = GOOD_DOMAIN.replace('"MATH", ', '"MATH", "REMOVE_CONDITIONALS_ORDER_ELSE", ')
        self.assertEqual(self.check(domain=extra), [])

    def test_ci_must_run_checker_and_its_tests(self) -> None:
        # R1-03: CI ran neither script, so only verify.sh (not run by pre-push) noticed a removed koverVerify wiring.
        self.assertTrue(self.check(ci=""))
        self.assertTrue(self.check(ci=GOOD_CI.replace("scripts/check_pit_config.py", "scripts/other.py")))
        self.assertTrue(self.check(ci=GOOD_CI.replace("scripts/test_check_pit_config.py", "scripts/other.py")))
        self.assertTrue(self.check(ci=GOOD_CI.replace("scripts/test_pit_task.py", "scripts/other.py")))
        self.assertTrue(self.check(ci=GOOD_CI.replace("run: ", "run: # ")))
        self.assertTrue(self.check(ci=GOOD_CI.replace("run: python3", "run: python3 -c 1; true #")))

    def test_ci_wiring_via_koverVerify_required(self) -> None:
        self.assertTrue(self.check(root="// no wiring\n"))
        self.assertTrue(self.check(root="// " + GOOD_ROOT))

    def test_verify_step_required_and_not_fast_only_skipped(self) -> None:
        self.assertTrue(self.check(verify="step unit-tests gradle test\n"))
        self.assertTrue(self.check(verify="# step mutation gradle :core:domain:pitest\n"))
        self.assertTrue(self.check(verify="step mutation gradle :core:domain:pitest || true\n"))

    def test_verify_must_run_the_fixture_tests_of_the_task(self) -> None:
        # M1-124: the fixture whose surviving mutants fail the task is what proves the threshold works.
        step = "step pit-task-tests python3 -I scripts/test_pit_task.py\n"
        self.assertIn(step, GOOD_VERIFY)
        for bad in (GOOD_VERIFY.replace(step, ""), GOOD_VERIFY.replace("  " + step, "  # " + step),
                    GOOD_VERIFY.replace(step, "step pit-task-tests python3 -I scripts/test_pit_task.py || true\n")):
            with self.subTest(bad=bad):
                self.assertTrue(self.check(verify=bad))

    def test_pit_stays_on_a_version_that_has_its_own_history_and_the_plugin_uses_it(self) -> None:
        # M1-213.4 (owner decision 7541314352): PIT 1.23.0 and later have no history (only ErroringHistoryFactory, which fails a run that
        # asks for one), 1.22.1 is the last that does. A bump past it must fail here, not on the first pull request run.
        for version in ("1.22.1", "1.22.0", "1.21.1", "1.9.11"):
            with self.subTest(version=version):
                self.assertEqual(self.check(catalog=GOOD_CATALOG.replace("1.22.1", version)), [])
        for version in ("1.22.2", "1.23.0", "1.30.2", "2.0.0"):
            with self.subTest(version=version):
                self.assertTrue(self.check(catalog=GOOD_CATALOG.replace("1.22.1", version)))
        self.assertTrue(self.check(catalog=GOOD_CATALOG.replace('pitest = "1.22.1"\n', "")))
        self.assertTrue(self.check(catalog=GOOD_CATALOG.replace('pitest = "1.22.1"', '# pitest = "1.22.1"')))
        # R1-01: results are reused only while the test classes are those of the run that wrote the history.
        for needle in ("--historyInputLocation", "--historyOutputLocation", "GITHUB_EVENT_NAME", "pull_request",
                       "doFirst { arguments.prepareHistory() }", "doLast { arguments.trustHistory() }", "history.tests.sha256",
                       "looksLikePitHistory(file)"):
            with self.subTest(needle=needle):
                self.assertIn(needle, GOOD_PLUGIN)
                self.assertTrue(self.check(plugin=GOOD_PLUGIN.replace(needle, "x")))

    def test_dependabot_may_not_bump_pit_past_the_last_version_with_history(self) -> None:
        self.assertEqual(c.dependabot_problems(GOOD_DEPENDABOT), [])
        self.assertEqual(c.dependabot_problems(read(".github", "dependabot.yml")), [])
        for name, bad in (
            ("no ignore", GOOD_DEPENDABOT.replace("    ignore:\n", "    ignored:\n")),
            ("other dependency", GOOD_DEPENDABOT.replace("pitest-command-line", "pitest-junit5-plugin")),
            ("range starts too high", GOOD_DEPENDABOT.replace(">1.22.1", ">1.30.2")),
            ("no range", GOOD_DEPENDABOT.replace('        versions: [">1.22.1"]\n', "")),
            ("commented out", GOOD_DEPENDABOT.replace("      - dependency-name", "      # - dependency-name")),
            ("not valid yaml", ":\n  - ["),
            ("empty", ""),
        ):
            with self.subTest(name=name):
                self.assertTrue(c.dependabot_problems(bad))


if __name__ == "__main__":
    unittest.main()
