"""M2-203 (owner decision 7990252998 on #1088): freezes .github/workflows/dependency-submission.yml, which submits the Gradle dependency graph in
place of GitHub's automatic submission. Fails closed.

  * triggers: push to main with exactly PATHS (the Gradle inputs; the test holds them against the repository), and workflow_dispatch; no other,
  * no permission at workflow level; one job, main only (also for a run by hand), with `contents: write` and nothing else; no secret,
  * the job checks out without keeping the token, sets up Java and runs gradle/actions/dependency-submission, nothing else,
  * with the automatic submission's excluded configurations, so both list the same,
  * under the job correlator and detector name of the automatic submission: GitHub keeps the latest snapshot of each such pair, so ours replaces its
    last one. Other names would leave that one in the graph, and in the Dependabot alerts, after the automatic submission is off.
The action's sha is check_ci_hardening.py's (pin format) and check_action_pins.py's (the tag's commit), so a Dependabot bump passes.
Run: python3 -I scripts/check_dependency_submission.py  (exit 1 and one line per problem).
"""

import re
import sys
from pathlib import Path
from typing import Any

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent))
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
WORKFLOW = ".github/workflows/dependency-submission.yml"
# GitHub's path filter: `*` stays within one directory, `**` crosses them, and `**/` also matches nothing. No other glob syntax is used.
PATHS = [
    "**/*.gradle",
    "**/*.gradle.kts",
    "**/gradle.properties",
    "gradle/**",
    "gradlew",
    "gradlew.bat",
    "build-logic/**",
    WORKFLOW,
]
TRIGGERS = {"push": {"branches": ["main"], "paths": PATHS}, "workflow_dispatch": None}
TOP_LEVEL = {"name", True, "permissions", "concurrency", "jobs"}  # YAML reads the key `on` as True
CONCURRENCY = {"group": "dependency-submission-${{ github.ref }}", "cancel-in-progress": False}
JOB = "submit"
JOB_KEYS = {"name", "if", "runs-on", "timeout-minutes", "permissions", "steps"}
MAIN_ONLY = "github.ref == 'refs/heads/main'"
MAX_TIMEOUT = 60
STEPS = [
    {"uses": "actions/checkout", "with": {"persist-credentials": False}},
    {"uses": "actions/setup-java", "with": {"distribution": "temurin", "java-version": 21}},
    {
        "uses": "gradle/actions/dependency-submission",
        "env": {
            "GITHUB_DEPENDENCY_GRAPH_JOB_CORRELATOR": "dynamicdependency-graphauto-submission-submit-gradle",
            "GITHUB_DEPENDENCY_GRAPH_DETECTOR_NAME": "Automatic Dependency Submission",
            "DEPENDENCY_GRAPH_EXCLUDE_CONFIGURATIONS": "^detachedConfiguration([0-9]+)$",
        },
        "with": {"cache-disabled": True},
    },
]
PIN = re.compile(r"@[0-9a-f]{40}$")
SECRETS = re.compile(r"\bsecrets\b", re.IGNORECASE)


def matches(pattern: str, path: str) -> bool:
    regex = ""
    for part in re.split(r"(\*\*/|\*\*|\*)", pattern):
        regex += {"**/": "(?:.*/)?", "**": ".*", "*": "[^/]*"}.get(part, re.escape(part))
    return re.fullmatch(regex, path) is not None


def _strings(node: object) -> list[str]:
    """Every key and string value of a parsed workflow (comments are gone)."""
    if isinstance(node, dict):
        return [s for k, v in node.items() for s in (*_strings(k), *_strings(v))]
    if isinstance(node, list):
        return [s for v in node for s in _strings(v)]
    return [node] if isinstance(node, str) else []


def _step(step: object) -> object:
    """A step without its name and its pinned sha; a `uses` with no sha is marked and so differs."""
    if not isinstance(step, dict):
        return step
    out = {k: v for k, v in step.items() if k != "name"}
    if "uses" in out:
        action, pinned = PIN.subn("", str(out["uses"]))
        out["uses"] = action if pinned else f"{action} (no sha)"
    return out


def _job_problems(job: dict[str, Any]) -> list[str]:
    out = []
    if extra := set(job) - JOB_KEYS:
        out.append(f"job keys {sorted(map(str, extra))} are not allowed")
    if job.get("if") != MAIN_ONLY:
        out.append(f"the job must have `if: {MAIN_ONLY}`: a run by hand on another branch submits nothing")
    if job.get("runs-on") != "ubuntu-latest":
        out.append("the job must run on ubuntu-latest")
    timeout = job.get("timeout-minutes")
    if type(timeout) is not int or not 1 <= timeout <= MAX_TIMEOUT:
        out.append(f"timeout-minutes must be a whole number from 1 to {MAX_TIMEOUT}, not {timeout!r}")
    if job.get("permissions") != {"contents": "write"}:
        out.append(f"job permissions must be exactly contents: write, not {job.get('permissions')!r}")
    steps = job.get("steps")
    if not isinstance(steps, list) or [_step(s) for s in steps] != STEPS:
        out.append("the steps must be exactly STEPS of check_dependency_submission.py (step names and pinned shas aside)")
    return out


def problems(root: str | Path = ROOT) -> list[str]:
    path = Path(root) / WORKFLOW
    if not path.is_file():
        return [f"{WORKFLOW} is missing (nothing submits the Gradle dependencies once the automatic submission is off)"]
    try:
        workflow = yaml_load.safe_load(path.read_text())
    except yaml.YAMLError:
        workflow = None
    if not isinstance(workflow, dict):
        return [f"{WORKFLOW} is not a YAML mapping"]
    out = []
    if extra := set(workflow) - TOP_LEVEL:
        out.append(f"top-level keys {sorted(map(str, extra))} are not allowed")
    if workflow.get(True) != TRIGGERS:
        out.append(f"the triggers must be exactly {TRIGGERS}, not {workflow.get(True)!r}")
    if workflow.get("permissions") != {}:
        out.append(f"workflow permissions must be {{}}, not {workflow.get('permissions')!r}")
    if workflow.get("concurrency") != CONCURRENCY:
        out.append(f"concurrency must be exactly {CONCURRENCY}")
    if any(SECRETS.search(s) for s in _strings(workflow)):
        out.append("it names a secret; the submission needs none")
    jobs = workflow.get("jobs")
    if not isinstance(jobs, dict) or set(jobs) != {JOB} or not isinstance(jobs[JOB], dict):
        out.append(f"it must have exactly one job, {JOB}")
        return out
    return out + _job_problems(jobs[JOB])


if __name__ == "__main__":
    found = problems()
    for p in found:
        print(f"check_dependency_submission: {p}")
    sys.exit(1 if found else 0)
