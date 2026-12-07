"""Checks the debug APK artifact wiring in ci.yml (M1-63, #15 comment 7081546814).

Every push to main uploads the debug APK that the `unit` job already builds (`:app:assembleDebug`) as an Actions artifact:

  * the `unit` job has exactly one APK upload step and it equals one frozen mapping (EXPECTED_UPLOAD): only a push to
    main runs it, the name is `tally-debug-<short sha>`, retention 30 days, and a missing APK fails the job. Any other key, `if`,
    path, version or `continue-on-error` fails. It comes after the step that runs `:app:assembleDebug` and after the short sha step,
  * besides it the `unit` job has exactly one more upload (M1-164, #448), also frozen (EXPECTED_REPORTS): the unit test reports
    (JUnit XML, whose system-out holds the failing class's output) of a failing run, `if: failure()` only, 7 days, no file is fine
    (a passing run uploads nothing), no secret or token. It comes after the step that runs `testDebugUnitTest`, or `failure()` could
    not see that step fail. A pull request run may publish test reports, never an APK,
  * the short sha step (`id: sha`) is frozen too (EXPECTED_SHA): it needs no condition and uses no expression for the sha,
  * M1-153: on a push to main only, the APK is rebuilt with the real google-services.json and signed with the stable test key. Three
    frozen steps: EXPECTED_KEYS writes the keystore (outside the checkout) and google-services.json from two secrets, EXPECTED_SIGNED
    rebuilds and signs it (store and key password from the third secret, the alias tally-test written here, not a secret) and checks
    the signer, EXPECTED_CLEANUP deletes both files and the exported certificate (always(), and a push to main). Same-repo pull request runs receive repository
    secrets, so each step that names one has the step-level push-to-main `if:`, and no other step, job or the workflow names a
    secret (SECRET_NAMES are the only ones). No other workflow file names these three, the whole secrets context or
    `secrets: inherit` (S1-04), except that play-internal.yml may name GOOGLE_SERVICES_JSON (M6-03; check_play_internal.py
    freezes where). Order: the unit tests, the keys, the signed build, the upload, the cleanup,
  * no other job uploads an artifact except the screenshots job (diffs when a step failed; check_screenshots.py owns that step),
    so a pull request can never publish an APK (the report upload is the unit job's second upload, as the screenshots diffs are),
  * the workflow keeps `permissions: contents: read` and no job overrides it; it triggers on pull requests and on pushes to `main`
    only (no `pull_request_target`, no release or other trigger),
  * verify.sh and the CI `tasks` job run this check and its tests,
  * README.md has a "Debug APK" section that says where to download it, that it carries the real Firebase project config and the
    stable test key's signature (M3-O2), that it is a public artifact whose Firebase config is not a secret, and that before
    MO-O2 (#291) it is for the owner's own device only.
Run: python3 -I scripts/check_debug_apk.py  (exit 1 and one line per problem).
"""

