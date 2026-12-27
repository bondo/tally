"""Checks that the Auth and Firestore emulators sit behind the `ui-part` job, and that job behind the required `ui` job (M1-02, #254, M2-260).

  * firebase.json starts both emulators on the ports EmulatorRest.kt (the :core:testing-android helper) uses, for a `demo-` project,
  * the `ui-part` job (ci.yml or ci-slow.yml, never both; M2-206): the parsed job equals one frozen mapping (EXPECTED_PART), which
    runs the `:app`, `:core:data` and `:processdeath` (M2-64) connected tests in four parallel parts (M2-260, M2-393), each inside
    `firebase emulators:exec --only auth,firestore --project demo-tally`, then prints the connect retries of every emulator run (M2-120.2).
    Its emulator step alone loads firebase/emulator-keepalive.cjs and checks the timeout the Auth emulator announces (M2-190.1).
    Any other key, step, flag, `if`, `needs` or fallback fails,
  * M2-260: the `ui` job, frozen too (EXPECTED_UI), runs also after a failed part and passes only when every part succeeded,
  * verify.sh and the CI `tasks` job run this check and its tests; verify.sh compiles the :core:data androidTest sources,
  * M2-64: the :processdeath test module (a self-instrumenting com.android.test module on the benchmark build) is included in settings, runs in
    a part of its own (M2-393) and is compiled by verify.sh,
  * :core:data has :core:testing and the JUnit Platform on its unit tests (#217 item 3): it applies tally.android.library, whose
    shared settings (build-logic Conventions.kt) add both to every module; checkTestSettings checks the result. And a smoke test.
Run: python3 -I scripts/check_ui_emulators.py  (exit 1 and one line per problem).
"""

