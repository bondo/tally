"""M2-307: freezes .github/workflows/repeat-tests.yml, which repeats a pair of emulator tests to catch a flake.

Fails closed: workflow_dispatch is the only trigger (no PR gets slower, nobody else's change starts it), `contents: read` and no override,
no secret or token, one job with a fixed matrix and a timeout, and the inputs reach the job only as environment values, checked by
scripts/repeat_tests.py (which holds the upper limit on the repeats) before anything is built. The pinned actions, the KVM step, the
emulator image and its disk in memory (M2-393) are the ui-part job's, so a bump moves both. The whole parsed job is compared with the frozen mapping.
verify.sh and the CI `tasks` job run this check and its tests.
Run: python3 -I scripts/check_repeat_workflow.py  (exit 1 and one line per problem).
"""

import re
import sys
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import repeat_tests  # noqa: E402  # justified: must follow the sys.path insert above
from check_startup_workflow import _no_comments, _ui_steps  # noqa: E402  # justified: must follow the sys.path insert above
from check_ui_emulators import DISK, DISK_USED, EMULATOR_OPTIONS, _active_lines, _job, _steps  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
WORKFLOW = ".github/workflows/repeat-tests.yml"
MAX_TIMEOUT = 120
CEILING = 500  # the most repeats repeat_tests.py may allow on one emulator
ENV = {"GRADLE_OPTS": "-Dorg.gradle.daemon=false"}
INPUTS = {"module": "MODULE", "first": "FIRST", "second": "SECOND", "repeats": "REPEATS"}
JOB_ENV = {name: f"${{{{ inputs.{key} }}}}" for key, name in INPUTS.items()}
CHECK_RUN = "python3 -I scripts/repeat_tests.py check"
SCRIPT = (
    "cd firebase && npx --no-install firebase emulators:exec --only auth,firestore --project demo-tally "
    '"cd .. && python3 -I scripts/repeat_tests.py run --out $RUNNER_TEMP/repeat --summary $GITHUB_STEP_SUMMARY"'
)
COMMANDS = (
    ("repeat-tests-tests", "python3 -I scripts/test_repeat_tests.py"),
    ("repeat-workflow-tests", "python3 -I scripts/test_check_repeat_workflow.py"),
    ("repeat-workflow", "python3 -I scripts/check_repeat_workflow.py"),
)


def expected_job(ui: dict[str, dict[str, Any]]) -> dict[str, Any]:
    emulator = ui["emulator"]
    steps = [
        {"uses": ui["checkout"].get("uses"), "with": {"persist-credentials": False}},
        ui["java"],
        ui["jdk"],
        ui["gradle"],
        ui["python"],
        {"name": "the inputs are two tests and a number of repeats within the limit", "run": CHECK_RUN},
        ui["node"],
        {**ui["npm"], "name": "install the Firebase CLI (the Auth and Firestore emulators the tests talk to)"},
        ui["kvm"],
        DISK,
        {"name": "build the module's APKs, once", "run": "python3 -I scripts/repeat_tests.py build"},
        {
            "uses": emulator.get("uses"),
            "env": emulator.get("env"),
            "with": {"api-level": 34, "arch": "x86_64", "target": "google_apis", "emulator-options": EMULATOR_OPTIONS, "script": SCRIPT},
        },
        {"name": DISK_USED, "if": "always()", "run": 'df -m "$HOME/.android/avd"'},
        {
            "name": "the logcat, screen and dumps of the caught failure",
            "if": "always()",
            "uses": ui["upload"].get("uses"),
            "with": {
                "name": "repeat-failure-${{ matrix.emulator }}-${{ github.run_attempt }}",
                "path": "${{ runner.temp }}/repeat",
                "if-no-files-found": "ignore",
                "retention-days": 14,
            },
        },
    ]
    return {
        "name": "repeat",
        "strategy": {"fail-fast": False, "matrix": {"emulator": [1, 2, 3, 4]}},
        "runs-on": "ubuntu-latest",
        "timeout-minutes": MAX_TIMEOUT,
        "env": JOB_ENV,
        "steps": steps,
    }


