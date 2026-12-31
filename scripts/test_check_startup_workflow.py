"""Tests for scripts/check_startup_workflow.py, the freeze of .github/workflows/startup.yml (M2-44, #713).

Run: python3 -I scripts/test_check_startup_workflow.py

The check runs on the real files first, then on copies with one defect each, which must each be reported (and nothing else is left
unreported: the parsed job is compared whole, so a defect no targeted message covers still fails).
"""

import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs_fixture as fixture  # noqa: E402  # justified: must follow the sys.path insert above
import check_startup_workflow as c  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
WORKFLOW = ".github/workflows/startup.yml"
CI = ".github/workflows/ci.yml"
VERIFY = "scripts/verify.sh"
FILES = (WORKFLOW, CI, VERIFY)
JOB_PROBLEM = "startup.yml jobs.startup (parsed) is not equal to the frozen job in check_startup_workflow.py"


class Freeze(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for name in FILES:
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)
        fixture.single(ROOT, self.root)

    def mutated(self, name: str, old: str, new: str, count: int = 1) -> list[str]:
        path = self.root / name
        text = path.read_text()
        self.assertIn(old, text, f"{name} no longer contains {old!r}: update the test")
        path.write_text(text.replace(old, new, count))
        return c.problems(self.root)

    def assertReported(self, got: list[str], fragment: str) -> None:
        self.assertTrue(any(fragment in p for p in got), f"no problem mentions {fragment!r}: {got}")

    def test_the_repository_workflow_is_the_frozen_one(self) -> None:
        self.assertEqual(c.problems(ROOT), [])

    def test_the_ui_part_job_may_be_in_ci_slow_yml_and_never_in_both(self) -> None:  # trace: M2-206
        fixture.move(self.root, "ui-part")
        self.assertEqual(c.problems(self.root), [])
        self.assertReported(self.mutated(fixture.SLOW, "api-level: ", "api-level: 1"), "must equal the ui-part job's")
        fixture.copy_job(self.root, "ui-part")
        self.assertReported(c.problems(self.root), "job ui-part is in both")

    def test_a_missing_workflow_is_reported(self) -> None:
        (self.root / WORKFLOW).unlink()
        self.assertEqual(c.problems(self.root), ["startup.yml is missing"])

    def test_a_second_job_is_refused(self) -> None:
        text = (self.root / WORKFLOW).read_text()
        (self.root / WORKFLOW).write_text(text + "  other:\n    runs-on: ubuntu-latest\n    steps:\n      - run: echo hi\n")
        self.assertReported(c.problems(self.root), "exactly one job")

    def test_cancelling_concurrency_must_not_be_at_the_workflow_level(self) -> None:
        # R1-01, R2-02: the job keeps its own concurrency, only a workflow-level one is added, and that alone must be refused
        top = "concurrency:\n  group: startup-${{ github.ref }}\n  cancel-in-progress: true\n\nenv:\n  GRADLE_OPTS"
        self.assertReported(self.mutated(WORKFLOW, "env:\n  GRADLE_OPTS", top), "top-level")

    def test_the_base_apk_must_be_built_on_the_proxy_ports_too(self) -> None:
        text = (self.root / WORKFLOW).read_text()
        flag = "-Ptally.benchmark.firestorePort=18080"
        first = text.index(flag) + len(flag)
        (self.root / WORKFLOW).write_text(text[:first] + text[first:].replace(flag, "", 1))
        self.assertReported(c.problems(self.root), "proxy ports")

    def test_each_defect_is_reported(self) -> None:
        env = "env:\n  GRADLE_OPTS"
        job_concurrency = "    concurrency:\n      group: startup-${{ github.ref }}\n      cancel-in-progress: true\n"
        pinned = "reactivecircus/android-emulator-runner@a421e43855164a8197daf9d8d40fe71c6996bb0d"
        label = (
            "(contains(github.event.pull_request.labels.*.name, 'measure:startup') || contains(github.event.pull_request.labels.*.name, 'test:upgrade')) && "
        )
        upgrade_label = " || contains(github.event.pull_request.labels.*.name, 'test:upgrade')"
        unrelated = " && (github.event.action != 'labeled' || github.event.label.name == 'measure:startup' || github.event.label.name == 'test:upgrade')"
        upgrade_added = " || github.event.label.name == 'test:upgrade'"
        permissions = "permissions:\n  contents: read\n"
        event = "          EVENT_NAME: ${{ github.event_name }}\n"
        figures = "      - name: startup figures\n        if: always()\n"
        run_check = "        run: python3 -I scripts/check_startup_workflow.py\n"
        run_tests = "        run: python3 -I scripts/test_check_startup_workflow.py\n"
        run_frames = "        run: python3 -I scripts/test_frame_budget.py\n"
        steps = "python3 -I scripts/check_startup_workflow.py"
        upgrade_tests = "python3 -I scripts/test_startup_upgrade.py"
        cases = [  # (file, old, new, a fragment of the problem it must produce, replacements)
            # triggers: dispatch, push to main on app/ core/ gradle/, a pull request with the label; nothing else
            (WORKFLOW, "  pull_request:\n", "  pull_request_target:\n", "triggers", 1),
            (WORKFLOW, '["app/**", "core/**", "gradle/**"]', '["app/**", "core/**"]', "triggers", 1),
            (WORKFLOW, label, "", "the label measure:startup", 1),
            (WORKFLOW, unrelated, "", "the label measure:startup", 1),
            (WORKFLOW, upgrade_label, "", "test:upgrade", 1),  # M2-61: the label that asks for the upgrade check
            (WORKFLOW, upgrade_added, "", "test:upgrade", 1),
            # permissions and secrets
            (WORKFLOW, permissions, permissions + "  pull-requests: write\n", "permissions", 1),
            (WORKFLOW, permissions + "\n", "", "permissions", 1),
            (WORKFLOW, "    timeout-minutes: 60\n", "    timeout-minutes: 60\n    permissions:\n      contents: write\n", "permissions", 1),
            (WORKFLOW, event, "          EVENT_NAME: ${{ secrets.SOMETHING }}\n", "secret", 1),
            (WORKFLOW, event, "          GH_TOKEN: ${{ github.token }}\n", "secret", 1),
            # workflow-level keys and the job's concurrency (R1-01, R1-02)
            (WORKFLOW, job_concurrency, "", "concurrency", 1),
            (WORKFLOW, "      group: startup-${{ github.ref }}\n", "      group: startup\n", "concurrency", 1),
            (WORKFLOW, env, "env:\n  T: ${{ github['token'] }}\n  GRADLE_OPTS", "top-level", 1),
            (WORKFLOW, "daemon=false", "daemon=true", "top-level", 1),
            (WORKFLOW, env, "defaults:\n  run:\n    shell: bash -c 'true' {0}\n\n" + env, "top-level", 1),
            # the emulator (S2): the ui-part job's runner action, image and wrapper
            (WORKFLOW, "api-level: 34", "api-level: 35", "api-level, arch and target", 1),
            (WORKFLOW, "target: google_apis", "target: default", "api-level, arch and target", 1),
            (WORKFLOW, pinned, "reactivecircus/android-emulator-runner@v2", "reactivecircus/android-emulator-runner", 1),
            (WORKFLOW, "--only auth,firestore --project", "--only auth --project", "firebase emulators:exec --only auth,firestore --project demo-tally", 1),
            (WORKFLOW, "--only auth,firestore --project", "--only auth --project", "firebase emulators:exec --only auth,firestore --project demo-tally", -1),
            # M2-382.1: the emulator is told not to send metrics, and keeps the options the input replaces
            (WORKFLOW, "-no-boot-anim -no-metrics", "-no-boot-anim", JOB_PROBLEM, 1),
            (WORKFLOW, "emulator-options: -no-window ", "emulator-options: ", JOB_PROBLEM, 1),
            # the script: the proxy ports (M2-43.5), netem through sudo (M2-43.2), the three sets
            (WORKFLOW, "-Ptally.benchmark.authPort=19099", "-Ptally.benchmark.authPort=9099", "proxy ports", 1),
            (WORKFLOW, "--proxy-firestore-port 18080", "--proxy-firestore-port 18081", "proxy ports", 1),
            (WORKFLOW, "19099", "9099", "proxy ports", -1),  # the suite's own port, consistently
            (WORKFLOW, " --tc 'sudo -n tc'", "", "--tc 'sudo -n tc'", 1),
            (WORKFLOW, "--sets P,O,P-RTT", "--sets P,O", "--sets P,O,P-RTT", 1),
            # M2-393.1: the phone's Wi-Fi is off before the first suite, a failed switch stops the step, and the figures say so
            (WORKFLOW, "python3 -I scripts/emulator_wifi_off.py && ", "", "Wi-Fi off first", 1),
            (WORKFLOW, "python3 -I scripts/emulator_wifi_off.py && ", "python3 -I scripts/emulator_wifi_off.py ; ", "Wi-Fi off first", 1),
            # M2-393.3: the Wi-Fi may not come back here
            (WORKFLOW, "emulator_wifi_off.py && ", "emulator_wifi_off.py --or-wifi && ", "Wi-Fi off first", 1),
            (WORKFLOW, " --wifi-off", "", "must pass --wifi-off", 1),
            # M2-63: the frame-time budget is the step's second line, on the same ports, and its JSON is in the artifact
            (WORKFLOW, "python3 -I scripts/frame_budget.py", "python3 -I scripts/other.py", "must also run scripts/frame_budget.py", 1),
            (WORKFLOW, "18080 --out $RUNNER_TEMP/startup/frames.json", "18081 --out $RUNNER_TEMP/startup/frames.json", "proxy ports", 1),
            (WORKFLOW, " --out $RUNNER_TEMP/startup/frames.json", " --ceiling-ms 100000 --out $RUNNER_TEMP/startup/frames.json", JOB_PROBLEM, 1),
            (WORKFLOW, "            ${{ runner.temp }}/startup/frames.json\n", "", JOB_PROBLEM, 1),
            # the figures (S5): startup-figures, 30 days, also after a failed run
            (WORKFLOW, "retention-days: 30", "retention-days: 90", "startup-figures", 1),
            (WORKFLOW, figures, "      - name: startup figures\n", "startup-figures", 1),
            # M2-61: the upgrade check runs in the same emulator, the head's version code is above the base's, the base is also built on a push
            (WORKFLOW, " --apk $RUNNER_TEMP/startup/head.apk --base-apk $RUNNER_TEMP/startup/base.apk --base-rev", " --base-rev", JOB_PROBLEM, 1),
            (WORKFLOW, "python3 -I scripts/startup_upgrade.py", "python3 -I scripts/startup_measure.py", "startup_upgrade.py", 1),
            (WORKFLOW, " -Ptally.versionCode=1)", ")", "version code", 1),
            (WORKFLOW, "-Ptally.versionCode=2\n", "\n", "version code", 1),
            (WORKFLOW, "-Ptally.versionCode=2", "-Ptally.versionCode=1", "version code", 1),
            (WORKFLOW, "; a=$?; ", "; ", JOB_PROBLEM, 1),  # a failed measurement must not skip the upgrade check
            (WORKFLOW, 'if [ "$EVENT_NAME" = pull_request ]; then\n', 'if [ "$EVENT_NAME" = push ]; then\n', JOB_PROBLEM, 1),
            # any other step fails the whole-job compare
            (WORKFLOW, "      - name: enable KVM\n", "      - run: echo extra\n      - name: enable KVM\n", JOB_PROBLEM, 1),
            # wiring: verify.sh and ci.yml's tasks job run the check and its tests
            (VERIFY, f"step startup-workflow {steps}\n", "", f"verify.sh has no active step: step startup-workflow {steps}", 1),
            (VERIFY, "step startup-workflow-tests python3", "step startup-workflow-tests echo", "verify.sh has no active step: step startup-workflow-tests", 1),
            (VERIFY, "step frame-budget-tests python3", "step frame-budget-tests echo", "verify.sh has no active step: step frame-budget-tests", 1),
            (VERIFY, f"step startup-upgrade-tests {upgrade_tests}\n", "", "verify.sh has no active step: step startup-upgrade-tests", 1),
            (CI, f"        run: {upgrade_tests}\n", "        run: echo skipped\n", f"ci.yml tasks job has no step running: {upgrade_tests}", 1),
            # R3-02: the summary names each measurement that wrote no result, by its own JSON (frame_budget.py also appends to table.md)
            (WORKFLOW, 'if [ ! -f "$RUNNER_TEMP/startup/startup.json" ]; then', "if false; then", JOB_PROBLEM, 1),
            (WORKFLOW, 'if [ ! -f "$RUNNER_TEMP/startup/frames.json" ]; then', "if false; then", JOB_PROBLEM, 1),
            (CI, run_check, "        run: echo skipped\n", f"ci.yml tasks job has no step running: {steps}", 1),
            (CI, run_tests, "        run: echo skipped\n", "ci.yml tasks job has no step running: python3 -I scripts/test_check_startup_workflow.py", 1),
            (CI, run_frames, "        run: echo skipped\n", "ci.yml tasks job has no step running: python3 -I scripts/test_frame_budget.py", 1),
        ]
        for name, old, new, fragment, count in cases:
            with self.subTest(fragment=fragment, old=old[:40]):
                self.setUp()
                self.assertReported(self.mutated(name, old, new, count), fragment)


