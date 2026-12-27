"""Tests for scripts/check_release_smoke.py, the release smoke build with R8 in CI (M1-33, checklist follow-up 7) and its launch (M2-54).

Run: python3 -I scripts/test_check_release_smoke.py

The check runs on the real files first, then on copies with one defect each, which must each be reported. The Gradle side (a release
build without -Ptally.allowStandInRelease=true still fails) is tested by scripts/test_google_services_release_gate.py.
"""

import json
import shutil
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any, cast

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs_fixture as fixture  # noqa: E402  # justified: must follow the sys.path insert above
import check_release_smoke as c  # noqa: E402  # justified: must follow the sys.path insert above
import check_ui_emulators as ui  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
CI = ".github/workflows/ci.yml"
STATUS = ".github/workflows/status.yml"
VERIFY = "scripts/verify.sh"
SCREENSHOTS = "scripts/screenshots.sh"  # a second shell script that a CI job runs
APP_BUILD = "app/build.gradle.kts"
PROPERTIES = "gradle.properties"
FLAG = "-Ptally.allowStandInRelease=true"
JOB_PROBLEM = c.JOB_PROBLEM


def job_steps() -> list[dict[str, Any]]:
    return cast("list[dict[str, Any]]", c.EXPECTED_JOB["steps"])


def ui_steps() -> list[dict[str, Any]]:
    return cast("list[dict[str, Any]]", ui.EXPECTED_PART["steps"])


def step_named(fragment: str) -> dict[str, Any]:
    return next(s for s in job_steps() if fragment in s.get("name", ""))


def emulator_step(steps: list[dict[str, Any]]) -> dict[str, Any]:
    return next(s for s in steps if str(s.get("uses", "")).startswith("reactivecircus/android-emulator-runner@"))


DRAFT_IF_LINE = "    if: github.event_name != 'pull_request' || github.event.pull_request.draft != true\n"


class LaunchStep(unittest.TestCase):
    """M2-54 (M2.md section 7 F7): the job installs and launches a signed copy of the R8 APK on the emulator."""

    def test_the_emulator_runner_is_pinned_and_configured_as_in_the_ui_job(self) -> None:
        mine, theirs = emulator_step(job_steps()), emulator_step(ui_steps())
        self.assertEqual(mine["uses"], theirs["uses"])
        for key in ("api-level", "arch", "target", "emulator-options"):
            self.assertEqual(mine["with"][key], theirs["with"][key], key)

    def test_kvm_is_enabled_as_in_the_ui_job_and_before_the_emulator(self) -> None:
        kvm = next(s for s in ui_steps() if s.get("name") == "enable KVM")
        mine = [{k: v for k, v in s.items() if k != "if"} for s in job_steps()]  # M2-278: here the step also has the documents condition
        self.assertIn(kvm, mine)
        self.assertLess(mine.index(kvm), job_steps().index(emulator_step(job_steps())))

    def test_python_comes_from_setup_python_with_the_hash_locked_pyyaml_before_the_launch(self) -> None:
        # check_ci_hardening.py requires both of any job that runs python3 (M1-44); the launch script itself needs only the standard library.
        steps = job_steps()
        want = [s for s in ui_steps() if str(s.get("uses", "")).startswith("actions/setup-python@") or "requirements-ci.txt" in s.get("run", "")]
        self.assertEqual(len(want), 2)
        launch = steps.index(emulator_step(steps))
        for step in want:
            self.assertIn(step, steps)
            self.assertLess(steps.index(step), launch)

    def test_the_emulator_runs_release_launch_py_on_the_signed_copy_only(self) -> None:
        script = emulator_step(job_steps())["with"]["script"]
        self.assertEqual(script, "python3 -I scripts/release_launch.py --apk app/build/release-smoke/signed.apk")

    def test_the_order_is_build_unsigned_check_sign_then_launch(self) -> None:
        steps = job_steps()
        runs = [s.get("run", "") for s in steps]
        build = next(i for i, r in enumerate(runs) if "assembleRelease" in r)
        unsigned = next(i for i, r in enumerate(runs) if "-release-unsigned.apk" in r and "apksigner" not in r)
        sign = next(i for i, r in enumerate(runs) if "apksigner" in r)
        launch = steps.index(emulator_step(steps))
        self.assertLess(build, unsigned)
        self.assertLess(unsigned, sign)
        self.assertLess(sign, launch)

    def test_the_signing_key_is_made_in_the_job_with_a_random_password_never_a_secret(self) -> None:
        run = step_named("sign a copy")["run"]
        self.assertIn("keytool -genkeypair", run)
        self.assertIn("openssl rand", run)
        self.assertIn("$RUNNER_TEMP/smoke.jks", run)  # the keystore lives in the runner's temp dir, not in the repository or the build output
        self.assertIn("apksigner", run)
        self.assertIn("verify", run)

    def test_the_password_never_reaches_a_command_line(self) -> None:
        run = step_named("sign a copy")["run"]
        self.assertIn("-storepass:env", run)
        self.assertIn("--ks-pass env:", run)
        self.assertNotIn("pass:", run.replace("--ks-pass env:", "").replace("-storepass:env", ""))

    def test_the_build_output_is_never_overwritten_by_the_signed_copy(self) -> None:
        run = step_named("sign a copy")["run"]
        self.assertIn("--out app/build/release-smoke/signed.apk", run)
        self.assertNotIn("--out app/build/outputs", run)

    def test_no_secret_upload_or_outside_key_appears_in_the_job(self) -> None:
        text = json.dumps([{k: v for k, v in s.items() if k != "name"} for s in job_steps()])  # a step's name is prose, not what runs
        for forbidden in ("secrets.", "upload-artifact", "upload", "KEYSTORE", "storeFile", "signingConfig", "${{"):
            self.assertNotIn(forbidden, text, forbidden)
        self.assertNotIn("env", c.EXPECTED_JOB)

    def test_the_stand_in_flag_is_still_in_this_job_only(self) -> None:
        self.assertIn(c.FLAG, json.dumps(c.EXPECTED_JOB))


