"""Checks the release smoke build with R8 in CI (M1-33, best-practices checklist follow-up 7) and its launch on the emulator (M2-54).

  * the `release-smoke` job (ci.yml or ci-slow.yml, never both; M2-206): the parsed job equals one frozen mapping
    (EXPECTED_JOB): unless the PR changes only documents (M2-278, scripts/ci_scope.py), it builds `:app:assembleRelease` with
    `-Ptally.allowStandInRelease=true` (no google-services.json in CI, so the demo-tally stand-in; M1-30), then checks that R8 wrote its
    mapping file and that the APK is unsigned. It then signs a copy under app/build/release-smoke with a throwaway key made in the job
    (keytool, a random password that stays in the environment; the build output stays unsigned), enables KVM and, in the emulator runner
    pinned and configured as in the `ui-part` job, runs scripts/release_launch.py (install, launch, the sign-in screen shows, no crash).
    No secret, no signing key from outside the job, no upload. Any other key, step, flag, `if` or `needs` fails,
  * the opt-in flag appears in no other ci.yml or ci-slow.yml job, no workflow-level key of either (env reaches every job), no other workflow, no local
    composite action (.github/actions), no shell script under scripts/ (verify.sh, screenshots.sh, ...) and not in the root
    gradle.properties: any other release build must still fail (tested by scripts/test_google_services_release_gate.py),
  * the release build type keeps `isMinifyEnabled = true`, or the smoke build would not run R8,
  * verify.sh and the CI `tasks` job run this check, its tests and the launch script's tests (test_release_launch.py).
Run: python3 -I scripts/check_release_smoke.py  (exit 1 and one line per problem).
"""

import json
import re
import sys
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
from check_ui_emulators import EMULATOR_OPTIONS  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
TESTS_CMD = "python3 -I scripts/test_check_release_smoke.py"
LAUNCH_TESTS_CMD = "python3 -I scripts/test_release_launch.py"
CHECK_CMD = "python3 -I scripts/check_release_smoke.py"
VERIFY_STEPS = (
    f"step release-launch-tests {LAUNCH_TESTS_CMD}",
    f"step release-smoke-tests {TESTS_CMD}",
    f"step release-smoke {CHECK_CMD}",
)
FLAG = "allowStandInRelease"
JOB = "release-smoke"
# The whole job, frozen like the `ui` job in check_ui_emulators.py: an allowlist fails closed where a deny list (--dry-run, -x, `; true`,
# an upload, a signing secret, a quoted `"if": false`) can always be bypassed. Changing the job changes this mapping, in the same PR.
# The emulator step and the KVM step equal the `ui-part` job's (a test compares them with check_ui_emulators.EXPECTED_PART); 45 minutes as there.
SIGN_RUN = (
    "set -eu\n"
    'tools=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)\n'
    "SMOKE_KEY_PASSWORD=$(openssl rand -hex 16)\n"
    "export SMOKE_KEY_PASSWORD\n"
    'keytool -genkeypair -keystore "$RUNNER_TEMP/smoke.jks" -storepass:env SMOKE_KEY_PASSWORD -alias smoke -keyalg RSA -keysize 2048 '
    "-validity 2 -dname CN=tally-release-smoke\n"
    "mkdir -p app/build/release-smoke\n"
    '"$tools/apksigner" sign --ks "$RUNNER_TEMP/smoke.jks" --ks-pass env:SMOKE_KEY_PASSWORD --out app/build/release-smoke/signed.apk '
    "app/build/outputs/apk/release/*-release-unsigned.apk\n"
    '"$tools/apksigner" verify app/build/release-smoke/signed.apk\n'
)
# M2-278: the work skips only on the documents-only answer of the scope step; no answer does it.
SKIP_IF = "steps.scope.outputs.documents != 'skip'"
SCOPE_STEP = {
    "name": "does this change need this job? (M2-278)",
    "id": "scope",
    "run": 'python3 -I scripts/ci_scope.py documents >> "$GITHUB_OUTPUT"',
}
EXPECTED_JOB = {
    "name": "release-smoke",
    "if": "github.event_name != 'pull_request' || github.event.pull_request.draft != true",
    "runs-on": "ubuntu-latest",
    "timeout-minutes": 45,
    "steps": [
        {"uses": "actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1", "with": {"fetch-depth": 2, "persist-credentials": False}},
        # Any gradlew command needs the python pin (check_ci_hardening.py, #336): the build files run python3 Execs behind ordinary tasks.
        {"uses": "actions/setup-python@6d4fd22b20465ccc0f7354476588e8df7c9ca0e0", "with": {"python-version": "3.13"}},
        {"name": "PyYAML for the gate scripts (setup-python has none; M1-44)", "run": "pip install --require-hashes -r scripts/requirements-ci.txt"},
        SCOPE_STEP,
        {"uses": "actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880", "with": {"distribution": "temurin", "java-version": 21}, "if": SKIP_IF},
        {"uses": "gradle/actions/setup-gradle@e8fca55a592a1b6a1217db26eec54c8faaf5aceb", "if": SKIP_IF},
        {
            "if": SKIP_IF,
            "name": "release build with R8 (demo-tally stand-in config, unsigned; the one build that may pass the stand-in flag, M1-33)",
            "run": "./gradlew -q --console=plain -Ptally.allowStandInRelease=true :app:assembleRelease",
        },
        {
            "if": SKIP_IF,
            "name": "R8 ran (mapping file) and the build output is unsigned (it stays so)",
            "run": "test -s app/build/outputs/mapping/release/mapping.txt\nls app/build/outputs/apk/release/*-release-unsigned.apk\n",
        },
        {
            "if": SKIP_IF,
            "name": "sign a copy with a throwaway key made here (no secret, nothing uploaded; M2-54)",
            "run": SIGN_RUN,
        },
        {
            "if": SKIP_IF,
            "name": "enable KVM",
            "run": 'echo \'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"\' | sudo tee /etc/udev/rules.d/99-kvm4all.rules\n'
            "sudo udevadm control --reload-rules\nsudo udevadm trigger --name-match=kvm\n",
        },
        {
            "if": SKIP_IF,
            "name": "install and launch the signed copy on the emulator (the sign-in screen shows, no crash; M2-54)",
            "uses": "reactivecircus/android-emulator-runner@a421e43855164a8197daf9d8d40fe71c6996bb0d",
            "with": {
                "api-level": 34,
                "arch": "x86_64",
                "target": "google_apis",
                "emulator-options": EMULATOR_OPTIONS,
                "script": "python3 -I scripts/release_launch.py --apk app/build/release-smoke/signed.apk",
            },
        },
    ],
}
JOB_PROBLEM = "the release-smoke job (parsed) is not equal to EXPECTED_JOB in check_release_smoke.py"
MINIFY_PROBLEM = "app/build.gradle.kts: the release build type must set isMinifyEnabled = true, or the smoke build does not run R8"


