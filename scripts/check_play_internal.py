"""M6-03 (owner decision 7436548042 on #582): freezes .github/workflows/play-internal.yml, which builds the AAB signed with the Play
upload key on merges to main, once CI on that commit is green, and uploads it to the internal track. Fails closed: anything not listed here is a problem.

  * triggers: workflow_dispatch with the inputs `commit` and `critical` (M2-410: false unless a person says so) and the hourly schedule only (no
    push, pull_request or tags); workflow permissions `{}`; concurrency
    group play-internal without cancelling a running upload; every job that builds or uploads runs in the environment play-internal
    (main only, MO-O10);
  * M2-137 (owner decision 7929668571 item 2): the green job runs scripts/play_ci_green.py, which wants every run of play_ci_green.AWAITED on
    the commit to be green; build needs it and upload needs build, with no status function in an `if:`, and both check out its output `sha`, so
    what is built is the tested commit. M2-193: it also ends green for a commit that is not to be built, so build's `if:` wants its output
    `tested` to be 'true'. It has actions: read, no environment and no secret, and claims the commit (one artifact) before the build;
  * M2-208 (7996694984): each workflow of AWAITED ends with the job WAKE_JOB, which needs every other job and, on main only, starts this
    workflow for its commit, never as critical; a workflow that tests pull requests and main is in AWAITED or NOT_AWAITED;
  * M2-410 (owner decision 8226218173): only the green job's output `upload` leads to a claim and an upload, and the names UPLOAD_JOB and
    UPLOAD_STEP, by which play_ci_green.py finds the last upload, are on the upload job and its last step and nowhere else;
  * id-token: write is held by the upload job alone (and check_rules_deploy.py allows it there only while that job is JOBS["upload"]);
  * secrets: exactly CONTEXT_NAMES are named, by name (never the whole context or `secrets: inherit`), and only in steps of the build job:
    the gate step as presence (`secrets.N != ''`), every other one with the step-level `if:` BUILD_ON (M1-153: a shell test inside
    run: is too late);
  * the gate step runs scripts/play_gate.py (M6-05) with a HAS_ variable for every name of play_gate.GROUPS, presence only;
  * the version code is the run number (-Ptally.versionCode from github.run_number), on the one :app:bundleRelease step;
  * the jobs equal JOBS (step names and the sha after a pinned `@` aside: check_ci_hardening.py pins every `uses:`), so the keystore
    lands outside the checkout and an always() step deletes it, the AAB is a one-day artifact and the upload job authenticates
    through Workload Identity Federation (vars.WIF_PROVIDER, vars.PLAY_WIF_SERVICE_ACCOUNT, the androidpublisher scope, no key);
    no workflow, job or step name holds an expression (names are shown unmasked in the run UI);
  * verify.sh and the CI tasks job run this check, scripts/test_check_play_internal.py and scripts/test_play_ci_green.py; README.md's DOC_HEADING section names
    the owner to-dos M6-O5 and MO-O10 to MO-O14.
Run: python3 -I scripts/check_play_internal.py  (exit 1 and one line per problem)."""

