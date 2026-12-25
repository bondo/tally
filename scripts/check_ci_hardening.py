"""CI hardening rules (M1-44, issues 189 and 127). Fails closed: a rule that cannot be read is a problem.

  * every job in ci.yml, ci-slow.yml, guards.yml and status.yml has `timeout-minutes`, a whole number from 1 to 60 (GitHub's default is 6 hours),
  * M2-206: ci-slow.yml need not exist. Where it does, it holds exactly the jobs a draft skips, held to the rules of ci.yml below, no
    job is in both, a ready PR starts it, ci.yml calls it on a push to main in exactly one job (which alone needs no timeout), and it
    has its own concurrency group and ci.yml's `env`. Neither file has a top-level key outside TOP_LEVEL, or `defaults` on a job,
  * python and node come from actions/setup-python and actions/setup-node, not from the runner image: a job that runs python3, pip,
    a shell script that runs python3, node, npm or npx (or a script that runs node) has the setup step before its first such step,
    one python minor and one node major in every job,
  * `npm ci` runs with --ignore-scripts, in the workflows and in verify.sh (the lockfile's install scripts are not needed: the
    emulators and the rules tests run without them, re2 is only an optional dependency of the hosting emulator),
  * the gitleaks download uses --proto =https, --proto-redir =https and --retry, the archive checksum is checked, and the scan is
    `gitleaks git` (`detect` is deprecated),
  * the pip lock files (issue 189 item 5, M1-74): scripts/requirements-ci.in and requirements-lint.in hold the exact top-level pins, the
    .txt next to each is the pip-compile --generate-hashes lock, every entry `name==X.Y.Z` with at least one sha256 hash and nothing
    else (no -r, -e, URL or index line), every .in pin is locked at its version, and the only `pip install` in the workflows and
    verify.sh is `pip install --require-hashes -r scripts/requirements-ci.txt` or the same for requirements-lint.txt,
  * every `uses:` in every workflow is a 40-character commit sha followed by a version tag comment (`# v4.39.3`), so a moved tag changes nothing,
  * codeql.yml (M1-73, issue 189 item 7, owner decision Q6 A): weekly (one cron with a fixed weekday), push to main and pull_request only;
    java-kotlin is analysed once, with `build-mode: manual` and a ./gradlew step between init and analyze, and never on a pull request;
    actions, javascript-typescript and python are analysed once each on pull requests with `build-mode: none`; every job has exactly
    contents: read and security-events: write; the codeql-action steps share one pinned version. Default setup must be off before the
    first upload (owner task M1-O9), which no file can show. M2-202 (owner decision 7990252998 on #1088): the only filter is
    pull_request's paths-ignore, equal to CODEQL_PR_IGNORE; pushes to main and the weekly run scan everything,
  * M1-217.1 and M1-217 (review R1-02 on #742): what the deleted scripts/check_debug_apk.py froze about ci.yml and secrets. Same-repo pull request
    runs receive repository secrets, so ci.yml and guards.yml name no secret anywhere (workflow, job, step, `if`, env, `with`, `secrets:` on a job,
    the whole context).
    The debug APK is dropped: no workflow names TALLY_TEST_KEYSTORE, ci.yml has no injected signing, tally-debug or GOOGLE_SERVICES_JSON, README.md
    has no "Debug APK" section. No other workflow names TALLY_TEST_KEYSTORE_B64, TALLY_TEST_KEYSTORE_PASSWORD or GOOGLE_SERVICES_JSON (play-internal.yml
    alone may name the last), the whole context or `secrets: inherit`; ci.yml keeps `permissions: contents: read` (no override on the unit job),
    triggers pull_request and push to main only, has the CONCURRENCY that tests main one run at a time (M2-193),
    uploads an artifact only as the unit job's one failure-only test report (the frozen
    EXPECTED_REPORTS, after the step that runs testDebugUnitTest), the screenshots job's one
    and the ui-part job's two (its test reports, M2-97, and the coverage of a half, M2-260), and the unit job's only conditional step
    is that upload; guards.yml uploads none,
  * verify.sh and the CI `tasks` job run this check and its tests, and docs/adr/0003-gradle-dependency-verification.md records that
    Gradle dependency verification is checksum-only (issue 189 item 6).
Run: python3 -I scripts/check_ci_hardening.py  (exit 1 and one line per problem).
"""