def flag_problem(where: str) -> str:
    return f"-Ptally.{FLAG}=true (the CI smoke build's opt-in, M1-33) appears outside the release-smoke job: {where}"


def _active_lines(text: str) -> list[str]:
    return [ln.strip() for ln in text.splitlines() if ln.strip() and not ln.strip().startswith("#")]


def _has_flag(text: str) -> bool:
    return any(FLAG in ln for ln in _active_lines(text))


def _workflows(root: Path) -> dict[str, dict[str, Any]]:
    """ci.yml and, when it exists, ci-slow.yml, parsed."""
    return {name: yaml_load.safe_load(text) or {} for name, text in ci_jobs.read(root).items()}


def job_problems(root: Path) -> list[str]:
    _name, text, placed = ci_jobs.find(ci_jobs.read(root), JOB)
    job = ((yaml_load.safe_load(text) or {}).get("jobs") or {}).get(JOB)
    return placed + ([] if job == EXPECTED_JOB else [JOB_PROBLEM])


def flag_problems(root: Path) -> list[str]:
    """Every place that could pass the stand-in opt-in to a release build other than the frozen job."""
    found: list[str] = []
    for workflow, data in _workflows(root).items():
        found += [f"{workflow} job {name}" for name, job in (data.get("jobs") or {}).items() if name != JOB and FLAG in json.dumps(job)]
        if FLAG in json.dumps({key: value for key, value in data.items() if key != "jobs"}):
            found.append(f"{workflow} workflow-level keys")
    for path in sorted((root / ".github/workflows").glob("*.y*ml")):
        if path.name not in (ci_jobs.CI, ci_jobs.SLOW) and _has_flag(path.read_text()):
            found.append(path.name)
    for path in sorted((root / ".github/actions").rglob("*.y*ml")):  # local composite actions run inside whichever job uses them
        if _has_flag(path.read_text()):
            found.append(path.relative_to(root).as_posix())
    files = sorted((root / "scripts").rglob("*.sh")) + [root / "gradle.properties"]
    for path in files:
        if path.is_file() and _has_flag(path.read_text()):
            found.append(path.relative_to(root).as_posix())
    return [flag_problem(where) for where in found]


def minify_problems(root: Path) -> list[str]:
    build = (root / "app/build.gradle.kts").read_text()
    m = re.search(r"(?m)^        release \{\n(.*?)^        \}\n", build, re.S)
    ok = m is not None and re.search(r"(?m)^\s*isMinifyEnabled = true\s*$", m.group(1)) is not None
    return [] if ok else [MINIFY_PROBLEM]


def _tasks_steps(root: Path) -> list[str]:
    text = ci_jobs.expand((root / ".github/workflows/ci.yml").read_text())
    m = re.search(r"^  tasks:\n(.*?)(?=^  [A-Za-z][\w-]*:[ \t]*$|\Z)", text, re.S | re.M)
    return re.split(r"(?m)^      - ", m.group(1))[1:] if m else []


def wiring_problems(root: Path) -> list[str]:
    verify = _active_lines((root / "scripts/verify.sh").read_text())
    problems = [f"verify.sh has no active step: {want}" for want in VERIFY_STEPS if want not in verify]
    tasks = _tasks_steps(root)
    for cmd in (TESTS_CMD, LAUNCH_TESTS_CMD, CHECK_CMD):
        if not any(ln.removeprefix("- ") == f"run: {cmd}" for s in tasks for ln in _active_lines(s)):
            problems.append(f"ci.yml tasks job has no step running: {cmd}")
    return problems


def problems(root: Path | str = ROOT) -> list[str]:
    root = Path(root)
    return job_problems(root) + flag_problems(root) + minify_problems(root) + wiring_problems(root)


def main(root: Path | str = ROOT) -> int:
    found = problems(root)
    for p in found:
        print(f"check_release_smoke: {p}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