import re
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
UPLOAD_ACTION = "actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9"
PUSH_MAIN = "github.event_name == 'push' && github.ref == 'refs/heads/main'"
SECRET_NAMES = ("TALLY_TEST_KEYSTORE_B64", "TALLY_TEST_KEYSTORE_PASSWORD", "GOOGLE_SERVICES_JSON")
# M6-03: the Play build reads the real google-services.json, never the test key; check_play_internal.py freezes the steps that do.
ALLOWED_ELSEWHERE = {"play-internal.yml": {"GOOGLE_SERVICES_JSON"}}
# Frozen (an allowlist fails closed where a deny list can be bypassed). Changing the upload changes this mapping, in the same PR.
EXPECTED_UPLOAD = {
    "name": "debug APK artifact (push to main only, M1-63)",
    "if": PUSH_MAIN,
    "uses": UPLOAD_ACTION,
    "with": {
        "name": "tally-debug-${{ steps.sha.outputs.short }}",
        "path": "app/build/outputs/apk/debug/*.apk",
        "retention-days": 30,
        "if-no-files-found": "error",
    },
}
# M1-164: the test reports of a failing unit run. Runs on pull requests too (that is where the flaky failures show), so it reads no
# secret and carries no APK: the path is the JUnit XML directories only.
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
# M1-153 (owner decisions 7274588481 item 2 on #431, 7275559508 on #455). An empty value (a wrong secret name) fails the step by name.
EXPECTED_KEYS = {
    "name": "test keystore and google-services.json for the debug APK (push to main only, M1-153)",
    "if": PUSH_MAIN,
    "env": {
        "TALLY_TEST_KEYSTORE_B64": "${{ secrets.TALLY_TEST_KEYSTORE_B64 }}",
        "GOOGLE_SERVICES_JSON": "${{ secrets.GOOGLE_SERVICES_JSON }}",
    },
    "run": (
        ': "${TALLY_TEST_KEYSTORE_B64:?is empty}" "${GOOGLE_SERVICES_JSON:?is empty}"\n'
        "umask 077\n"
        'printf \'%s\' "$TALLY_TEST_KEYSTORE_B64" | base64 -d > "$RUNNER_TEMP/tally-test.p12"\n'
        "printf '%s' \"$GOOGLE_SERVICES_JSON\" > app/google-services.json\n"
    ),
}
# The signer check fails the step when the APK is not signed with the key in the keystore (AGP ignoring the injected signing config
# would leave the runner's own debug key), and writes the certificate's SHA-256 to the job summary for the comparison with #454.
# A step without `shell:` runs as `bash -e {0}`, with no pipefail and no -e on the left of `&&` (R1-01 on #470): hence the
# pipefail, and each check exits on its own. M1-172 (incident 7329212465 on #490): keytool prints its errors on stdout (which the
# old sed pipe swallowed), and apksigner 37 prints "V2 Signer: certificate SHA-256 digest:" where 36 printed "Signer #1 certificate ...", so the
# key's digest is the SHA-256 of its exported certificate (no format to parse), every signer line counts (one distinct digest
# must remain), and a failure prints apksigner's output and both digests (certificate digests are public; never the password).
# --no-build-cache (S1-02): setup-gradle saves the build cache from main and pull request runs restore it, so no output made
# from the real google-services.json may enter it.
EXPECTED_SIGNED = {
    "name": "debug APK with the real google-services.json, signed with the stable test key (push to main only, M1-153)",
    "if": PUSH_MAIN,
    "env": {"TALLY_TEST_KEYSTORE_PASSWORD": "${{ secrets.TALLY_TEST_KEYSTORE_PASSWORD }}"},
    "run": (
        "set -o pipefail\n"
        ': "${TALLY_TEST_KEYSTORE_PASSWORD:?is empty}"\n'
        './gradlew -q --console=plain --no-build-cache -Pandroid.injected.signing.store.file="$RUNNER_TEMP/tally-test.p12" \\\n'
        '  -Pandroid.injected.signing.store.password="$TALLY_TEST_KEYSTORE_PASSWORD" -Pandroid.injected.signing.key.alias=tally-test \\\n'
        '  -Pandroid.injected.signing.key.password="$TALLY_TEST_KEYSTORE_PASSWORD" :app:assembleDebug\n'
        'keytool -exportcert -storetype PKCS12 -keystore "$RUNNER_TEMP/tally-test.p12" -storepass:env TALLY_TEST_KEYSTORE_PASSWORD'
        ' -alias tally-test -file "$RUNNER_TEMP/tally-test.cer"\n'
        "want=$(sha256sum < \"$RUNNER_TEMP/tally-test.cer\" | cut -d ' ' -f 1)\n"
        'apksigner=$(find "$ANDROID_HOME/build-tools" -name apksigner | sort -V | tail -n 1)\n'
        'certs=$("$apksigner" verify --print-certs app/build/outputs/apk/debug/app-debug.apk)'
        ' || { printf \'%s\\n\' "$certs" "apksigner ($apksigner) failed" >&2; exit 1; }\n'
        "got=$(sed -n 's/^.*certificate SHA-256 digest: //p' <<< \"$certs\" | sort -u)\n"
        'test "$got" = "$want"'
        ' || { printf \'%s\\n\' "$certs" "APK signer SHA-256: ${got:-none} ($apksigner); tally-test key: $want" >&2; exit 1; }\n'
        'echo "Debug APK signer certificate SHA-256 (the stable test key, compare with #454): $got" >> "$GITHUB_STEP_SUMMARY"\n'
    ),
}
EXPECTED_CLEANUP = {
    "name": "delete the test keystore and google-services.json (push to main only, M1-153)",
    "if": f"always() && {PUSH_MAIN}",
    "run": 'rm -f "$RUNNER_TEMP/tally-test.p12" "$RUNNER_TEMP/tally-test.cer" app/google-services.json',
}
# Every unit step with an `if:`, continue-on-error or a secret is one of these, each once (test_ci_scope.py, test_coverage_impact.py).
UNIT_CONDITIONAL_STEPS = (EXPECTED_REPORTS, EXPECTED_KEYS, EXPECTED_SIGNED, EXPECTED_UPLOAD, EXPECTED_CLEANUP)
EXPECTED_SHA = {
    "name": "short commit sha for the debug APK artifact name",
    "id": "sha",
    "run": 'echo "short=${GITHUB_SHA::7}" >> "$GITHUB_OUTPUT"',
}
BUILD_TASK = ":app:assembleDebug"
TEST_TASK = "testDebugUnitTest"
TESTS_CMD = "python3 -I scripts/test_check_debug_apk.py"
CHECK_CMD = "python3 -I scripts/check_debug_apk.py"
VERIFY_STEPS = (f"step debug-apk-tests {TESTS_CMD}", f"step debug-apk {CHECK_CMD}")
DOC_HEADING = "## Debug APK"
DOC_PHRASES = (
    "Artifacts",
    "tally-debug-",
    "real Firebase project",
    "stable test key",
    "M3-O2",
    "public artifact",
    "not a secret",
    "own device",
    "MO-O2",
)
# S1-03 on #470 (owner decision 7301488046 on #475): the repository is public, so no login gates the artifact.
DOC_STALE = ("cannot reach the real Firebase project", "a GitHub login is needed")
UPLOAD_PROBLEM = (
    "ci.yml jobs.unit must have exactly one debug APK actions/upload-artifact step, equal to EXPECTED_UPLOAD in check_debug_apk.py,"
    " and no upload besides it and the test-report one"
)
REPORT_PROBLEM = (
    "ci.yml jobs.unit must have exactly one test-report actions/upload-artifact step (failure only), equal to EXPECTED_REPORTS in check_debug_apk.py"
)
REPORT_ORDER_PROBLEM = f"ci.yml jobs.unit: the step that runs {TEST_TASK} must come before the test-report upload step (failure() must see it fail)"
SHA_PROBLEM = "ci.yml jobs.unit must have the short sha step (id: sha), equal to EXPECTED_SHA in check_debug_apk.py"
ORDER_PROBLEM = f"ci.yml jobs.unit: the {BUILD_TASK} step must come before the sha step, and both before the upload step"
ELSEWHERE_PROBLEM = (
    "ci.yml: actions/upload-artifact outside the unit job and the screenshots job (a pull request may publish test reports or diffs, never an APK)"
)
PERMISSIONS_PROBLEM = "ci.yml must keep the workflow `permissions: contents: read`, with no permissions of its own on the unit job"
TRIGGER_PROBLEM = "ci.yml must trigger on pull_request and on push to main only"
KEYS_PROBLEM = "ci.yml jobs.unit must have exactly one keystore and google-services.json step, equal to EXPECTED_KEYS in check_debug_apk.py"
SIGNED_PROBLEM = "ci.yml jobs.unit must have exactly one signed debug APK build step, equal to EXPECTED_SIGNED in check_debug_apk.py"
CLEANUP_PROBLEM = "ci.yml jobs.unit must have exactly one always() cleanup step, equal to EXPECTED_CLEANUP in check_debug_apk.py"
SECRET_PROBLEM = (
    "ci.yml: a secret is named outside the frozen push-to-main steps of the unit job (EXPECTED_KEYS, EXPECTED_SIGNED in"
    " check_debug_apk.py): same-repo pull request runs receive repository secrets"
)
SIGN_ORDER_PROBLEM = f"ci.yml jobs.unit: the order must be the {TEST_TASK} step, the keys step, the signed build, the APK upload, the cleanup"
SECRETS_RE = re.compile(r"\bsecrets\b", re.IGNORECASE)
# One use of the secrets context: `.NAME`, `['NAME']` or `["NAME"]`; anything else (toJSON(secrets), a computed index) is the whole context.
SECRET_USE_RE = re.compile(r"""\bsecrets\b\s*(?:\.\s*(\w+)|\[\s*'([^']*)'\s*\]|\[\s*"([^"]*)"\s*\])?""", re.IGNORECASE)


