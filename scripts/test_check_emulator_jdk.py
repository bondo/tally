"""Tests of scripts/check_emulator_jdk.py (M2-382): the Firebase emulators run on the JDK firebase-tools asks for, Gradle keeps its own.
The checker runs on the real files, then on copies with one defect each, which must each be reported.

Run: python3 -I scripts/test_check_emulator_jdk.py
"""

# trace: M2-382

import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_emulator_jdk as c  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
WORKFLOWS = ".github/workflows"
SLOW = f"{WORKFLOWS}/ci-slow.yml"
SETUP = "uses: actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880"


def workflow(*jobs: str) -> str:
    return "on: push\njobs:\n" + "".join(jobs)


def job(name: str, java: str | None, *steps: str) -> str:
    setup = [] if java is None else [f"{SETUP}\n        with: {{ distribution: temurin, java-version: {java} }}"]
    return f"  {name}:\n    runs-on: ubuntu-latest\n    steps:\n" + "".join(f"      - {s}\n" for s in [*setup, *steps])


BOTH = '"25\\n21"'
PATH_STEP = f"run: {c.PATH_RUN}"
GRADLE = "run: ./gradlew test"
EXEC = "run: npx --no-install firebase emulators:exec --only firestore 'jest'"


class Checker(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        shutil.copytree(ROOT / WORKFLOWS, self.root / WORKFLOWS)
        for name in ("scripts/verify.sh", "firebase/package.json"):
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)

    def mutated(self, old: str, new: str, name: str = SLOW) -> list[str]:
        text = (ROOT / name).read_text()
        self.assertIn(old, text, "the mutation must change something")
        (self.root / name).write_text(text.replace(old, new, 1))
        return c.problems(self.root)

    def added(self, text: str) -> list[str]:
        (self.root / WORKFLOWS / "new.yml").write_text(text)
        return [p for p in c.problems(self.root) if p.startswith("new.yml")]

    def assertReported(self, found: list[str], part: str) -> None:
        self.assertTrue(any(part in p for p in found), f"no problem with {part!r} in {found}")

    def test_the_repository_passes(self) -> None:
        self.assertEqual(c.problems(ROOT), [])
        self.assertEqual(c.main(ROOT), 0)

    def test_every_job_that_runs_the_emulators_is_found(self) -> None:
        expected = {
            "ci-slow.yml firebase",
            "ci-slow.yml ui-part",
            "repeat-tests.yml repeat",
            "rules-deploy.yml test",
            "startup.yml startup",
        }
        self.assertEqual(set(c.emulator_jobs(ROOT)), expected)

    def test_the_rules_tests_job_on_the_old_jdk_is_reported(self) -> None:
        found = self.mutated("java-version: 25 }", "java-version: 21 }")
        self.assertReported(found, "ci-slow.yml job firebase: java-version must be 25")
        self.assertEqual(c.main(self.root), 1)

    def test_a_job_with_gradle_needs_both_jdks_with_the_build_one_last(self) -> None:
        for versions in ("21", "25", '"21\\n25"', '"25\\n17"', '"21"'):
            with self.subTest(versions):
                self.assertReported(self.added(workflow(job("a", versions, PATH_STEP, EXEC, GRADLE))), "java-version")

    def test_a_job_with_gradle_and_both_jdks_passes(self) -> None:
        self.assertEqual(self.added(workflow(job("a", BOTH, PATH_STEP, EXEC, GRADLE))), [])

    def test_the_path_step_is_required_before_the_emulators(self) -> None:
        for steps in ((EXEC, GRADLE), (EXEC, PATH_STEP, GRADLE), (GRADLE, 'run: echo "$JAVA_HOME_25_X64/bin" >> "$GITHUB_PATH"', EXEC)):
            with self.subTest(steps):
                self.assertReported(self.added(workflow(job("a", BOTH, *steps))), "before the first emulator step")

    def test_a_skippable_path_step_does_not_count(self) -> None:
        skippable = f"if: always()\n        {PATH_STEP}"
        self.assertReported(self.added(workflow(job("a", BOTH, skippable, EXEC, GRADLE))), "before the first emulator step")

    def test_setup_java_comes_before_the_emulators(self) -> None:
        late = f"{SETUP}\n        with: {{ distribution: temurin, java-version: 25 }}"
        self.assertReported(self.added(workflow(job("a", None, EXEC, late))), "before the first emulator step")

    def test_a_job_without_gradle_needs_only_the_new_jdk(self) -> None:
        self.assertEqual(self.added(workflow(job("a", "25", EXEC))), [])
        self.assertReported(self.added(workflow(job("a", BOTH, EXEC))), "java-version must be 25")

    def test_an_emulator_job_needs_exactly_one_setup_java(self) -> None:
        self.assertReported(self.added(workflow(job("a", None, EXEC))), "exactly one actions/setup-java")
        second = f"{SETUP}\n        with: {{ distribution: temurin, java-version: 21 }}"
        self.assertReported(self.added(workflow(job("a", "25", second, EXEC))), "exactly one actions/setup-java")

    def test_the_emulators_are_found_in_every_form(self) -> None:
        forms = (
            "run: npm test --silent\n        working-directory: firebase",
            "run: cd firebase && npm run renew-fuzz-cases",
            "run: npx firebase emulators:start",
            "run: npm --prefix firebase test",
            "run: npm -C firebase run renew-fuzz-cases",
            "run: npm --prefix=firebase test",
            'uses: reactivecircus/android-emulator-runner@abc\n        with: { script: "firebase emulators:exec x" }',
        )
        for form in forms:
            with self.subTest(form):
                self.assertReported(self.added(workflow(job("a", "21", form))), "java-version")

    def test_other_npm_scripts_start_no_emulator(self) -> None:
        self.assertEqual(self.added(workflow(job("a", None, "run: npm run typecheck --silent", "run: npm ci"))), [])

    def test_a_gradle_job_without_emulators_keeps_the_build_jdk(self) -> None:
        for versions in ("25", '"21\\n25"'):
            with self.subTest(versions):
                self.assertReported(self.added(workflow(job("a", versions, GRADLE))), "Gradle")
        self.assertReported(self.added(workflow(job("a", "25", "uses: gradle/actions/setup-gradle@abc"))), "Gradle")

    def test_an_unreadable_workflow_is_reported(self) -> None:
        self.assertReported(self.added("jobs: [\n"), "unreadable")

    def test_the_wiring_is_checked(self) -> None:
        self.assertReported(self.mutated(f"step emulator-jdk {c.CHECK_CMD}", "true", "scripts/verify.sh"), "verify.sh")
        self.assertReported(self.mutated(f"step emulator-jdk-tests {c.TESTS_CMD}", "true", "scripts/verify.sh"), "verify.sh")
        ci = f"{WORKFLOWS}/ci.yml"
        for cmd in (c.TESTS_CMD, c.CHECK_CMD):
            with self.subTest(cmd):
                (self.root / ci).write_text((ROOT / ci).read_text().replace(f"          {cmd}\n", "", 1))
                self.assertReported(c.problems(self.root), "ci.yml")


if __name__ == "__main__":
    unittest.main()