import re
import sys
from collections.abc import Mapping
from pathlib import Path
from typing import Any

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import play_ci_green  # noqa: E402  # justified: must follow the sys.path insert above
import play_gate  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
WORKFLOW = ".github/workflows/play-internal.yml"
ABOUT = (
    "a commit of main that passed its checks: uploads it, or a newer such one, 10 hours after the last upload. Empty: builds main's head and uploads nothing"
)
ABOUT_CRITICAL = "a critical fix: uploads exactly this commit now, without waiting for the 10 hours. No other check is skipped"
INPUTS = {"commit": {"description": ABOUT, "type": "string"}, "critical": {"description": ABOUT_CRITICAL, "type": "boolean", "default": False}}
ON = {"workflow_dispatch": {"inputs": INPUTS}, "schedule": [{"cron": "41 * * * *"}]}
CONCURRENCY = {"group": "play-internal", "cancel-in-progress": False}
ENVIRONMENT = "play-internal"
# The secrets-context names. No identifier here says secret, key or token: CodeQL's clear-text-logging query takes such names
# for secret values, and the messages print only names (S1-03 on #621).
CONTEXT_NAMES = ("PLAY_UPLOAD_KEYSTORE_B64", "PLAY_UPLOAD_KEYSTORE_PASSWORD", "GOOGLE_SERVICES_JSON")
BUILD_ON = "steps.gate.outputs.build == 'true'"
GATE_RUN = "python3 -I scripts/play_gate.py"
GATE_ENV = {f"HAS_{n}": f"${{{{ {'secrets' if g.kind == 'secret' else 'vars'}.{n} != '' }}}}" for g in play_gate.GROUPS for n in g.names}
GATE_ENV["PLAY_EVENT"] = "${{ needs.green.outputs.upload == 'true' && 'push' || 'workflow_dispatch' }}"  # a manual run without a commit uploads nothing
RUN_NUMBER = {"VERSION_CODE": "${{ github.run_number }}"}
BUNDLE = ":app:bundleRelease"
BUILD_RUN = f'./gradlew -q --console=plain --no-build-cache -Ptally.versionCode="$VERSION_CODE" {BUNDLE}'
STORE_RUN = (
    "umask 077\n"
    'printf \'%s\' "$PLAY_UPLOAD_KEYSTORE_B64" | base64 -d > "$RUNNER_TEMP/tally-upload.p12"\n'
    "printf '%s' \"$GOOGLE_SERVICES_JSON\" > app/google-services.json\n"
)
ARTIFACT = "tally-play-${{ github.run_number }}-${{ github.run_attempt }}"
CHECKOUT = {"uses": "actions/checkout@", "with": {"persist-credentials": False}}
CHECKOUT_TESTED = {"uses": "actions/checkout@", "with": {"ref": "${{ needs.green.outputs.sha }}", "persist-credentials": False}}
PYTHON = {"uses": "actions/setup-python@", "with": {"python-version": "3.13"}}
BUILD_STEPS = [
    CHECKOUT_TESTED,
    PYTHON,
    {"id": "gate", "env": GATE_ENV, "run": GATE_RUN},
    {"if": BUILD_ON, "uses": "actions/setup-java@", "with": {"distribution": "temurin", "java-version": 21}},
    {"if": BUILD_ON, "run": STORE_RUN, "env": {n: f"${{{{ secrets.{n} }}}}" for n in ("PLAY_UPLOAD_KEYSTORE_B64", "GOOGLE_SERVICES_JSON")}},
    {
        "if": BUILD_ON,
        "run": BUILD_RUN,
        "env": {
            "TALLY_UPLOAD_KEYSTORE": "${{ runner.temp }}/tally-upload.p12",
            "TALLY_UPLOAD_KEYSTORE_PASSWORD": "${{ secrets.PLAY_UPLOAD_KEYSTORE_PASSWORD }}",
            **RUN_NUMBER,
        },
    },
    {
        "if": BUILD_ON,
        "uses": "actions/upload-artifact@",
        "with": {"name": ARTIFACT, "path": "app/build/outputs/bundle/release/app-release.aab", "retention-days": 1, "if-no-files-found": "error"},
    },
    {"if": "always()", "run": 'rm -f "$RUNNER_TEMP/tally-upload.p12" app/google-services.json'},
]
UPLOAD_STEPS = [
    # R1-02 on #626: the build job's name, so "Re-run failed jobs" (the upload job alone, a new run_attempt) finds the AAB
    CHECKOUT_TESTED,
    PYTHON,
    {"uses": "actions/download-artifact@", "with": {"name": "${{ needs.build.outputs.artifact }}", "path": "${{ runner.temp }}/aab"}},
    {
        "id": "auth",
        "uses": "google-github-actions/auth@",
        "with": {
            "workload_identity_provider": "${{ vars.WIF_PROVIDER }}",
            "service_account": "${{ vars.PLAY_WIF_SERVICE_ACCOUNT }}",
            "token_format": "access_token",
            "access_token_scopes": "https://www.googleapis.com/auth/androidpublisher",
            "create_credentials_file": False,
        },
    },
    {
        "env": {"PLAY_ACCESS_TOKEN": "${{ steps.auth.outputs.access_token }}"},
        "run": 'python3 -I scripts/play_upload.py --aab "$RUNNER_TEMP/aab/app-release.aab"',
    },
]
GREEN_JOB = "green"
GREEN_RUN = "python3 -I scripts/play_ci_green.py"
GREEN_ENV = {"GH_TOKEN": "${{ github.token }}", "PLAY_COMMIT": "${{ inputs.commit }}", "PLAY_CRITICAL": "${{ inputs.critical }}"}
CLAIM = play_ci_green.CLAIM + "${{ steps.wait.outputs.sha }}"
CLAIM_STEP = {
    "if": "steps.wait.outputs.upload == 'true'",
    "uses": "actions/upload-artifact@",
    "with": {"name": CLAIM, "path": GREEN_RUN.split()[-1], "retention-days": 90},
}
MAIN_ONLY = "github.ref == 'refs/heads/main' && !github.event.repository.fork"
JOB = {"runs-on": "ubuntu-latest", "environment": ENVIRONMENT}
JOBS = {
    GREEN_JOB: {
        "runs-on": "ubuntu-latest",
        "if": MAIN_ONLY,
        "timeout-minutes": 10,
        "permissions": {"actions": "read", "contents": "read"},
        "outputs": {n: f"${{{{ steps.wait.outputs.{n} }}}}" for n in ("tested", "sha", "upload")},
        "steps": [CHECKOUT, PYTHON, {"id": "wait", "env": GREEN_ENV, "run": GREEN_RUN}, CLAIM_STEP],
    },
    "build": {
        **JOB,
        "needs": GREEN_JOB,
        "if": f"{MAIN_ONLY} && needs.{GREEN_JOB}.outputs.tested == 'true'",
        "timeout-minutes": 45,
        "permissions": {"contents": "read"},
        "outputs": {"upload": "${{ steps.gate.outputs.upload }}", "artifact": ARTIFACT},
        "steps": BUILD_STEPS,
    },
    "upload": {
        **JOB,
        "needs": [GREEN_JOB, "build"],
        "if": f"needs.{GREEN_JOB}.outputs.upload == 'true' && needs.build.outputs.upload == 'true'",
        "timeout-minutes": 30,
        "permissions": {"contents": "read", "id-token": "write"},
        "steps": UPLOAD_STEPS,
    },
}
WAKE_JOB = "play-wake"
WAKE_RUN = 'gh workflow run play-internal.yml -R "$GITHUB_REPOSITORY" --ref main -f commit="$GITHUB_SHA"'
WAKE = {  # and `needs`: every other job of its workflow
    "if": "github.event_name == 'push' && github.ref == 'refs/heads/main' && !github.event.repository.fork && !failure() && !cancelled()",
    "runs-on": "ubuntu-latest",
    "timeout-minutes": 5,
    "continue-on-error": True,  # a wake that fails does not make main red: the next merge brings the change
    "permissions": {"actions": "write"},
    "steps": [{"env": {"GH_TOKEN": "${{ github.token }}"}, "run": WAKE_RUN}],
}
NOT_AWAITED = ("codeql.yml",)  # runs on pull requests and on main, but its alerts are no test result (M2-137 waits for the tests)
COMMANDS = tuple(f"python3 -I scripts/{n}.py" for n in ("test_play_ci_green", "test_check_play_internal", "check_play_internal"))
DOC_HEADING = "## Play internal track"
DOC_TODOS = ("M6-O5",) + tuple(f"MO-O{i}" for i in range(10, 15))  # M6-O5 stayed in M6; the rest moved to MO (7453732821)
# One use of the secrets context: `.NAME`, `['NAME']` or `["NAME"]`, then whether it is compared with '' (presence only).
CONTEXT_USE = re.compile(r"""\bsecrets\b\s*(?:\.\s*(\w+)|\[\s*'([^']*)'\s*\]|\[\s*"([^"]*)"\s*\])?(\s*!=\s*'')?""", re.I)