import re
import sys
from collections.abc import Callable, Iterator, Set
from pathlib import Path
from typing import Any

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
CI_NAME = ".github/workflows/ci.yml"
SLOW_NAME = ".github/workflows/ci-slow.yml"  # M2-206: held to the rules of ci.yml when it exists
GUARDS_NAME = ".github/workflows/guards.yml"
WORKFLOWS = (CI_NAME, GUARDS_NAME, ".github/workflows/status.yml")
CODEQL = ".github/workflows/codeql.yml"
WORKFLOW_DIR = ".github/workflows"
README = "README.md"
MAX_TIMEOUT = 60
PYTHON_VERSION = "3.13"  # what the runner image shipped before the pin; 3.12 fails a hook test (chr() raises OverflowError there)
NODE_VERSION = "22"
SETUP_PYTHON = "actions/setup-python@"
SETUP_NODE = "actions/setup-node@"
# Scripts that start node themselves; a job that runs them needs the node pin although its commands never say `node`.
NODE_SCRIPTS = ("test_wireframes_safety.py", "test_firebase_ts.py")
ADR = "docs/adr/0003-gradle-dependency-verification.md"
ADR_PHRASES = ("Status: accepted", "verify-signatures", "checksum")
CHECK_CMD = "python3 -I scripts/check_ci_hardening.py"
TESTS_CMD = "python3 -I scripts/test_check_ci_hardening.py"
VERIFY_STEPS = (f"step ci-hardening-tests {TESTS_CMD}", f"step ci-hardening {CHECK_CMD}")
PYTHON_WORD = re.compile(r"(?<![\w./-])(?:python3?|pip3?)(?![\w-])")
NODE_WORD = re.compile(r"(?<![\w./-])(?:node|npm|npx)(?![\w-])")
# Any gradlew command counts as running python3 (issue #336): the build files run python3 Execs behind ordinary tasks (checkUnitTestResults after
# the unit-test tasks, checkJavaApiLevel in tallyChecks, so also behind detekt, test, check and `-m` dry runs), so no list of tasks can be kept true.
# A job that calls gradlew, or a scripts/*.sh that does, needs the python pin although its commands never say `python3`.
# gradlew, also path-qualified ($PWD/gradlew, ../gradlew), and the bare `gradle` that setup-gradle puts on the PATH
# (a `/` next to that one means gradle/actions or gradle/wrapper)
GRADLE_PYTHON = re.compile(r"(?<![\w.-])(?:[^\s'\"=]*/)?gradlew(?![\w.-])|(?<![\w./-])gradle(?![\w./-])")
# setup-python's interpreter has no PyYAML (the runner image's had) and most gate scripts import yaml.
LOCK_STEMS = ("scripts/requirements-ci", "scripts/requirements-lint")  # each has a .in (top-level pins) and a .txt (the hash lock)
INSTALL_CI = "pip install --require-hashes -r scripts/requirements-ci.txt"
INSTALL_LINT = "pip install --require-hashes -r scripts/requirements-lint.txt"
INSTALLS = (INSTALL_CI, INSTALL_LINT)
# pip, pip3, pip3.13 or -m pip / -mpip, then any options (also with values) before `install`, within one command (no pipe, `;` or `&`)
PIP_INSTALL = re.compile(r"(?:(?<![\w./-])pip(?:3(?:\.\d+)?)?(?![\w.-])|-m\s*pip(?:3(?:\.\d+)?)?(?![\w.-]))[^\n;&|]*?(?<![\w.-])install\b")
IN_PIN = re.compile(r"([A-Za-z0-9][A-Za-z0-9._-]*)==([0-9][A-Za-z0-9.!+_-]*)")
LOCK_ENTRY = re.compile(r"([A-Za-z0-9][A-Za-z0-9._-]*)==([0-9][A-Za-z0-9.!+_-]*)((?: --hash=sha256:[0-9a-f]{64})+)")
SHELL_SCRIPT = re.compile(r"scripts/[\w.-]+\.sh")
USES_LINE = re.compile(r"^\s*(?:-\s+)?uses:\s*(?P<ref>\S+)(?P<rest>.*)$")
PINNED = re.compile(r"[\w.-]+/[\w./-]+@[0-9a-f]{40}")
TAG_COMMENT = re.compile(r"\s+#\s*v\d+(?:\.\d+)+\b")
CODEQL_ACTION = "github/codeql-action/"
CODEQL_LANGUAGES = ("actions", "javascript-typescript", "python", "java-kotlin")
CODEQL_PERMISSIONS = {"contents": "read", "security-events": "write"}
CODEQL_TRIGGERS = {"pull_request", "push", "schedule"}
# M2-202: kinds of file that actions, javascript-typescript and python do not read; a PR that changes only these starts no CodeQL job.
# An ignore list, not `paths`: a kind nobody listed is still scanned. .json, .yml and .yaml stay out, the JavaScript extractor reads them.
# GitHub filters only the first 300 files of a diff, so a larger PR can skip the scan; the push to main still scans it.
CODEQL_PR_IGNORE = ("**/*.kt", "**/*.kts", "**/*.md", "**/*.png", "**/*.xml", "**/*.toml", "**/*.txt", "**/*.sh", "**/*.properties", "**/*.pro", "**/*.rules")
WEEKLY_CRON = re.compile(r"\d+ \d+ \* \* [0-7]")
NOT_A_PULL_REQUEST = "github.event_name != 'pull_request'"
MATRIX_LANGUAGE = "${{ matrix.language }}"


