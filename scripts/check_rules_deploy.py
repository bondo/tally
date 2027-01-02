"""M1-127 (owner decisions 7239676323 item 2 and 7242591575 on #399): freezes .github/workflows/rules-deploy.yml, the keyless
production rules deploy. Fails closed: anything not listed here is a problem.

  * the only trigger is a push to `main` whose diff changes firebase/firestore.rules (no pull_request, dispatch, schedule or tags),
    and every job is guarded by IF below (a push, on main, not in a fork);
  * workflow permissions are `{}`; job `test` has contents: read only and no environment; job `deploy` needs `test`, runs in the
    environment firebase-prod (restricted to main, the owner as required reviewer: settings, M1-O19) and alone has id-token: write;
  * each job has exactly the steps in STEPS, in that order, with exactly the `with`, `env` and `working-directory` given here and no
    other keys (no `if`, `continue-on-error`, `shell`), and no job- or workflow-level env, defaults, container or services;
  * auth is google-github-actions/auth through Workload Identity Federation from the environment variables WIF_PROVIDER and
    WIF_SERVICE_ACCOUNT (no credentials_json, no key), the deploy uses the firebase-tools pinned in firebase/package-lock.json
    (npx --no-install, M1-96), and scripts/rules_readback.py compares the released ruleset with the merged file;
  * before it authenticates, the deploy job checks that the checked-out rules file is still the one on main (a re-run of an older
    run must not put back stale rules); between the auth step and the deploy it runs scripts/min_version_check.py, which refuses while
    the live minVersionCode is below the supported floor (M2-78, docs/TESTING.md section 10) and reads it with the auth step's token,
    since App Check enforcement refuses a read without one (M2-78.1);
  * the file names no secret; no other workflow has a line with `firebase` or `firebase-tools[@x]` and later `deploy` (root
    options may come between; also in each parsed string, so lines YAML or a backslash-newline join count), uses the auth
    action or can get an OIDC token: no
    workflow- or job-level permissions `write-all` or with an id-token key (parsed, so escapes and aliases count), no text
    `id-token`, `write-all` or ACTIONS_ID_TOKEN_REQUEST, and an unreadable workflow fails (M1-O19's provider trusts this
    repository's main, so any such job could take on the service account without the firebase-prod approval);
  * M1-171 (owner decision 7301712027 on #475): only PAGES may name id-token, and only its job PAGES_JOB may hold the key, while that job
    runs on ubuntu-latest with actions/deploy-pages, pinned, as its one step (no env, container or reusable workflow) and the file has
    no workflow-level env or defaults (they reach that step); the other rules above hold there too;
  * M6-03 (owner decision 7436548042 on #582): PLAY may use the auth action and name id-token on its job PLAY_JOB only, while that job
    equals check_play_internal.JOBS[PLAY_JOB] (its auth takes vars.PLAY_WIF_SERVICE_ACCOUNT), the file has no workflow-level env or
    defaults, and PLAY_SCRIPT, which that job runs with the token in reach, has the sha256 PLAY_SCRIPT_SHA256 (a reviewed change to
    it updates the pin) and names no OIDC token request, STS or IAM credentials endpoint and no http(s) host but PLAY_HOST (R1-01 and
    S1-01 on #626); the rest of the file is held to the rules above as if that job were not there;
  * so rules-deploy.yml is not the only job that can get an OIDC token from M1-O19's provider: these exemptions keep what the other
    token jobs run frozen, and MO-O12's owner step (the rules service account bound to the firebase-prod subject only, not M1-O19's
    repository-wide principalSet) keeps their tokens from reaching that account;
  * timeouts are 1 to 60 minutes and runs never overlap;
  * verify.sh and the CI tasks job run this check, scripts/test_rules_deploy.py, scripts/test_rules_readback.py and
    scripts/test_min_version_check.py.
SHA pins with version comments are check_ci_hardening.py's rule (every workflow); actionlint and zizmor run on it too.
Run: python3 -I scripts/check_rules_deploy.py  (exit 1 and one line per problem)."""

