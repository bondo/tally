"""M2-382: the Firebase emulators run on the JDK firebase-tools asks for, and Gradle keeps its own.

firebase-tools warns below Java 25 and drops it in firebase-tools 16. On Linux it starts the `java` on PATH, not JAVA_HOME's, while Gradle
takes JAVA_HOME; so one job can have both. In every workflow:
  * a job that runs the emulators (`emulators:exec`, `emulators:start`, or an npm script of firebase/package.json that does) has one
    actions/setup-java step: java-version 25, or, when it also runs Gradle, the two lines 25 and 21, the last of which becomes JAVA_HOME,
    followed by the step PATH_RUN, which puts 25 on PATH, before the first emulator step,
  * any job that runs Gradle keeps 21 as its JAVA_HOME,
  * verify.sh and the CI `tasks` job run this check and its tests.
Run: python3 -I scripts/check_emulator_jdk.py  (exit 1 and one line per problem).
"""

import json
import re
import sys
from pathlib import Path
from typing import Any

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
EMULATOR_JDK = "25"  # firebase-tools' TARGET_JAVA_MAJOR_VERSION
BUILD_JDK = "21"
PACKAGE = "firebase/package.json"
TESTS_CMD = "python3 -I scripts/test_check_emulator_jdk.py"
CHECK_CMD = "python3 -I scripts/check_emulator_jdk.py"
VERIFY_STEPS = (f"step emulator-jdk-tests {TESTS_CMD}", f"step emulator-jdk {CHECK_CMD}")
PATH_STEP_NAME = "the emulators run on the JDK firebase-tools asks for; Gradle keeps JAVA_HOME (M2-382)"
PATH_RUN = 'test -x "$JAVA_HOME_25_X64/bin/java" && echo "$JAVA_HOME_25_X64/bin" >> "$GITHUB_PATH"'
EMULATORS = re.compile(r"\bemulators:(?:exec|start)\b")
NPM_OPTIONS = r"(?:\s+(?:(?:--prefix|--workspace|-C|-w)(?:\s+|=)\S+|-\S+))*"  # an option may take its value as the next word
NPM = re.compile(rf"\bnpm{NPM_OPTIONS}\s+(?:(?:test|t)\b|run(?:-script)?{NPM_OPTIONS}\s+([\w:-]+))")


def _commands(step: dict[str, Any]) -> str:
    """What the step runs: its `run`, and the `script` of an action such as the Android emulator runner."""
    with_ = step.get("with")
    return f"{step.get('run', '')}\n{with_.get('script', '') if isinstance(with_, dict) else ''}"


def _starts_emulators(step: dict[str, Any], scripts: set[str]) -> bool:
    text = _commands(step)
    return bool(EMULATORS.search(text)) or any((m.group(1) or "test") in scripts for m in NPM.finditer(text))


def _runs_gradle(steps: list[dict[str, Any]]) -> bool:
    return any("gradlew" in _commands(s) or str(s.get("uses", "")).startswith("gradle/actions/") for s in steps)


def _versions(step: dict[str, Any]) -> list[str]:
    """java-version as setup-java reads it: one version a line, the last one becomes JAVA_HOME."""
    with_ = step.get("with")
    value = with_.get("java-version", "") if isinstance(with_, dict) else ""
    return [ln.strip() for ln in str(value).splitlines() if ln.strip()]


def _jobs(root: Path) -> tuple[list[tuple[str, list[dict[str, Any]]]], list[str]]:
    """((`file job`, steps) of every job of every workflow, problems of files that cannot be read)."""
    jobs: list[tuple[str, list[dict[str, Any]]]] = []
    out: list[str] = []
    for path in sorted((root / ".github/workflows").glob("*.y*ml")):
        try:
            workflow = yaml_load.safe_load(path.read_text())
        except (OSError, yaml.YAMLError):
            out.append(f"{path.name}: unreadable")
            continue
        raw = workflow.get("jobs") if isinstance(workflow, dict) else None
        for name, job in (raw if isinstance(raw, dict) else {}).items():
            steps = job.get("steps") if isinstance(job, dict) else None
            jobs.append((f"{path.name} {name}", [s for s in steps if isinstance(s, dict)] if isinstance(steps, list) else []))
    return jobs, out


def _emulator_scripts(root: Path) -> set[str]:
    scripts = json.loads((root / PACKAGE).read_text())["scripts"]
    return {name for name, command in scripts.items() if EMULATORS.search(str(command))}


def emulator_jobs(root: Path = ROOT) -> list[str]:
    scripts = _emulator_scripts(root)
    return [name for name, steps in _jobs(root)[0] if any(_starts_emulators(s, scripts) for s in steps)]


def job_problems(name: str, steps: list[dict[str, Any]], scripts: set[str]) -> list[str]:
    where = name.replace(" ", " job ", 1)
    java = [i for i, s in enumerate(steps) if str(s.get("uses", "")).startswith("actions/setup-java@")]
    first = next((i for i, s in enumerate(steps) if _starts_emulators(s, scripts)), None)
    gradle = _runs_gradle(steps)
    out: list[str] = []
    if gradle and any(_versions(steps[i])[-1:] != [BUILD_JDK] for i in java):
        out.append(f"{where}: runs Gradle, so the last java-version (JAVA_HOME) must be {BUILD_JDK}")
    if first is None:
        return out
    if len(java) != 1:
        return [*out, f"{where}: runs the emulators, so it needs exactly one actions/setup-java step"]
    want = [EMULATOR_JDK, BUILD_JDK] if gradle else [EMULATOR_JDK]
    if _versions(steps[java[0]]) != want:
        lines = f"the lines {' and '.join(want)}" if gradle else EMULATOR_JDK
        out.append(f"{where}: java-version must be {lines}, not {_versions(steps[java[0]])} (runs the emulators)")
    if java[0] > first:
        out.append(f"{where}: actions/setup-java must come before the first emulator step")
    on_path = any(s.get("run") == PATH_RUN and set(s) <= {"name", "run"} for s in steps[java[0] + 1 : first])
    if gradle and not on_path:
        out.append(f"{where}: needs the step `{PATH_RUN}` (no `if`) after setup-java and before the first emulator step")
    return out


def wiring_problems(root: Path) -> list[str]:
    verify = [ln.strip() for ln in (root / "scripts/verify.sh").read_text().splitlines()]
    out = [f"verify.sh must run `{step}`" for step in VERIFY_STEPS if step not in verify]
    ci = yaml_load.safe_load(ci_jobs.expand((root / ".github/workflows/ci.yml").read_text())) or {}
    runs = [s.get("run") for s in ((ci.get("jobs") or {}).get("tasks") or {}).get("steps") or [] if isinstance(s, dict)]
    return out + [f"ci.yml job tasks must run `{cmd}`" for cmd in (TESTS_CMD, CHECK_CMD) if cmd not in runs]


def problems(root: Path = ROOT) -> list[str]:
    try:
        scripts = _emulator_scripts(root)
        jobs, out = _jobs(root)
        for name, steps in jobs:
            out += job_problems(name, steps, scripts)
        return out + wiring_problems(root)
    except (OSError, ValueError, KeyError, yaml.YAMLError) as e:
        return [f"emulator-jdk: unreadable: {e}"]


def main(root: Path = ROOT) -> int:
    found = problems(root)
    for p in found:
        print(p)
    return 1 if found else 0


if __name__ == "__main__":
    raise SystemExit(main())