import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_emulator_jdk  # noqa: E402  # justified: must follow the sys.path insert above
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import ui_halves  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
# M2-50: the ports and the project live in :core:testing-android; FirebaseEmulator.kt aliases them.
HELPER = "core/testing-android/src/main/kotlin/dk/bjarkebjarke/tally/testing/android/EmulatorRest.kt"
SMOKE = "core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/data/EmulatorSmokeTest.kt"
TESTS_CMD = "python3 -I scripts/test_check_ui_emulators.py"
CHECK_CMD = "python3 -I scripts/check_ui_emulators.py"
HALVES_CMD = "python3 -I scripts/test_ui_halves.py"
VERIFY_STEPS = (f"step ui-emulators-tests {TESTS_CMD}", f"step ui-emulators {CHECK_CMD}", f"step ui-halves-tests {HALVES_CMD}")
# The whole ui-part job, frozen (R1-01, R2-01, R2-02, R3-01): an allowlist fails closed where a deny list (--dry-run, -x, `; true`, pipes,
# other actions, extra steps, a quoted `"if": false`, `needs`) can always be bypassed. Changing the ui-part job changes this mapping, in the
# same PR. The fallback after gradle names every failing instrumented testcase of :app and :core:data (M2-84, failing_tests.py).
# M2-121: the emulator step and the retry report skip only on ci_scope.py's own `skip`, so a missing answer runs both and the check reports.
NOT_A_DRAFT = "github.event_name != 'pull_request' || github.event.pull_request.draft != true"
SHARD = f"{ui_halves.TASK} {ui_halves.COVERAGE} {ui_halves.ARG}numShards=2 {ui_halves.ARG}shardIndex="
# The first steps of both jobs.
SET_UP: list[dict[str, object]] = [
    {"uses": "actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1", "with": {"fetch-depth": 2, "persist-credentials": False}},
    {"uses": "actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880", "with": {"distribution": "temurin", "java-version": 21}},
    {"uses": "gradle/actions/setup-gradle@e8fca55a592a1b6a1217db26eec54c8faaf5aceb"},
    {"uses": "actions/setup-python@6d4fd22b20465ccc0f7354476588e8df7c9ca0e0", "with": {"python-version": "3.13"}},
    {"name": "PyYAML for the gate scripts (setup-python has none; M1-44)", "run": "pip install --require-hashes -r scripts/requirements-ci.txt"},
]
# M2-382: the parts run the emulators on JDK 25, which the step after setup-java puts on PATH; 21, listed last, stays JAVA_HOME for Gradle.
PART_SET_UP: list[dict[str, object]] = [
    SET_UP[0],
    {"uses": "actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880", "with": {"distribution": "temurin", "java-version": "25\n21\n"}},
    {"name": check_emulator_jdk.PATH_STEP_NAME, "run": check_emulator_jdk.PATH_RUN},
    *SET_UP[2:],
]
# M2-382.1: the emulator runner's default options plus -no-metrics, which answers the emulator's metrics question before it becomes a prompt
# that blocks a job. The input replaces the defaults, so they are restated (the runner's v2.38.0: compare them again when its pin moves);
# every frozen emulator step takes this.
EMULATOR_OPTIONS = "-no-window -gpu swiftshader_indirect -no-snapshot -noaudio -no-boot-anim -no-metrics"
# M2-393: the emulator's disk image in memory: a sync of a guest's file no longer waits for the runner's disk. After the emulator, its size.
DISK: dict[str, object] = {
    "name": "the emulator's disk is in memory (M2-393)",
    "run": 'mkdir -p "$HOME/.android/avd"\n'
    'sudo mount -t tmpfs -o "size=10g,mode=0755,uid=$(id -u),gid=$(id -g)" tmpfs "$HOME/.android/avd"\n',
}
DISK_USED = "what the emulator's disk took of the memory (M2-393)"
EXPECTED_PART = {
    "name": "ui-part",
    "if": NOT_A_DRAFT,
    "strategy": {
        "fail-fast": False,
        "matrix": {
            "part": ["data-1", "data-2", "app", "processdeath"],
            "include": [
                {"part": "data-1", "tasks": f"{SHARD}0", "outputs": "core/data/build/outputs"},
                {"part": "data-2", "tasks": f"{SHARD}1", "outputs": "core/data/build/outputs"},
                {"part": "app", "tasks": ":app:connectedDebugAndroidTest", "outputs": "app/build/outputs"},
                {"part": "processdeath", "tasks": ":processdeath:connectedBenchmarkAndroidTest", "outputs": "processdeath/build/outputs"},
            ],
        },
    },
    "runs-on": "ubuntu-latest",
    "timeout-minutes": 45,
    "steps": [
        *PART_SET_UP,
        {
            "uses": "actions/setup-node@8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce",
            "with": {"node-version": 22, "cache": "npm", "cache-dependency-path": "firebase/package-lock.json"},
        },
        {
            "name": "install the Firebase CLI (the Auth and Firestore emulators the data-layer tests run against)",
            "working-directory": "firebase",
            "run": "npm ci --ignore-scripts --silent",
        },
        {
            "name": "enable KVM",
            "run": 'echo \'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"\' | sudo tee /etc/udev/rules.d/99-kvm4all.rules\n'
            "sudo udevadm control --reload-rules\nsudo udevadm trigger --name-match=kvm\n",
        },
        DISK,
        {
            "name": "does this change need the emulator? (M2-121)",
            "id": "scope",
            "run": 'python3 -I scripts/ci_scope.py emulator >> "$GITHUB_OUTPUT"',
        },
        {
            "uses": "reactivecircus/android-emulator-runner@a421e43855164a8197daf9d8d40fe71c6996bb0d",
            "if": "steps.scope.outputs.emulator != 'skip'",
            # M2-190.1 (#1209): the Node emulators (Auth) keep an idle connection longer than Android does (M2-190).
            "env": {"NODE_OPTIONS": "--require=${{ github.workspace }}/firebase/emulator-keepalive.cjs"},
            "with": {
                "api-level": 34,
                "arch": "x86_64",
                "target": "google_apis",
                "emulator-options": EMULATOR_OPTIONS,
                "script": "cd firebase && npx --no-install firebase emulators:exec --only auth,firestore --project demo-tally "
                # M2-190.1: the answer's headers go to the log, and the step fails unless the Auth emulator announces the preload's timeout.
                '"cd .. && curl -sS -D $RUNNER_TEMP/auth-headers -o /dev/null http://127.0.0.1:9099/ && cat $RUNNER_TEMP/auth-headers '
                "&& grep -qi '^keep-alive:.timeout=600[^0-9]' $RUNNER_TEMP/auth-headers "
                "&& ./gradlew --console=plain ${{ matrix.tasks }} "
                '|| (python3 -I scripts/failing_tests.py --summary $GITHUB_STEP_SUMMARY ${{ matrix.outputs }} ; false)"',
            },
        },
        {"name": DISK_USED, "if": "always() && steps.scope.outputs.emulator != 'skip'", "run": 'df -m "$HOME/.android/avd"'},
        {
            "name": "emulator connect retries (M2-120.2, every run, also a passing one)",
            "if": "always() && steps.scope.outputs.emulator != 'skip'",
            "run": 'python3 -I scripts/emulator_retries.py --summary "$GITHUB_STEP_SUMMARY" ${{ matrix.outputs }}',
        },
        {
            "name": "the half ran exactly its own tests (M2-260)",
            "if": "steps.scope.outputs.emulator != 'skip' && startsWith(matrix.part, 'data-')",
            "env": {"TASKS": "${{ matrix.tasks }}"},
            "run": "python3 -I scripts/ui_halves.py ${{ matrix.outputs }}",
        },
        {
            "name": "what the time of the app or process-death part went on (M2-260.1.2)",
            "if": "steps.scope.outputs.emulator != 'skip' && !startsWith(matrix.part, 'data-')",
            "run": "python3 -I scripts/ui_halves.py --times ${{ matrix.outputs }}",
        },
        {
            "name": ":core:data coverage of this half (M2-260)",
            "if": "steps.scope.outputs.emulator != 'skip' && startsWith(matrix.part, 'data-')",
            "uses": "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9",
            "with": {
                "name": "device-coverage-${{ matrix.part }}",
                "path": "core/data/build/outputs/code_coverage",
                "if-no-files-found": "error",
                "overwrite": True,
                "retention-days": 14,
            },
        },
        {
            "name": "connected test reports",
            "if": "failure()",
            "uses": "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9",
            "with": {
                # M2-242.1 (#1466): with the per-test logcat (androidTest-results), one artifact per part and run attempt.
                "name": "connected-test-reports-${{ matrix.part }}-${{ github.run_attempt }}",
                "path": "app/build/reports/androidTests\ncore/data/build/reports/androidTests\nprocessdeath/build/reports/androidTests\n"
                "app/build/outputs/androidTest-results\ncore/data/build/outputs/androidTest-results\nprocessdeath/build/outputs/androidTest-results\n",
                "if-no-files-found": "ignore",
                "retention-days": 14,
            },
        },
    ],
}
# M2-260: the required check. `always()`: GitHub counts a skipped required check as passed, so it must run and fail after a failed part.
# M2-149.1: then it merges the coverage of both halves with that of the JVM tests and checks :core:data's floor.
EXPECTED_UI = {
    "name": "ui",
    "if": f"always() && ({NOT_A_DRAFT})",
    "needs": ["ui-part"],
    "runs-on": "ubuntu-latest",
    "timeout-minutes": 20,
    "steps": [
        {
            "name": "every part passed (M2-260)",
            "env": {"PARTS": "${{ needs.ui-part.result }}"},
            "run": 'echo "ui-part: $PARTS"\ntest "$PARTS" = success\n',
        },
        *SET_UP,
        {
            "name": "did the parts start the emulator? (M2-121, the same answer as theirs)",
            "id": "scope",
            "run": 'python3 -I scripts/ci_scope.py emulator >> "$GITHUB_OUTPUT"',
        },
        {
            "name": "coverage of the first half",
            "if": "steps.scope.outputs.emulator != 'skip'",
            "uses": "actions/download-artifact@9000827ccba6bdab643e8b6fd33ac0654aef8333",
            "with": {"name": "device-coverage-data-1", "path": "core/data/build/outputs/code_coverage/data-1"},
        },
        {
            "name": "coverage of the second half",
            "if": "steps.scope.outputs.emulator != 'skip'",
            "uses": "actions/download-artifact@9000827ccba6bdab643e8b6fd33ac0654aef8333",
            "with": {"name": "device-coverage-data-2", "path": "core/data/build/outputs/code_coverage/data-2"},
        },
        {
            "name": ":core:data JVM tests and the merged coverage report (M2-149.1)",
            "if": "steps.scope.outputs.emulator != 'skip'",
            "run": "./gradlew --console=plain -Ptally.deviceCoverage=true :core:data:deviceCoverageReport "
            '|| (python3 -I scripts/failing_tests.py --summary "$GITHUB_STEP_SUMMARY" core/data/build/test-results ; false)',
        },
        {
            "name": ":core:data coverage floor (M2-149.1)",
            "if": "steps.scope.outputs.emulator != 'skip'",
            "run": "python3 -I scripts/coverage_impact.py --device",
        },
    ],
}
PART_PROBLEM = "the ui-part job (parsed) is not equal to EXPECTED_PART in check_ui_emulators.py"
UI_PROBLEM = "the ui job (parsed) is not equal to EXPECTED_UI in check_ui_emulators.py"
DATA_COMPILE = ":core:data:assembleDebugAndroidTest"
# M2-64: the process-death test module (F13) runs in a part of its own (M2-393) and is compiled by verify.sh's build step.
PD_COMPILE = ":processdeath:assembleBenchmark"
PD_BUILD = "processdeath/build.gradle.kts"
PD_TEST = "processdeath/src/main/kotlin/dk/bjarkebjarke/tally/processdeath/CreateAccountSurvivalTest.kt"
MODULE_INCLUDE_PROBLEM = 'settings.gradle.kts must include(":processdeath"), the module that kills the app\'s process (M2-64)'
MODULE_BUILD_PROBLEM = (
    "processdeath/build.gradle.kts must apply alias(libs.plugins.tally.android.test), target :app (targetProjectPath), set "
    'experimentalProperties["android.experimental.self-instrumenting"] = true and create the "benchmark" build type (M2-64)'
)
MODULE_TEST_PROBLEM = "processdeath has no @Test that kills the app's process (killProcess) in CreateAccountSurvivalTest (M2-64)"
PLUGIN = "build-logic/src/main/kotlin/Conventions.kt"
CONVENTION_PROBLEM = ":core:data must apply alias(libs.plugins.tally.android.library), which gives its unit tests :core:testing (#217 item 3)"
JUNIT_PROBLEM = (
    "Conventions.kt must run every Test task on the JUnit Platform (useJUnitPlatform()), or the :core:testing network block never installs (#217 item 3)"
)
CLASSPATH_PROBLEM = 'Conventions.kt must add :core:testing to every module\'s testImplementation (TEST_SUPPORT = ":core:testing"; #217 item 3)'