import hashlib
import re
import sys
from collections.abc import Iterator
from pathlib import Path
from typing import Any

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import check_play_internal  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
WORKFLOW = ".github/workflows/rules-deploy.yml"
PAGES = ".github/workflows/pages.yml"  # M1-171: may hold id-token: write, on the job PAGES_JOB only
PAGES_JOB = "deploy"
PLAY = ".github/workflows/play-internal.yml"  # M6-03: may authenticate, on the job PLAY_JOB only
PLAY_JOB = "upload"
PLAY_SCRIPT = "scripts/play_upload.py"  # R1-01/S1-01 on #626: runs with PLAY_JOB's id-token in reach; update the pin with a reviewed change
PLAY_SCRIPT_SHA256 = "c2aeb86769f3c4aab638902ad4d55cb3359eb1efe8dfc7f921ed842801c38e14"
PLAY_HOST = "androidpublisher.googleapis.com"
PAGES_JOB_KEYS = {"name", "needs", "if", "runs-on", "timeout-minutes", "environment", "permissions", "steps"}
IF = "github.event_name == 'push' && github.ref == 'refs/heads/main' && !github.event.repository.fork"
ON = {"push": {"branches": ["main"], "paths": ["firebase/firestore.rules"]}}
CONCURRENCY = {"group": "rules-deploy", "cancel-in-progress": False}
AUTH = "google-github-actions/auth@"
INSTALL = "npm ci --ignore-scripts --silent"
TESTS = "npm test --silent"
DEPLOY = 'npx --no-install firebase deploy --only firestore:rules --project "$PROJECT_ID" --non-interactive'
# M2-78: the live config/app.minVersionCode must not be below the floor's version code (docs/TESTING.md section 10); M2-78.1: after AUTH, for its token.
MINVERSION = 'python3 -I scripts/min_version_check.py --project "$PROJECT_ID" --floor firebase/test/compat/floor.json'
READBACK = 'python3 -I scripts/rules_readback.py --project "$PROJECT_ID" --rules firebase/firestore.rules'
# A re-run of an older run must not put back stale rules: the checked-out file must still be the one on main.
FRESH = 'test "$(gh api "repos/$REPO/contents/firebase/firestore.rules?ref=main" --jq .sha)" = "$(git rev-parse HEAD:firebase/firestore.rules)"'
PROJECT_ENV = {"PROJECT_ID": "${{ vars.FIREBASE_PROJECT_ID }}"}
STEPS = {
    "test": ["actions/checkout@", "actions/setup-java@", "actions/setup-node@", INSTALL, TESTS],
    "deploy": ["actions/checkout@", FRESH, "actions/setup-node@", "actions/setup-python@", INSTALL, AUTH, MINVERSION, DEPLOY, READBACK],
}
WITH = {
    "actions/checkout@": {"persist-credentials": False},
    "actions/setup-java@": {"distribution": "temurin", "java-version": 25},  # M2-382: only job `test`, which runs the emulator
    "actions/setup-node@": {"node-version": 22},
    "actions/setup-python@": {"python-version": "3.13"},
    AUTH: {"workload_identity_provider": "${{ vars.WIF_PROVIDER }}", "service_account": "${{ vars.WIF_SERVICE_ACCOUNT }}", "token_format": "access_token"},
}
TOKEN_ENV = {**PROJECT_ENV, "RULES_ACCESS_TOKEN": "${{ steps.auth.outputs.access_token }}"}
ENV = {
    FRESH: {"GH_TOKEN": "${{ github.token }}", "REPO": "${{ github.repository }}"},
    MINVERSION: TOKEN_ENV,
    DEPLOY: PROJECT_ENV,
    READBACK: TOKEN_ENV,
}
WORKDIR = {INSTALL: "firebase", TESTS: "firebase", DEPLOY: "firebase"}
IDS = {AUTH: "auth"}
PERMISSIONS = {"test": {"contents": "read"}, "deploy": {"contents": "read", "id-token": "write"}}
JOB_KEYS = {"test": {"name", "if", "runs-on", "timeout-minutes", "permissions", "steps"}}
JOB_KEYS["deploy"] = JOB_KEYS["test"] | {"needs", "environment"}
STEP_KEYS = {"name", "id", "uses", "with", "run", "working-directory", "env"}
COMMANDS = (
    "python3 -I scripts/test_rules_readback.py",
    "python3 -I scripts/test_min_version_check.py",
    "python3 -I scripts/test_rules_deploy.py",
    "python3 -I scripts/check_rules_deploy.py",
)


def _kind(s: dict[str, Any]) -> Any:
    uses = s.get("uses") or ""
    prefix = next((k for k in WITH if uses.startswith(k)), None)
    return prefix if prefix and re.fullmatch(r"[0-9a-f]{40}", uses[len(prefix) :]) else uses or s.get("run")


