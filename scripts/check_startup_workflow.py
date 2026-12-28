"""M2-44 (#713, docs/milestones/M2.md section 6): freezes .github/workflows/startup.yml, the cold-start measurement on a runner emulator.

Fails closed: `contents: read` and no override, no secret or token, one job, not a required check, only the keys name, on, permissions, env
(GRADLE_OPTS) and jobs at the top, and the cancelling concurrency in the job (a run its `if` skips must not cancel a measurement). Triggers:
workflow_dispatch, a push to main touching app/, core/ or gradle/, and a pull request only while it carries the label measure:startup. The emulator,
the pinned actions, the KVM step and the emulators:exec wrapper are the ui-part job's (M2.md S2; the frozen job takes them from it, so a bump
moves both). The emulator step first turns the phone's Wi-Fi off (M2-393.1: through it a new connection to the host takes about half a
second), goes on only when that worked, and the measurement passes --wifi-off so that its figures say so. The APKs are built on the proxy
ports the script listens on (M2-43.5), never the suite's own; the script measures sets P, O and P-RTT with `--tc 'sudo -n tc'`; M2-63 adds
scripts/frame_budget.py as the emulator step's second line, on the same proxy ports; its ceiling is the script's own constant, never a workflow
value. The figures go to the job summary and the artifact startup-figures (30 days, also when the run fails). The whole parsed job is compared
with the frozen mapping. verify.sh and the CI `tasks` job run this check and its tests.
Run: python3 -I scripts/check_startup_workflow.py  (exit 1 and one line per problem).
"""