def _active_lines(text: str) -> list[str]:
    return [ln.strip() for ln in text.splitlines() if ln.strip() and not ln.strip().startswith("#")]


def _job(ci: str, job: str) -> str:
    """One job of a workflow: its text, or an empty string."""
    m = re.search(rf"^  {job}:\n(.*?)(?=^  [A-Za-z][\w-]*:[ \t]*$|\Z)", ci, re.S | re.M)
    return m.group(1) if m else ""


def _steps(job_text: str) -> list[str]:
    return re.split(r"(?m)^      - ", job_text)[1:]


def _constant(text: str, name: str) -> str | None:
    m = re.search(rf"const val {name} = (\"[^\"]*\"|\d+)", text)
    return m.group(1).strip('"') if m else None


def firebase_problems(root: Path) -> list[str]:
    problems: list[str] = []
    config = json.loads((root / "firebase/firebase.json").read_text()).get("emulators", {})
    helper = (root / HELPER).read_text()
    for emulator, constant in (("auth", "AUTH_PORT"), ("firestore", "FIRESTORE_PORT")):
        entry = config.get(emulator)
        if not isinstance(entry, dict) or not entry.get("host") or not isinstance(entry.get("port"), int):
            problems.append(f"firebase.json has no emulators.{emulator} entry with a host and a port")
        elif str(entry["port"]) != _constant(helper, constant):
            problems.append(f"firebase.json emulators.{emulator} port {entry['port']} differs from {constant} {_constant(helper, constant)} in EmulatorRest.kt")
    if not (_constant(helper, "PROJECT_ID") or "").startswith("demo-tally"):
        problems.append("EmulatorRest.kt PROJECT_ID must be demo-tally (a demo- project never reaches the real Firebase)")
    return problems