class Wiring(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for name in (CI, STATUS, VERIFY, SCREENSHOTS, APP_BUILD, PROPERTIES):
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)
        fixture.single(ROOT, self.root)

    def mutated(self, name: str, old: str, new: str, count: int = 1) -> list[str]:
        path = self.root / name
        text = path.read_text()
        self.assertIn(old, text, f"{name} no longer contains {old!r}: update the test")
        path.write_text(text.replace(old, new, count))
        return c.problems(self.root)

    def append(self, name: str, extra: str) -> list[str]:
        path = self.root / name
        path.write_text(path.read_text() + extra)
        return c.problems(self.root)

    # The real repository, and the smoke job itself.
    def test_the_repository_wiring_is_complete(self) -> None:
        self.assertEqual(c.problems(ROOT), [])

    def test_the_job_may_be_in_ci_slow_yml_and_never_in_both(self) -> None:  # trace: M2-206
        fixture.move(self.root, "pit", "release-smoke")
        self.assertEqual(c.problems(self.root), [])
        flagged = self.mutated(fixture.SLOW, "  pit:\n    name: pit\n", f"  pit:\n    name: pit\n    env:\n      X: {FLAG}\n")
        self.assertIn(c.flag_problem("ci-slow.yml job pit"), flagged)
        flagged = self.mutated(fixture.SLOW, "name: CI slow\n", f"name: CI slow\nrun-name: {FLAG}\n")
        self.assertIn(c.flag_problem("ci-slow.yml workflow-level keys"), flagged)
        self.assertIn(JOB_PROBLEM, self.mutated(fixture.SLOW, ":app:assembleRelease", ":app:assembleDebug"))
        fixture.copy_job(self.root, "release-smoke")
        self.assertIn("job release-smoke is in both ci.yml and ci-slow.yml: it must be in exactly one", c.problems(self.root))

    def test_the_job_builds_release_with_the_flag_and_checks_that_r8_ran(self) -> None:
        runs = [s["run"] for s in job_steps() if "run" in s]
        self.assertIn(f"./gradlew -q --console=plain {FLAG} :app:assembleRelease", runs)
        self.assertTrue(any("mapping.txt" in r for r in runs), "no step checks the R8 mapping file")
        self.assertTrue(any("-release-unsigned.apk" in r for r in runs), "no step checks the unsigned APK")

    def test_the_work_skips_only_on_the_documents_answer(self) -> None:  # trace: M2-278
        skip = "steps.scope.outputs.documents != 'skip'"
        steps = job_steps()
        at = [s.get("id") for s in steps].index("scope")
        self.assertIn("ci_scope.py documents", steps[at]["run"])
        self.assertEqual({s.get("if") for s in steps[at + 1 :]}, {skip})
        build = "      - name: release build with R8"
        for bad in ("steps.scope.outputs.documents == 'run'", "false"):
            with self.subTest(bad):
                self.setUp()
                text = (self.root / CI).read_text()
                start = text.index(build)
                (self.root / CI).write_text(text[:start] + text[start:].replace(skip, bad, 1))
                self.assertEqual(c.problems(self.root), [JOB_PROBLEM])

    def test_no_job_means_no_smoke_build(self) -> None:
        text = (self.root / CI).read_text()
        start = text.index("  release-smoke:\n")
        end = text.index("\n  tasks:\n")  # the job is placed before `tasks`; the next job key ends it
        (self.root / CI).write_text(text[:start] + text[end + 1 :])
        self.assertEqual(c.problems(self.root), ["job release-smoke is in neither ci.yml nor ci-slow.yml: it must be in exactly one", JOB_PROBLEM])

    def test_dropping_the_python_pin_or_its_pyyaml_install_is_reported(self) -> None:
        """#336: any gradlew needs the python pin (check_ci_hardening.py), so the frozen job carries both steps."""
        pin = '      - uses: actions/setup-python@6d4fd22b20465ccc0f7354476588e8df7c9ca0e0 # v7.1.0\n        with: { python-version: "3.13" }\n'
        install = (
            "      - name: PyYAML for the gate scripts (setup-python has none; M1-44)\n"
            "        run: pip install --require-hashes -r scripts/requirements-ci.txt\n"
        )
        nxt = "      - name: does this change need this job? (M2-278)"
        for without in (install + nxt, pin + nxt):
            self.setUp()
            head, job, tail = (self.root / CI).read_text().partition("  release-smoke:\n")  # `screenshots` has the same steps
            self.assertIn(pin + install + nxt, tail)
            (self.root / CI).write_text(head + job + tail.replace(pin + install + nxt, without, 1))
            self.assertEqual(c.problems(self.root), [JOB_PROBLEM])

    def test_the_emulator_options_are_frozen(self) -> None:  # trace: M2-382.1
        step = "\n          script: python3 -I scripts/release_launch.py"
        options = "emulator-options: -no-window -gpu swiftshader_indirect -no-snapshot -noaudio -no-boot-anim -no-metrics"
        for bad in (options.removesuffix(" -no-metrics"), options.replace("-no-window ", "")):
            with self.subTest(bad):
                self.setUp()
                self.assertEqual(self.mutated(CI, options + step, bad + step), [JOB_PROBLEM])

    def test_dropping_the_flag_is_reported(self) -> None:
        self.assertEqual(self.mutated(CI, f"--console=plain {FLAG} :app:assembleRelease", "--console=plain :app:assembleRelease"), [JOB_PROBLEM])

    def test_building_debug_instead_of_release_is_reported(self) -> None:
        self.assertEqual(self.mutated(CI, f"{FLAG} :app:assembleRelease", f"{FLAG} :app:assembleDebug"), [JOB_PROBLEM])

    def test_skipping_r8_is_reported(self) -> None:
        self.assertEqual(self.mutated(CI, ":app:assembleRelease\n", ":app:assembleRelease -x minifyReleaseWithR8\n"), [JOB_PROBLEM])

    def test_a_dry_run_is_reported(self) -> None:
        self.assertEqual(self.mutated(CI, ":app:assembleRelease\n", ":app:assembleRelease --dry-run\n"), [JOB_PROBLEM])

    def test_an_if_on_the_job_is_reported(self) -> None:
        self.assertEqual(self.mutated(CI, "    name: release-smoke\n" + DRAFT_IF_LINE, "    name: release-smoke\n    if: false\n"), [JOB_PROBLEM])

    def test_continue_on_error_is_reported(self) -> None:
        self.assertEqual(self.mutated(CI, "  release-smoke:\n", "  release-smoke:\n    continue-on-error: true\n"), [JOB_PROBLEM])

    def test_an_upload_step_is_reported(self) -> None:
        upload = (
            "      - uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9\n        with: { name: apk, path: app/build/outputs/apk/release }\n"
        )
        marker = "      - name: release build with R8"
        self.assertEqual(self.mutated(CI, marker, upload + marker), [JOB_PROBLEM])

    def test_a_secret_in_the_job_is_reported(self) -> None:
        self.assertEqual(
            self.mutated(CI, "  release-smoke:\n", "  release-smoke:\n    env:\n      KEYSTORE_PASSWORD: ${{ secrets.KEYSTORE_PASSWORD }}\n"),
            [JOB_PROBLEM],
        )

    def test_a_different_runner_is_reported(self) -> None:
        old = "  release-smoke:\n    name: release-smoke\n" + DRAFT_IF_LINE + "    runs-on: ubuntu-latest\n"
        self.assertEqual(self.mutated(CI, old, old.replace("ubuntu-latest", "macos-latest")), [JOB_PROBLEM])

    def test_a_missing_timeout_is_reported(self) -> None:
        old = "  release-smoke:\n    name: release-smoke\n" + DRAFT_IF_LINE + "    runs-on: ubuntu-latest\n    timeout-minutes: 45\n"
        self.assertEqual(self.mutated(CI, old, old.replace("    timeout-minutes: 45\n", "")), [JOB_PROBLEM])

    def test_the_old_thirty_minute_timeout_is_reported_because_the_emulator_needs_forty_five(self) -> None:
        self.assertEqual(c.EXPECTED_JOB["timeout-minutes"], 45)
        text = (self.root / CI).read_text()
        start = text.index("  release-smoke:\n")
        (self.root / CI).write_text(text[:start] + text[start:].replace("timeout-minutes: 45", "timeout-minutes: 30", 1))
        self.assertEqual(c.problems(self.root), [JOB_PROBLEM])

    # The flag is for this one job only (M1-30: any other release build must still fail).
    def test_the_flag_in_another_ci_job_is_reported(self) -> None:
        got = self.mutated(
            CI,
            ":app:assembleDebugAndroidTest -x :core:domain:pitest\n",
            f":app:assembleDebugAndroidTest -x :core:domain:pitest {FLAG}\n",  # M1-213.5
        )
        self.assertEqual(got, [c.flag_problem("ci.yml job unit")])

    def test_the_flag_in_another_workflow_is_reported(self) -> None:
        got = self.append(STATUS, f"# trailing\n      - run: ./gradlew {FLAG} :app:assembleRelease\n")
        self.assertEqual(got, [c.flag_problem("status.yml")])

    def test_the_flag_in_the_workflow_level_env_is_reported(self) -> None:
        # R1-01: a top-level env reaches every job, the smoke job's neighbours included.
        opts = "  GRADLE_OPTS: -Dorg.gradle.daemon=false"
        got = self.mutated(CI, opts + "\n", opts + " -Dorg.gradle.project.tally.allowStandInRelease=true\n")
        self.assertEqual(got, [c.flag_problem("ci.yml workflow-level keys")])

    def test_the_flag_as_a_workflow_level_gradle_env_variable_is_reported(self) -> None:
        got = self.mutated(CI, "env:\n  GRADLE_OPTS:", "env:\n  ORG_GRADLE_PROJECT_tally.allowStandInRelease: 'true'\n  GRADLE_OPTS:")
        self.assertEqual(got, [c.flag_problem("ci.yml workflow-level keys")])

    def test_the_flag_in_another_shell_script_is_reported(self) -> None:
        got = self.append(SCREENSHOTS, f"\n./gradlew {FLAG} :app:assembleRelease\n")
        self.assertEqual(got, [c.flag_problem("scripts/screenshots.sh")])

    def test_the_flag_in_a_composite_action_is_reported(self) -> None:
        # S1-01: a local composite action under .github/actions runs in whatever job uses it.
        action = self.root / ".github/actions/build/action.yml"
        action.parent.mkdir(parents=True, exist_ok=True)
        action.write_text(f"runs:\n  using: composite\n  steps:\n    - run: ./gradlew {FLAG} :app:assembleRelease\n      shell: bash\n")
        self.assertEqual(c.problems(self.root), [c.flag_problem(".github/actions/build/action.yml")])

    def test_a_composite_action_without_the_flag_is_not_reported(self) -> None:
        action = self.root / ".github/actions/build/action.yaml"
        action.parent.mkdir(parents=True, exist_ok=True)
        action.write_text("runs:\n  using: composite\n  steps:\n    - run: ./gradlew :app:assembleDebug\n      shell: bash\n")
        self.assertEqual(c.problems(self.root), [])

    def test_the_flag_in_a_comment_of_another_shell_script_is_not_reported(self) -> None:
        self.assertEqual(self.append(SCREENSHOTS, f"\n# only the release-smoke job passes {FLAG}\n"), [])

    def test_a_shell_script_in_a_subdirectory_is_scanned_too(self) -> None:
        hook = self.root / "scripts/hooks/extra.sh"
        hook.parent.mkdir(parents=True, exist_ok=True)
        hook.write_text(f"gradlew {FLAG}\n")
        self.assertEqual(c.problems(self.root), [c.flag_problem("scripts/hooks/extra.sh")])

    def test_the_flag_in_verify_sh_is_reported(self) -> None:
        got = self.append(VERIFY, f"step release gradle {FLAG} :app:assembleRelease\n")
        self.assertEqual(got, [c.flag_problem("scripts/verify.sh")])

    def test_the_flag_in_gradle_properties_is_reported(self) -> None:
        got = self.append(PROPERTIES, "\ntally.allowStandInRelease=true\n")
        self.assertEqual(got, [c.flag_problem("gradle.properties")])

    def test_the_flag_in_a_comment_is_not_reported(self) -> None:
        self.assertEqual(self.append(VERIFY, f"# the CI smoke build passes {FLAG}\n"), [])

    # The release variant must really run R8, or the smoke build proves nothing.
    def test_turning_r8_off_for_release_is_reported(self) -> None:
        got = self.mutated(APP_BUILD, "isMinifyEnabled = true", "isMinifyEnabled = false")
        self.assertEqual(got, [c.MINIFY_PROBLEM])

    def test_a_missing_release_build_type_is_reported(self) -> None:
        got = self.mutated(APP_BUILD, "        release {\n", "        staging {\n")
        self.assertEqual(got, [c.MINIFY_PROBLEM])

    # M2-54: the launch is part of the frozen job.
    def test_dropping_the_launch_step_is_reported(self) -> None:
        got = self.mutated(CI, "python3 -I scripts/release_launch.py --apk app/build/release-smoke/signed.apk", "true")
        self.assertEqual(got, [JOB_PROBLEM])

    def test_launching_the_unsigned_output_instead_of_the_signed_copy_is_reported(self) -> None:
        got = self.mutated(CI, "--apk app/build/release-smoke/signed.apk", "--apk app/build/outputs/apk/release/app-release-unsigned.apk")
        self.assertEqual(got, [JOB_PROBLEM])

    def test_a_different_emulator_api_level_is_reported(self) -> None:
        text = (self.root / CI).read_text()
        start = text.index("  release-smoke:\n")
        end = text.index("\n  tasks:\n")
        job = text[start:end].replace("api-level: 34", "api-level: 35")
        self.assertNotEqual(job, text[start:end], "the job has no api-level 34: update the test")
        (self.root / CI).write_text(text[:start] + job + text[end:])
        self.assertEqual(c.problems(self.root), [JOB_PROBLEM])

    def test_a_secret_in_the_signing_step_is_reported(self) -> None:
        got = self.mutated(CI, "SMOKE_KEY_PASSWORD=$(openssl rand -hex 16)", "SMOKE_KEY_PASSWORD=${{ secrets.RELEASE_KEY_PASSWORD }}")
        self.assertEqual(got, [JOB_PROBLEM])

    def test_an_upload_of_the_signed_copy_is_reported(self) -> None:
        upload = (
            "      - uses: actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9\n"
            "        with: { name: apk, path: app/build/release-smoke/signed.apk }\n"
        )
        marker = "      - name: enable KVM\n"
        text = (self.root / CI).read_text()
        start = text.index("  release-smoke:\n")
        at = text.index(marker, start)
        (self.root / CI).write_text(text[:at] + upload + text[at:])
        self.assertEqual(c.problems(self.root), [JOB_PROBLEM])

    def test_enabling_the_kvm_only_in_the_ui_job_is_reported(self) -> None:
        text = (self.root / CI).read_text()
        start = text.index("  release-smoke:\n")
        end = text.index("\n  tasks:\n")
        job = text[start:end]
        at = job.index("      - name: enable KVM\n")
        stop = job.index("      - ", at + 10)
        (self.root / CI).write_text(text[:start] + job[:at] + job[stop:] + text[end:])
        self.assertEqual(c.problems(self.root), [JOB_PROBLEM])

    # Wiring: verify.sh and the tasks job run the check and its tests.
    def test_verify_sh_must_run_the_tests_and_the_check(self) -> None:
        for step in c.VERIFY_STEPS:
            got = self.mutated(VERIFY, step + "\n", "")
            self.assertEqual(got, [f"verify.sh has no active step: {step}"])
            self.setUp()

    def test_a_commented_out_verify_step_is_reported(self) -> None:
        step = c.VERIFY_STEPS[1]
        self.assertEqual(self.mutated(VERIFY, step + "\n", "# " + step + "\n"), [f"verify.sh has no active step: {step}"])

    def test_the_tasks_job_must_run_the_tests_and_the_check(self) -> None:
        for cmd in (c.TESTS_CMD, c.LAUNCH_TESTS_CMD, c.CHECK_CMD):
            got = self.mutated(CI, f"        run: {cmd}\n", "        run: true\n")
            self.assertEqual(got, [f"ci.yml tasks job has no step running: {cmd}"])
            self.setUp()


if __name__ == "__main__":
    unittest.main()