def workflow_problem(name):
    return (
        f".github/workflows/{name} names {', '.join(SECRET_NAMES)}, the whole secrets context or secrets: inherit"
        " (S1-04): only the frozen push-to-main steps of ci.yml may"
    )


def _is_upload(step):
    # owner/repo is case-insensitive on GitHub: `Actions/Upload-Artifact@<sha>` uploads too (R1-01)
    return isinstance(step, dict) and str(step.get("uses", "")).lower().startswith("actions/upload-artifact@")


def _steps(job):
    return [s for s in (job or {}).get("steps") or [] if isinstance(s, dict)]


def _first(steps, predicate):
    return next((i for i, s in enumerate(steps) if predicate(s)), None)


def _expressions(node, key=None):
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


def _names_secret(node):
    return any(SECRETS_RE.search(e) for e in _expressions(node))


def unit_conditions_ok(text):
    """True when the unit job has no `if:` or continue-on-error of its own and every unit step with an `if:`, continue-on-error or a
    secret is one of UNIT_CONDITIONAL_STEPS, each once."""
    try:
        unit = (yaml.safe_load(text) or {})["jobs"]["unit"]
        steps = unit["steps"]
    except (yaml.YAMLError, KeyError, TypeError):
        return False
    if not isinstance(unit, dict) or "if" in unit or "continue-on-error" in unit or not isinstance(steps, list):
        return False
    conditional = [s for s in steps if not isinstance(s, dict) or "if" in s or "continue-on-error" in s or _names_secret(s)]
    return all(conditional.count(s) == 1 for s in conditional) and all(s in UNIT_CONDITIONAL_STEPS for s in conditional)


