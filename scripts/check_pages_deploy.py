"""M1-171 (owner decision 7301712027 on #475): freezes .github/workflows/pages.yml, the GitHub Pages deploy of tally.bjarkebjarke.dk.
Fails closed. Only a push to main triggers it and both jobs carry IF (push, main, no fork): a pull request never builds or deploys.
Permissions are {} except build's contents: read and deploy's pages: write and id-token: write; deploy needs build and runs in the
environment github-pages. Each job has exactly the steps, `with` and ids below and no other keys; the artifact keeps hidden files
(/.well-known/). No secret or token; no other workflow uses a Pages action or holds a pages permission; site/ keeps SITE_FILES;
timeouts 1 to 60 minutes, no overlap; verify.sh and CI run COMMANDS. Run: python3 -I scripts/check_pages_deploy.py (exit 1 on a problem)."""

import re
import sys
from pathlib import Path
from typing import Any

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
from check_rules_deploy import _strings  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
WORKFLOW = ".github/workflows/pages.yml"
IF = "github.event_name == 'push' && github.ref == 'refs/heads/main' && !github.event.repository.fork"
ON = {"push": {"branches": ["main"]}}
CONCURRENCY = {"group": "pages", "cancel-in-progress": False}
BUILD = 'python3 -I scripts/build_site.py --out "$RUNNER_TEMP/site"'
UPLOAD = "actions/upload-pages-artifact@"
DEPLOY = "actions/deploy-pages@"
STEPS = {"build": ["actions/checkout@", "actions/setup-python@", BUILD, UPLOAD], "deploy": [DEPLOY]}
WITH = {
    "actions/checkout@": {"persist-credentials": False},
    "actions/setup-python@": {"python-version": "3.13"},
    UPLOAD: {"path": "${{ runner.temp }}/site", "include-hidden-files": True},
    DEPLOY: None,
}
IDS = {DEPLOY: "deployment"}
PERMISSIONS = {"build": {"contents": "read"}, "deploy": {"pages": "write", "id-token": "write"}}
ENVIRONMENT = {"name": "github-pages", "url": "${{ steps.deployment.outputs.page_url }}"}
JOB_KEYS = {"build": {"name", "if", "runs-on", "timeout-minutes", "permissions", "steps"}}
JOB_KEYS["deploy"] = JOB_KEYS["build"] | {"needs", "environment"}
STEP_KEYS = {"name", "id", "uses", "with", "run"}
COMMANDS = ("python3 -I scripts/test_build_site.py", "python3 -I scripts/test_pages_deploy.py", "python3 -I scripts/check_pages_deploy.py")
SITE_FILES = ("site/index.html", "site/.nojekyll")
PAGES_ACTIONS = re.compile(r"actions/(?:deploy-pages|upload-pages-artifact|configure-pages)\b")


def _kind(s: dict[str, Any]) -> Any:
    uses = s.get("uses") or ""
    prefix = next((k for k in WITH if uses.startswith(k)), None)
    return prefix if prefix and re.fullmatch(r"[0-9a-f]{40}", uses[len(prefix) :]) else uses or s.get("run")


def job_problems(name: str, job: object) -> list[str]:
    where = f"pages.yml job {name}"
    if not isinstance(job, dict):
        return [f"{where}: not a mapping"]
    extra = set(job) - JOB_KEYS[name]
    out = [f"{where}: keys {sorted(extra)} are not allowed"] if extra else []
    if job.get("if") != IF:
        out.append(f"{where}: if must be exactly `{IF}`")
    if job.get("permissions") != PERMISSIONS[name]:
        out.append(f"{where}: permissions must be exactly {PERMISSIONS[name]}, not {job.get('permissions')!r}")
    timeout = job.get("timeout-minutes")
    if type(timeout) is not int or not 1 <= timeout <= 60:
        out.append(f"{where}: timeout-minutes must be a whole number from 1 to 60, not {timeout!r}")
    if job.get("runs-on") != "ubuntu-latest":
        out.append(f"{where}: runs-on must be ubuntu-latest")
    if name == "deploy":
        if job.get("environment") != ENVIRONMENT:
            out.append(f"{where}: environment must be exactly {ENVIRONMENT}, not {job.get('environment')!r}")
        if job.get("needs") not in ("build", ["build"]):
            out.append(f"{where}: needs must be build (the artifact exists first)")
    raw_steps = job.get("steps")
    steps: list[dict[str, Any]] = [s if isinstance(s, dict) else {} for s in raw_steps] if isinstance(raw_steps, list) else []
    kinds = [_kind(s) for s in steps]
    if kinds != STEPS[name]:
        out.append(f"{where}: steps must be exactly {STEPS[name]} (pinned uses, exact run lines), not {kinds}")
        return out
    for s, kind in zip(steps, kinds, strict=True):
        label = f"{where} step {s.get('name') or kind}"
        if set(s) - STEP_KEYS:
            out.append(f"{label}: keys {sorted(set(s) - STEP_KEYS)} are not allowed (no env, working-directory, if, shell)")
        if "uses" in s and s.get("with") != WITH[kind]:
            out.append(f"{label}: with must be exactly {WITH[kind]}, not {s.get('with')!r}")
        if s.get("id") != IDS.get(kind):
            out.append(f"{label}: id must be {IDS.get(kind)!r}")
    return out


