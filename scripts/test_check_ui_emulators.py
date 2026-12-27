"""Tests for scripts/check_ui_emulators.py, the wiring of the Auth and Firestore emulators behind the `ui` job (M1-02, #254, M2-260).

Run: python3 -I scripts/test_check_ui_emulators.py

The check runs on the real files first, then on copies with one defect each, which must each be reported.
"""

import json
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs_fixture as fixture  # noqa: E402  # justified: must follow the sys.path insert above
import check_ui_emulators as c  # noqa: E402  # justified: must follow the sys.path insert above
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import coverage_impact  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
CI = ".github/workflows/ci.yml"
VERIFY = "scripts/verify.sh"
FIREBASE = "firebase/firebase.json"
HELPER = "core/testing-android/src/main/kotlin/dk/bjarkebjarke/tally/testing/android/EmulatorRest.kt"
SMOKE = "core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/data/EmulatorSmokeTest.kt"
BUILD = "core/data/build.gradle.kts"
PLUGIN = "build-logic/src/main/kotlin/Conventions.kt"
SETTINGS = "settings.gradle.kts"
PD_BUILD = "processdeath/build.gradle.kts"
PD_TEST = "processdeath/src/main/kotlin/dk/bjarkebjarke/tally/processdeath/CreateAccountSurvivalTest.kt"
SELF_INSTRUMENTING = 'experimentalProperties["android.experimental.self-instrumenting"] = true'
PD_TASK = ":processdeath:connectedBenchmarkAndroidTest"
ARG = "-Pandroid.testInstrumentationRunnerArguments."
TIMES_IF = "        if: steps.scope.outputs.emulator != 'skip' && !startsWith(matrix.part, 'data-')\n"
EXEC = "firebase emulators:exec --only auth,firestore --project demo-tally"
# reactivecircus/android-emulator-runner v2.38.0's default `emulator-options`, which the input replaces as a whole
RUNNER_DEFAULTS = "-no-window -gpu swiftshader_indirect -no-snapshot -noaudio -no-boot-anim"