def _step(s: Any) -> Any:
    s = {k: v for k, v in s.items() if k != "name"} if isinstance(s, dict) else s
    if isinstance(s, dict) and isinstance(s.get("uses"), str) and re.fullmatch(r"[^@]+@[0-9a-f]{40}", s["uses"]):
        s["uses"] = s["uses"][:-40]
    return s


def normalize(job: Any) -> Any:
    """A job without its own and its steps' `name`, and with the 40-hex sha after a pinned `uses:` @ dropped."""
    if not isinstance(job, dict):
        return job
    out = {k: v for k, v in job.items() if k != "name"}
    if isinstance(out.get("steps"), list):
        out["steps"] = [_step(s) for s in out["steps"]]
    return out


def context_uses(node: Any) -> list[tuple[str | None, bool]]:
    """(name or None for the whole context, presence-only) for each use of the secrets context in a node's strings."""
    if isinstance(node, dict):
        return [u for k, v in node.items() for u in context_uses(k) + context_uses(v)]
    if isinstance(node, list):
        return [u for v in node for u in context_uses(v)]
    if not isinstance(node, str):
        return []
    return [(next((g for g in m.groups()[:3] if g is not None), None), bool(m.group(4))) for m in CONTEXT_USE.finditer(node)]


def context_problems(w: dict[Any, Any], jobs: dict[Any, Any]) -> list[str]:
    out: list[str] = []
    names = {n for n, _ in context_uses(w)}
    if names != set(CONTEXT_NAMES):
        out.append(f"play-internal.yml: the secrets named must be exactly {sorted(CONTEXT_NAMES)} by name, not {sorted(map(str, names))}")
    outside = {k: v for k, v in w.items() if k != "jobs"}, {n: j for n, j in jobs.items() if n != "build"}
    got = jobs.get("build")
    build: dict[Any, Any] = got if isinstance(got, dict) else {}
    if any(context_uses(x) for x in outside) or context_uses({k: v for k, v in build.items() if k != "steps"}) or "secrets" in build:
        out.append("play-internal.yml: a secret is named outside the build job's steps")
    build_steps = build.get("steps")
    for i, s in enumerate(build_steps if isinstance(build_steps, list) else []):
        uses = context_uses(s)
        gate = isinstance(s, dict) and s.get("id") == "gate"
        if uses and not (gate and all(present for _, present in uses)) and not (isinstance(s, dict) and s.get("if") == BUILD_ON):
            out.append(f"play-internal.yml build step {i + 1}: names a secret without the step-level if: `{BUILD_ON}` (the gate step: presence only)")
    return out