def _steps(job: Any) -> list[dict[Any, Any]]:
    return [s for s in (job or {}).get("steps") or [] if isinstance(s, dict)]


def _is_use(step: dict[Any, Any], prefix: str) -> bool:
    return str(step.get("uses", "")).startswith(prefix)


def _code(step: dict[Any, Any]) -> str:
    """The commands a step runs (run, and the script of an action that takes one), comment lines removed."""
    text = str(step.get("run", "")) + "\n" + str((step.get("with") or {}).get("script", ""))
    return "\n".join(ln for ln in text.splitlines() if not ln.strip().startswith("#"))


def _runs_python(text: str) -> bool:
    return bool(PYTHON_WORD.search(text) or GRADLE_PYTHON.search(text))


def _needs_python(code: str, root: Path) -> bool:
    if _runs_python(code):
        return True
    for script in SHELL_SCRIPT.findall(code):
        path = root / script
        if path.is_file() and _runs_python(path.read_text()):
            return True
    return False


def _needs_node(code: str) -> bool:
    return bool(NODE_WORD.search(code)) or any(s in code for s in NODE_SCRIPTS)


def _load(root: Path, name: str) -> Any:
    return yaml_load.safe_load(ci_jobs.expand((root / name).read_text())) or {}


def _ci_names(root: Path) -> tuple[str, ...]:
    return (CI_NAME, SLOW_NAME) if (root / SLOW_NAME).is_file() else (CI_NAME,)


def _setup_problems(
    where: str, steps: list[dict[Any, Any]], prefix: str, tool: str, want: str, version_key: str, needs: Callable[[str], bool], install: str | None = None
) -> list[str]:
    first = next((i for i, s in enumerate(steps) if needs(_code(s))), None)
    if first is None:
        return []
    setups = [i for i, s in enumerate(steps) if _is_use(s, prefix)]
    if not setups:
        return [f"{where} runs {tool} but has no {prefix.rstrip('@')} step: it would use the runner image's {tool}"]
    problems = []
    if setups[0] > first:
        problems.append(f"{where}: {prefix.rstrip('@')} must come before the first step that runs {tool} ({steps[first].get('name', first)})")
    for i in setups:
        got = (steps[i].get("with") or {}).get(version_key)
        if str(got) != want:
            problems.append(f"{where}: {version_key} must be {want} (one {tool} version in every job), not {got!r}")
    if install:
        found = [i for i, s in enumerate(steps) if s.get("run") == install]
        if not found:
            problems.append(f"{where}: no step runs `{install}` (requirements-ci.txt: PyYAML, hash-locked, which setup-python's {tool} lacks)")
        elif found[0] > first:
            problems.append(f"{where}: `{install}` must come before the first step that runs {tool} ({steps[first].get('name', first)})")
    return problems


def _logical_lines(text: str) -> list[str]:
    """The requirement lines of a pip file: comments dropped, backslash continuations joined, whitespace collapsed."""
    out: list[str] = []
    cur = ""
    for raw in text.splitlines():
        line = re.split(r"(?:^|\s)#", raw, maxsplit=1)[0].strip()
        if not line:
            if cur:
                out.append(cur)
            cur = ""
            continue
        cur = f"{cur} {line.removesuffix(chr(92)).strip()}".strip()
        if not line.endswith("\\"):
            out.append(cur)
            cur = ""
    return out + ([cur] if cur else [])


def _norm(name: str) -> str:
    return re.sub(r"[-_.]+", "-", name).lower()  # PEP 503: pip-compile writes PyYAML as pyyaml


def requirements_problems(root: Path) -> list[str]:
    problems: list[str] = []
    for stem in LOCK_STEMS:
        name_in, name_txt = stem + ".in", stem + ".txt"
        base_in, base_txt = name_in.rsplit("/", 1)[1], name_txt.rsplit("/", 1)[1]
        pins: dict[str, tuple[str, str]] = {}
        if not (root / name_in).is_file():
            problems.append(f"{name_in} is missing (the top-level pins of {base_txt}, which pip-compile --generate-hashes writes)")
        else:
            lines = _logical_lines((root / name_in).read_text())
            for ln in lines:
                m = IN_PIN.fullmatch(ln)
                if m:
                    pins[_norm(m.group(1))] = (m.group(1), m.group(2))
                else:
                    problems.append(f"{base_in}: `{ln}` must be an exact pin, name==X.Y.Z")
            if stem.endswith("-ci") and (len(lines) != 1 or not re.fullmatch(r"PyYAML==\d+\.\d+\.\d+", lines[0])):
                problems.append(f"{base_in} must hold exactly one line, PyYAML==X.Y.Z (the other scripts use the standard library)")
        locked: dict[str, str] = {}
        if not (root / name_txt).is_file():
            problems.append(f"{name_txt} is missing (the hash lock: pip-compile --generate-hashes {base_in})")
            continue
        for ln in _logical_lines((root / name_txt).read_text()):
            m = LOCK_ENTRY.fullmatch(ln)
            if m:
                locked[_norm(m.group(1))] = m.group(2)
            else:
                problems.append(f"{base_txt}: `{ln[:70]}` must be name==X.Y.Z with at least one --hash=sha256:<64 hex> and nothing else")
        for key, (name, version) in pins.items():
            if locked.get(key) != version:
                problems.append(f"{base_txt}: {name}=={version} of {base_in} is not locked at that version (recompile it with pip-compile --generate-hashes)")
    return problems