def _frozen_problem(steps, expected, problem):
    # A step with the frozen name is that step, so it must equal the mapping; the secret check then leaves it to this message.
    same = [s for s in steps if s == expected or s.get("name") == expected["name"]]
    return [] if same == [expected] else [problem]


def _names_apk_secret(expression, allowed=frozenset()):
    for use in SECRET_USE_RE.finditer(expression):
        name = use.group(1) or use.group(2) or use.group(3)
        if name is None or name.upper() in set(SECRET_NAMES) - allowed:
            return True
    return False


def other_workflow_problems(root):
    """Every workflow file but ci.yml: none may read the three secrets but ALLOWED_ELSEWHERE (other secrets, such as GITHUB_TOKEN, are
    fine here)."""
    problems = []
    for path in sorted((root / ".github/workflows").glob("*")):
        if path.suffix not in (".yml", ".yaml") or path.name == "ci.yml":
            continue
        try:
            workflow = yaml.safe_load(path.read_text()) or {}
            jobs = workflow.get("jobs") or {}
        except (yaml.YAMLError, AttributeError):
            problems.append(workflow_problem(path.name))
            continue
        inherit = any(isinstance(j, dict) and "secrets" in j for j in jobs.values())
        allowed = ALLOWED_ELSEWHERE.get(path.name, frozenset())
        if inherit or any(_names_apk_secret(e, allowed) for e in _expressions(workflow)):
            problems.append(workflow_problem(path.name))
    return problems


def secret_problems(ci, steps):
    # Each frozen unit step is checked by name too (_frozen_problem), so a step with a frozen name is reported there, not here.
    jobs = ci.get("jobs") or {}
    frozen = {s["name"] for s in UNIT_CONDITIONAL_STEPS}
    rest = dict(ci, jobs={n: dict(j, steps=None) if isinstance(j, dict) else j for n, j in jobs.items()})
    others = [s for n, job in jobs.items() if n != "unit" for s in _steps(job)] + [s for s in steps if s.get("name") not in frozen]
    inherit = any(isinstance(j, dict) and "secrets" in j for j in jobs.values())
    return [SECRET_PROBLEM] if inherit or _names_secret(rest) or any(_names_secret(s) for s in others) else []


def sign_order_problems(steps):
    found = [_first(steps, lambda s, e=e: s == e) for e in (EXPECTED_KEYS, EXPECTED_SIGNED, EXPECTED_UPLOAD, EXPECTED_CLEANUP)]
    if None in found:
        return []  # the missing step has its own problem
    tests = _first(steps, lambda s: TEST_TASK in str(s.get("run", "")).split())
    return [] if tests is not None and [tests, *found] == sorted({tests, *found}) else [SIGN_ORDER_PROBLEM]


