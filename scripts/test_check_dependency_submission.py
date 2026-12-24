"""Tests for scripts/check_dependency_submission.py (M2-203): our workflow submits the Gradle dependency graph on main only, when a Gradle
input changes, in place of GitHub's automatic submission. Run: python3 -I scripts/test_check_dependency_submission.py

trace: M2-203
"""

import copy
import os
import re
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Callable
from pathlib import Path
from typing import Any

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import check_dependency_submission as c  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
ENV = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}


def is_gradle_input(path: str) -> bool:
    """What the test calls a Gradle input, by name and place, independently of the workflow's path list."""
    name = path.rsplit("/", 1)[-1]
    return (
        name.endswith((".gradle", ".gradle.kts", ".versions.toml", ".lockfile"))
        or name in {"gradle.properties", "gradlew", "gradlew.bat"}
        or path.startswith(("gradle/", "build-logic/", "buildSrc/"))
    )


def uncovered(files: list[str]) -> list[str]:
    return [f for f in files if not any(c.matches(pattern, f) for pattern in c.PATHS)]


def tracked() -> list[str]:
    done = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, check=True, capture_output=True, text=True, env=ENV)
    return [f for f in done.stdout.split("\0") if f]


Change = Callable[[dict[Any, Any]], object]


def job_update(update: dict[str, Any]) -> Change:
    return lambda w: w["jobs"]["submit"].update(update)


def trigger_update(update: dict[str, Any]) -> Change:
    return lambda w: w[True].update(update)


class PathList(unittest.TestCase):
    def test_every_gradle_input_of_the_repository_starts_a_run(self) -> None:
        inputs = [f for f in tracked() if is_gradle_input(f)]
        self.assertEqual(uncovered(inputs), [])

    def test_the_inputs_are_really_there(self) -> None:
        """Guards the test above against reading nothing: the files whose change moves the dependency graph."""
        files = set(tracked())
        settings = (ROOT / "settings.gradle.kts").read_text()
        modules = re.findall(r'"(:[\w:-]+)"', re.search(r"(?m)^include\((.*)\)$", settings).group(1))  # type: ignore[union-attr]  # justified: fails loudly without it
        self.assertGreaterEqual(len(modules), 5)
        wanted = [f"{m.removeprefix(':').replace(':', '/')}/build.gradle.kts" for m in modules]
        wanted += [
            "build.gradle.kts",
            "settings.gradle.kts",
            "gradle.properties",
            "gradle/libs.versions.toml",
            "gradle/patched-dependencies.properties",
            "gradle/verification-metadata.xml",
            "gradle/wrapper/gradle-wrapper.properties",
        ]
        self.assertEqual([f for f in wanted if f not in files or not is_gradle_input(f)], [])
        for included in re.findall(r'includeBuild\("([\w/-]+)"\)', settings):
            sources = [f for f in files if f.startswith(f"{included}/")]
            self.assertTrue(sources, included)
            self.assertEqual(uncovered(sources), [], included)

    def test_the_workflow_itself_starts_a_run(self) -> None:
        self.assertEqual(uncovered([c.WORKFLOW]), [])

    def test_no_pattern_is_dead(self) -> None:
        files = [*tracked(), c.WORKFLOW]
        self.assertEqual([p for p in c.PATHS if not any(c.matches(p, f) for f in files)], [])

    def test_other_files_start_no_run(self) -> None:
        other = ["README.md", "docs/tasks.toml", "app/src/main/kotlin/A.kt", "firebase/package-lock.json", "scripts/verify.sh"]
        self.assertEqual(uncovered(other), other)

    def test_a_new_build_source_directory_would_be_noticed(self) -> None:
        new = ["buildSrc/src/main/kotlin/A.kt", "build-logic/src/main/kotlin/B.kt"]
        self.assertEqual(uncovered(new), ["buildSrc/src/main/kotlin/A.kt"])

    def test_glob_matching_follows_github(self) -> None:
        for pattern, path, want in (
            ("**/*.gradle.kts", "build.gradle.kts", True),
            ("**/*.gradle.kts", "core/data/build.gradle.kts", True),
            ("**/*.gradle.kts", "build.gradle.kts.bak", False),
            ("**/*.gradle.kts", "build.gradle", False),
            ("**/gradle.properties", "gradle.properties", True),
            ("**/gradle.properties", "a/b/gradle.properties", True),
            ("**/gradle.properties", "a/xgradle.properties", False),
            ("gradle/**", "gradle/wrapper/gradle-wrapper.jar", True),
            ("gradle/**", "gradle.properties", False),
            ("gradle/**", "config/gradle/x", False),
            ("gradlew", "gradlew", True),
            ("gradlew", "gradlew.bat", False),
            ("*.gradle", "config/policy.gradle", False),
        ):
            self.assertEqual(c.matches(pattern, path), want, (pattern, path))