def ui_problems(root: Path) -> list[str]:
    problems: list[str] = []
    for name, want, problem in (("ui-part", EXPECTED_PART, PART_PROBLEM), ("ui", EXPECTED_UI, UI_PROBLEM)):
        _name, text, placed = ci_jobs.find(ci_jobs.read(root), name)
        job = ((yaml_load.safe_load(text) or {}).get("jobs") or {}).get(name)
        problems += placed + ([] if job == want else [problem])
        if name == "ui-part" and isinstance(job, dict):
            include = ((job.get("strategy") or {}).get("matrix") or {}).get("include")
            problems += ui_halves.problems(root, include if isinstance(include, list) else [])
    return problems


def wiring_problems(root: Path) -> list[str]:
    verify = _active_lines((root / "scripts/verify.sh").read_text())
    problems = [f"verify.sh has no active step: {want}" for want in VERIFY_STEPS if want not in verify]
    if not any(ln.startswith("step build ") and DATA_COMPILE in ln.split() for ln in verify):
        problems.append(f"verify.sh build step does not compile {DATA_COMPILE}")
    if not any(ln.startswith("step build ") and PD_COMPILE in ln.split() for ln in verify):
        problems.append(f"verify.sh build step does not compile {PD_COMPILE}")
    tasks = _steps(_job(ci_jobs.expand((root / ".github/workflows/ci.yml").read_text()), "tasks"))
    for cmd in (TESTS_CMD, CHECK_CMD, HALVES_CMD):
        if not any(ln.removeprefix("- ") == f"run: {cmd}" for s in tasks for ln in _active_lines(s)):
            problems.append(f"ci.yml tasks job has no step running: {cmd}")
    return problems


