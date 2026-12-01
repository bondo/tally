"""M1-171 (owner decision 7301712027 on #475): freezes .github/workflows/pages.yml, the GitHub Pages deploy of tally.bjarkebjarke.dk.
Fails closed: anything not listed here is a problem. Only a push to main triggers it and both jobs carry IF (push, main, no fork), so
a pull request never builds, uploads or deploys. Workflow permissions are {}; build has contents: read only; deploy needs build, runs
in the environment github-pages and alone has pages: write and id-token: write. Each job has exactly the steps, `with` and ids below
and no other keys; build uploads $RUNNER_TEMP/site with include-hidden-files (so /.well-known/ is served). No secret or token; no
other workflow uses a Pages action or holds a pages permission; site/ keeps index.html and .nojekyll; timeouts are 1 to 60 minutes,
runs never overlap; verify.sh and the CI tasks job run COMMANDS. check_rules_deploy.py lets this file alone hold id-token: write, on
its deploy job; check_ci_hardening.py checks the SHA pins. Run: python3 -I scripts/check_pages_deploy.py (exit 1, one line per problem)."""

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
WORKFLOW = ".github/workflows/pages.yml"
IF = "github.event_name == 'push' && github.ref == 'refs/heads/main' && !github.event.repository.fork"
ON = {"push": {"branches": ["main"]}}
CONCURRENCY = {"group": "pages", "cancel-in-progress": False}
BUILD = 'python3 -I scripts/build_site.py --out "$RUNNER_TEMP/site"'
UPLOAD = "actions/upload-pages-artifact@"
DEPLOY = "actions/deploy-pages@"
STEPS = {
    "build": ["actions/checkout@", "actions/setup-python@", BUILD, UPLOAD],
    "deploy": [DEPLOY],
}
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


def _kind(s):
    uses = s.get("uses") or ""
    prefix = next((k for k in WITH if uses.startswith(k)), None)
    return prefix if prefix and re.fullmatch(r"[0-9a-f]{40}", uses[len(prefix):]) else uses or s.get("run")


def job_problems(name, job):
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
    steps = job.get("steps") if isinstance(job.get("steps"), list) else []
    steps = [s if isinstance(s, dict) else {} for s in steps]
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


def _strings(node):
    """Every string key and value of a parsed workflow (comments are not part of it)."""
    if isinstance(node, str):
        yield node
    elif isinstance(node, dict):
        for k, v in node.items():
            yield from _strings(k)
            yield from _strings(v)
    elif isinstance(node, list):
        for v in node:
            yield from _strings(v)


def workflow_problems(w):
    if not isinstance(w, dict):
        return ["pages.yml: not a mapping"]
    out = []
    extra = set(w) - {"name", True, "permissions", "concurrency", "jobs"}
    if extra:
        out.append(f"pages.yml: top-level keys {sorted(map(str, extra))} are not allowed")
    if w.get(True) != ON:
        out.append(f"pages.yml: the only trigger must be {ON}, not {w.get(True)!r}")
    if w.get("permissions") != {}:
        out.append("pages.yml: workflow-level permissions must be {}")
    if w.get("concurrency") != CONCURRENCY:
        out.append(f"pages.yml: concurrency must be {CONCURRENCY} (deploys queue, never overlap or cancel)")
    jobs = w.get("jobs") if isinstance(w.get("jobs"), dict) else {}
    if set(jobs) != set(STEPS):
        out.append(f"pages.yml: jobs must be exactly {sorted(STEPS)}, not {sorted(jobs)}")
    for name in STEPS:
        out += job_problems(name, jobs.get(name))
    if any(re.search(r"\bsecrets\b|(?<![\w-])token(?![\w-])", s, re.IGNORECASE) for s in _strings(w)):
        out.append("pages.yml: names a secret or a token; the deploy needs none (the job's id-token is the whole credential)")
    return out


def _runs(text, command):
    return any(re.fullmatch(rf"step\s+[\w-]+\s+{re.escape(command)}", ln.strip()) for ln in text.splitlines())


def wiring_problems(verify, ci):
    tasks = ((yaml.safe_load(ci) or {}).get("jobs") or {}).get("tasks") or {}
    runs = [s.get("run") for s in tasks.get("steps") or [] if isinstance(s, dict)]
    out = [f"verify.sh must run `{cmd}` as a step" for cmd in COMMANDS if not _runs(verify, cmd)]
    return out + [f"ci.yml job tasks must run `{cmd}`" for cmd in COMMANDS if cmd not in runs]


def other_problem(text):
    """Why another workflow could publish the site (it uses a Pages action or holds a `pages` permission), or None."""
    if PAGES_ACTIONS.search(text):
        return "uses a Pages action"
    try:
        w = yaml.safe_load(text)
    except yaml.YAMLError:
        return "unreadable"
    if any(PAGES_ACTIONS.search(s) for s in _strings(w)):
        return "uses a Pages action (on a line YAML joins)"
    w = w if isinstance(w, dict) else {}
    jobs = w.get("jobs") if isinstance(w.get("jobs"), dict) else {}
    scopes = [w.get("permissions")] + [j.get("permissions") for j in jobs.values() if isinstance(j, dict)]
    return "holds a pages permission" if any(isinstance(p, dict) and "pages" in p for p in scopes) else None


def site_problems(root):
    return [f"{p} is missing (the Pages artifact needs an index; .nojekyll keeps Jekyll off)" for p in SITE_FILES if not (root / p).is_file()]


def problems(root=ROOT):
    root = Path(root)
    try:
        out = workflow_problems(yaml.safe_load((root / WORKFLOW).read_text()))
        out += wiring_problems((root / "scripts/verify.sh").read_text(), (root / ".github/workflows/ci.yml").read_text())
    except (OSError, yaml.YAMLError) as e:
        return [f"pages-deploy: unreadable: {e}"]
    out += site_problems(root)
    for path in sorted((root / ".github/workflows").glob("*.y*ml")):
        if path.name != Path(WORKFLOW).name and (other := other_problem(path.read_text())):
            out.append(f"{path.name}: {other}; only pages.yml may publish the site")
    return out


if __name__ == "__main__":
    found = problems()
    for p in found:
        print(p)
    sys.exit(1 if found else 0)