def _pip_install_problems(where: str, code: str) -> list[str]:
    return [
        f"{where}: only `{INSTALL_CI}` or `{INSTALL_LINT}` may run pip install (hash-locked, issue 189 item 5), not `{ln.strip()}`"
        for ln in code.splitlines()
        if PIP_INSTALL.search(ln) and ln.strip() not in INSTALLS
    ]


# M1-217.1. No identifier below says secret, key or token: CodeQL's clear-text-logging query takes such names for secret values, and the messages
# print only names (S1-03 on #621, R1-01 on #746).
CONTEXT_NAMES = ("TALLY_TEST_KEYSTORE_B64", "TALLY_TEST_KEYSTORE_PASSWORD", "GOOGLE_SERVICES_JSON")
ALLOWED_ELSEWHERE = {"play-internal.yml": {"GOOGLE_SERVICES_JSON"}}  # M6-03: the Play build reads the real google-services.json
UPLOAD_ACTION = "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9"
TEST_TASK = "testDebugUnitTest"
# Frozen (an allowlist fails closed): the unit job's failure-only test reports (M1-164, issue 448). A pull request run may publish test reports
# and screenshot diffs, so it reads no secret and its path is the test-result directories only.
EXPECTED_REPORTS = {
    "name": "unit test reports of a failing run (JUnit XML with the failing class's stdout; M1-164, issue 448)",
    "if": "failure()",
    "uses": UPLOAD_ACTION,
    "with": {
        "name": "unit-test-reports-${{ github.run_attempt }}",
        "path": "app/build/test-results\ncore/*/build/test-results\n",
        "retention-days": 7,
        "if-no-files-found": "ignore",
    },
}
CONTEXT_RE = re.compile(r"\bsecrets\b", re.IGNORECASE)
# One use of the secrets context: `.NAME`, `['NAME']` or `["NAME"]`; anything else (toJSON(secrets), a computed index) is the whole context.
CONTEXT_USE_RE = re.compile(r"""\bsecrets\b\s*(?:\.\s*(\w+)|\[\s*'([^']*)'\s*\]|\[\s*"([^"]*)"\s*\])?""", re.IGNORECASE)


def _is_upload(step: object) -> bool:
    # owner/repo is case-insensitive on GitHub: `Actions/Upload-Artifact@<sha>` uploads too
    return isinstance(step, dict) and str(step.get("uses", "")).lower().startswith("actions/upload-artifact@")


def _expressions(node: object, key: object = None) -> Iterator[str]:
    """Every expression in a workflow node: the `${{ }}` parts of its strings, and each `if:` (an expression without them)."""
    if isinstance(node, dict):
        for k, v in node.items():
            yield from _expressions(v, k)
    elif isinstance(node, list):
        for v in node:
            yield from _expressions(v)
    elif isinstance(node, str):
        if key == "if":
            yield node
        yield from re.findall(r"\$\{\{(.*?)\}\}", node, re.S)


def _names_context(node: object) -> bool:
    return any(CONTEXT_RE.search(e) for e in _expressions(node))


def _names_context_name(expression: str, allowed: Set[str] = frozenset()) -> bool:
    for use in CONTEXT_USE_RE.finditer(expression):
        name = use.group(1) or use.group(2) or use.group(3)
        if name is None or name.upper() in set(CONTEXT_NAMES) - allowed:
            return True
    return False


def unit_conditions_ok(text: str) -> bool:
    """True when the unit job has no `if:` or continue-on-error of its own and its only conditional step is EXPECTED_REPORTS (for
    scripts/test_ci_scope.py and test_coverage_impact.py). It looks at `if:` and continue-on-error only; secrets are ci_context_problems'."""
    try:
        unit = yaml_load.safe_load(text)["jobs"]["unit"]
        conditional = [s for s in unit["steps"] if "if" in s or "continue-on-error" in s]
        return not {"if", "continue-on-error"} & set(unit) and conditional == [EXPECTED_REPORTS]
    except (yaml.YAMLError, KeyError, TypeError):
        return False