def workflow_problems(w: Any) -> list[str]:
    if not isinstance(w, dict):
        return ["play-internal.yml: not a mapping"]
    out: list[str] = []
    if set(w) - {"name", True, "permissions", "concurrency", "jobs"}:
        out.append(f"play-internal.yml: top-level keys {sorted(map(str, set(w) - {'name', True, 'permissions', 'concurrency', 'jobs'}))} are not allowed")
    if w.get(True) != ON:
        out.append(f"play-internal.yml: the triggers must be exactly {ON}, not {w.get(True)!r}")
    if w.get("permissions") != {}:
        out.append("play-internal.yml: workflow-level permissions must be {}")
    if w.get("concurrency") != CONCURRENCY:
        out.append(f"play-internal.yml: concurrency must be {CONCURRENCY} (a running upload is never cancelled)")
    got = w.get("jobs")
    jobs: dict[Any, Any] = got if isinstance(got, dict) else {}
    for name, job in jobs.items():
        job = job if isinstance(job, dict) else {}
        if name != GREEN_JOB and job.get("environment") != ENVIRONMENT:  # the green job must have none (JOBS)
            out.append(f"play-internal.yml job {name}: environment must be {ENVIRONMENT} (main only, MO-O10)")
        if name != "upload" and (job.get("permissions") == "write-all" or "id-token" in str(job.get("permissions"))):
            out.append(f"play-internal.yml job {name}: only the upload job may hold id-token")
    if "id-token" in str(w.get("permissions")) or w.get("permissions") == "write-all":
        out.append("play-internal.yml: only the upload job may hold id-token, never the workflow")
    out += context_problems(w, jobs)
    steps = [s for j in jobs.values() if isinstance(j, dict) and isinstance(j.get("steps"), list) for s in j["steps"] if isinstance(s, dict)]
    gates = [s for s in steps if s.get("run") == GATE_RUN or s.get("id") == "gate"]
    if len(gates) != 1 or gates[0].get("env") != GATE_ENV or gates[0].get("run") != GATE_RUN:
        out.append(f"play-internal.yml: one gate step (id gate) must run `{GATE_RUN}` with env exactly {GATE_ENV} (play_gate.GROUPS)")
    names = [w.get("name")] + [j.get("name") for j in jobs.values() if isinstance(j, dict)] + [s.get("name") for s in steps]
    if any("${{" in str(n) for n in names if n is not None):
        out.append(
            "play-internal.yml: a workflow, job or step name holds an expression: names are left out of the freeze and shown"
            " unmasked in the run UI (a value derived from a secret is not masked)"
        )
    if [n for n, j in jobs.items() if isinstance(j, dict) and j.get("name") == play_ci_green.UPLOAD_JOB] != ["upload"]:
        out.append(f"play-internal.yml: the upload job alone must have the name UPLOAD_JOB of play_ci_green.py, {play_ci_green.UPLOAD_JOB!r}")
    if [s.get("run") for s in steps if s.get("name") == play_ci_green.UPLOAD_STEP] != [UPLOAD_STEPS[-1]["run"]]:
        out.append(f"play-internal.yml: the step that uploads alone must have the name UPLOAD_STEP of play_ci_green.py, {play_ci_green.UPLOAD_STEP!r}")
    bundles = [s for s in steps if BUNDLE in str(s.get("run"))]
    if len(bundles) != 1 or bundles[0].get("run") != BUILD_RUN or {k: v for k, v in (bundles[0].get("env") or {}).items() if k == "VERSION_CODE"} != RUN_NUMBER:
        out.append(f"play-internal.yml: the one {BUNDLE} step must take the version code from the run number ({RUN_NUMBER}, `{BUILD_RUN}`)")
    for name in sorted(set(JOBS) | set(jobs)):
        if normalize(jobs.get(name)) != JOBS.get(name):
            out.append(f"play-internal.yml job {name}: must equal JOBS[{name!r}] in check_play_internal.py (frozen; step names and pins aside)")
    return out