def job_problems(name: str, job: Any) -> list[str]:
    where = f"rules-deploy.yml job {name}"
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
    if name == "deploy" and job.get("environment") != "firebase-prod":
        out.append(f"{where}: environment must be firebase-prod (owner approval per run), not {job.get('environment')!r}")
    if name == "deploy" and job.get("needs") not in ("test", ["test"]):
        out.append(f"{where}: needs must be test (the rules tests pass first)")
    raw_steps = job.get("steps")
    steps = [s if isinstance(s, dict) else {} for s in (raw_steps if isinstance(raw_steps, list) else [])]
    kinds = [_kind(s) for s in steps]
    if kinds != STEPS[name]:
        out.append(f"{where}: steps must be exactly {STEPS[name]} (pinned uses, exact run lines), not {kinds}")
        return out
    for s, kind in zip(steps, kinds, strict=True):
        label = f"{where} step {s.get('name') or kind}"
        if set(s) - STEP_KEYS:
            out.append(f"{label}: keys {sorted(set(s) - STEP_KEYS)} are not allowed")
        if "uses" in s and s.get("with") != WITH[kind]:
            out.append(f"{label}: with must be exactly {WITH[kind]}, not {s.get('with')!r}" + (" (keyless auth)" if kind == AUTH else ""))
        if s.get("env") != ENV.get(kind):
            out.append(f"{label}: env must be exactly {ENV.get(kind)!r}, not {s.get('env')!r}")
        if s.get("working-directory") != WORKDIR.get(kind):
            out.append(f"{label}: working-directory must be {WORKDIR.get(kind)!r}")
        if s.get("id") != IDS.get(kind):
            out.append(f"{label}: id must be {IDS.get(kind)!r}")
    return out


def workflow_problems(w: Any, text: str) -> list[str]:
    if not isinstance(w, dict):
        return ["rules-deploy.yml: not a mapping"]
    out: list[str] = []
    extra = set(w) - {"name", True, "permissions", "concurrency", "jobs"}
    if extra:
        out.append(f"rules-deploy.yml: top-level keys {sorted(map(str, extra))} are not allowed")
    if w.get(True) != ON:
        out.append(f"rules-deploy.yml: the only trigger must be {ON}, not {w.get(True)!r}")
    if w.get("permissions") != {}:
        out.append("rules-deploy.yml: workflow-level permissions must be {}")
    if w.get("concurrency") != CONCURRENCY:
        out.append(f"rules-deploy.yml: concurrency must be {CONCURRENCY} (deploys queue, never overlap or cancel)")
    raw_jobs = w.get("jobs")
    jobs = raw_jobs if isinstance(raw_jobs, dict) else {}
    if set(jobs) != set(STEPS):
        out.append(f"rules-deploy.yml: jobs must be exactly {sorted(STEPS)}, not {sorted(jobs)}")
    for name in STEPS:
        out += job_problems(name, jobs.get(name))
    if re.search(r"\bsecrets\b", text):
        out.append("rules-deploy.yml: names a secret; the deploy is keyless (environment variables only)")
    return out


def _runs(text: str, command: str) -> bool:
    return any(re.fullmatch(rf"step\s+[\w-]+\s+{re.escape(command)}", ln.strip()) for ln in text.splitlines())


def wiring_problems(verify: str, ci: str) -> list[str]:
    tasks = ((yaml_load.safe_load(ci_jobs.expand(ci)) or {}).get("jobs") or {}).get("tasks") or {}
    runs = [s.get("run") for s in tasks.get("steps") or [] if isinstance(s, dict)]
    out = [f"verify.sh must run `{cmd}` as a step" for cmd in COMMANDS if not _runs(verify, cmd)]
    return out + [f"ci.yml job tasks must run `{cmd}`" for cmd in COMMANDS if cmd not in runs]


def problems(root: Path = ROOT) -> list[str]:
    try:
        text = (root / WORKFLOW).read_text()
        out = workflow_problems(yaml_load.safe_load(text), text)
        out += wiring_problems((root / "scripts/verify.sh").read_text(), (root / ".github/workflows/ci.yml").read_text())
    except (OSError, yaml.YAMLError) as e:
        return [f"rules-deploy: unreadable: {e}"]
    script = (root / PLAY_SCRIPT).read_bytes() if (root / PLAY_SCRIPT).is_file() else None
    for path in sorted((root / ".github/workflows").glob("*.y*ml")):
        if path.name == Path(WORKFLOW).name:
            continue
        job = PAGES_JOB if path.name == Path(PAGES).name else None
        text = path.read_text()
        if other := play_problem(text, script) if path.name == Path(PLAY).name else other_problem(text, id_token_job=job):
            out.append(f"{path.name}: {other}; only rules-deploy.yml may deploy; an id-token or google-github-actions/auth needs the pages or play exemption")
    return out


def _grants_id_token(permissions: Any) -> bool:
    return permissions == "write-all" or isinstance(permissions, dict) and "id-token" in permissions


DEPLOY_RE = r"\bfirebase(-tools)?\b[^\n]*\bdeploy\b"


def _strings(node: Any) -> Iterator[str]:
    """Every string key and value of a parsed workflow."""
    if isinstance(node, str):
        yield node
    elif isinstance(node, dict):
        for k, v in node.items():
            yield from _strings(k)
            yield from _strings(v)
    elif isinstance(node, list):
        for v in node:
            yield from _strings(v)