class Wiring(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for name in (CI, VERIFY, FIREBASE, HELPER, SMOKE, BUILD, PLUGIN, SETTINGS, PD_BUILD, PD_TEST):
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)
        fixture.single(ROOT, self.root)

    def mutated(self, name: str, old: str, new: str, count: int = 1) -> list[str]:
        path = self.root / name
        text = path.read_text()
        self.assertIn(old, text, f"{name} no longer contains {old!r}: update the test")
        # M2-309: `pit-part` and `pit`, above, share lines with `ui-part` and `ui`, so a workflow is changed from `ui-part` on.
        start = max(text.find("  ui-part:\n"), 0)
        if old not in text[start:]:
            start = 0
        path.write_text(text[:start] + text[start:].replace(old, new, count))
        return c.problems(self.root)

    def test_the_repository_wiring_is_complete(self) -> None:
        self.assertEqual(c.problems(ROOT), [])

    def test_the_ui_job_may_be_in_ci_slow_yml_and_never_in_both(self) -> None:  # trace: M2-206
        fixture.move(self.root, "ui-part", "ui")
        self.assertEqual(c.problems(self.root), [])
        self.assertEqual(self.mutated(fixture.SLOW, "api-level: ", "api-level: 1"), [c.PART_PROBLEM])
        for job in ("ui-part", "ui"):
            fixture.copy_job(self.root, job)
            self.assertIn(f"job {job} is in both ci.yml and ci-slow.yml: it must be in exactly one", c.problems(self.root))

    def test_firebase_json_must_start_the_auth_emulator(self) -> None:
        path = self.root / FIREBASE
        config = json.loads(path.read_text())
        del config["emulators"]["auth"]
        path.write_text(json.dumps(config))
        self.assertEqual(c.problems(self.root), ["firebase.json has no emulators.auth entry with a host and a port"])

    def test_firebase_json_must_start_the_firestore_emulator(self) -> None:
        path = self.root / FIREBASE
        config = json.loads(path.read_text())
        del config["emulators"]["firestore"]
        path.write_text(json.dumps(config))
        self.assertEqual(c.problems(self.root), ["firebase.json has no emulators.firestore entry with a host and a port"])

    def test_the_auth_port_must_match_the_one_the_tests_use(self) -> None:
        got = self.mutated(FIREBASE, '"port": 9099', '"port": 9199')
        self.assertEqual(got, ["firebase.json emulators.auth port 9199 differs from AUTH_PORT 9099 in EmulatorRest.kt"])

    def test_the_firestore_port_must_match_the_one_the_tests_use(self) -> None:
        got = self.mutated(HELPER, "FIRESTORE_PORT = 8080", "FIRESTORE_PORT = 8081")
        self.assertEqual(got, ["firebase.json emulators.firestore port 8080 differs from FIRESTORE_PORT 8081 in EmulatorRest.kt"])

    def test_the_project_must_be_demo_tally(self) -> None:
        got = self.mutated(HELPER, 'PROJECT_ID = "demo-tally"', 'PROJECT_ID = "other-project"')
        self.assertEqual(got, ["EmulatorRest.kt PROJECT_ID must be demo-tally (a demo- project never reaches the real Firebase)"])

    def test_the_ui_part_job_is_exactly_the_pinned_one(self) -> None:
        # Fail closed (R1-01, R2-01, R2-02, R3-01): the parsed job must equal EXPECTED_PART, so no deny list can be bypassed.
        tasks = ":core:data:connectedDebugAndroidTest"
        gradle = "--console=plain ${{ matrix.tasks }}"
        dirs = "${{ matrix.outputs }}"
        mutations = {
            "no emulators:exec": (EXEC, "echo"),
            "only firestore": ("--only auth,firestore", "--only firestore"),
            "another project": ("--project demo-tally", "--project other-project"),
            "no tests of the part": (" ${{ matrix.tasks }}", ""),
            "no app tests": (":app:connectedDebugAndroidTest", ":app:assembleDebugAndroidTest"),
            "dry run": (gradle, "--dry-run " + gradle),
            "short dry run": (gradle, "-m " + gradle),
            "excluded task": (gradle, f"{gradle} -x {tasks}"),
            "extra task": (":app:connectedDebugAndroidTest", ":app:connectedDebugAndroidTest :app:assembleRelease"),
            "echo for gradle": ("./gradlew --console=plain", "echo --console=plain"),
            "semicolon for &&": ("&& ./gradlew", "; ./gradlew"),
            "fallback exits 0": ("; false)", ")"),
            "fallback exit 0 at the end": ("; false)", "; exit 0)"),
            "fallback exit 0 first": ("(python3 -I scripts/failing_tests.py", "(exit 0; python3 -I scripts/failing_tests.py"),
            "fallback reads no results": (" --summary $GITHUB_STEP_SUMMARY " + dirs, " --summary $GITHUB_STEP_SUMMARY"),
            "fallback prints no summary": (" --summary $GITHUB_STEP_SUMMARY", ""),
            "second fallback": ("; false)", "; false) || (true)"),
            "|| true": (gradle, gradle + " || true"),
            "trailing true": ('; false)"', '; false)" ; true'),
            "trailing pipe": ('; false)"', '; false)" | tee /dev/null'),
            "block scalar": ("script: cd firebase", "script: |\n            cd firebase"),
            "runner swapped for another action": ("reactivecircus/android-emulator-runner@", "actions/checkout@"),
            "pre-emulator-launch-script": ("          target: google_apis\n", "          target: google_apis\n          pre-emulator-launch-script: x\n"),
            "extra step": ("      - name: enable KVM\n", "      - run: printf x > gradlew\n      - name: enable KVM\n"),
            "quoted if on the runner": ("        with:\n          api-level", '        "if": false\n        with:\n          api-level'),
            "if on a step": ("      - name: enable KVM\n", "      - name: enable KVM\n        if: github.event_name == 'push'\n"),
            "continue-on-error": ("      - name: enable KVM\n", "      - name: enable KVM\n        continue-on-error: true\n"),
            "needs a skipped job": ("    name: ui-part\n", "    name: ui-part\n    needs: [never]\n"),
            "quoted if on the job": (
                "    name: ui-part\n    if: github.event_name != 'pull_request' || github.event.pull_request.draft != true\n",
                "    name: ui-part\n    'if': false\n",
            ),
            "no npm ci": ("run: npm ci --ignore-scripts --silent\n      - name: enable KVM", "run: npm install --silent\n      - name: enable KVM"),
            "npm ci runs install scripts": (
                "run: npm ci --ignore-scripts --silent\n      - name: enable KVM",
                "run: npm ci --silent\n      - name: enable KVM",
            ),
            # M2-97: the connected test report is uploaded when the ui-part job fails.
            "no report upload": ("      - name: connected test reports\n", "      - name: other\n"),
            "report upload only on success": ("      - name: connected test reports\n        if: failure()\n", "      - name: connected test reports\n"),
            "report upload skips the app report": ("            app/build/reports/androidTests\n", ""),
            "report upload skips the data report": ("            core/data/build/reports/androidTests\n", ""),
            "report upload fails on a missing report": (
                "            processdeath/build/outputs/androidTest-results\n          if-no-files-found: ignore\n",
                "            processdeath/build/outputs/androidTest-results\n          if-no-files-found: error\n",
            ),
            # M2-64: the process-death module runs in the same emulators:exec, and its results are read on failure. M2-393: in a part of its own,
            # as R8 on the build it tests ran beside the app's first tests and made them take twice as long.
            "no process-death tests": (PD_TASK, ":processdeath:assembleBenchmark"),
            "process-death tests in the app's part": (":app:connectedDebugAndroidTest", f":app:connectedDebugAndroidTest {PD_TASK}"),
            "process-death task is the debug one": (PD_TASK, ":processdeath:connectedDebugAndroidTest"),
            "the process-death part names other results": ("outputs: processdeath/build/outputs", "outputs: app/build/outputs"),
            "report upload skips the process-death report": ("            processdeath/build/reports/androidTests\n", ""),
            # M2-242.1 (#1466): the per-test logcat of every module, and one artifact per part and attempt.
            "report upload skips the app logcat": ("            app/build/outputs/androidTest-results\n", ""),
            "report upload skips the data logcat": ("            core/data/build/outputs/androidTest-results\n", ""),
            "report upload skips the process-death logcat": ("            processdeath/build/outputs/androidTest-results\n", ""),
            "a re-run cannot upload its logcat": ("${{ matrix.part }}-${{ github.run_attempt }}", "${{ matrix.part }}"),
            # M2-120.2: the connect retries are shown on every run, from all three modules.
            "no retry report": ("scripts/emulator_retries.py", "scripts/nothing.py"),
            "retry report only on failure": (
                "a passing one)\n        if: always() && steps.scope.outputs.emulator != 'skip'\n",
                "a passing one)\n        if: failure()\n",
            ),
            "retry report reads nothing": ('"$GITHUB_STEP_SUMMARY" ' + dirs, '"$GITHUB_STEP_SUMMARY"'),
            # M2-260: the parts, and the check of each half after its run.
            "the first failed part cancels the others": ("fail-fast: false", "fail-fast: true"),
            "an app part that is no part": ("[data-1, data-2, app, processdeath]", "[data-1, data-2, processdeath]"),
            "a process-death part that is no part": ("[data-1, data-2, app, processdeath]", "[data-1, data-2, app]"),
            "a half in an exclude": ("        include:\n", "        exclude: [{ part: data-2 }]\n        include:\n"),
            "one artifact name for all parts": ("connected-test-reports-${{ matrix.part }}", "connected-test-reports"),
            "no check of the half": ("run: python3 -I scripts/ui_halves.py", "run: python3 -I scripts/nothing.py"),
            "the check of the half is skipped": ("&& startsWith(matrix.part, 'data-')", "&& !startsWith(matrix.part, 'data-')"),
            "the check of the half reads other arguments": ("          TASKS: ${{ matrix.tasks }}\n", "          TASKS: x\n"),
            # M2-149.1: each half collects its coverage and hands it to `ui`; one that is not there fails the half.
            "no coverage flag": (" -Ptally.deviceCoverage=true", ""),
            "one coverage name for both halves": ("name: device-coverage-${{ matrix.part }}", "name: device-coverage"),
            "a half without coverage passes": ("          if-no-files-found: error\n", "          if-no-files-found: ignore\n"),
            "the coverage of another module": ("path: core/data/build/outputs/code_coverage", "path: app/build/outputs/code_coverage"),
            "a re-run cannot replace its coverage": ("          overwrite: true\n", ""),
            # M2-260.1.2: the app part prints what its tests' time went on.
            "no times of the app and process-death parts": ("scripts/ui_halves.py --times", "scripts/nothing.py --times"),
            "the times of nothing": ("--times ${{ matrix.outputs }}", "--times"),
            "the times are for the data halves": (TIMES_IF, TIMES_IF.replace("!starts", "starts")),
            "the times are read also on a skip": (TIMES_IF, "        if: \"!startsWith(matrix.part, 'data-')\"\n"),
            # M2-382.1: the emulator is told not to send metrics, and keeps the options the input replaces.
            "the metrics question is unanswered": ("-no-boot-anim -no-metrics", "-no-boot-anim"),
            "a default emulator option is lost": ("emulator-options: -no-window ", "emulator-options: "),
            # M2-382: firebase-tools takes `java` from PATH, Gradle takes JAVA_HOME (the last version listed).
            "no JDK for the emulators": ("            25\n            21\n", "            21\n"),
            "the emulators' JDK is the build's too": ("            25\n            21\n", "            21\n            25\n"),
            "the emulators stay on the build's JDK": ('echo "$JAVA_HOME_25_X64/bin" >> "$GITHUB_PATH"', "true"),
            # M2-393: the emulator's disk image is in memory, mounted before the emulator makes it; a mount that fails fails the part.
            "the emulator's disk is the runner's": ("          sudo mount -t tmpfs", "          echo sudo mount -t tmpfs"),
            "the disk is mounted elsewhere": ('tmpfs "$HOME/.android/avd"', 'tmpfs "$HOME/.android/other"'),
            "a failed mount passes": ('tmpfs "$HOME/.android/avd"\n', 'tmpfs "$HOME/.android/avd" || true\n'),
            "no figure of what the disk took": ('df -m "$HOME/.android/avd"', "true"),
            "no ui-part job": ("  ui-part:\n    name: ui-part\n", "  ui2:\n    name: ui-part\n"),
        }
        for name, (old, new) in mutations.items():
            with self.subTest(name):
                fixture.single(ROOT, self.root)
                placed = ["job ui-part is in neither ci.yml nor ci-slow.yml: it must be in exactly one"] if name == "no ui-part job" else []
                self.assertEqual(self.mutated(CI, old, new), [*placed, c.PART_PROBLEM])

    # trace: M2-393
    def test_the_emulators_disk_is_in_memory_before_the_emulator_starts(self) -> None:
        # Read from the real workflow: after the emulator has made its disk, a mount would hide it.
        _name, text, _placed = ci_jobs.find(ci_jobs.read(ROOT), "ui-part")
        steps = yaml_load.safe_load(text)["jobs"]["ui-part"]["steps"]
        mounts = [i for i, s in enumerate(steps) if "mount -t tmpfs" in str(s.get("run"))]
        emulator = [i for i, s in enumerate(steps) if str(s.get("uses", "")).startswith("reactivecircus/android-emulator-runner@")]
        self.assertEqual((len(mounts), len(emulator)), (1, 1))
        self.assertLess(mounts[0], emulator[0])

    # trace: M2-382.1
    def test_every_emulator_of_every_workflow_answers_the_metrics_question(self) -> None:
        # Read from the real workflows, so a job no frozen check covers is seen too.
        options = {}
        for path in sorted((ROOT / ".github/workflows").glob("*.y*ml")):
            for name, job in yaml_load.safe_load(path.read_text())["jobs"].items():
                for i, step in enumerate(job.get("steps", [])):
                    if str(step.get("uses", "")).startswith("reactivecircus/android-emulator-runner@"):
                        options[f"{path.name} {name} step {i}"] = step["with"].get("emulator-options")
        self.assertGreaterEqual(len(options), 4, "the emulator jobs are not found")
        self.assertEqual(options, dict.fromkeys(options, f"{RUNNER_DEFAULTS} -no-metrics"))

    # trace: M2-242.1
    def test_a_failed_part_uploads_the_logcat_of_every_output_directory_it_runs(self) -> None:
        # Read from the real workflow, not from EXPECTED_PART: a module added to a part must add its logcat too.
        _name, text, _placed = ci_jobs.find(ci_jobs.read(ROOT), "ui-part")
        job = yaml_load.safe_load(text)["jobs"]["ui-part"]
        uploads = [s for s in job["steps"] if s.get("name") == "connected test reports"]
        self.assertEqual([s.get("if") for s in uploads], ["failure()"])
        paths = uploads[0]["with"]["path"].split()
        outputs = [d for part in job["strategy"]["matrix"]["include"] for d in part["outputs"].split()]
        self.assertTrue(outputs, "no part names an output directory")
        for directory in outputs:
            with self.subTest(directory):
                self.assertIn(f"{directory}/androidTest-results", paths)
        # An artifact name is used once per run: without the attempt a failed re-run of a part uploads nothing.
        self.assertEqual(uploads[0]["with"]["name"], "connected-test-reports-${{ matrix.part }}-${{ github.run_attempt }}")

    # trace: M2-260.3
    def test_a_test_in_no_half_or_in_both_is_reported_by_name(self) -> None:
        test = r"\w+\(dk\.bjarkebjarke\.tally\.data\.EmulatorSmokeTest\)"
        mutations = {
            "the same half twice": ("shardIndex=1", "shardIndex=0", rf"{test}.* in (no|more than one) half"),
            "a third nobody runs": ("numShards=2", "numShards=3", "half"),
            "every test in each part": (f" {ARG}numShards=2 {ARG}shardIndex=0", "", "part data-1: want"),
            "a class left out": ("shardIndex=0", f"shardIndex=0 {ARG}notClass=x", "part data-1: want"),
        }
        for name, (old, new, word) in mutations.items():
            with self.subTest(name):
                fixture.single(ROOT, self.root)
                got = self.mutated(CI, old, new, count=2 if name.startswith("a third") else 1)
                self.assertIn(c.PART_PROBLEM, got)
                if name != "a third nobody runs":  # the one copied class may have no test in that third; test_ui_halves.py has the case
                    self.assertRegex("\n".join(got), word)

    # trace: M2-260
    def test_the_ui_job_is_exactly_the_pinned_one(self) -> None:
        # GitHub counts a skipped required check as passed, so `ui` must run and fail when a part did not succeed.
        condition = "always() && (github.event_name != 'pull_request' || github.event.pull_request.draft != true)"
        success = 'test "$PARTS" = success'
        download = "device-coverage-"
        second = f"        with:\n          name: {download}data-2"
        floor = "      - name: :core:data coverage floor (M2-149.1)\n        if: steps.scope.outputs.emulator "
        mutations = {
            "a part missing from needs": ("    needs: [ui-part]\n", "    needs: []\n"),
            "no needs": ("    needs: [ui-part]\n", ""),
            "another job in needs": ("    needs: [ui-part]\n", "    needs: [pit]\n"),
            "skipped when a part fails": (condition, condition.removeprefix("always() && ")),
            "skipped when the run is cancelled": (condition, condition.replace("always()", "(success() || failure())")),
            "runs on a draft": (condition, "always()"),
            "a skipped part passes": (success, 'test "$PARTS" != failure'),
            "the answer is ignored": (success, success + " || true"),
            "continue-on-error": ("        env:\n          PARTS: ", "        continue-on-error: true\n        env:\n          PARTS: "),
            "a fixed answer": ("${{ needs.ui-part.result }}", "success"),
            # M2-149.1: `ui` merges the coverage of both halves with the JVM tests' and checks the floor.
            "a half is not merged": (f"{download}data-2\n", f"{download}data-1\n"),
            "both halves in one folder": ("code_coverage/data-2\n", "code_coverage/data-1\n"),
            "a missing half passes": (second, "        continue-on-error: true\n" + second),
            "whatever artifact there is": (f"          name: {download}data-1\n", "          pattern: device-coverage-*\n"),
            "no merged report": (" :core:data:deviceCoverageReport", ""),
            "a report without the flag": (" -Ptally.deviceCoverage=true :core:data:deviceCoverageReport", " :core:data:deviceCoverageReport"),
            "failed JVM tests pass": ("core/data/build/test-results ; false)", "core/data/build/test-results)"),
            "failed JVM tests are not named": (" core/data/build/test-results", ""),
            "no floor step": ("scripts/coverage_impact.py --device", "scripts/nothing.py"),
            "floor step ignores its result": ("coverage_impact.py --device\n", "coverage_impact.py --device || true\n"),
            "floor step never runs": (f"{floor}!= 'skip'", f"{floor}== 'never'"),
            "floor step is skipped for a missing answer": (f"{floor}!= 'skip'", f"{floor}== 'run'"),
            "no ui job": ("  ui:\n    name: ui\n", "  ui2:\n    name: ui\n"),
        }
        for name, (old, new) in mutations.items():
            with self.subTest(name):
                fixture.single(ROOT, self.root)
                placed = ["job ui is in neither ci.yml nor ci-slow.yml: it must be in exactly one"] if name == "no ui job" else []
                self.assertEqual(self.mutated(CI, old, new), [*placed, c.UI_PROBLEM])

    # trace: M2-260
    def test_the_ui_step_passes_on_the_one_result_success(self) -> None:
        jobs = yaml_load.safe_load(fixture.read_single(ROOT))["jobs"]
        step = jobs["ui"]["steps"][0]  # the first one: after a failed part nothing else of the job runs
        self.assertNotIn("if", step)
        for result, code in (("success", 0), ("failure", 1), ("cancelled", 1), ("skipped", 1), ("", 1), ("success failure", 1)):
            with self.subTest(result):
                done = subprocess.run(["bash", "-e", "-c", step["run"]], env={"PARTS": result}, capture_output=True, check=False)
                self.assertEqual(done.returncode, code)

    # trace: M2-260.3
    def test_ui_downloads_the_coverage_each_half_uploads_by_name(self) -> None:
        # Into the folders where coverage_impact.py --device wants the data of each half.
        jobs = yaml_load.safe_load(fixture.read_single(ROOT))["jobs"]
        (upload,) = [s["with"] for s in jobs["ui-part"]["steps"] if s.get("with", {}).get("if-no-files-found") == "error"]
        halves = [p["part"] for p in jobs["ui-part"]["strategy"]["matrix"]["include"] if ":core:data:" in p["tasks"]]
        got = {s["with"]["name"]: s["with"]["path"] for s in jobs["ui"]["steps"] if str(s.get("uses", "")).startswith("actions/download-artifact@")}
        want = {upload["name"].replace("${{ matrix.part }}", h): f"{upload['path']}/{h}" for h in halves}
        self.assertEqual(len(want), 2)
        self.assertEqual(got, want)
        wanted = {f"{coverage_impact.DEVICE_OUTPUTS}/{folder}" for _kind, folder, glob in coverage_impact.DEVICE_DATA if glob == "*.ec"}
        self.assertEqual(set(got.values()), wanted)

    # trace: M2-190.1
    def test_the_emulator_step_alone_loads_the_keep_alive_preload_and_checks_it(self) -> None:
        # #1209: without the preload the flake stays, and a preload that no longer takes effect would be silent without the header check.
        env = "        env:\n          NODE_OPTIONS: --require=${{ github.workspace }}/firebase/emulator-keepalive.cjs\n"
        read = "curl -sS -D $RUNNER_TEMP/auth-headers -o /dev/null http://127.0.0.1:9099/ && "
        show = "cat $RUNNER_TEMP/auth-headers && "
        match = "grep -qi '^keep-alive:.timeout=600[^0-9]' $RUNNER_TEMP/auth-headers && "
        mutations = {
            "no preload": (env, ""),
            "another file": ("firebase/emulator-keepalive.cjs\n", "firebase/other.cjs\n"),
            "relative path": ("--require=${{ github.workspace }}/", "--require=./"),
            "no header check": (read + show + match, ""),
            "header check ignored": (match, match.replace(" && ", " ; ")),
            "any timeout passes": (match, "grep -qi '^keep-alive:' $RUNNER_TEMP/auth-headers && "),
            "a longer number passes": ("timeout=600[^0-9]'", "timeout=600'"),
            "headers not in the log": (show, ""),
        }
        for name, (old, new) in mutations.items():
            with self.subTest(name):
                fixture.single(ROOT, self.root)
                self.assertEqual(self.mutated(CI, old, new), [c.PART_PROBLEM])
        with self.subTest("preload on the whole job"):
            fixture.single(ROOT, self.root)
            self.mutated(CI, env, "")
            job_env = "    env:\n      NODE_OPTIONS: --require=${{ github.workspace }}/firebase/emulator-keepalive.cjs\n"
            self.assertEqual(self.mutated(CI, "    name: ui-part\n", "    name: ui-part\n" + job_env), [c.PART_PROBLEM])

    # trace: M2-121
    def test_the_emulator_is_skipped_only_on_the_scripts_own_skip(self) -> None:
        # M2-121: the scope step decides; the emulator step and the retry report skip on its `skip` only, so a missing answer runs both.
        condition = "if: steps.scope.outputs.emulator != 'skip'"
        report = "if: always() && steps.scope.outputs.emulator != 'skip'"
        decide = 'run: python3 -I scripts/ci_scope.py emulator >> "$GITHUB_OUTPUT"'
        mutations = {
            "fails open on a missing answer": (condition, "if: steps.scope.outputs.emulator == 'run'"),
            "skips on a push": (condition, "if: github.event_name == 'pull_request'"),
            "no condition": (f"        {condition}\n", ""),
            "the retry report runs on a skip": (report, "if: always()"),
            "no scope step id": ("        id: scope\n", ""),
            "answer written elsewhere": (decide, decide.replace("$GITHUB_OUTPUT", "/dev/null")),
            "the answer is fixed": (decide, 'run: echo emulator=skip >> "$GITHUB_OUTPUT"'),
            "one-commit checkout": (
                "fetch-depth: 2\n          persist-credentials: false\n      - uses: actions/setup-java",
                "fetch-depth: 1\n          persist-credentials: false\n      - uses: actions/setup-java",
            ),
        }
        ui = c._job(fixture.read_single(ROOT), "ui-part")
        for name, (old, new) in mutations.items():
            with self.subTest(name):
                self.assertIn(old, ui, f"the ui-part job no longer contains {old!r}: update the test")
                (self.root / CI).write_text(fixture.read_single(ROOT).replace(ui, ui.replace(old, new, 1), 1))
                self.assertEqual(c.problems(self.root), [c.PART_PROBLEM])

    def test_verify_sh_must_run_the_check(self) -> None:
        got = self.mutated(VERIFY, "step ui-emulators python3 -I scripts/check_ui_emulators.py\n", "")
        self.assertEqual(got, ["verify.sh has no active step: step ui-emulators python3 -I scripts/check_ui_emulators.py"])

    def test_a_commented_out_verify_step_does_not_count(self) -> None:
        got = self.mutated(VERIFY, "step ui-emulators-tests", "# step ui-emulators-tests")
        self.assertEqual(got, ["verify.sh has no active step: step ui-emulators-tests python3 -I scripts/test_check_ui_emulators.py"])

    def test_verify_sh_must_compile_the_data_tests(self) -> None:
        got = self.mutated(VERIFY, " :core:data:assembleDebugAndroidTest", "")
        self.assertEqual(got, ["verify.sh build step does not compile :core:data:assembleDebugAndroidTest"])

    # trace: M2-260.3
    def test_verify_sh_and_the_tasks_job_must_run_the_tests_of_the_halves(self) -> None:
        cmd = "python3 -I scripts/test_ui_halves.py"
        self.assertEqual(self.mutated(VERIFY, f"step ui-halves-tests {cmd}\n", ""), [f"verify.sh has no active step: step ui-halves-tests {cmd}"])
        shutil.copy(ROOT / VERIFY, self.root / VERIFY)
        self.assertEqual(self.mutated(CI, f"run: {cmd}", "run: true"), [f"ci.yml tasks job has no step running: {cmd}"])

    def test_the_tasks_job_must_run_the_check_and_its_tests(self) -> None:
        got = self.mutated(CI, "run: python3 -I scripts/check_ui_emulators.py", "run: true")
        self.assertEqual(got, ["ci.yml tasks job has no step running: python3 -I scripts/check_ui_emulators.py"])

    def test_the_data_module_must_apply_the_android_library_convention(self) -> None:
        # M1-68 part B: :core:testing and the JUnit Platform come from the convention plugin, not the module build file.
        for new in ("alias(libs.plugins.android.library)", "// alias(libs.plugins.tally.android.library)", "alias(libs.plugins.listicles.android.library)"):
            with self.subTest(new):
                shutil.copy(ROOT / BUILD, self.root / BUILD)
                got = self.mutated(BUILD, "alias(libs.plugins.tally.android.library)", new)
                self.assertEqual(got, [c.CONVENTION_PROBLEM])

    def test_the_plugin_must_put_the_test_support_module_on_every_unit_test_classpath(self) -> None:
        for old, new in (
            ('dependencies.add("testImplementation", ', '// dependencies.add("testImplementation", '),
            ('dependencies.add("testImplementation", ', 'dependencies.add("implementation", '),
            ('TEST_SUPPORT = ":core:testing"', 'TEST_SUPPORT = ":core:other"'),
        ):
            with self.subTest(new):
                shutil.copy(ROOT / PLUGIN, self.root / PLUGIN)
                self.assertEqual(self.mutated(PLUGIN, old, new), [c.CLASSPATH_PROBLEM])

    def test_the_plugin_must_run_unit_tests_on_the_junit_platform(self) -> None:
        # R1-02: the :core:testing network block is a JUnit Platform listener; on Gradle's JUnit 4 runner it never installs.
        for old, new in (("useJUnitPlatform()", "useJUnit()"), ("useJUnitPlatform()", "// useJUnitPlatform()")):
            with self.subTest(new):
                shutil.copy(ROOT / PLUGIN, self.root / PLUGIN)
                self.assertEqual(self.mutated(PLUGIN, old, new), [c.JUNIT_PROBLEM])

    def test_a_module_level_junit_line_does_not_stand_in_for_the_plugin(self) -> None:
        # M1-68 part B: the old :core:data form, as it was or weakened, does not count; only the plugin's call does.
        self.mutated(PLUGIN, "        useJUnitPlatform()\n", "")
        build = self.root / BUILD
        build.write_text(build.read_text() + "android { testOptions { unitTests.all { it.useJUnitPlatform() } } }\n")
        self.assertEqual(c.problems(self.root), [c.JUNIT_PROBLEM])
        for old, new in (("useJUnitPlatform", "useJUnit"), ("unitTests.all {", "// unitTests.all {")):
            with self.subTest(new):
                self.assertEqual(self.mutated(BUILD, old, new), [c.JUNIT_PROBLEM])

    def test_verify_sh_must_compile_the_process_death_module(self) -> None:
        got = self.mutated(VERIFY, " :processdeath:assembleBenchmark", "")
        self.assertEqual(got, ["verify.sh build step does not compile :processdeath:assembleBenchmark"])

    def test_settings_must_include_the_process_death_module(self) -> None:
        got = self.mutated(SETTINGS, ', ":processdeath"', "")
        self.assertEqual(got, [c.MODULE_INCLUDE_PROBLEM])

    def test_the_process_death_module_must_be_a_self_instrumenting_test_of_the_app(self) -> None:
        for old, new in (
            ("alias(libs.plugins.tally.android.test)", "alias(libs.plugins.tally.android.library)"),
            ("alias(libs.plugins.tally.android.test)", "// alias(libs.plugins.tally.android.test)"),
            ('targetProjectPath = ":app"', 'targetProjectPath = ":core:data"'),
            (SELF_INSTRUMENTING, SELF_INSTRUMENTING.replace("true", "false")),
            (SELF_INSTRUMENTING, "// " + SELF_INSTRUMENTING),
        ):
            with self.subTest(new):
                shutil.copy(ROOT / PD_BUILD, self.root / PD_BUILD)
                self.assertEqual(self.mutated(PD_BUILD, old, new), [c.MODULE_BUILD_PROBLEM])

    def test_the_process_death_module_must_test_the_benchmark_build(self) -> None:
        got = self.mutated(PD_BUILD, 'create("benchmark")', 'create("other")')
        self.assertEqual(got, [c.MODULE_BUILD_PROBLEM])

    def test_the_process_death_module_must_have_a_test_that_kills_the_process(self) -> None:
        got = self.mutated(PD_TEST, "@Test", "// not a test", count=9)
        self.assertEqual(got, [c.MODULE_TEST_PROBLEM])
        shutil.copy(ROOT / PD_TEST, self.root / PD_TEST)
        got = self.mutated(PD_TEST, "killProcess(", "pressHome(", count=9)
        self.assertEqual(got, [c.MODULE_TEST_PROBLEM])

    def test_the_smoke_test_must_exist_and_have_a_test(self) -> None:
        got = self.mutated(SMOKE, "@Test", "// not a test", count=3)
        self.assertEqual(got, ["core/data androidTest has no @Test that talks to the emulators (EmulatorSmokeTest)"])


if __name__ == "__main__":
    unittest.main()