def workflow_problems(root: Path) -> list[str]:
    path = root / WORKFLOW
    if not path.is_file():
        return ["repeat-tests.yml is missing"]
    text = path.read_text()
    wf = yaml_load.safe_load(text)
    if not isinstance(wf, dict):
        return ["repeat-tests.yml is not a mapping"]
    _name, ui_text, placed = ci_jobs.find(ci_jobs.read(root), "ui-part")
    jobs = wf.get("jobs")
    job = jobs.get("repeat") if isinstance(jobs, dict) else None
    job = job if isinstance(job, dict) else {}
    on = wf.get("on", wf.get(True))
    out: list[str] = list(placed)
    if not isinstance(on, dict) or set(on) != {"workflow_dispatch"}:
        out.append("repeat-tests.yml must be started by hand: workflow_dispatch only, no other trigger")
    elif set((on["workflow_dispatch"] or {}).get("inputs") or {}) != set(INPUTS):
        out.append(f"repeat-tests.yml inputs must be exactly {', '.join(INPUTS)}")
    if wf.get("permissions") != {"contents": "read"} or "permissions" in job:
        out.append("repeat-tests.yml permissions must be exactly `contents: read` at the workflow, with no override on the job")
    if re.search(r"\bsecrets\b|github\.token|GITHUB_TOKEN", _no_comments(text), re.IGNORECASE):
        out.append("repeat-tests.yml names a secret or the token")
    if not isinstance(jobs, dict) or set(jobs) != {"repeat"}:
        out.append("repeat-tests.yml must have exactly one job, repeat")
    if set(wf) - {True, "on"} != {"name", "permissions", "env", "jobs"} or wf.get("env") != ENV:
        out.append("repeat-tests.yml top-level keys must be exactly name, on, permissions, env (GRADLE_OPTS only) and jobs")
    timeout = job.get("timeout-minutes")
    if type(timeout) is not int or not 1 <= timeout <= MAX_TIMEOUT:
        out.append(f"repeat-tests.yml: timeout-minutes must be a whole number from 1 to {MAX_TIMEOUT}")
    raw = job.get("steps")
    runs = [str(s.get("run", "")) for s in (raw if isinstance(raw, list) else []) if isinstance(s, dict)]
    checked = CHECK_RUN in runs and runs.index(CHECK_RUN) < next((i for i, run in enumerate(runs) if run.endswith(" build")), 0)
    over = {"MODULE": "processdeath", "FIRST": "dk.bjarkebjarke.tally.A#a", "SECOND": "dk.bjarkebjarke.tally.B#b", "REPEATS": str(CEILING + 1)}
    if not checked or job.get("env") != JOB_ENV or repeat_tests.MAX_REPEATS > CEILING or repeat_tests.inputs(over)[0] is not None:
        out.append(
            f"repeat-tests.yml: the repeats need an upper limit: REPEATS is the input alone, `{CHECK_RUN}` runs before the build, "
            f"and scripts/repeat_tests.py refuses more than {CEILING}"
        )
    elsewhere = [{k: v for k, v in other.items() if k != "env"} for other in (jobs or {}).values() if isinstance(other, dict)] if isinstance(jobs, dict) else []
    if re.search(r"\$\{\{[^}]*\binputs\b", str(elsewhere)):
        out.append("repeat-tests.yml: an input reaches the job only through the job's env, never a step or a shell line")
    if job != expected_job(_ui_steps(yaml_load.safe_load(ui_text) or {})):
        out.append("repeat-tests.yml jobs.repeat (parsed) is not equal to the frozen job in check_repeat_workflow.py")
    return out


def wiring_problems(root: Path) -> list[str]:
    verify = _active_lines((root / "scripts/verify.sh").read_text())
    out = [f"verify.sh has no active step: step {name} {cmd}" for name, cmd in COMMANDS if f"step {name} {cmd}" not in verify]
    tasks = _steps(_job(ci_jobs.expand((root / ".github/workflows/ci.yml").read_text()), "tasks"))
    for _name, cmd in COMMANDS:
        if not any(ln.removeprefix("- ") == f"run: {cmd}" for s in tasks for ln in _active_lines(s)):
            out.append(f"ci.yml tasks job has no step running: {cmd}")
    return out


def problems(root: str | Path = ROOT) -> list[str]:
    root = Path(root)
    found = workflow_problems(root)
    return found if found == ["repeat-tests.yml is missing"] else found + wiring_problems(root)


def main(root: str | Path = ROOT) -> int:
    found = problems(root)
    for p in found:
        print(f"check_repeat_workflow: {p}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