import re
import sys
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_emulator_jdk  # noqa: E402  # justified: must follow the sys.path insert above
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
from check_ui_emulators import EMULATOR_OPTIONS, _active_lines, _job, _steps  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
WORKFLOW = ".github/workflows/startup.yml"
CI = ".github/workflows/ci.yml"
LABEL = "measure:startup"
UPGRADE_LABEL = "test:upgrade"  # PLAN 3.1: a stored-shape PR carries it
CONCURRENCY = {"group": "startup-${{ github.ref }}", "cancel-in-progress": True}  # the job's: a skipped run must not cancel a measurement
ENV = {"GRADLE_OPTS": "-Dorg.gradle.daemon=false"}
IF = (
    "github.event_name != 'pull_request' || ((contains(github.event.pull_request.labels.*.name, 'measure:startup') || "
    "contains(github.event.pull_request.labels.*.name, 'test:upgrade')) && (github.event.action != 'labeled' || "
    "github.event.label.name == 'measure:startup' || github.event.label.name == 'test:upgrade'))"
)
ON = {
    "workflow_dispatch": None,
    "push": {"branches": ["main"], "paths": ["app/**", "core/**", "gradle/**"]},
    "pull_request": {"types": ["labeled", "synchronize", "reopened"]},
}
SUITE_PORTS = {9099, 8080}  # firebase/firebase.json; the proxies must listen elsewhere (M2-43.5)
EXEC = "firebase emulators:exec --only auth,firestore --project demo-tally"
TC = " --tc 'sudo -n tc'"
SETS = "--sets P,O,P-RTT"
APK_DIR = "app/build/outputs/apk/benchmark/app-benchmark.apk"
PORT_FLAGS = (r"-Ptally\.benchmark\.authPort=", r"-Ptally\.benchmark\.firestorePort=", r"--proxy-auth-port ", r"--proxy-firestore-port ")
GRADLE = "./gradlew --console=plain :app:assembleBenchmark -Ptally.benchmark.authPort=19099 -Ptally.benchmark.firestorePort=18080"
EXPECTED_BUILD_RUN = (
    'mkdir -p "$RUNNER_TEMP/startup"\n'
    f"{GRADLE} -Ptally.versionCode=2\n"
    f'cp {APK_DIR} "$RUNNER_TEMP/startup/head.apk"\n'
    'if [ "$EVENT_NAME" = pull_request ]; then\n'
    '  BASE_REV="$(git merge-base origin/main HEAD)"\n'
    "else\n"
    '  BASE_REV="$(git rev-parse HEAD^)"\n'
    "fi\n"
    'echo "BASE_REV=$BASE_REV" >> "$GITHUB_ENV"\n'
    'echo "HEAD_REV=$(git rev-parse HEAD)" >> "$GITHUB_ENV"\n'
    'git worktree add --detach "$RUNNER_TEMP/base" "$BASE_REV"\n'
    f'(cd "$RUNNER_TEMP/base" && {GRADLE} -Ptally.versionCode=1)\n'
    f'cp "$RUNNER_TEMP/base/{APK_DIR}" "$RUNNER_TEMP/startup/base.apk"\n'
)
FRAMES = "scripts/frame_budget.py"  # M2-63: the scroll frame-time budget, the emulator step's second line (the ceiling is the script's own)
WIFI_OFF = "python3 -I scripts/emulator_wifi_off.py && "  # M2-393.1: first, and a switch that failed stops the step
EXPECTED_SCRIPT = (
    f'{WIFI_OFF}cd firebase && {{ npx --no-install {EXEC} "cd .. && python3 -I scripts/startup_measure.py --apk $RUNNER_TEMP/startup/head.apk $BASE_APK_ARGS '
    f"{SETS} --wifi-off --proxy-auth-port 19099 --proxy-firestore-port 18080{TC} --out $RUNNER_TEMP/startup/startup.json "
    f'--table $RUNNER_TEMP/startup/table.md"; a=$?; '
    f'npx --no-install {EXEC} "cd .. && python3 -I {FRAMES} --apk $RUNNER_TEMP/startup/head.apk $BASE_APK_ARGS '
    "--proxy-auth-port 19099 --proxy-firestore-port 18080 --out $RUNNER_TEMP/startup/frames.json "
    f'--table $RUNNER_TEMP/startup/table.md"; c=$?; '
    f'npx --no-install {EXEC} "cd .. && python3 -I scripts/startup_upgrade.py --apk $RUNNER_TEMP/startup/head.apk '
    "--base-apk $RUNNER_TEMP/startup/base.apk --base-rev $BASE_REV --head-rev $HEAD_REV --proxy-auth-port 19099 --proxy-firestore-port 18080 "
    '--out $RUNNER_TEMP/startup/upgrade.json --table $RUNNER_TEMP/startup/upgrade.md"; b=$?; exit $((a | b | c)); }\n'
)
EXPECTED_SUMMARY_RUN = (
    'if [ -f "$RUNNER_TEMP/startup/table.md" ]; then\n'
    '  cat "$RUNNER_TEMP/startup/table.md" >> "$GITHUB_STEP_SUMMARY"\n'
    "fi\n"
    'if [ ! -f "$RUNNER_TEMP/startup/startup.json" ]; then\n'
    '  echo "No startup figures: the measurement failed before it wrote its result (see the log of the emulator step)." >> "$GITHUB_STEP_SUMMARY"\n'
    "fi\n"
    'if [ ! -f "$RUNNER_TEMP/startup/frames.json" ]; then\n'
    '  echo "No frame figures: the scroll measurement failed before it wrote its result (see the log of the emulator step)." >> "$GITHUB_STEP_SUMMARY"\n'
    "fi\n"
    'if [ -f "$RUNNER_TEMP/startup/upgrade.md" ]; then\n'
    '  cat "$RUNNER_TEMP/startup/upgrade.md" >> "$GITHUB_STEP_SUMMARY"\n'
    "else\n"
    '  echo "No upgrade result: the check did not run or stopped before it wrote one (see the log of the emulator step)." >> "$GITHUB_STEP_SUMMARY"\n'
    "fi\n"
)
BASE_APK_ARGS = "${{ github.event_name == 'pull_request' && format('--base-apk {0}/startup/base.apk', runner.temp) || '' }}"
BUILD_NAME = "build the benchmark APKs on the proxy ports (the head, and its previous version, the merge base on a pull request or else the parent commit)"
NPM_NAME = "install the Firebase CLI (the Auth and Firestore emulators the benchmark build talks to)"
ARTIFACT_PATH = (
    "${{ runner.temp }}/startup/startup.json\n${{ runner.temp }}/startup/frames.json\n${{ runner.temp }}/startup/table.md\n"
    "${{ runner.temp }}/startup/upgrade.json\n${{ runner.temp }}/startup/upgrade.md\n"
)
VERIFY_STEPS = (
    "step startup-upgrade-tests python3 -I scripts/test_startup_upgrade.py",
    "step startup-workflow-tests python3 -I scripts/test_check_startup_workflow.py",
    "step startup-workflow python3 -I scripts/check_startup_workflow.py",
    "step frame-budget-tests python3 -I scripts/test_frame_budget.py",
)
CI_COMMANDS = (
    "python3 -I scripts/test_startup_upgrade.py",
    "python3 -I scripts/test_check_startup_workflow.py",
    "python3 -I scripts/check_startup_workflow.py",
    "python3 -I scripts/test_frame_budget.py",
)
JOB_PROBLEM = "startup.yml jobs.startup (parsed) is not equal to the frozen job in check_startup_workflow.py"