def ci_problems(root):
    ci = yaml.safe_load((root / ".github/workflows/ci.yml").read_text()) or {}
    jobs = ci.get("jobs") or {}
    unit = jobs.get("unit") or {}
    steps = _steps(unit)
    problems = []
    uploads = [s for s in steps if _is_upload(s)]
    apks, reports = uploads.count(EXPECTED_UPLOAD), uploads.count(EXPECTED_REPORTS)
    # A mutated frozen step is neither mapping: it explains the one missing expected step, so only a further upload is stray.
    stray = len(uploads) - apks - reports - ((apks == 0) + (reports == 0))
    upload_ok = apks == 1 and stray <= 0 and not _frozen_problem(steps, EXPECTED_UPLOAD, UPLOAD_PROBLEM)
    sha_ok = [s for s in steps if s.get("id") == "sha"] == [EXPECTED_SHA]
    if not upload_ok:
        problems.append(UPLOAD_PROBLEM)
    if not sha_ok:
        problems.append(SHA_PROBLEM)
    if reports != 1 or _frozen_problem(steps, EXPECTED_REPORTS, REPORT_PROBLEM):
        problems.append(REPORT_PROBLEM)
    if upload_ok and sha_ok:
        # The unconditional build (pull requests build the APK too); the signed main-push rebuild comes later.
        build = _first(steps, lambda s: BUILD_TASK in str(s.get("run", "")).split() and "if" not in s)
        sha = _first(steps, lambda s: s.get("id") == "sha")
        upload = _first(steps, lambda s: s == EXPECTED_UPLOAD)
        if build is None or sha is None or upload is None or not build < sha < upload:
            problems.append(ORDER_PROBLEM)
    if reports == 1:
        tests = _first(steps, lambda s: TEST_TASK in str(s.get("run", "")).split())
        report = _first(steps, lambda s: s == EXPECTED_REPORTS)
        if tests is None or not tests < report:
            problems.append(REPORT_ORDER_PROBLEM)
    problems += _frozen_problem(steps, EXPECTED_KEYS, KEYS_PROBLEM)
    problems += _frozen_problem(steps, EXPECTED_SIGNED, SIGNED_PROBLEM)
    problems += _frozen_problem(steps, EXPECTED_CLEANUP, CLEANUP_PROBLEM)
    problems += secret_problems(ci, steps) + sign_order_problems(steps)
    for name, job in jobs.items():
        if name not in ("unit", "screenshots") and any(_is_upload(s) for s in _steps(job)):
            problems.append(ELSEWHERE_PROBLEM)
    if sum(_is_upload(s) for s in _steps(jobs.get("screenshots"))) > 1:
        problems.append(ELSEWHERE_PROBLEM)
    if ci.get("permissions") != {"contents": "read"} or "permissions" in unit:
        problems.append(PERMISSIONS_PROBLEM)
    triggers = ci.get("on", ci.get(True))
    if not isinstance(triggers, dict) or set(triggers) != {"pull_request", "push"} or (triggers.get("push") or {}).get("branches") != ["main"]:
        problems.append(TRIGGER_PROBLEM)
    return problems


def _active_lines(text):
    return [ln.strip() for ln in text.splitlines() if ln.strip() and not ln.strip().startswith("#")]


def wiring_problems(root):
    verify = _active_lines((root / "scripts/verify.sh").read_text())
    problems = [f"verify.sh has no active step: {want}" for want in VERIFY_STEPS if want not in verify]
    tasks = _steps(((yaml.safe_load((root / ".github/workflows/ci.yml").read_text()) or {}).get("jobs") or {}).get("tasks"))
    for cmd in (TESTS_CMD, CHECK_CMD):
        if not any(s.get("run") == cmd for s in tasks):
            problems.append(f"ci.yml tasks job has no step running: {cmd}")
    return problems


def doc_problems(root):
    text = (root / "README.md").read_text()
    if DOC_HEADING not in text.splitlines():
        return [f"README.md has no {DOC_HEADING.removeprefix('## ')!r} section"]
    section = text.split(DOC_HEADING + "\n", 1)[1].split("\n## ", 1)[0]
    title = DOC_HEADING.removeprefix("## ")
    return [f"README.md section {title!r} does not mention {p!r}" for p in DOC_PHRASES if p not in section] + [
        f"README.md section {title!r} still says {p!r}" for p in DOC_STALE if p in section
    ]


def problems(root=ROOT):
    root = Path(root)
    return ci_problems(root) + other_workflow_problems(root) + wiring_problems(root) + doc_problems(root)


def main(root=ROOT):
    found = problems(root)
    for p in found:
        print(f"check_debug_apk: {p}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