# M1-217 (owner decision 7522837739 item 2 on #663): text no workflow may carry any more (a comment counts: it is a trace of the dropped build).
DROPPED_EVERYWHERE = ("TALLY_TEST_KEYSTORE",)
DROPPED_IN_CI = ("android.injected.signing", "tally-debug", "GOOGLE_SERVICES_JSON")


def debug_apk_problems(root: Path) -> list[str]:
    problems = []
    for path in sorted((root / WORKFLOW_DIR).glob("*.y*ml")):
        text = path.read_text()
        dropped = DROPPED_EVERYWHERE + (DROPPED_IN_CI if path.name in (ci_jobs.CI, ci_jobs.SLOW) else ())
        problems += [f"{path.name}: names {word} (the debug APK is dropped, M1-217)" for word in dropped if word in text]
    if "## Debug APK" in (root / README).read_text().splitlines():
        problems.append(f"{README} has a 'Debug APK' section (the debug APK is dropped, M1-217)")
    return problems


def ci_context_problems(root: Path) -> list[str]:
    """ci.yml, ci-slow.yml and guards.yml run repository scripts on pull requests: none names a secret, at the workflow level, in a job or in a step."""
    problems = []
    for path in (*_ci_names(root), GUARDS_NAME):
        workflow, name = _load(root, path), path.rsplit("/", 1)[1]
        inherit = any(isinstance(j, dict) and "secrets" in j for j in (workflow.get("jobs") or {}).values())
        if inherit or _names_context(workflow):
            problems.append(f"{name} names a secret (env, job, step, `secrets: inherit`, whole context): pull requests get secrets, {name} needs none")
    return problems


def other_workflow_context_problems(root: Path) -> list[str]:
    problems = []
    for path in sorted((root / WORKFLOW_DIR).glob("*")):
        if path.suffix not in (".yml", ".yaml") or path.name in (ci_jobs.CI, ci_jobs.SLOW):
            continue
        try:
            workflow = yaml_load.safe_load(path.read_text()) or {}
            jobs = workflow.get("jobs") or {}
            inherit = any(isinstance(j, dict) and "secrets" in j for j in jobs.values())
            bad = inherit or any(_names_context_name(e, ALLOWED_ELSEWHERE.get(path.name, frozenset())) for e in _expressions(workflow))
        except (yaml.YAMLError, AttributeError):
            bad = True
        if bad:
            names = ", ".join(CONTEXT_NAMES)
            problems.append(f"{path.name} names {names}, the whole secrets context or secrets: inherit (play-internal.yml: GOOGLE_SERVICES_JSON only)")
    return problems


# M2-193 (owner decision 7985426907, changing 7929668571 item 2): the pushes to main share one group, so GitHub finishes the running run,
# keeps only the newest waiting one and cancels those between (never `queue: max`, which keeps them all). A PR's new run replaces its old one.
CONCURRENCY = {"group": "ci-${{ github.ref }}", "cancel-in-progress": "${{ github.event_name == 'pull_request' }}"}


SLOW_CONCURRENCY = {**CONCURRENCY, "group": "ci-slow-${{ github.ref }}"}  # M2-206: its own group, or the call on main would wait for itself
SLOW_ON = {"pull_request": {"types": ["opened", "synchronize", "reopened", "ready_for_review"]}, "workflow_call": None}


def slow_problems(root: Path) -> list[str]:
    """M2-206: the layout of ci-slow.yml, when it exists. A ready PR starts it and ci.yml calls it on a push to main, so main has one run."""
    if not (root / SLOW_NAME).is_file():
        return []
    ci, slow = _load(root, CI_NAME), _load(root, SLOW_NAME)
    jobs = [job or {} for job in (slow.get("jobs") or {}).values()]
    problems = [f"job {name} is in both ci.yml and ci-slow.yml: it must be in exactly one" for name in ci_jobs.duplicates(ci_jobs.read(root))]
    if (ci.get("jobs") or {}).get(ci_jobs.CALLER_ID) != ci_jobs.CALLER:
        problems.append(f"ci.yml must call ci-slow.yml in exactly the job `{ci_jobs.CALLER_ID}`: {ci_jobs.CALLER}")
    if {k: (v or {}).get("name") for k, v in (slow.get("jobs") or {}).items()} != {k: k for k in (*merge_ready.SLOW_JOBS, *ci_jobs.PARTS)}:
        problems.append(f"ci-slow.yml must hold exactly the jobs a draft skips, each named as its id: {', '.join((*merge_ready.SLOW_JOBS, *ci_jobs.PARTS))}")
    if slow.get("on", slow.get(True)) != SLOW_ON:
        problems.append(f"ci-slow.yml trigger must be exactly {SLOW_ON}: a push to main comes through ci.yml's call")
    if slow.get("concurrency") != SLOW_CONCURRENCY or any("concurrency" in job for job in jobs):
        problems.append(f"ci-slow.yml concurrency must be exactly {SLOW_CONCURRENCY}, with none on a job")
    if slow.get("permissions") != {"contents": "read"} or any("permissions" in job for job in jobs):
        problems.append("ci-slow.yml must keep the workflow `permissions: contents: read`, with none on a job")
    if slow.get("env") != ci.get("env"):
        problems.append("ci-slow.yml `env` must equal ci.yml's: a called workflow does not get its caller's")
    return problems