def _only_deploys_pages(job: Any) -> bool:
    """M1-171: the id-token job runs one step, actions/deploy-pages pinned to a sha, and nothing else that could read the token."""
    steps = job.get("steps") if isinstance(job, dict) and set(job) <= PAGES_JOB_KEYS and job.get("runs-on") == "ubuntu-latest" else None
    one = steps[0] if isinstance(steps, list) and len(steps) == 1 and isinstance(steps[0], dict) else {}
    return set(one) <= {"id", "name", "uses"} and bool(re.fullmatch(r"actions/deploy-pages@[0-9a-f]{40}", str(one.get("uses"))))


def play_script_problem(data: bytes | None) -> str | None:
    """R1-01/S1-01 on #626: why PLAY_SCRIPT (bytes, None when missing) may not run with PLAY_JOB's id-token, or None."""
    if data is None:
        return f"{PLAY_SCRIPT} is missing"
    text = data.decode("utf-8", "replace")
    hosts = {h.lower() for h in re.findall(r"https?://([^/\s'\"]+)", text, re.I)} - {PLAY_HOST}
    if re.search(r"ACTIONS_ID_TOKEN|sts\.googleapis|iamcredentials", text, re.I) or hosts:
        return f"{PLAY_SCRIPT} names an OIDC token request, STS or IAM credentials, or a host other than {PLAY_HOST} ({sorted(hosts)})"
    if hashlib.sha256(data).hexdigest() != PLAY_SCRIPT_SHA256:
        return f"{PLAY_SCRIPT} runs with job {PLAY_JOB}'s id-token: its sha256 must equal PLAY_SCRIPT_SHA256 (update the pin with a reviewed change)"
    return None


def play_problem(text: str, script: bytes | None = None) -> str | None:
    """M6-03: other_problem for play-internal.yml without its job PLAY_JOB, which must be check_play_internal's frozen one and run the
    pinned PLAY_SCRIPT (bytes, None when missing)."""
    try:
        w = yaml_load.safe_load(text)
    except yaml.YAMLError:
        return "unreadable"
    w = w if isinstance(w, dict) else {}
    raw_jobs = w.get("jobs")
    jobs = raw_jobs if isinstance(raw_jobs, dict) else {}
    if check_play_internal.normalize(jobs.get(PLAY_JOB)) != check_play_internal.JOBS[PLAY_JOB]:
        return f"job {PLAY_JOB} may hold id-token and use the auth action only while it equals check_play_internal.JOBS[{PLAY_JOB!r}]"
    if set(w) - {"name", True, "permissions", "concurrency", "jobs"}:
        return f"job {PLAY_JOB} holds id-token, so the file may have no workflow-level env or defaults"
    if found := play_script_problem(script):
        return found
    return other_problem(yaml.safe_dump(dict(w, jobs={n: j for n, j in jobs.items() if n != PLAY_JOB})))


def other_problem(text: str, id_token_job: str | None = None) -> str | None:
    """Why another workflow could deploy or get an OIDC token (R1-01), or None. With `id_token_job` (pages.yml, M1-171) the plain word
    `id-token` is fine and so is an id-token permission on that one job; everything else stays a problem."""
    words = DEPLOY_RE + r"|write-all|ACTIONS_ID_TOKEN_REQUEST|google-github-actions/auth" + ("" if id_token_job else r"|id-token")
    if re.search(words, text):
        return "names firebase deploy, id-token, write-all, ACTIONS_ID_TOKEN_REQUEST or the auth action"
    try:
        w = yaml_load.safe_load(text)
    except yaml.YAMLError:
        return "unreadable"
    # R3-01: YAML folds `>`, plain and quoted multi-line values into one line; the shell joins a backslash-newline
    if any(re.search(DEPLOY_RE, v.replace("\\\n", " ")) for v in _strings(w)):
        return "runs firebase deploy (on lines YAML or the shell joins)"
    w = w if isinstance(w, dict) else {}
    raw_jobs = w.get("jobs")
    jobs = raw_jobs if isinstance(raw_jobs, dict) else {}
    # id_token_job may hold an id-token key, never write-all
    scopes = [w.get("permissions")] + [
        j.get("permissions") for n, j in jobs.items() if isinstance(j, dict) and not (n == id_token_job and isinstance(j.get("permissions"), dict))
    ]
    if any(map(_grants_id_token, scopes)):
        return "permissions grant id-token (write-all or an id-token key)"
    if id_token_job in jobs and not (set(w) <= {"name", True, "permissions", "concurrency", "jobs"} and _only_deploys_pages(jobs[id_token_job])):
        return f"job {id_token_job} holds id-token, so it may run only one pinned actions/deploy-pages step, on ubuntu-latest, with no workflow env"
    return None


if __name__ == "__main__":
    found = problems()
    for p in found:
        print(p)
    sys.exit(1 if found else 0)