def wake_problems(workflows: Mapping[str, Any]) -> list[str]:
    """`workflows`: file name -> parsed workflow, every one there is."""
    out: list[str] = []
    awaited = [Path(p).name for p in play_ci_green.AWAITED]
    for file in sorted({*workflows, *awaited}):
        w = workflows.get(file) or {}
        on, jobs = w.get(True, w.get("on")) or {}, w.get("jobs") or {}
        on = on if isinstance(on, dict) else dict.fromkeys([on] if isinstance(on, str) else on)
        if file in awaited:
            wake = normalize(jobs.get(WAKE_JOB)) or {}
            if {k: v for k, v in wake.items() if k != "needs"} != WAKE or sorted(wake.get("needs") or []) != sorted(set(jobs) - {WAKE_JOB}):
                out.append(f"{file}: the job {WAKE_JOB} must equal WAKE in check_play_internal.py and need every other job of the file")
        elif "pull_request" in on and "push" in on and "paths" not in (on["push"] or {}) and file not in NOT_AWAITED:
            out.append(f"{file} tests pull requests and every push to main: add it to AWAITED in scripts/play_ci_green.py, with the job {WAKE_JOB}")
    return out


def _runs(text: str, command: str) -> bool:
    return any(re.fullmatch(rf"step\s+[\w-]+\s+{re.escape(command)}", ln.strip()) for ln in text.splitlines())


def wiring_problems(verify: str, ci: str, readme: str) -> list[str]:
    tasks = ((yaml_load.safe_load(ci_jobs.expand(ci)) or {}).get("jobs") or {}).get("tasks") or {}
    runs = [s.get("run") for s in tasks.get("steps") or [] if isinstance(s, dict)]
    out = [f"verify.sh must run `{cmd}` as a step" for cmd in COMMANDS if not _runs(verify, cmd)]
    out += [f"ci.yml job tasks must run `{cmd}`" for cmd in COMMANDS if cmd not in runs]
    section = readme.split(f"\n{DOC_HEADING}\n", 1)[1].split("\n## ", 1)[0] if f"\n{DOC_HEADING}\n" in readme else ""
    return out + [f"README.md section {DOC_HEADING!r} must name the owner to-do {t}" for t in DOC_TODOS if not re.search(rf"\b{t}\b", section)]


def problems(root: Path = ROOT) -> list[str]:
    try:
        out = workflow_problems(yaml_load.safe_load((root / WORKFLOW).read_text()))
        out += wake_problems({p.name: yaml_load.safe_load(p.read_text()) for p in sorted((root / WORKFLOW).parent.glob("*.y*ml"))})
        return out + wiring_problems(*((root / p).read_text() for p in ("scripts/verify.sh", ".github/workflows/ci.yml", "README.md")))
    except (OSError, yaml.YAMLError) as e:
        return [f"play-internal: unreadable: {e}"]


if __name__ == "__main__":
    found = problems()
    for p in found:
        print(p)
    sys.exit(1 if found else 0)