def _ui_steps(ci: dict[str, Any]) -> dict[str, dict[str, Any]]:
    """The ui-part job's steps this workflow shares, by role; {} when that job no longer has them (check_ui_emulators reports that)."""
    raw = ((ci.get("jobs") or {}).get("ui-part") or {}).get("steps")
    steps = [s for s in raw if isinstance(s, dict)] if isinstance(raw, list) else []

    def uses(prefix: str) -> dict[str, Any]:
        return next((s for s in steps if str(s.get("uses", "")).startswith(prefix)), {})

    def named(name: str) -> dict[str, Any]:
        return next((s for s in steps if s.get("name") == name), {})

    return {
        "checkout": uses("actions/checkout@"),
        "java": uses("actions/setup-java@"),
        "jdk": named(check_emulator_jdk.PATH_STEP_NAME),
        "gradle": uses("gradle/actions/setup-gradle@"),
        "python": uses("actions/setup-python@"),
        "node": uses("actions/setup-node@"),
        "npm": next((s for s in steps if s.get("run") == "npm ci --ignore-scripts --silent"), {}),
        "kvm": named("enable KVM"),
        "emulator": uses("reactivecircus/android-emulator-runner@"),
        "upload": uses("actions/upload-artifact@"),
    }


def expected_job(ui: dict[str, dict[str, Any]]) -> dict[str, Any]:
    emulator = ui["emulator"]
    steps = [
        {"uses": ui["checkout"].get("uses"), "with": {"fetch-depth": 0, "persist-credentials": False, "ref": "${{ github.event.pull_request.head.sha }}"}},
        ui["java"],
        ui["jdk"],
        ui["gradle"],
        ui["python"],
        ui["node"],
        {**ui["npm"], "name": NPM_NAME},
        ui["kvm"],
        {"name": BUILD_NAME, "env": {"EVENT_NAME": "${{ github.event_name }}"}, "run": EXPECTED_BUILD_RUN},
        {
            "uses": emulator.get("uses"),
            "env": {"BASE_APK_ARGS": BASE_APK_ARGS},
            "with": {"api-level": 34, "arch": "x86_64", "target": "google_apis", "emulator-options": EMULATOR_OPTIONS, "script": EXPECTED_SCRIPT},
        },
        {"name": "job summary (the figures table, or the reason there is none)", "if": "always()", "run": EXPECTED_SUMMARY_RUN},
        {
            "name": "startup figures",
            "if": "always()",
            "uses": ui["upload"].get("uses"),
            "with": {"name": "startup-figures", "path": ARTIFACT_PATH, "if-no-files-found": "warn", "retention-days": 30},
        },
    ]
    return {"name": "startup", "if": IF, "runs-on": "ubuntu-latest", "timeout-minutes": 60, "concurrency": CONCURRENCY, "steps": steps}


def _no_comments(text: str) -> str:
    return "\n".join(re.sub(r"\s#.*$", "", line) for line in text.splitlines() if not line.lstrip().startswith("#"))


def _step_of(job: dict[str, Any], prefix: str) -> dict[str, Any]:
    raw = job.get("steps")
    return next((s for s in raw if isinstance(s, dict) and str(s.get("uses", "")).startswith(prefix)), {}) if isinstance(raw, list) else {}


def _proxy_port_problems(text: str) -> list[str]:
    ports: list[set[str]] = [set(re.findall(flag + r"(\S+?)(?=\s|\"|\)|$)", text)) for flag in PORT_FLAGS]
    counts = [len(re.findall(flag, text)) for flag in PORT_FLAGS]
    consistent = counts == [2, 2, 3, 3] and ports[0] == ports[2] and ports[1] == ports[3] and all(len(p) == 1 for p in ports)
    numeric = all(p.isdigit() for group in ports for p in group)
    if not (consistent and numeric) or {int(p) for group in ports for p in group} & SUITE_PORTS or ports[0] == ports[1]:
        return [
            "startup.yml: the proxy ports must be the same everywhere (-Ptally.benchmark.authPort and firestorePort for the head and the base "
            "APK, --proxy-auth-port and --proxy-firestore-port for the measurement, the frame budget and the upgrade script), two distinct ports, "
            "none of the suite's own (9099, 8080)"
        ]
    return []