class Workflow(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        (self.root / ".github/workflows").mkdir(parents=True)
        self.real = yaml_load.safe_load((ROOT / c.WORKFLOW).read_text())

    def run_on(self, text: str) -> list[str]:
        (self.root / c.WORKFLOW).write_text(text)
        return c.problems(self.root)

    def changed(self, change: Change) -> list[str]:
        workflow = copy.deepcopy(self.real)
        change(workflow)
        self.assertNotEqual(workflow, self.real, "the change changed nothing")
        return self.run_on(yaml.safe_dump(workflow, sort_keys=False))

    def assert_refused(self, word: str, change: Change) -> None:
        found = self.changed(change)
        self.assertTrue(any(word in p for p in found), (word, found))

    def test_the_repository_workflow_passes(self) -> None:
        self.assertEqual(c.problems(ROOT), [])
        self.assertEqual(self.run_on(yaml.safe_dump(self.real, sort_keys=False)), [])

    def test_a_missing_or_unreadable_workflow_fails(self) -> None:
        self.assertTrue(any("missing" in p for p in c.problems(self.root)))
        for text in ("a: [", "- a list\n", ""):
            self.assertTrue(self.run_on(text), repr(text))

    def test_no_trigger_but_push_to_main_and_by_hand(self) -> None:
        # YAML reads the key `on` as True
        for extra in ("pull_request", "pull_request_target", "schedule", "workflow_run"):
            self.assert_refused("trigger", trigger_update({extra: None}))
        self.assert_refused("trigger", lambda w: w[True].pop("workflow_dispatch"))
        self.assert_refused("trigger", lambda w: w[True].pop("push"))
        self.assert_refused("trigger", lambda w: w[True]["push"].pop("branches"))
        self.assert_refused("trigger", lambda w: w[True]["push"].update(branches=["**"]))
        self.assert_refused("trigger", lambda w: w[True]["push"]["branches"].append("m2/**"))
        self.assert_refused("trigger", lambda w: w[True]["push"].pop("paths"))
        self.assert_refused("trigger", lambda w: w[True]["push"]["paths"].pop())
        self.assert_refused("trigger", lambda w: w[True]["push"]["paths"].append("**"))
        self.assert_refused("trigger", lambda w: w[True]["push"].update({"paths-ignore": ["docs/**"]}))

    def test_contents_write_on_the_one_job_only(self) -> None:
        self.assert_refused("workflow permissions", lambda w: w.update(permissions={"contents": "write"}))
        self.assert_refused("workflow permissions", lambda w: w.pop("permissions"))
        for granted in ("write-all", {"contents": "write", "id-token": "write"}, {"contents": "read"}, {}):
            self.assert_refused("job permissions", job_update({"permissions": granted}))
        self.assert_refused("job permissions", lambda w: w["jobs"]["submit"].pop("permissions"))
        self.assert_refused("one job", lambda w: w["jobs"].update(other=copy.deepcopy(w["jobs"]["submit"])))
        self.assert_refused("one job", lambda w: w["jobs"].update(submit_too=w["jobs"].pop("submit")))

    def test_a_run_by_hand_on_another_branch_submits_nothing(self) -> None:
        self.assert_refused("main", lambda w: w["jobs"]["submit"].pop("if"))
        self.assert_refused("main", lambda w: w["jobs"]["submit"].update({"if": "always()"}))

    def test_no_secrets(self) -> None:
        self.assert_refused("secret", lambda w: w["jobs"]["submit"]["steps"][0].update(name="${{ secrets.X }}"))
        self.assert_refused("secret", lambda w: w["jobs"]["submit"].update(secrets="inherit"))
        self.assert_refused("secret", lambda w: w.update(env={"X": "${{ toJSON(secrets) }}"}))

    def test_timeout_bounds(self) -> None:
        for minutes in (1, 60):
            self.assertEqual(self.changed(job_update({"timeout-minutes": minutes})), [], minutes)
        for bad in (0, 61, "20", True):
            self.assert_refused("timeout", job_update({"timeout-minutes": bad}))
        self.assert_refused("timeout", lambda w: w["jobs"]["submit"].pop("timeout-minutes"))

    def test_nothing_else_around_the_job(self) -> None:
        self.assert_refused("top-level", lambda w: w.update(defaults={"run": {"shell": "bash"}}))
        self.assert_refused("top-level", lambda w: w.update(env={"A": "b"}))
        for key, value in (("env", {"A": "b"}), ("container", "x"), ("environment", "x"), ("continue-on-error", True)):
            self.assert_refused("job keys", job_update({key: value}))
        self.assert_refused("ubuntu-latest", lambda w: w["jobs"]["submit"].update({"runs-on": "self-hosted"}))
        self.assert_refused("concurrency", lambda w: w.pop("concurrency"))
        self.assert_refused("concurrency", lambda w: w["concurrency"].update(group="dependency-submission"))

    def steps(self, change: Callable[[list[dict[str, Any]]], object]) -> None:
        self.assert_refused("steps", lambda w: change(w["jobs"]["submit"]["steps"]))

    def test_the_steps_are_frozen(self) -> None:
        self.steps(lambda s: s.append({"run": "echo"}))
        self.steps(lambda s: s.insert(1, {"run": "./gradlew help"}))
        self.steps(lambda s: s.pop())
        self.steps(lambda s: s[0]["with"].update({"persist-credentials": True}))
        self.steps(lambda s: s[0].pop("with"))
        self.steps(lambda s: s[0]["with"].update(ref="refs/pull/1/head"))
        self.steps(lambda s: s[-1].update(uses="someone/dependency-submission@" + "0" * 40))
        self.steps(lambda s: s[-1].update(uses="gradle/actions/dependency-submission@v6"))
        self.steps(lambda s: s[-1].update(uses="gradle/actions/dependency-submission"))
        self.steps(lambda s: s[-1].update({"if": "false"}))
        self.steps(lambda s: s[-1].update({"continue-on-error": True}))
        # the two names GitHub keys a snapshot by: a changed one leaves the automatic submission's last snapshot in the graph
        self.steps(lambda s: s[-1]["env"].update(GITHUB_DEPENDENCY_GRAPH_JOB_CORRELATOR="dependency-submission-submit"))
        self.steps(lambda s: s[-1]["env"].pop("GITHUB_DEPENDENCY_GRAPH_DETECTOR_NAME"))
        # without it our list holds more than the automatic one, and each run of the two replaces the other's
        self.steps(lambda s: s[-1]["env"].pop("DEPENDENCY_GRAPH_EXCLUDE_CONFIGURATIONS"))
        # generate-and-upload would run green and submit nothing
        self.steps(lambda s: s[-1]["with"].update({"dependency-graph": "generate-and-upload"}))
        self.steps(lambda s: s[-1]["with"].update({"dependency-graph-continue-on-failure": True}))

    def test_a_dependabot_bump_of_the_pins_passes(self) -> None:
        def bump(w: dict[Any, Any]) -> None:
            for step in w["jobs"]["submit"]["steps"]:
                step["uses"] = step["uses"].split("@")[0] + "@" + "a" * 40

        self.assertEqual(self.changed(bump), [])

    def test_the_names_and_the_exclusion_are_the_automatic_submissions(self) -> None:
        """gradle/actions lowercases `<workflow>-<job>` and drops all but letters, digits, `_`, `-` (configuration.ts, sanitize)."""
        automatic = re.sub(r"[^a-z0-9_-]", "", "dynamic/dependency-graph/auto-submission-submit-gradle")
        env = self.real["jobs"]["submit"]["steps"][-1]["env"]
        self.assertEqual(env["GITHUB_DEPENDENCY_GRAPH_JOB_CORRELATOR"], automatic)
        self.assertEqual(env["GITHUB_DEPENDENCY_GRAPH_DETECTOR_NAME"], "Automatic Dependency Submission")
        # from the step environment in the automatic run's log
        self.assertEqual(env.get("DEPENDENCY_GRAPH_EXCLUDE_CONFIGURATIONS"), "^detachedConfiguration([0-9]+)$")


class Wiring(unittest.TestCase):
    COMMANDS = ("python3 -I scripts/test_check_dependency_submission.py", "python3 -I scripts/check_dependency_submission.py")

    def test_verify_sh_runs_the_tests_and_the_check(self) -> None:
        lines = [ln.strip() for ln in (ROOT / "scripts/verify.sh").read_text().splitlines()]
        for name, command in zip(("dependency-submission-tests", "dependency-submission"), self.COMMANDS, strict=True):
            self.assertIn(f"step {name} {command}", lines)

    def test_the_ci_tasks_job_runs_both(self) -> None:
        jobs = yaml_load.safe_load(ci_jobs.expand((ROOT / ".github/workflows/ci.yml").read_text()))["jobs"]
        runs = [s.get("run") for s in jobs["tasks"]["steps"]]
        for command in self.COMMANDS:
            self.assertIn(command, runs)


if __name__ == "__main__":
    unittest.main()