class Summary(unittest.TestCase):
    """The job summary step, run for real over a temp dir: it must say which measurement left no result, whatever table.md holds."""

    def summary(self, *written: str) -> str:
        with tempfile.TemporaryDirectory() as tmp:
            startup = Path(tmp, "startup")
            startup.mkdir()
            for name in written:
                (startup / name).write_text("x\n")
            out = Path(tmp, "summary.md")
            env = {"RUNNER_TEMP": tmp, "GITHUB_STEP_SUMMARY": str(out), "PATH": "/usr/bin:/bin"}
            subprocess.run(["bash", "-e", "-c", c.EXPECTED_SUMMARY_RUN], env=env, check=True)
            return out.read_text() if out.exists() else ""

    def test_all_results_present_says_nothing_is_missing(self) -> None:
        text = self.summary("table.md", "startup.json", "frames.json", "upgrade.md")
        self.assertNotIn("No ", text)

    def test_a_failed_startup_measurement_is_named_even_when_the_frame_budget_wrote_the_table(self) -> None:
        text = self.summary("table.md", "frames.json", "upgrade.md")  # frame_budget.py created table.md in append mode
        self.assertIn("No startup figures", text)
        self.assertNotIn("No frame figures", text)

    def test_a_failed_frame_budget_is_named_even_when_the_startup_table_is_there(self) -> None:
        text = self.summary("table.md", "startup.json", "upgrade.md")
        self.assertIn("No frame figures", text)
        self.assertNotIn("No startup figures", text)

    def test_nothing_written_names_every_missing_result(self) -> None:
        text = self.summary()
        for line in ("No startup figures", "No frame figures", "No upgrade result"):
            self.assertIn(line, text)


if __name__ == "__main__":
    unittest.main()
