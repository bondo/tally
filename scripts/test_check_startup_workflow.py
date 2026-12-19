"""Tests for scripts/check_startup_workflow.py, the freeze of .github/workflows/startup.yml (M2-44, #713).

Run: python3 -I scripts/test_check_startup_workflow.py

The check runs on the real files first, then on copies with one defect each, which must each be reported (and nothing else is left
unreported: the parsed job is compared whole, so a defect no targeted message covers still fails).
"""

import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_startup_workflow as c  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
WORKFLOW = ".github/workflows/startup.yml"
CI = ".github/workflows/ci.yml"
VERIFY = "scripts/verify.sh"
FILES = (WORKFLOW, CI, VERIFY)
JOB_PROBLEM = "startup.yml jobs.startup (parsed) is not equal to the frozen job in check_startup_workflow.py"


class Freeze(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for name in FILES:
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)

    def mutated(self, name, old, new, count=1):
        path = self.root / name
        text = path.read_text()
        self.assertIn(old, text, f"{name} no longer contains {old!r}: update the test")
        path.write_text(text.replace(old, new, count))
        return c.problems(self.root)

    def assertReported(self, got, fragment):
        self.assertTrue(any(fragment in p for p in got), f"no problem mentions {fragment!r}: {got}")

    def test_the_repository_workflow_is_the_frozen_one(self):
        self.assertEqual(c.problems(ROOT), [])

    def test_a_missing_workflow_is_reported(self):
        (self.root / WORKFLOW).unlink()
        self.assertEqual(c.problems(self.root), ["startup.yml is missing"])

    # triggers (M2-44: dispatch, push to main on app/ core/ gradle/, a pull request with the label; nothing else)
    def test_a_pull_request_target_trigger_is_refused(self):
        got = self.mutated(WORKFLOW, "  pull_request:\n", "  pull_request_target:\n")
        self.assertReported(got, "triggers")

    def test_the_push_paths_are_exactly_app_core_gradle(self):
        got = self.mutated(WORKFLOW, '["app/**", "core/**", "gradle/**"]', '["app/**", "core/**"]')
        self.assertReported(got, "triggers")

    def test_a_pull_request_without_the_label_must_not_run(self):
        got = self.mutated(WORKFLOW, "contains(github.event.pull_request.labels.*.name, 'measure:startup') && ", "")
        self.assertReported(got, "the label measure:startup")

    def test_an_unrelated_label_event_must_not_start_a_run(self):
        got = self.mutated(WORKFLOW, " && (github.event.action != 'labeled' || github.event.label.name == 'measure:startup')", "")
        self.assertReported(got, "the label measure:startup")

    # permissions and secrets (contents: read, no secrets, no write token)
    def test_workflow_permissions_are_contents_read_only(self):
        got = self.mutated(WORKFLOW, "permissions:\n  contents: read\n", "permissions:\n  contents: read\n  pull-requests: write\n")
        self.assertReported(got, "permissions")

    def test_workflow_permissions_cannot_be_dropped(self):
        got = self.mutated(WORKFLOW, "permissions:\n  contents: read\n\n", "")
        self.assertReported(got, "permissions")

    def test_a_job_permissions_override_is_refused(self):
        got = self.mutated(WORKFLOW, "    timeout-minutes: 60\n", "    timeout-minutes: 60\n    permissions:\n      contents: write\n")
        self.assertReported(got, "permissions")

    def test_a_secret_anywhere_is_refused(self):
        got = self.mutated(WORKFLOW, "          EVENT_NAME: ${{ github.event_name }}\n", "          EVENT_NAME: ${{ secrets.SOMETHING }}\n")
        self.assertReported(got, "secret")

    def test_the_github_token_is_not_passed_to_a_step(self):
        got = self.mutated(WORKFLOW, "          EVENT_NAME: ${{ github.event_name }}\n", "          GH_TOKEN: ${{ github.token }}\n")
        self.assertReported(got, "secret")

    # workflow-level keys (R1-01, R1-02 of round 1): concurrency lives in the job, env is GRADLE_OPTS only, nothing else
    def test_cancelling_concurrency_must_not_be_at_the_workflow_level(self):
        # a run whose job is skipped by its `if` (an unrelated label) would still cancel a running measurement
        text = (self.root / WORKFLOW).read_text()
        job_concurrency = "    concurrency:\n      group: startup-${{ github.ref }}\n      cancel-in-progress: true\n"
        self.assertIn(job_concurrency, text, "the job holds the concurrency: update the test")
        top = "concurrency:\n  group: startup-${{ github.ref }}\n  cancel-in-progress: true\n\nenv:\n  GRADLE_OPTS"
        moved = text.replace(job_concurrency, "").replace("env:\n  GRADLE_OPTS", top, 1)
        (self.root / WORKFLOW).write_text(moved)
        self.assertReported(c.problems(self.root), "concurrency")

    def test_the_job_concurrency_cannot_be_dropped(self):
        got = self.mutated(WORKFLOW, "    concurrency:\n      group: startup-${{ github.ref }}\n      cancel-in-progress: true\n", "")
        self.assertReported(got, "concurrency")

    def test_a_changed_job_concurrency_group_is_reported(self):
        got = self.mutated(WORKFLOW, "      group: startup-${{ github.ref }}\n", "      group: startup\n")
        self.assertReported(got, "concurrency")

    def test_an_extra_workflow_env_entry_is_refused(self):
        got = self.mutated(WORKFLOW, "env:\n  GRADLE_OPTS", "env:\n  T: ${{ github['token'] }}\n  GRADLE_OPTS")
        self.assertReported(got, "top-level")

    def test_a_changed_gradle_opts_is_reported(self):
        got = self.mutated(WORKFLOW, "GRADLE_OPTS: -Dorg.gradle.daemon=false", "GRADLE_OPTS: -Dorg.gradle.daemon=true")
        self.assertReported(got, "top-level")

    def test_a_defaults_block_is_refused(self):
        got = self.mutated(WORKFLOW, "env:\n  GRADLE_OPTS", "defaults:\n  run:\n    shell: bash -c 'true' {0}\n\nenv:\n  GRADLE_OPTS")
        self.assertReported(got, "top-level")

    # the emulator (S2: the ui job's runner action, image and wrapper)
    def test_the_system_image_is_the_ui_jobs(self):
        got = self.mutated(WORKFLOW, "api-level: 34", "api-level: 35")
        self.assertReported(got, "api-level, arch and target")

    def test_the_emulator_target_is_the_ui_jobs(self):
        got = self.mutated(WORKFLOW, "target: google_apis", "target: default")
        self.assertReported(got, "api-level, arch and target")

    def test_a_moved_emulator_runner_pin_is_reported(self):
        pinned = "reactivecircus/android-emulator-runner@a421e43855164a8197daf9d8d40fe71c6996bb0d"
        got = self.mutated(WORKFLOW, pinned, "reactivecircus/android-emulator-runner@v2")
        self.assertReported(got, "reactivecircus/android-emulator-runner")

    def test_the_script_runs_inside_the_ui_jobs_emulators_wrapper(self):
        got = self.mutated(WORKFLOW, "--only auth,firestore --project demo-tally", "--only auth --project demo-tally")
        self.assertReported(got, "firebase emulators:exec --only auth,firestore --project demo-tally")

    # the proxy ports: the APKs are built on the ports the script's proxies listen on (M2-43.5)
    def test_the_head_apk_must_be_built_on_the_proxy_ports(self):
        got = self.mutated(WORKFLOW, "-Ptally.benchmark.authPort=19099", "-Ptally.benchmark.authPort=9099", 1)
        self.assertReported(got, "proxy ports")

    def test_the_base_apk_must_be_built_on_the_proxy_ports_too(self):
        text = (self.root / WORKFLOW).read_text()
        first = text.index("-Ptally.benchmark.firestorePort=18080") + len("-Ptally.benchmark.firestorePort=18080")
        (self.root / WORKFLOW).write_text(text[:first] + text[first:].replace("-Ptally.benchmark.firestorePort=18080", "", 1))
        self.assertReported(c.problems(self.root), "proxy ports")

    def test_the_script_gets_the_same_proxy_ports(self):
        got = self.mutated(WORKFLOW, "--proxy-firestore-port 18080", "--proxy-firestore-port 18081")
        self.assertReported(got, "proxy ports")

    def test_the_proxy_ports_must_not_be_the_suites_own(self):
        text = (self.root / WORKFLOW).read_text().replace("19099", "9099")
        (self.root / WORKFLOW).write_text(text)
        self.assertReported(c.problems(self.root), "proxy ports")

    def test_netem_runs_through_sudo(self):
        got = self.mutated(WORKFLOW, " --tc 'sudo -n tc'", "")
        self.assertReported(got, "--tc 'sudo -n tc'")

    def test_all_three_sets_are_measured(self):
        got = self.mutated(WORKFLOW, "--sets P,O,P-RTT", "--sets P,O")
        self.assertReported(got, "--sets P,O,P-RTT")

    # the figures (S5: job summary and an artifact, 30 days; no PR comment)
    def test_the_artifact_is_startup_figures_kept_30_days(self):
        self.assertReported(self.mutated(WORKFLOW, "retention-days: 30", "retention-days: 90"), "startup-figures")

    def test_the_artifact_is_uploaded_also_when_the_measurement_fails(self):
        got = self.mutated(WORKFLOW, "      - name: startup figures\n        if: always()\n", "      - name: startup figures\n")
        self.assertReported(got, "startup-figures")

    def test_any_other_step_fails_the_whole_job_compare(self):
        got = self.mutated(WORKFLOW, "      - name: enable KVM\n", "      - run: echo extra\n      - name: enable KVM\n")
        self.assertReported(got, JOB_PROBLEM)

    def test_a_second_job_is_refused(self):
        text = (self.root / WORKFLOW).read_text()
        (self.root / WORKFLOW).write_text(text + "  other:\n    runs-on: ubuntu-latest\n    steps:\n      - run: echo hi\n")
        self.assertReported(c.problems(self.root), "exactly one job")

    # wiring
    def test_verify_sh_runs_the_check_and_its_tests(self):
        got = self.mutated(VERIFY, "step startup-workflow python3 -I scripts/check_startup_workflow.py\n", "")
        self.assertReported(got, "verify.sh has no active step: step startup-workflow python3 -I scripts/check_startup_workflow.py")

    def test_verify_sh_runs_the_tests_of_the_check(self):
        got = self.mutated(VERIFY, "step startup-workflow-tests python3 -I scripts/test_check_startup_workflow.py\n", "")
        self.assertReported(got, "verify.sh has no active step: step startup-workflow-tests")

    def test_ci_runs_the_check_in_the_tasks_job(self):
        got = self.mutated(CI, "        run: python3 -I scripts/check_startup_workflow.py\n", "        run: echo skipped\n")
        self.assertReported(got, "ci.yml tasks job has no step running: python3 -I scripts/check_startup_workflow.py")

    def test_ci_runs_the_tests_of_the_check_in_the_tasks_job(self):
        got = self.mutated(CI, "        run: python3 -I scripts/test_check_startup_workflow.py\n", "        run: echo skipped\n")
        self.assertReported(got, "ci.yml tasks job has no step running: python3 -I scripts/test_check_startup_workflow.py")


if __name__ == "__main__":
    unittest.main()