def workflow_problems(w: object) -> list[str]:
    if not isinstance(w, dict):
        return ["pages.yml: not a mapping"]
    out = []
    if extra := set(w) - {"name", True, "permissions", "concurrency", "jobs"}:
        out.append(f"pages.yml: top-level keys {sorted(map(str, extra))} are not allowed")
    if w.get(True) != ON:
        out.append(f"pages.yml: the only trigger must be {ON}, not {w.get(True)!r}")
    if w.get("permissions") != {}:
        out.append("pages.yml: workflow-level permissions must be {}")
    if w.get("concurrency") != CONCURRENCY:
        out.append(f"pages.yml: concurrency must be {CONCURRENCY} (deploys queue, never overlap or cancel)")
    jobs = w.get("jobs")
    if not isinstance(jobs, dict):
        jobs = {}
    if set(jobs) != set(STEPS):
        out.append(f"pages.yml: jobs must be exactly {sorted(STEPS)}, not {sorted(jobs)}")
    for name in STEPS:
        out += job_problems(name, jobs.get(name))
    if any(re.search(r"\bsecrets\b|(?<![\w-])token(?![\w-])", s, re.IGNORECASE) for s in _strings(w)):
        out.append("pages.yml: names a secret or a token; the deploy needs none (the job's id-token is the whole credential)")
    return out


def _runs(text: str, command: str) -> bool:
    return any(re.fullmatch(rf"step\s+[\w-]+\s+{re.escape(command)}", ln.strip()) for ln in text.splitlines())


def wiring_problems(verify: str, ci: str) -> list[str]:
    tasks = ((yaml_load.safe_load(ci_jobs.expand(ci)) or {}).get("jobs") or {}).get("tasks") or {}
    runs = [s.get("run") for s in tasks.get("steps") or [] if isinstance(s, dict)]
    out = [f"verify.sh must run `{cmd}` as a step" for cmd in COMMANDS if not _runs(verify, cmd)]
    return out + [f"ci.yml job tasks must run `{cmd}`" for cmd in COMMANDS if cmd not in runs]


def other_problem(text: str) -> str | None:
    """Why another workflow could publish the site (it uses a Pages action or holds a `pages` permission), or None."""
    if PAGES_ACTIONS.search(text):
        return "uses a Pages action"
    try:
        w = yaml_load.safe_load(text)
    except yaml.YAMLError:
        return "unreadable"
    if any(PAGES_ACTIONS.search(s) for s in _strings(w)):
        return "uses a Pages action (on a line YAML joins)"
    w = w if isinstance(w, dict) else {}
    jobs = w.get("jobs")
    if not isinstance(jobs, dict):
        jobs = {}
    scopes = [w.get("permissions")] + [j.get("permissions") for j in jobs.values() if isinstance(j, dict)]
    return "holds a pages permission" if any(isinstance(p, dict) and "pages" in p for p in scopes) else None


def problems(root: str | Path = ROOT) -> list[str]:
    root = Path(root)
    try:
        out = workflow_problems(yaml_load.safe_load((root / WORKFLOW).read_text()))
        out += wiring_problems((root / "scripts/verify.sh").read_text(), (root / ".github/workflows/ci.yml").read_text())
    except (OSError, yaml.YAMLError) as e:
        return [f"pages-deploy: unreadable: {e}"]
    out += [f"{p} is missing (Pages needs an index; .nojekyll keeps Jekyll off a branch source)" for p in SITE_FILES if not (root / p).is_file()]
    for path in sorted((root / ".github/workflows").glob("*.y*ml")):
        if path.name != Path(WORKFLOW).name and (other := other_problem(path.read_text())):
            out.append(f"{path.name}: {other}; only pages.yml may publish the site")
    return out


if __name__ == "__main__":
    found = problems()
    for p in found:
        print(p)
    sys.exit(1 if found else 0)