def data_module_problems(root: Path) -> list[str]:
    problems: list[str] = []
    build = (root / "core/data/build.gradle.kts").read_text()
    plugin = (root / PLUGIN).read_text()
    if not re.search(r"(?m)^\s*alias\(libs\.plugins\.tally\.android\.library\)\s*$", build):
        problems.append(CONVENTION_PROBLEM)
    add = r'(?m)^\s*dependencies\.add\("testImplementation", dependencies\.project\(mapOf\("path" to TEST_SUPPORT\)\)\)\s*$'
    if not re.search(add, plugin) or not re.search(r'(?m)^private const val TEST_SUPPORT = ":core:testing"$', plugin):
        problems.append(CLASSPATH_PROBLEM)
    if not re.search(r"(?m)^\s*useJUnitPlatform\(\)\s*$", plugin):
        problems.append(JUNIT_PROBLEM)
    smoke = (root / SMOKE).read_text() if (root / SMOKE).is_file() else ""
    if "@Test" not in smoke or "EmulatorRest.requireRunning()" not in smoke:
        problems.append("core/data androidTest has no @Test that talks to the emulators (EmulatorSmokeTest)")
    return problems


def process_death_module_problems(root: Path) -> list[str]:
    problems: list[str] = []
    if ":processdeath" not in re.findall(r'"(:[^"]+)"', (root / "settings.gradle.kts").read_text()):
        problems.append(MODULE_INCLUDE_PROBLEM)
    build = _active_lines((root / PD_BUILD).read_text())
    wanted = (
        "alias(libs.plugins.tally.android.test)",
        'targetProjectPath = ":app"',
        'experimentalProperties["android.experimental.self-instrumenting"] = true',
        'create("benchmark") {',
    )
    if not all(w in build for w in wanted):
        problems.append(MODULE_BUILD_PROBLEM)
    test = _active_lines((root / PD_TEST).read_text()) if (root / PD_TEST).is_file() else []
    if "@Test" not in test or not any("app.killProcess(" in ln for ln in test):
        problems.append(MODULE_TEST_PROBLEM)
    return problems


def problems(root: str | Path = ROOT) -> list[str]:
    root = Path(root)
    return firebase_problems(root) + ui_problems(root) + wiring_problems(root) + data_module_problems(root) + process_death_module_problems(root)


def main(root: str | Path = ROOT) -> int:
    found = problems(root)
    for p in found:
        print(f"check_ui_emulators: {p}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