TOP_LEVEL = {"name", "on", True, "permissions", "concurrency", "env", "jobs"}  # YAML 1.1 reads the key `on` as True


def ci_surface_problems(root: Path) -> list[str]:
    ci = _load(root, CI_NAME)
    jobs = ci.get("jobs") or {}
    unit = jobs.get("unit") or {}
    steps = _steps(unit)
    problems = []
    if ci.get("permissions") != {"contents": "read"} or "permissions" in unit:
        problems.append("ci.yml must keep the workflow `permissions: contents: read`, with no permissions of its own on the unit job")
    triggers = ci.get("on", ci.get(True))
    if not isinstance(triggers, dict) or set(triggers) != {"pull_request", "push"} or (triggers.get("push") or {}).get("branches") != ["main"]:
        problems.append("ci.yml must trigger on pull_request and on push to main only (no pull_request_target, no release or other trigger)")
    if ci.get("concurrency") != CONCURRENCY or any("concurrency" in (job or {}) for job in jobs.values()):
        problems.append(f"ci.yml concurrency must be exactly {CONCURRENCY}, with none on a job: main is tested one run at a time")
    for path in _ci_names(root):
        for key in sorted(set(_load(root, path)) - TOP_LEVEL, key=str):
            problems.append(f"{path.rsplit('/', 1)[1]}: top-level key `{key}` is not allowed (`defaults` could make every step do nothing)")
        for name, job in (_load(root, path).get("jobs") or {}).items():
            if "defaults" in (job or {}):
                problems.append(f"{path.rsplit('/', 1)[1]} job {name}: `defaults` is not allowed (it could make every step do nothing)")
            if sum(_is_upload(s) for s in _steps(job)) > {"unit": 1, "screenshots": 1, "ui-part": 2}.get(name, 0):
                problems.append(
                    f"{path.rsplit('/', 1)[1]}: artifact upload outside the unit test reports, the screenshots diffs and the ui-part job's "
                    "connected test reports and coverage (once each; never an APK)"
                )
    if any(_is_upload(s) for job in (_load(root, GUARDS_NAME).get("jobs") or {}).values() for s in _steps(job)):
        problems.append("guards.yml: artifact upload (it runs repository scripts on pull requests and publishes nothing)")
    if steps.count(EXPECTED_REPORTS) != 1:
        problems.append("ci.yml jobs.unit must have exactly one test report upload, equal to EXPECTED_REPORTS in check_ci_hardening.py")
    else:
        tests = next((i for i, s in enumerate(steps) if TEST_TASK in str(s.get("run", "")).split()), None)
        if tests is None or tests > steps.index(EXPECTED_REPORTS):
            problems.append(f"ci.yml jobs.unit: the step that runs {TEST_TASK} must come before the test report upload (failure() must see it fail)")
    return problems


def workflow_problems(root: Path) -> list[str]:
    problems = []
    for name in (*WORKFLOWS, *_ci_names(root)[1:], CODEQL):
        if name == CODEQL and not (root / name).is_file():
            continue  # codeql_problems reports the missing file
        base = name.rsplit("/", 1)[1]
        for job_name, job in (_load(root, name).get("jobs") or {}).items():
            where = f"{base} job {job_name}"
            if (name, job_name, job) == (CI_NAME, ci_jobs.CALLER_ID, ci_jobs.CALLER) and SLOW_NAME in _ci_names(root):
                continue  # M2-206: a job that calls a workflow takes no timeout; the called jobs have theirs
            timeout = (job or {}).get("timeout-minutes")
            if type(timeout) is not int or not 1 <= timeout <= MAX_TIMEOUT:
                problems.append(f"{where}: timeout-minutes must be a whole number from 1 to {MAX_TIMEOUT}, not {timeout!r}")
            steps = _steps(job)
            problems += _setup_problems(where, steps, SETUP_PYTHON, "python", PYTHON_VERSION, "python-version", lambda c: _needs_python(c, root), INSTALL_CI)
            problems += _setup_problems(where, steps, SETUP_NODE, "node", NODE_VERSION, "node-version", _needs_node)
            for step in steps:
                code = _code(step)
                problems += _pip_install_problems(where, code)
                for line in code.splitlines():
                    if re.search(r"\bnpm\s+ci\b", line) and "--ignore-scripts" not in line:
                        problems.append(f"{where}: `npm ci` needs --ignore-scripts")
                if "gitleaks" in code:
                    problems += _gitleaks_problems(where, code)
    return problems