def workflow_problems(root: Path) -> list[str]:
    path = root / WORKFLOW
    if not path.is_file():
        return ["startup.yml is missing"]
    text = path.read_text()
    wf = yaml_load.safe_load(text)
    if not isinstance(wf, dict):
        return ["startup.yml is not a mapping"]
    _name, ui_text, placed = ci_jobs.find(ci_jobs.read(root), "ui-part")
    ui = _ui_steps(yaml_load.safe_load(ui_text) or {})
    jobs = wf.get("jobs")
    job = jobs.get("startup") if isinstance(jobs, dict) else None
    job = job if isinstance(job, dict) else {}
    out: list[str] = list(placed)
    if not isinstance(jobs, dict) or set(jobs) != {"startup"}:
        out.append("startup.yml must have exactly one job, startup")
    if set(wf) - {True, "on"} != {"name", "permissions", "env", "jobs"} or wf.get("env") != ENV or wf.get("name") != "Startup measurement":
        out.append("startup.yml top-level keys must be exactly name, on, permissions, env (GRADLE_OPTS only) and jobs (no defaults; concurrency is the job's)")
    if job.get("concurrency") != CONCURRENCY:
        out.append(f"startup.yml: concurrency must be the job's, exactly {CONCURRENCY} (at the workflow level a skipped run cancels a measurement)")
    if wf.get("on", wf.get(True)) != ON:
        out.append(f"startup.yml triggers (on) must be exactly {ON}")
    if wf.get("permissions") != {"contents": "read"} or "permissions" in job:
        out.append("startup.yml permissions must be exactly `contents: read` at the workflow, with no override on the job")
    if re.search(r"\bsecrets\b|github\.token|GITHUB_TOKEN", _no_comments(text)):
        out.append("startup.yml names a secret or the token (no secret, and the figures are no PR comment)")
    if job.get("if") != IF:
        out.append(f"startup.yml: the job must run for a pull request only with the label {LABEL} or {UPGRADE_LABEL} (and not for another label added to it)")
    emulator = _step_of(job, "reactivecircus/android-emulator-runner@")
    image = {k: (emulator.get("with") or {}).get(k) for k in ("api-level", "arch", "target")}
    if image != {k: (ui["emulator"].get("with") or {}).get(k) for k in image}:
        out.append("startup.yml: the emulator's api-level, arch and target must equal the ui-part job's (M2.md S2)")
    if emulator.get("uses") != ui["emulator"].get("uses"):
        out.append("startup.yml: reactivecircus/android-emulator-runner must be pinned at the ui-part job's sha")
    script = str((emulator.get("with") or {}).get("script", ""))
    if script.count(f"npx --no-install {EXEC} ") != 3:  # the measurement, the frame budget and the upgrade check, each in its own emulator suite
        out.append(f"startup.yml: each script line (the measurement, the frame budget and the upgrade check) must run inside `{EXEC}`, as the ui-part job does")
    if not script.startswith(f"{WIFI_OFF}cd firebase && "):
        out.append(f"startup.yml: the script must turn the phone's Wi-Fi off first and go on only when that worked (`{WIFI_OFF}`; M2-393.1)")
    if " --wifi-off " not in script:
        out.append("startup.yml: the measurement must pass --wifi-off, so that its figures say where the series breaks (M2-393.1)")
    if TC not in script:
        out.append(f"startup.yml: the script must pass{TC} (netem needs root; M2-43.2)")
    if SETS not in script:
        out.append(f"startup.yml: the script must measure {SETS}")
    if f"python3 -I {FRAMES} " not in script:
        out.append(f"startup.yml: the script must also run {FRAMES}, the scroll frame-time budget (M2-63)")
    if "scripts/startup_upgrade.py" not in script:
        out.append("startup.yml: the script must also run scripts/startup_upgrade.py in the same emulator (M2-61)")
    code = _no_comments(text)
    if len(re.findall(r"-Ptally\.versionCode=", code)) != 2 or "-Ptally.versionCode=2\n" not in code or "-Ptally.versionCode=1)" not in code:
        out.append("startup.yml: the version code of the head must be 2 and the base's 1 (-Ptally.versionCode), so the install over it is an upgrade (M2-61)")
    out += _proxy_port_problems(_no_comments(text))
    upload = _step_of(job, "actions/upload-artifact@")
    figures = upload.get("with") or {}
    if (figures.get("name"), figures.get("retention-days"), upload.get("if")) != ("startup-figures", 30, "always()"):
        out.append("startup.yml: the startup-figures artifact step must run `if: always()` with retention-days 30")
    if job != expected_job(ui):
        out.append(JOB_PROBLEM)
    return out


def wiring_problems(root: Path) -> list[str]:
    verify = _active_lines((root / "scripts/verify.sh").read_text())
    out = [f"verify.sh has no active step: {want}" for want in VERIFY_STEPS if want not in verify]
    tasks = _steps(_job(ci_jobs.expand((root / CI).read_text()), "tasks"))
    for cmd in CI_COMMANDS:
        if not any(ln.removeprefix("- ") == f"run: {cmd}" for s in tasks for ln in _active_lines(s)):
            out.append(f"ci.yml tasks job has no step running: {cmd}")
    return out


def problems(root: str | Path = ROOT) -> list[str]:
    root = Path(root)
    found = workflow_problems(root)
    return found if found == ["startup.yml is missing"] else found + wiring_problems(root)


def main(root: str | Path = ROOT) -> int:
    found = problems(root)
    for p in found:
        print(f"check_startup_workflow: {p}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