def _parsed_uses(workflow: Any) -> list[object]:
    """Every `uses` value the YAML parser sees, on jobs (reusable workflows) and on steps, whatever the spelling of the line."""
    values: list[object] = []
    for job in (workflow.get("jobs") or {}).values():
        values += [job.get("uses")] if isinstance(job, dict) else []
        values += [s.get("uses") for s in _steps(job)]
    return [v for v in values if v is not None]


def pin_problems(root: Path) -> list[str]:
    """Every `uses:` of a remote action is `owner/repo@<40 hex> # vX.Y` on a line of its own (a local ./ or $/ one has no sha).
    The line rule accepts refs; every `uses` the YAML parser sees must be one of them, so anything the line rule cannot read
    (flow style, quoted key, a value on the next line) fails closed."""
    problems = []
    for path in sorted((root / ".github/workflows").glob("*.y*ml")):
        accepted = []
        for line in path.read_text().splitlines():
            m = USES_LINE.match(line)
            if not m or m["ref"].startswith(("./", "$/")):
                continue
            if PINNED.fullmatch(m["ref"]) and TAG_COMMENT.match(m["rest"]):
                accepted.append(m["ref"])
            else:
                problems.append(f"{path.name}: {m['ref']} must be pinned to a commit sha with a version tag comment (`@<40 hex> # v1.2.3`)")
        for ref in _parsed_uses(yaml_load.safe_load(path.read_text()) or {}):
            if str(ref).startswith(("./", "$/")):
                continue
            if str(ref) in accepted:
                accepted.remove(str(ref))
            else:
                problems.append(f"{path.name}: unreadable uses: {ref!r} (write `uses: owner/repo@<40 hex> # v1.2.3` on its own line, no flow or quoted key)")
    return problems


def _codeql_languages(job: dict[Any, Any], init: dict[Any, Any]) -> list[str]:
    raw = str((init.get("with") or {}).get("languages", ""))
    if raw == MATRIX_LANGUAGE:
        return [str(x) for x in ((job.get("strategy") or {}).get("matrix") or {}).get("language") or []]
    return [raw]


def _codeql_job_problems(where: str, job: dict[Any, Any]) -> tuple[list[str], list[str]]:
    problems = []
    if (job.get("permissions") or {}) != CODEQL_PERMISSIONS:
        got = job.get("permissions")
        problems.append(f"{where}: permissions must be exactly contents: read and security-events: write (upload needs no more), not {got!r}")
    steps = _steps(job)
    inits = [i for i, s in enumerate(steps) if _is_use(s, CODEQL_ACTION + "init@")]
    analyzes = [i for i, s in enumerate(steps) if _is_use(s, CODEQL_ACTION + "analyze@")]
    if len(inits) != 1 or len(analyzes) != 1 or inits[0] > analyzes[0]:
        return problems + [f"{where}: needs one codeql-action init step before one analyze step"], []
    init, last = steps[inits[0]], analyzes[0]
    langs = _codeql_languages(job, init)
    mode = (init.get("with") or {}).get("build-mode")
    if "java-kotlin" in langs:
        who = f"{where} (java-kotlin)"
        if mode != "manual":
            problems.append(f"{who}: build-mode must be manual (a Gradle build CodeQL traces), not {mode!r}")
        if job.get("if") != NOT_A_PULL_REQUEST:
            problems.append(f"{who}: `if: {NOT_A_PULL_REQUEST}` keeps it off pull_request (weekly and pushes to main only), not {job.get('if')!r}")
        builds = [_code(s) for s in steps[inits[0] + 1 : last] if "./gradlew" in _code(s)]
        if not builds:
            problems.append(f"{who}: no step runs ./gradlew between codeql-action init and analyze")
        elif not all("--no-build-cache" in b and "--build-cache" not in b and "caching=true" not in b for b in builds):
            problems.append(f"{who}: the traced ./gradlew build must pass --no-build-cache (a task restored from the cache starts no compiler)")
        if re.search(r"(?<![\w-])(?:-I|--init-script)(?![\w-])|init\.d", "\n".join(_code(s) for s in steps)):
            problems.append(f"{who}: no init script (-I, --init-script, init.d): it could turn the build cache back on past --no-build-cache")
        if not any(_is_use(s, "actions/setup-java@") for s in steps[: inits[0]]):
            problems.append(f"{who}: actions/setup-java must come before codeql-action init")
    else:
        if mode != "none":
            problems.append(f"{where}: build-mode must be none (no build for these languages), not {mode!r}")
        if "if" in job:
            problems.append(f"{where}: must run on pull_request, so no job-level if")
    return problems, langs


def codeql_problems(root: Path) -> list[str]:
    path = root / CODEQL
    if not path.is_file():
        return [f"{CODEQL} is missing (advanced CodeQL setup, M1-73, issue 189 item 7)"]
    wf = _load(root, CODEQL)
    on = wf.get("on", wf.get(True))
    problems = []
    if not isinstance(on, dict) or set(on) != CODEQL_TRIGGERS:
        problems.append(f"codeql.yml triggers must be exactly {sorted(CODEQL_TRIGGERS)}, not {sorted(on) if isinstance(on, dict) else on!r}")
    else:
        if on["push"] != {"branches": ["main"]}:
            problems.append("codeql.yml trigger push must be branches: [main] and nothing else (main is scanned whole)")
        pr = on["pull_request"] or {}
        types_cut = "types" in pr and not {"opened", "synchronize", "reopened"} <= set(pr["types"] or [])
        if set(pr) - {"types", "paths-ignore"} or pr.get("paths-ignore") != list(CODEQL_PR_IGNORE) or types_cut:
            problems.append(
                "codeql.yml trigger pull_request: the only filter is paths-ignore, equal to CODEQL_PR_IGNORE; "
                "types, if any, include opened, synchronize, reopened"
            )
        cron = on["schedule"]
        if not (isinstance(cron, list) and len(cron) == 1 and isinstance(cron[0], dict) and WEEKLY_CRON.fullmatch(str(cron[0].get("cron")))):
            problems.append("codeql.yml trigger schedule must be one weekly cron (fixed minute, hour and weekday)")
    seen = []
    for job_name, job in (wf.get("jobs") or {}).items():
        found, langs = _codeql_job_problems(f"codeql.yml job {job_name}", job or {})
        problems += found
        seen += langs
    for lang in CODEQL_LANGUAGES:
        if seen.count(lang) == 0:
            problems.append(f"codeql.yml does not analyse {lang}")
        elif seen.count(lang) > 1:
            problems.append(f"codeql.yml must analyse {lang} exactly once, not {seen.count(lang)} times")
    problems += [f"codeql.yml analyses {lang!r}, which is not one of {list(CODEQL_LANGUAGES)}" for lang in dict.fromkeys(seen) if lang not in CODEQL_LANGUAGES]
    versions = set(re.findall(r"uses:\s*github/codeql-action/[\w-]+@(\S+)", path.read_text()))
    if len(versions) > 1:
        problems.append("codeql.yml: all codeql-action steps must use one pinned version, not " + ", ".join(sorted(versions)))
    return problems


def _gitleaks_problems(where: str, code: str) -> list[str]:
    problems = []
    for flag in ("--proto =https", "--proto-redir =https", "--retry"):
        if flag not in code:
            problems.append(f"{where}: the gitleaks download needs curl {flag}")
    if "sha256sum -c" not in code:
        problems.append(f"{where}: the gitleaks archive must be checked with sha256sum -c")
    if "gitleaks detect" in code or "gitleaks git" not in code:
        problems.append(f"{where}: run `gitleaks git` (`gitleaks detect` is deprecated)")
    if re.search(r"gitleaks git\b.*--source", code):
        problems.append(f"{where}: `gitleaks git` takes the repository as an argument, not --source (unknown flag)")
    return problems


def verify_problems(root: Path) -> list[str]:
    lines = [ln.strip() for ln in (root / "scripts/verify.sh").read_text().splitlines() if ln.strip() and not ln.strip().startswith("#")]
    problems = [f"verify.sh has no active step: {want}" for want in VERIFY_STEPS if want not in lines]
    problems += _pip_install_problems("verify.sh", "\n".join(lines))
    problems += [f"verify.sh: `npm ci` needs --ignore-scripts: {ln}" for ln in lines if re.search(r"\bnpm\s+ci\b", ln) and "--ignore-scripts" not in ln]
    tasks = _steps((_load(root, WORKFLOWS[0]).get("jobs") or {}).get("tasks"))
    problems += [f"ci.yml tasks job has no step running: {cmd}" for cmd in (TESTS_CMD, CHECK_CMD) if not any(s.get("run") == cmd for s in tasks)]
    return problems


def adr_problems(root: Path) -> list[str]:
    path = root / ADR
    if not path.is_file():
        return [f"ADR missing: {ADR} (issue 189 item 6: Gradle dependency verification is checksum-only)"]
    text = path.read_text()
    return [f"ADR {ADR} does not mention {p!r}" for p in ADR_PHRASES if p not in text]


def problems(root: str | Path = ROOT) -> list[str]:
    root = Path(root)
    return (
        workflow_problems(root)
        + pin_problems(root)
        + codeql_problems(root)
        + requirements_problems(root)
        + verify_problems(root)
        + adr_problems(root)
        + debug_apk_problems(root)
        + ci_context_problems(root)
        + other_workflow_context_problems(root)
        + ci_surface_problems(root)
        + slow_problems(root)
    )


def main(root: str | Path = ROOT) -> int:
    found = problems(root)
    for p in found:
        print(f"check_ci_hardening: {p}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
