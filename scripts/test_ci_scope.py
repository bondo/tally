"""Tests for scripts/ci_scope.py and its CI wiring (issue 229, see also 216). Run: python3 -I scripts/test_ci_scope.py

ci_scope.py decides whether the slow Gradle gate self-tests (warnings gate, JDK release gate, licensee gate) can be
affected by a pull request. It only ever answers `skip` when every changed path is known to be unrelated, and answers `run`
for anything else: unknown paths, an empty list, a push, a diff that cannot be computed. The decision is made inside
ci_scope.py (`selftests`, `gradle-exclude`); the CI jobs have no job-level condition at all (no `if:`, `needs:` or `paths:`), so every
required check always runs and reports. The `ui` job's step conditions on `emulator` (M2-121) are pinned by check_ui_emulators.py."""

import collections
import importlib.util
import io
import os
import posixpath
import re
import shutil
import subprocess
import sys
import tempfile
import tokenize
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_ci_hardening  # noqa: E402  # justified: must follow the sys.path insert above
import ci_jobs_fixture  # noqa: E402  # justified: must follow the sys.path insert above
import ci_scope  # noqa: E402  # justified: must follow the sys.path insert above
import merge_ready  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "ci_scope.py"
DEBUG_APK_IF = "github.event_name == 'push' && github.ref == 'refs/heads/main'"
TEST_REPORTS_IF = "failure()"
CLEANUP_IF = f"always() && {DEBUG_APK_IF}"
REQUIRED_JOBS = (
    "wrapper",
    "static",
    "selftests",
    "unit",
    "pit",
    "firebase",
    "ui",
    "screenshots",
    "release-smoke",
    "guards",
    "secrets",
    "tasks",
    "python-lint",
    "workflow-lint",
    "firebase-tooling",
)
# 7956734919 (M2-165): these run only on a ready PR and on a push to main, by exactly this job-level `if`; merge_ready.py wants a real success.
DRAFT_IF = "github.event_name != 'pull_request' || github.event.pull_request.draft != true"
# M2-260, M2-309: `ui` and `pit` wait for their parts and must run when a part failed: GitHub counts a skipped required check as passed.
SLOW_IFS = dict.fromkeys(merge_ready.SLOW_JOBS, DRAFT_IF) | dict.fromkeys(("ui", "pit"), f"always() && ({DRAFT_IF})")
NEEDS = {"ui": "[ui-part]", "pit": "[pit-part]"}
# The one required check outside ci.yml: it reads the PR's labels, so a label change runs only it.
CANONICAL = {name: "ci.yml" for name in REQUIRED_JOBS} | {"guards": "guards.yml"}


class Classify(unittest.TestCase):
    def test_prose_and_tooling_paths_skip(self):
        for p in (
            "docs/PLAN.md",
            "handoff/x.md",
            "agents/prompts/reviewer.md",
            "firebase/test/rules.test.ts",
            "firebase/firestore.rules",
            "scripts/tasks.py",
            ".githooks/pre-push",
            ".claude/settings.json",
            "CLAUDE.md",
            "README.md",
            "app/src/main/kotlin/A.kt",
            "core/domain/src/test/kotlin/B.kt",
            "app/src/main/res/values-da/strings.xml",
            "app/src/debug/kotlin/dk/bjarkebjarke/tally/A.kt",
        ):  # debug code is not a gate input; its manifest and res/ are (M2-50.2)
            self.assertEqual(ci_scope.gradle_selftests([p]), "skip", p)

    def test_every_gradle_input_runs(self):
        for p in (
            "build.gradle.kts",
            "settings.gradle.kts",
            "app/build.gradle.kts",
            "core/domain/build.gradle.kts",
            "gradle/libs.versions.toml",
            "gradle/verification-metadata.xml",
            "gradle/wrapper/gradle-wrapper.properties",
            "gradle.properties",
            "gradlew",
            "config/licensee/fixture/build.gradle.kts",
            "config/detekt/detekt.yml",
            "buildSrc/src/main/kotlin/x.kt",
            "scripts/test_warnings_gate.py",
            "scripts/test_jdk_release_gate.py",
            "scripts/ci_scope.py",
            ".github/workflows/ci.yml",
            "app/src/main/build.gradle.kts",
            "app/src/benchmark/AndroidManifest.xml",
            "firebase/firebase.json",  # M2-42 reads both
            "app/src/debug/AndroidManifest.xml",
            "app/src/debug/res/xml/debug_network_security_config.xml",
        ):  # M2-50.2 reads both
            self.assertEqual(ci_scope.gradle_selftests([p]), "run", p)

    def test_unknown_paths_run(self):
        for p in ("new-top-level-dir/x", "Makefile", "x.kt", "src/main/A.kt", "docs/../build.gradle.kts", "/abs/path", ""):
            self.assertEqual(ci_scope.gradle_selftests([p]), "run", p)

    def test_empty_list_and_one_relevant_path_among_unrelated_ones_run(self):
        self.assertEqual(ci_scope.gradle_selftests([]), "run")
        self.assertEqual(ci_scope.gradle_selftests(["docs/a.md", "docs/b.md", "gradle/libs.versions.toml"]), "run")


def git(cwd, *args):
    subprocess.run(
        ["git", "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", *args], cwd=cwd, check=True, capture_output=True, text=True
    )


def merge_repo(path_to_change):
    """A repo whose HEAD is a merge commit (like the pull_request checkout) that changes `path_to_change` against its first parent."""
    d = tempfile.mkdtemp(prefix="ci-scope-")
    for args in (("init", "-q", "-b", "main"), ("commit", "-q", "--allow-empty", "-m", "base"), ("checkout", "-q", "-b", "pr")):
        git(d, *args)
    full = Path(d, path_to_change)
    full.parent.mkdir(parents=True, exist_ok=True)
    full.write_text("x\n", encoding="utf-8")
    for args in (
        ("add", "-A"),
        ("commit", "-q", "-m", "change"),
        ("checkout", "-q", "main"),
        ("commit", "-q", "--allow-empty", "-m", "moved"),
        ("merge", "-q", "--no-ff", "-m", "merge", "pr"),
    ):
        git(d, *args)
    return d


def rename_merge_repo(old, new):
    """Like merge_repo, but the PR renames `old` (present on main) to `new`."""
    d = merge_repo(old)
    for args in (
        ("checkout", "-q", "-b", "pr2"),
        ("mv", old, new),
        ("commit", "-q", "-m", "rename"),
        ("checkout", "-q", "main"),
        ("merge", "-q", "--no-ff", "-m", "merge", "pr2"),
    ):
        git(d, *args)
    return d


def run_cli(cwd, *args, event="pull_request"):
    env = {k: v for k, v in os.environ.items() if k not in ("GIT_DIR", "GITHUB_EVENT_NAME")}
    if event is not None:
        env["GITHUB_EVENT_NAME"] = event
    r = subprocess.run([sys.executable, "-I", str(SCRIPT), *args], cwd=cwd, env=env, capture_output=True, text=True)
    return r.returncode, r.stdout.strip()


class GradleExclude(unittest.TestCase):
    """`gradle-exclude` prints the Gradle arguments that drop the licensee self-test, or nothing (fail closed)."""

    def test_cases(self):
        single = tempfile.mkdtemp(prefix="ci-scope-")  # HEAD is not a merge commit
        git(single, "init", "-q", "-b", "main")
        git(single, "commit", "-q", "--allow-empty", "-m", "only")
        skip, keep = (0, "-x testLicenseeGate"), (0, "")
        cases = [  # (what, repo, event, expected)
            ("docs-only PR", merge_repo("docs/x.md"), "pull_request", skip),
            ("odd file name", merge_repo('docs/a b"c.md'), "pull_request", skip),
            ("build file PR", merge_repo("gradle/libs.versions.toml"), "pull_request", keep),
            ("licensee config PR", merge_repo("config/licensee/allowed.txt"), "pull_request", keep),
            ("gate script renamed to a docs path", rename_merge_repo("scripts/test_warnings_gate.py", "README.md"), "pull_request", keep),
            ("unknown directory with a space", merge_repo("weird dir/x.md"), "pull_request", keep),
            ("push", merge_repo("docs/x.md"), "push", keep),
            ("no event", merge_repo("docs/x.md"), None, keep),
            ("not a merge commit", single, "pull_request", keep),
            ("not a repository", tempfile.mkdtemp(prefix="ci-scope-nogit-"), "pull_request", keep),
        ]
        for what, repo, event, want in cases:
            self.assertEqual(run_cli(repo, "gradle-exclude", event=event), want, what)

    def test_unknown_command_fails(self):
        repo = merge_repo("docs/x.md")
        self.assertNotEqual(run_cli(repo, "nope")[0], 0)
        self.assertNotEqual(run_cli(repo)[0], 0)


# A fake self-test script appends its word to a `marker` file next to it.
MARK = "import os\nopen(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'marker'), 'a').write('%s\\n')\n"


class Selftests(unittest.TestCase):
    """`selftests [--scripts a b]` runs the gate self-test scripts when the PR can affect them, else none of them."""

    def run_case(self, change, *scripts, event="pull_request"):
        """Runs fake scripts ('ok', 'bad', 'nope' = missing) and returns (exit code, output, words the fakes recorded)."""
        tmp = tempfile.mkdtemp(prefix="ci-scope-fakes-")
        for name, tail in (("ok", ""), ("bad", "raise SystemExit(1)\n")):
            with open(os.path.join(tmp, name + ".py"), "w", encoding="utf-8") as f:
                f.write(MARK % name + tail)
        rc, out = run_cli(merge_repo(change), "selftests", "--scripts", *(os.path.join(tmp, n + ".py") for n in scripts), event=event)
        marker = Path(tmp, "marker")
        return rc, out, marker.read_text(encoding="utf-8").split() if marker.exists() else []

    def test_cases(self):
        rc, out, ran = self.run_case("docs/x.md", "ok", "bad")
        self.assertEqual((rc, ran), (0, []), out)
        self.assertIn("skipped", out)
        self.assertEqual(self.run_case("build.gradle.kts", "ok", "ok")[::2], (0, ["ok", "ok"]))
        self.assertEqual(self.run_case("docs/x.md", "ok", event="push")[::2], (0, ["ok"]))

    def test_a_failing_script_fails_the_step_and_the_others_still_run(self):
        rc, out, ran = self.run_case("build.gradle.kts", "bad", "ok")
        self.assertNotEqual(rc, 0, out)
        self.assertEqual(sorted(ran), ["bad", "ok"])

    def test_a_missing_script_fails_the_step(self):
        self.assertNotEqual(self.run_case("build.gradle.kts", "nope")[0], 0)

    def test_the_default_scripts_are_the_warnings_jdk_and_java_api_gate_tests(self):
        self.assertEqual(
            ci_scope.SELFTESTS,
            (
                "scripts/test_warnings_gate.py",
                "scripts/test_jdk_release_gate.py",
                "scripts/test_java_api_level_gate.py",
                "scripts/test_google_services_release_gate.py",
                "scripts/test_test_settings_gate.py",
                "scripts/test_spotless_gate.py",
                "scripts/test_release_build_gate.py",
            ),
        )
        for p in ci_scope.SELFTESTS:
            self.assertTrue((ROOT / p).is_file(), p)
            self.assertEqual(ci_scope.gradle_selftests([p]), "run", p)  # a changed self-test runs the self-tests


def ci_text():
    """ci.yml with the jobs of ci-slow.yml, when there is one, back in it (M2-206): the job rules hold wherever the job is."""
    return ci_jobs_fixture.read_single(ROOT)


def job_in(text, name):
    m = re.search(rf"^  {re.escape(name)}:\n(.*?)(?=^  [A-Za-z][\w-]*:\n|\Z)", text, re.S | re.M)
    return m.group(1) if m else None


def job_names(text):
    return re.findall(r"(?m)^  ([A-Za-z][\w-]*):\n", text.split("\njobs:\n", 1)[-1])


def setup_steps(text, name):
    """The job's setup steps, comment lines left out: every `uses:` step and the PyYAML install, in order (M1-198)."""
    body = (job_in(text, name) or "").split("    steps:\n", 1)[-1]
    steps = ["\n".join(ln for ln in s.splitlines() if not ln.lstrip().startswith("#")) for s in re.split(r"(?m)^(?=      - )", body)]
    return [s for s in steps if s.startswith("      - uses: ") or (s.startswith("      - ") and "requirements-ci.txt" in s)]


# Steps that merged PRs could not add themselves (ci.yml is protected): (job, command, source finding).
# Each also runs in verify.sh. Sources: PR 224 R1-02, PR 231, PR 235 R1-04, PR 239 R2-02, M1-51, M1-174.
PINS_RUN = "        run: python3 -I scripts/check_action_pins.py\n"
CI_STEPS = [
    ("static", "python3 -I scripts/test_check_gradle_wrapper.py", "PR 231"),
    ("static", "python3 -I scripts/check_gradle_wrapper.py", "PR 231"),
    ("static", "python3 -I scripts/test_gitignore_secrets.py", "PR 235 R1-04"),
    ("tasks", "python3 -I scripts/test_dependency_floors.py", "PR 224 R1-02"),
    ("tasks", "python3 -I scripts/dependency_floors.py", "PR 224 R1-02"),
    ("unit", "python3 -I scripts/test_check_test_results.py", "PR 239 R2-02"),
    ("unit", "python3 -I scripts/test_coverage_impact.py", "M1-07"),
    ("tasks", "python3 -I scripts/test_check_build_guards.py", "M1-51"),
    ("tasks", "python3 -I scripts/check_build_guards.py", "M1-51"),
    ("tasks", "python3 -I scripts/test_state_body.py", "M1-77"),
    ("tasks", "python3 -I scripts/test_verify_steps.py", "M1-174, see #512"),
    ("workflow-lint", "python3 -I scripts/test_check_action_pins.py", "#494"),
]


TASKS_STEP = "      - name: listed scripts/test_tasks.py\n"  # M2-224: a listed command, as the checks read it
PIT_CACHE_USES = "actions/cache@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6.1.0"
PIT_GRADLE_STEP = "mutation tests"
PIT_TASK = ":core:domain:pitest"
# M2-309: each of the three `pit-part` jobs mutates a third of the classes, by name, and holds the threshold on its third.
# M2-390: now four jobs, each with a part that PitestPlugin.kt picks by name and weight, and the threshold on that part.
# M2-390.1: eight jobs, since the random-history tests of M3-11.1.3.1 made two of the four reach the 30-minute limit (issue 1770).
# M2-390.2: nine jobs, with new weights, so the slowest class shares its part with few slow ones (issue 1770).
PIT_RUN = f"./gradlew -q --console=plain {PIT_TASK} -Ptally.pitest.part=${{{{ matrix.part }}}}/9"
PIT_MATRIX = "part: [1, 2, 3, 4, 5, 6, 7, 8, 9]"
PIT_STRATEGY = {"fail-fast": False, "matrix": {"part": [1, 2, 3, 4, 5, 6, 7, 8, 9]}}
# The whole required `pit` job (parsed), as check_ui_emulators.py freezes `ui`: it passes only when every part succeeded.
EXPECTED_PIT = {
    "name": "pit",
    "if": SLOW_IFS["pit"],
    "needs": ["pit-part"],
    "runs-on": "ubuntu-latest",
    "timeout-minutes": 5,
    "steps": [
        {"name": "every part passed (M2-309)", "env": {"PARTS": "${{ needs.pit-part.result }}"}, "run": 'echo "pit-part: $PARTS"\ntest "$PARTS" = success\n'}
    ],
}
UNIT_RUN_END = f"koverVerify :app:assembleDebug :app:assembleDebugAndroidTest -x {PIT_TASK}"


def pit_history_problems(text):
    """M1-213.4, M1-213.5, M2-309: each pit part restores main's PIT history of its part and saves the new one, in one actions/cache step with no `if:`.

    The key is new on every run (cache entries are immutable, so a fixed key would keep the first history for ever) and the restore key
    is the prefix, so a run finds the latest entry of its own ref, then the base branch's, then main's. GitHub scopes caches by ref: a pull
    request reads main's entries but main never reads a pull request's, so a PR's history cannot reach the full run on main. The step
    sits before the Gradle step that runs PIT, and its path is the file PitestPlugin.kt writes (core/domain/build/pit-history).
    """
    pit = job_in(text, "pit-part") or ""
    steps = [st for st in re.split(r"(?m)^(?=      - )", pit.split("    steps:\n", 1)[-1]) if "actions/cache" in st]
    if len(steps) != 1:
        return [f"pit-part: {len(steps)} actions/cache steps, want 1"]
    step = steps[0]
    problems = []
    if f"uses: {PIT_CACHE_USES}\n" not in step:
        problems.append("pit-part: cache step is not the pinned actions/cache")
    if not re.search(r"(?m)^          path: core/domain/build/pit-history$", step):
        problems.append("pit-part: cache path is not core/domain/build/pit-history")
    if not re.search(r"(?m)^          key: pit-history-\$\{\{ matrix\.part \}\}-\$\{\{ github\.run_id \}\}$", step):
        problems.append("pit-part: cache key is not pit-history-${{ matrix.part }}-${{ github.run_id }}")
    if not re.search(r"(?m)^          restore-keys: pit-history-\$\{\{ matrix\.part \}\}-$", step):
        problems.append("pit-part: cache restore-keys is not pit-history-${{ matrix.part }}-")
    if re.search(r"(?m)^\s*(?:-\s+)?(?:if|continue-on-error):", step):
        problems.append("pit-part: cache step has if or continue-on-error")
    if pit.find("actions/cache") > pit.find(f"- name: {PIT_GRADLE_STEP}") or pit.find(f"- name: {PIT_GRADLE_STEP}") < 0:
        problems.append("pit-part: cache step is not before the Gradle step that runs PIT")
    return problems


def uncommented(body):
    return "\n".join(ln for ln in body.splitlines() if not ln.lstrip().startswith("#"))


def without_draft_if(body, name=""):
    """The job without the one job-level `if` a slow job carries."""
    return body.replace(f"    if: {SLOW_IFS.get(name, DRAFT_IF)}\n", "", 1)


PIT_IF = "steps.scope.outputs.pit != 'skip'"
PIT_SCOPE_RUN = '        id: scope\n        run: python3 -I scripts/ci_scope.py pit >> "$GITHUB_OUTPUT"\n'


def pit_skip_problems(pit):
    """M2-207.1: the step `scope` asks ci_scope.py, and only the Gradle step that runs PIT depends on the answer, so the check reports
    on every PR. An empty answer is not `skip`, so PIT runs."""
    steps = re.split(r"(?m)^(?=      - )", pit.split("    steps:\n", 1)[-1])
    scope = [i for i, st in enumerate(steps) if PIT_SCOPE_RUN in st.rstrip("\n") + "\n"]
    gradle = [i for i, st in enumerate(steps) if PIT_RUN in st]
    problems = []
    if len(scope) != 1 or not gradle or scope[0] > gradle[0]:
        problems.append("pit-part: no scope step before the Gradle step")
    if not gradle or f"        if: {PIT_IF}\n" not in steps[gradle[0]]:
        problems.append("pit-part: the Gradle step does not depend on the scope answer")
    if "fetch-depth: 2" not in pit:
        problems.append("pit-part: no two-commit checkout")
    return problems


def pit_job_problems(text):
    """M1-213.5, M2-309: PIT runs in the pit-part jobs and nowhere else; `pit` is the frozen job that waits for them; the unit job leaves
    PIT out of koverVerify with `-x`, and only that job does."""
    problems = []
    jobs = (yaml_load.safe_load(text) or {}).get("jobs", {})
    if jobs.get("pit") != EXPECTED_PIT:
        problems.append("pit: the job is not EXPECTED_PIT")
    pit = uncommented(job_in(text, "pit-part") or "")
    if (jobs.get("pit-part") or {}).get("strategy") != PIT_STRATEGY:
        problems.append("pit-part: the matrix is not the parts 1 to 9 with fail-fast off")
    if not re.search(rf"(?m)^        run: {re.escape(PIT_RUN)}$(?!\n {{9}})", pit):
        problems.append(f"pit-part: does not run {PIT_RUN}")
    conditions = re.findall(r"(?m)^\s*(?:-\s+)?if:.*$", without_draft_if(pit, "pit-part"))
    if conditions not in ([], [f"        if: {PIT_IF}"]) or "continue-on-error" in pit:
        problems.append("pit-part: if or continue-on-error")
    problems += pit_skip_problems(pit)
    if re.search(r"(?m)^    (?:permissions|env|container|services|defaults|needs|outputs):", pit):
        problems.append("pit-part: job-level key other than name, if, strategy, runs-on, timeout-minutes and steps")
    if "-x " in pit:
        problems.append("pit-part: excludes a task")
    unit = uncommented(job_in(text, "unit") or "")
    if not re.search(rf"(?m)^          \./gradlew [^\n]*testDebugUnitTest [^\n]*{re.escape(UNIT_RUN_END)}$(?!\n {{11}})", unit):
        problems.append(f"unit: the Gradle step does not end with `{UNIT_RUN_END}`")
    if "actions/cache" in unit:
        problems.append("unit: has a cache step (PIT's history belongs to the pit-part job)")
    for name in job_names(text):
        body = uncommented(job_in(text, name) or "")
        if name != "pit-part" and PIT_TASK in body and not (name == "unit" and body.count(PIT_TASK) == 1):
            problems.append(f"{name}: names {PIT_TASK} (only the pit-part job runs it, and the unit job excludes it once)")
        if name != "unit" and f"-x {PIT_TASK}" in body:
            problems.append(f"{name}: excludes {PIT_TASK} (only the unit job may)")
    return problems


# Job names built from an expression are unknowable here; the one in use (a CodeQL language matrix) is listed, any other fails closed.
EXPRESSION_NAMES = {("codeql.yml", "analyze")}


def check_names(text, file=""):
    """The check name of every job of a parsed workflow as {job id: name}: its `name`, else its id; an expression name is None unless listed."""
    jobs = (yaml_load.safe_load(text) or {}).get("jobs")
    names = {}
    for job, body in (jobs if isinstance(jobs, dict) else {}).items():
        name = str(job) if not isinstance(body, dict) or body.get("name") is None else str(body["name"])
        names[str(job)] = None if "${{" in name and (file, str(job)) not in EXPRESSION_NAMES else name
    return names


def check_name_problems(texts):
    """Issue #297: what lets another job stand in for a required check. `texts` maps a workflow file name to its text.

    A required check is provided by the job with that id and name in its CANONICAL file and by no other job in any workflow file
    (a copy whose `name:` was not renamed, a job in another file, a `name:` override); a job counts by its `name`, else its id.
    The YAML is parsed, so indentation, comments, quotes and flow style do not hide a job; a name made from an expression counts as every required name."""
    problems = []
    for required in REQUIRED_JOBS:
        providers = [(file, job) for file, text in texts.items() for job, name in check_names(text, file).items() if name in (required, None)]
        home = CANONICAL[required]
        if (home, required) not in providers:
            problems.append(f"check name {required}: not provided by the {home} job {required}")
        problems += [f"check name {required}: also provided by {file} job {job}" for file, job in providers if (file, job) != (home, required)]
    return problems


def wiring_problems(text):
    """What is wrong with a ci.yml text, as a list of messages (empty when the wiring is right)."""
    problems = pit_history_problems(text)
    problems += [f"{n}: in both ci.yml and ci-slow.yml" for n, count in collections.Counter(job_names(text)).items() if count > 1]
    for job, cmd, _source in CI_STEPS:
        body = job_in(text, job) or ""
        # No `$` match followed by a more-indented line: YAML folds that line into the run scalar (`|| true`, `--help`).
        if not re.search(rf"(?m)^        run: {re.escape(cmd)}$(?!\n {{9}})", body):
            problems.append(f"{job}: does not run {cmd}")
    problems += pit_job_problems(text)
    for job in dict.fromkeys(job for job, _cmd, _source in CI_STEPS):
        body = without_draft_if(job_in(text, job) or "")
        # M1-164, M1-217: in the unit job an allowlist: the only step with an `if:` or continue-on-error is the one scripts/check_ci_hardening.py
        # freezes (the failure-only report upload), once. Secrets are not this check's: check_ci_hardening.py bans them anywhere in ci.yml.
        if job == "unit" and not check_ci_hardening.unit_conditions_ok(text):
            problems.append("unit: if or continue-on-error")
        elif job != "unit" and (re.search(r"(?m)^\s*(?:-\s+)?if:", body) or "continue-on-error" in body):
            problems.append(f"{job}: if or continue-on-error")
    if re.search(r"^\s+paths(-ignore)?:", text, re.M):
        problems.append("workflow-level paths filter")
    for name in (n for n in REQUIRED_JOBS if CANONICAL[n] == "ci.yml"):
        body = job_in(text, name)
        if body is None:
            problems.append(f"{name}: job missing")
            continue
        if not re.search(rf"^    name: {re.escape(name)}$", body, re.M):
            problems.append(f"{name}: check name changed")
        if name in merge_ready.SLOW_JOBS:
            if body.count(f"    if: {SLOW_IFS[name]}\n") != 1:
                problems.append(f"{name}: not skipped on a draft only")
            body = without_draft_if(body, name)
        if re.search(r"^    if:", body, re.M):
            problems.append(f"{name}: job-level if")
        if re.findall(r"(?m)^    needs: *(.*)$", body) != ([NEEDS[name]] if name in NEEDS else []):
            problems.append(f"{name}: needs")
    static = job_in(text, "static") or ""
    selftests = job_in(text, "selftests") or ""
    for name, body in (("static", static), ("selftests", selftests)):
        if (re.search(r"(?m)^\s*(?:-\s+)?if:", body) or "continue-on-error" in body) and f"{name}: if or continue-on-error" not in problems:
            problems.append(f"{name}: if or continue-on-error")
        if "fetch-depth: 2" not in body:
            problems.append(f"{name}: no two-commit checkout")
        for script in ci_scope.SELFTESTS:
            if script in body:
                problems.append(f"{name}: calls {script} directly")
    # M1-198: the gate self-tests (about 25 min) run in their own job, so the static job's 30 minutes are left to the Gradle checks.
    if not re.search(r"(?m)^        run: python3 -I scripts/ci_scope\.py selftests$(?!\n {9})", selftests):
        problems.append("selftests: does not run ci_scope.py selftests")
    if not re.search(r"(?m)^        run: python3 -I scripts/check_action_pins\.py$(?!\n {9})", job_in(text, "workflow-lint") or ""):
        problems.append("workflow-lint: does not run check_action_pins.py")  # #494: online (needs the network), so not a verify.sh step
    for name in job_names(text):
        if name != "selftests" and "ci_scope.py selftests" in (job_in(text, name) or ""):
            problems.append(f"{name}: runs ci_scope.py selftests (only the selftests job may)")
    if [k for k in re.findall(r"(?m)^    ([\w-]+):", selftests) if k not in ("name", "runs-on", "timeout-minutes", "steps")] or not (
        re.search(r"(?m)^    runs-on: ubuntu-latest$", selftests)
    ):
        problems.append("selftests: job-level key other than name, runs-on, timeout-minutes and steps")
    # On purpose: a setup step added to (or changed in) static must be made in the selftests job too, so both keep one hardening.
    if not setup_steps(text, "static") or setup_steps(text, "selftests") != setup_steps(text, "static"):
        problems.append("selftests: setup steps (checkout, Python, PyYAML, Java, Gradle) differ from the static job's")
    if not re.search(r"read -ra exclude <<< \"\$\(python3 -I scripts/ci_scope\.py gradle-exclude\)\"", static) or not re.search(
        r"\./gradlew [^\n]*:app:lintDebug \"\$\{exclude\[@\]\}\"\n", static
    ):
        problems.append("static: gradle step does not use gradle-exclude")
    if "python3 -I scripts/test_ci_scope.py" not in text:
        problems.append("ci.yml does not run test_ci_scope.py")
    return problems


def verify_problems(verify):
    """Problems with how verify.sh runs the CI_STEPS commands: each must be an active, top-level `step <name> <cmd>` line."""
    lines = verify.splitlines()
    return [
        f"verify.sh does not run `{cmd}` as a top-level step"
        for _job, cmd, _source in CI_STEPS
        if not any(re.fullmatch(rf"step \S+ {re.escape(cmd)}", ln) for ln in lines)
    ]


class CheckNameStandIns(unittest.TestCase):
    """Issue #297: no job other than the canonical one may carry the check name of a required job, in any workflow file."""

    def texts(self):
        texts = {p.name: p.read_text(encoding="utf-8") for p in sorted((ROOT / ".github" / "workflows").glob("*.y*ml"))}
        texts.pop("ci-slow.yml", None)  # M2-206: its jobs are back in ci_text()
        return texts | {"ci.yml": ci_text()}

    def test_real_workflows_have_no_stand_in(self):
        self.assertEqual(check_name_problems(self.texts()), [])

    def test_the_required_jobs_are_canonical_in_ci_yml(self):
        texts = self.texts()
        for name in REQUIRED_JOBS:
            self.assertIn(name, job_names(texts[CANONICAL[name]]), name)

    def with_job(self, file, job):
        texts = self.texts()
        if file in texts:
            texts[file] = texts[file].rstrip("\n") + "\n\n" + job
        else:
            texts[file] = "name: other\non: push\njobs:\n" + job
        return texts

    def test_a_second_job_with_a_required_check_name_is_flagged(self):
        step = "    runs-on: ubuntu-latest\n    steps:\n      - run: echo ok\n"
        for name in REQUIRED_JOBS:
            for label, file, job in (
                ("same file, name override", CANONICAL[name], f"  {name}-api35:\n    name: {name}\n    needs: [{name}]\n    if: always()\n{step}"),
                ("same file, quoted name", CANONICAL[name], f'  copy:\n    name: "{name}"\n{step}'),
                ("same file, single-quoted name with comment", CANONICAL[name], f"  copy:\n    name: '{name}'  # stand-in\n{step}"),
                ("other file, same id and name", "extra.yml", f"  {name}:\n    name: {name}\n{step}"),
                ("other file, unnamed job with the id", "extra.yml", f"  {name}:\n{step}"),
                ("existing other file", "pages.yml", f"  {name}:\n    name: {name}\n{step}"),
            ):
                with self.subTest(name=name, case=label):
                    got = check_name_problems(self.with_job(file, job))
                    self.assertEqual(len(got), 1, got)
                    self.assertIn(f"check name {name}", got[0])

    def test_forms_that_a_line_regex_would_miss_are_read_from_the_parsed_yaml(self):
        step = "runs-on: ubuntu-latest\n    steps:\n      - run: echo ok\n"
        for label, text in (
            ("jobs indented four spaces", f"on: push\njobs:\n    ui:\n        {step}"),
            ("job id with a trailing comment", f"on: push\njobs:\n  ui:  # c\n    {step}"),
            ("quoted job id", f'on: push\njobs:\n  "ui":\n    {step}'),
            ("name from an expression", f"on: push\njobs:\n  copy:\n    name: ${{{{ 'ui' }}}}\n    {step}"),
            ("flow mapping", "on: push\njobs: {ui: {runs-on: ubuntu-latest, steps: []}}\n"),
        ):
            with self.subTest(label):
                texts = self.texts()
                texts["extra.yml"] = text
                self.assertTrue(check_name_problems(texts), label)

    def test_unrelated_names_and_the_canonical_job_pass(self):
        step = "    runs-on: ubuntu-latest\n    steps:\n      - run: echo ok\n"
        for file, job in (
            ("ci.yml", f"  extra:\n    name: extra\n{step}"),
            ("extra.yml", f"  uiish:\n    name: ui-like\n{step}"),
            ("extra.yml", f"  build:\n{step}"),
        ):
            self.assertEqual(check_name_problems(self.with_job(file, job)), [], (file, job))

    def test_a_canonical_job_that_lost_its_name_is_flagged(self):
        texts = self.texts()
        self.assertIn("    name: ui\n", texts["ci.yml"])
        texts["ci.yml"] = texts["ci.yml"].replace("    name: ui\n", "    name: ui-renamed\n", 1)
        self.assertTrue(any("ui" in p for p in check_name_problems(texts)))


def workflow(name):
    data = yaml_load.safe_load((ROOT / ".github" / "workflows" / name).read_text(encoding="utf-8"))
    return data, data[True]  # YAML 1.1 reads the key `on` as True


class TriggerShape(unittest.TestCase):
    """7956734919 (M2-165): slow jobs wait for ready; a label change runs only the guards workflow."""

    # trace: M2-206.1
    def test_marking_a_draft_ready_starts_the_slow_workflow_only_and_a_label_neither(self):
        types = ["opened", "synchronize", "reopened"]
        self.assertEqual(workflow("ci.yml")[1], {"pull_request": {"types": types}, "push": {"branches": ["main"]}})
        self.assertEqual(workflow("ci-slow.yml")[1], {"pull_request": {"types": [*types, "ready_for_review"]}, "workflow_call": None})
        for path in (ROOT / ".github/workflows").glob("*.y*ml"):
            if path.name != "ci-slow.yml":
                self.assertNotIn("ready_for_review", str(workflow(path.name)[1]), path.name)

    def test_exactly_the_slow_jobs_are_skipped_on_a_draft(self):
        jobs = yaml_load.safe_load(ci_text())["jobs"]
        self.assertEqual(merge_ready.SLOW_JOBS, ("firebase", "pit", "release-smoke", "screenshots", "ui"))
        self.assertEqual({k: v["if"] for k, v in jobs.items() if "if" in v and k != "play-wake"}, SLOW_IFS | {"ui-part": DRAFT_IF, "pit-part": DRAFT_IF})

    # trace: M2-193
    def test_the_guards_workflow_runs_on_labels_and_holds_only_the_guards_job(self):
        data, on = workflow("guards.yml")
        self.assertEqual(on, {"pull_request": {"types": ["opened", "synchronize", "reopened", "labeled", "unlabeled"]}, "push": {"branches": ["main"]}})
        self.assertEqual((list(data["jobs"]), data["permissions"]), (["guards", "play-wake"], {"contents": "read"}))  # M2-208: the wake job is frozen elsewhere
        job = data["jobs"]["guards"]
        self.assertEqual((job["name"], "if" in job, "needs" in job), ("guards", False, False))
        self.assertEqual(
            data["concurrency"], {"group": "guards-${{ github.ref }}", "cancel-in-progress": "${{ github.event_name == 'pull_request' }}"}
        )  # M2-193, as ci.yml
        self.assertNotEqual(data["concurrency"]["group"], workflow("ci.yml")[0]["concurrency"]["group"])  # it never cancels a full run

    def test_the_guards_job_reads_the_labels_and_runs_the_hook_tests(self):
        body = job_in((ROOT / ".github/workflows/guards.yml").read_text(encoding="utf-8"), "guards")
        for text in ("golden-update", "big-pr", "run: ./scripts/guards.sh\n", "run_hook_tests.py --jobs 8\n", "fetch-depth: 0"):
            self.assertIn(text, body)
        conditions = re.findall(r"(?m)^\s*(?:-\s+)?if:.*$", body)  # M2-207.1: the hook tests' step only; guards.sh runs on every PR
        self.assertEqual(conditions, [f"        if: {HOOKS_IF}"])
        self.assertNotRegex(body, r"continue-on-error|secrets\b")  # no secret, as in ci.yml


class CiWiring(unittest.TestCase):
    def test_real_ci_yml_has_no_problems(self):
        self.assertEqual(wiring_problems(ci_text()), [])

    # trace: M2-206
    def test_the_slow_jobs_may_be_in_ci_slow_yml_and_no_job_in_both(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / ".github/workflows").mkdir(parents=True)
            ci_jobs_fixture.single(ROOT, root)
            ci_jobs_fixture.move(root)
            self.assertEqual(wiring_problems(ci_jobs_fixture.read_single(root)), [])
            ci_jobs_fixture.copy_job(root, "pit")
            self.assertIn("pit: in both ci.yml and ci-slow.yml", wiring_problems(ci_jobs_fixture.read_single(root)))

    def mutated(self, old, new):
        text = ci_text()
        self.assertIn(old, text)
        return wiring_problems(text.replace(old, new, 1))

    def test_every_mutation_is_flagged(self):
        step = "      - name: gradle repos check tests"
        cases = [
            *[
                (f"{n}: job-level if", f"  {n}:\n    name: {n}\n", f"  {n}:\n    name: {n}\n    if: github.event_name == 'push'\n")
                for n in REQUIRED_JOBS
                if CANONICAL[n] == "ci.yml" and n not in merge_ready.SLOW_JOBS
            ],
            *[(f"{n}: not skipped on a draft only", f"    name: {n}\n    if: {SLOW_IFS[n]}\n", f"    name: {n}\n") for n in merge_ready.SLOW_JOBS],
            # skipped, so green, after a failed part
            ("ui: not skipped on a draft only", f"    name: ui\n    if: {SLOW_IFS['ui']}\n", f"    name: ui\n    if: {DRAFT_IF}\n"),
            ("ui: needs", "    needs: [ui-part]\n", ""),
            ("ui: needs", "    needs: [ui-part]\n", "    needs: [pit]\n"),
            *[(f"{n}: needs", f"  {n}:\n    name: {n}\n", f"  {n}:\n    name: {n}\n    needs: [wrapper]\n") for n in REQUIRED_JOBS if CANONICAL[n] == "ci.yml"],
            *[("workflow-level paths filter", "on:\n  pull_request:\n", f"on:\n  pull_request:\n    {k}: ['docs/**']\n") for k in ("paths", "paths-ignore")],
            ("workflow-lint: check name changed", "    name: workflow-lint\n", "    name: workflow-linting\n"),
            ("secrets: job missing", "  secrets:\n    name: secrets\n", "  secrets-moved:\n    name: secrets-moved\n"),
            ("static: if or continue-on-error", step, "      - if: false\n        name: gradle repos check tests"),
            ("selftests: does not run ci_scope.py selftests", "ci_scope.py selftests", "ci_scope.py nothing"),
            ("static: gradle step does not use gradle-exclude", ':app:lintDebug "${exclude[@]}"', ":app:lintDebug"),
            ("static: no two-commit checkout", "fetch-depth: 2", "fetch-depth: 1"),
            ("static: calls scripts/test_warnings_gate.py directly", step, "      - run: python3 -I scripts/test_warnings_gate.py\n" + step),
            ("ci.yml does not run test_ci_scope.py", "python3 -I scripts/test_ci_scope.py", "python3 -I scripts/test_nothing.py"),
            ("selftests: does not run ci_scope.py selftests", "ci_scope.py selftests\n", "ci_scope.py selftests\n          || true\n"),
            *[
                ("workflow-lint: does not run check_action_pins.py", PINS_RUN, new)
                for new in (
                    "",
                    "        # " + PINS_RUN.strip() + "\n",
                    PINS_RUN.rstrip() + " || true\n",
                    PINS_RUN + "          || true\n",
                    PINS_RUN + "          --help\n",
                )
            ],
        ]
        for job, cmd, _source in CI_STEPS:
            run = f"        run: {cmd}\n"
            problem = f"{job}: does not run {cmd}"
            cases += [
                (problem, cmd, "python3 -I scripts/test_nothing.py"),
                (problem, run, f"        # run: {cmd}\n"),
                (problem, run, run.rstrip() + " || true\n"),
                (problem, run, run + "          || true\n"),
                (problem, run, run + "          --help\n"),
                (problem, run, ""),
                (f"{job}: if or continue-on-error", run, run + "        continue-on-error: true\n"),
                (f"{job}: if or continue-on-error", run, run + "        if: false\n"),
                (f"{job}: if or continue-on-error", run, run + "        if: github.event_name == 'push'\n"),
            ]
        for problem, old, new in cases:
            self.assertIn(problem, self.mutated(old, new), problem)

    def mutated_in(self, name, old, new):
        text = ci_text()
        body = job_in(text, name)
        self.assertIn(old, body or "", name)
        return wiring_problems(text.replace(body, body.replace(old, new, 1), 1))

    def test_the_gate_selftests_have_their_own_job_with_the_static_jobs_setup(self):
        # M1-198: the self-tests left the static job (cancelled at its 30 minutes); every mutation of the new job is flagged.
        run = "        run: python3 -I scripts/ci_scope.py selftests\n"
        self.assertIn(run, job_in(ci_text(), "selftests") or "")
        self.assertGreaterEqual(len(setup_steps(ci_text(), "static")), 5)
        differ = "selftests: setup steps (checkout, Python, PyYAML, Java, Gradle) differ from the static job's"
        cases = [
            ("selftests: if or continue-on-error", run, run + "        if: github.event_name == 'push'\n"),
            ("selftests: if or continue-on-error", run, run + "        continue-on-error: true\n"),
            ("selftests: no two-commit checkout", "fetch-depth: 2", "fetch-depth: 1"),
            ("selftests: does not run ci_scope.py selftests", run, ""),
            ("selftests: does not run ci_scope.py selftests", run, run.rstrip() + " || true\n"),
            ("selftests: does not run ci_scope.py selftests", run, run + "          --scripts scripts/test_nothing.py\n"),
            ("selftests: calls scripts/test_spotless_gate.py directly", run, run + "      - run: python3 -I scripts/test_spotless_gate.py\n"),
            (differ, "persist-credentials: false", "persist-credentials: true"),
            (differ, "        with: { distribution: temurin, java-version: 21 }\n", "        with: { distribution: temurin, java-version: 17 }\n"),
            (differ, "        run: pip install --require-hashes -r scripts/requirements-ci.txt\n", "        run: pip install -r scripts/requirements-ci.txt\n"),
            (differ, "@e8fca55a592a1b6a1217db26eec54c8faaf5aceb # v6.5.0", "@0000000000000000000000000000000000000000 # v6.5.0"),
        ]
        for problem, old, new in cases:
            with self.subTest(problem=problem, new=new):
                self.assertIn(problem, self.mutated_in("selftests", old, new))
        self.assertIn(differ, self.mutated_in("static", "fetch-depth: 2\n", "fetch-depth: 2\n          lfs: true\n"))
        # Job-level keys (as static's job-level permissions in test_check_gradle_repos.py): only name, runs-on, timeout-minutes and steps.
        keys = "selftests: job-level key other than name, runs-on, timeout-minutes and steps"
        for extra in (
            "    permissions:\n      contents: write\n",
            "    env:\n      GRADLE_OPTS: -Xmx1g\n",
            "    container: ubuntu:24.04\n",
            "    services:\n      db:\n        image: redis\n",
            "    defaults:\n      run:\n        shell: sh\n",
        ):
            with self.subTest(extra=extra):
                self.assertIn(keys, self.mutated_in("selftests", "    timeout-minutes: 45\n", "    timeout-minutes: 45\n" + extra))
        self.assertIn(keys, self.mutated_in("selftests", "    runs-on: ubuntu-latest\n", ""))
        # PR 629 R1-01: YAML also takes job keys after the step list.
        run = "        run: python3 -I scripts/ci_scope.py selftests\n"
        for extra in (
            "    permissions:\n      contents: write\n",
            "    env:\n      GRADLE_OPTS: -Xmx1g\n",
            "    container: ubuntu:24.04\n",
            "    strategy:\n      fail-fast: false\n",
        ):
            with self.subTest(after_steps=extra):
                self.assertIn(keys, self.mutated_in("selftests", run, run + extra))
        self.assertIn("selftests: job missing", self.mutated("  selftests:\n    name: selftests\n", "  selftest:\n    name: selftest\n"))

    def test_the_pit_job_restores_and_saves_pits_history_with_no_condition(self):
        # M1-213.4: every mutation of the cache step is flagged; the real step is the shape pit_history_problems documents.
        self.assertEqual(pit_history_problems(ci_text()), [])
        step = "      - uses: " + PIT_CACHE_USES + "\n"
        self.assertTrue(check_ci_hardening.unit_conditions_ok(ci_text()))
        path = "          path: core/domain/build/pit-history\n"
        key = "          key: pit-history-${{ matrix.part }}-${{ github.run_id }}\n"
        restore = "          restore-keys: pit-history-${{ matrix.part }}-\n"
        cases = [
            ("pit-part: 0 actions/cache steps, want 1", step, ""),
            ("pit-part: cache step is not the pinned actions/cache", PIT_CACHE_USES, "actions/cache@v5"),
            ("pit-part: cache step is not the pinned actions/cache", "# v6.1.0", "# v6.0.0"),
            ("pit-part: cache path is not core/domain/build/pit-history", path, "          path: core/domain/build\n"),
            ("pit-part: cache path is not core/domain/build/pit-history", path, "          path: build/pit-history\n"),
            ("pit-part: cache key is not pit-history-${{ matrix.part }}-${{ github.run_id }}", key, "          key: pit-history\n"),
            ("pit-part: cache key is not pit-history-${{ matrix.part }}-${{ github.run_id }}", key, "          key: pit-history-${{ github.sha }}\n"),
            ("pit-part: cache restore-keys is not pit-history-${{ matrix.part }}-", restore, ""),
            ("pit-part: cache restore-keys is not pit-history-${{ matrix.part }}-", restore, "          restore-keys: pit-history-\n"),
            ("pit-part: cache restore-keys is not pit-history-${{ matrix.part }}-", restore, "          restore-keys: other-\n"),
            (
                "pit-part: cache step has if or continue-on-error",
                step,
                "      - if: github.event_name == 'pull_request'\n        uses: " + PIT_CACHE_USES + "\n",
            ),
            ("pit-part: cache step has if or continue-on-error", restore, restore + "        continue-on-error: true\n"),
            ("pit-part: if or continue-on-error", restore, restore + "        if: github.event_name == 'pull_request'\n"),
        ]
        for problem, old, new in cases:
            with self.subTest(problem=problem, old=old[:40], new=new[:40]):
                self.assertIn(problem, self.mutated_in("pit-part", old, new))
        # Placed after the Gradle step it would restore the history only after PIT ran.
        text = ci_text()
        body = job_in(text, "pit-part")
        start = body.index(step)
        block = body[start : body.index("      - name: ", start + 1) if "      - name: " in body[start + 1 :] else len(body)]
        moved = body.replace(block, "", 1).rstrip("\n") + "\n" + block
        self.assertIn("pit-part: cache step is not before the Gradle step that runs PIT", wiring_problems(text.replace(body, moved, 1)))

    # trace: M2-309
    def test_pit_runs_in_its_own_job_and_the_unit_job_leaves_it_out(self):
        # M1-213.5: PIT moved from the unit job (koverVerify depends on it) to the pit job; every way of putting it back or losing it is flagged.
        text = ci_text()
        self.assertEqual(pit_job_problems(text), [])
        self.assertIn(UNIT_RUN_END, job_in(text, "unit") or "")
        self.assertIn(PIT_RUN, job_in(text, "pit-part") or "")
        run = f"        run: {PIT_RUN}\n"
        gone = f"pit-part: does not run {PIT_RUN}"
        unit_gone = f"unit: the Gradle step does not end with `{UNIT_RUN_END}`"
        cases = [
            ("pit-part", gone, run, ""),
            ("pit-part", gone, run, f"        # run: {PIT_RUN}\n"),
            ("pit-part", gone, run, run.rstrip() + " || true\n"),
            ("pit-part", gone, run, run + "          || true\n"),
            ("pit-part", gone, PIT_TASK, ":core:domain:test"),
            ("pit-part", "pit-part: if or continue-on-error", run, run + "        if: github.event_name == 'push'\n"),
            ("pit-part", "pit-part: if or continue-on-error", run, run + "        continue-on-error: true\n"),
            ("pit-part", "pit-part: if or continue-on-error", "    steps:\n", "    steps:\n      - if: false\n        run: 'true'\n"),
            ("pit-part", "pit-part: excludes a task", run, run.rstrip() + " -x detekt\n"),
            ("pit-part", "pit-part: the Gradle step does not depend on the scope answer", PIT_IF, "steps.scope.outputs.pit == 'run'"),
            ("pit-part", "pit-part: if or continue-on-error", PIT_IF, f"{PIT_IF} && false"),
            ("pit-part", "pit-part: no scope step before the Gradle step", PIT_SCOPE_RUN, ""),
            ("pit-part", "pit-part: no scope step before the Gradle step", PIT_SCOPE_RUN, PIT_SCOPE_RUN.replace("ci_scope.py pit", "ci_scope.py hooks")),
            ("pit-part", "pit-part: no scope step before the Gradle step", PIT_SCOPE_RUN, PIT_SCOPE_RUN.replace('"$GITHUB_OUTPUT"', '"$GITHUB_ENV"')),
            ("pit-part", "pit-part: no two-commit checkout", "fetch-depth: 2", "fetch-depth: 1"),
            (
                "pit-part",
                "pit-part: job-level key other than name, if, strategy, runs-on, timeout-minutes and steps",
                "    timeout-minutes: 30\n",
                "    timeout-minutes: 30\n    env:\n      GRADLE_OPTS: -Xmx1g\n",
            ),
            ("pit-part", gone, "-Ptally.pitest.part=${{ matrix.part }}/9", "-Ptally.pitest.part=1/9"),  # every run the same part
            ("pit-part", gone, "}}/9\n", "}}/10\n"),  # a tenth of the classes is never mutated
            *[
                ("pit-part", "pit-part: the matrix is not the parts 1 to 9 with fail-fast off", old, new)
                for old, new in (
                    (PIT_MATRIX, "part: [1, 2, 3, 4, 5, 6, 7, 8]"),
                    (PIT_MATRIX, "part: [1, 2, 3, 4, 5, 6, 7, 8, 8]"),
                    ("fail-fast: false", "fail-fast: true"),
                    (f"        {PIT_MATRIX}\n", f"        {PIT_MATRIX}\n        exclude: [{{ part: 9 }}]\n"),
                )
            ],
            *[
                ("pit", "pit: the job is not EXPECTED_PIT", old, new)
                for old, new in (
                    (f"    if: {SLOW_IFS['pit']}\n", f"    if: {DRAFT_IF}\n"),  # skipped, so green, after a failed part
                    ("    needs: [pit-part]\n", ""),
                    ("    needs: [pit-part]\n", "    needs: [ui-part]\n"),
                    ('test "$PARTS" = success', 'test "$PARTS" != failure'),
                    ('test "$PARTS" = success', 'test "$PARTS" = success || true'),
                    ("${{ needs.pit-part.result }}", "success"),
                    ("    timeout-minutes: 5\n", "    timeout-minutes: 5\n    continue-on-error: true\n"),
                )
            ],
            ("unit", unit_gone, f" -x {PIT_TASK}", ""),
            ("unit", unit_gone, f"-x {PIT_TASK}", "-x :core:domain:test"),
            (
                "unit",
                f"unit: names {PIT_TASK} (only the pit-part job runs it, and the unit job excludes it once)",
                "      - name: coverage impact tests",
                f"      - run: ./gradlew {PIT_TASK}\n      - name: coverage impact tests",
            ),
            (
                "unit",
                "unit: has a cache step (PIT's history belongs to the pit-part job)",
                "      - name: coverage impact tests",
                f"      - uses: {PIT_CACHE_USES}\n      - name: coverage impact tests",
            ),
            (
                "static",
                f"static: names {PIT_TASK} (only the pit-part job runs it, and the unit job excludes it once)",
                "      - name: gradle repos check tests",
                f"      - run: ./gradlew {PIT_TASK}\n      - name: gradle repos check tests",
            ),
            (
                "static",
                f"static: excludes {PIT_TASK} (only the unit job may)",
                "      - name: gradle repos check tests",
                f"      - run: ./gradlew test -x {PIT_TASK}\n      - name: gradle repos check tests",
            ),
            (
                "tasks",
                f"tasks: names {PIT_TASK} (only the pit-part job runs it, and the unit job excludes it once)",
                TASKS_STEP,
                f"      - run: ./gradlew {PIT_TASK}\n{TASKS_STEP}",
            ),
        ]
        for name, problem, old, new in cases:
            with self.subTest(job=name, problem=problem, new=new[:50]):
                self.assertIn(problem, self.mutated_in(name, old, new))
        # A comment may name the task (ci.yml explains the split); it is no run and no exclusion.
        self.assertEqual(pit_job_problems(text.replace("  unit:\n", f"  # {PIT_TASK} and -x {PIT_TASK} in a comment\n  unit:\n", 1)), [])
        self.assertIn("pit: job missing", wiring_problems(text.replace("  pit:\n    name: pit\n", "  pit-moved:\n    name: pit-moved\n")))

    def test_the_gate_selftests_run_in_no_other_job(self):
        # M1-198: back in the static job they would again leave too little of its 30 minutes for spotless, detekt and lint.
        step = "      - name: Gradle gate self-tests\n        run: python3 -I scripts/ci_scope.py selftests\n"
        for name, before in (
            ("static", "      - name: gradle wrapper checksum check tests"),
            ("tasks", TASKS_STEP),
            ("unit", "      - name: PIT task fixture tests"),
        ):
            with self.subTest(name):
                self.assertIn(f"{name}: runs ci_scope.py selftests (only the selftests job may)", self.mutated_in(name, before, step + before))

    def test_the_unit_job_carries_no_push_to_main_condition_any_more(self):
        # M1-217: the debug APK steps (keys, signed build, upload, cleanup) are gone, so no unit step may run on a push to main only.
        text = ci_text()
        self.assertNotIn(DEBUG_APK_IF, text.replace(job_in(text, "play-wake"), ""))  # M2-208: that job alone, frozen by check_play_internal.py
        self.assertEqual(wiring_problems(text), [])
        before = "      - name: coverage impact tests (M1-07)"
        for condition in (DEBUG_APK_IF, CLEANUP_IF):
            with self.subTest(condition):
                step = f"      - name: upload\n        if: {condition}\n        run: 'true'\n"
                self.assertIn("unit: if or continue-on-error", wiring_problems(text.replace(before, step + before, 1)))

    def test_the_unit_job_may_carry_the_one_failure_only_test_report_upload_condition(self):
        # M1-164: the unit job's test-report upload runs only after a failure, so its step has the second allowed `if:`
        # (scripts/check_ci_hardening.py freezes the step). It is allowed once; every other `if:` stays flagged.
        text = ci_text()
        self.assertEqual((job_in(text, "unit") or "").count(f"        if: {TEST_REPORTS_IF}\n"), 1, "ci.yml has the test-report upload step")
        self.assertEqual(wiring_problems(text), [])
        step = f"      - name: upload\n        if: {TEST_REPORTS_IF}\n        run: 'true'\n"
        before = "      - name: coverage impact tests (M1-07)"
        self.assertIn("unit: if or continue-on-error", wiring_problems(text.replace(before, step + before, 1)))

    def test_the_test_report_condition_is_allowed_in_no_other_job_and_in_no_other_form(self):
        step = f"      - name: upload\n        if: {TEST_REPORTS_IF}\n        run: 'true'\n"
        in_static = ci_text().replace("      - name: gradle wrapper checksum check tests", step + "      - name: gradle wrapper checksum check tests", 1)
        self.assertIn("static: if or continue-on-error", wiring_problems(in_static))
        for other in (
            "always()",
            "success()",
            "cancelled()",
            f"{TEST_REPORTS_IF} || true",
            f"{TEST_REPORTS_IF} && github.event_name == 'push'",
            "failure() || always()",
            "github.event_name == 'pull_request'",
            "true",
        ):
            with self.subTest(other):
                text = ci_text().replace(f"        if: {TEST_REPORTS_IF}\n", f"        if: {other}\n", 1)
                self.assertIn("unit: if or continue-on-error", wiring_problems(text))
        with_coe = ci_text().replace(f"        if: {TEST_REPORTS_IF}\n", f"        if: {TEST_REPORTS_IF}\n        continue-on-error: true\n", 1)
        self.assertIn("unit: if or continue-on-error", wiring_problems(with_coe))
        # The allowance is for the upload step only: the condition on a run step (the report step losing its own) is flagged.
        on_run = ci_text().replace(f"        if: {TEST_REPORTS_IF}\n        uses:", "        uses:", 1)
        before = "      - name: coverage impact tests (M1-07)"
        on_run = on_run.replace(before, f"      - name: cat\n        if: {TEST_REPORTS_IF}\n        run: cat x\n" + before, 1)
        self.assertIn("unit: if or continue-on-error", wiring_problems(on_run))

    def test_a_second_failure_only_upload_is_one_too_many(self):
        # The allowance is for exactly one step: the frozen report upload, once.
        text = ci_text()
        step = f"      - name: upload\n        if: {TEST_REPORTS_IF}\n        uses: x/y@z\n"
        before = "      - name: coverage impact tests (M1-07)"
        self.assertIn("unit: if or continue-on-error", wiring_problems(text.replace(before, step + before, 1)))

    def test_an_if_in_a_job_is_reported_once(self):
        text = ci_text().replace("      - name: gradle wrapper checksum check tests", "      - if: false\n        name: gradle wrapper checksum check tests", 1)
        self.assertEqual(wiring_problems(text).count("static: if or continue-on-error"), 1)

    def test_a_step_moved_to_another_job_is_flagged(self):
        text = ci_text()
        for job, cmd, _source in CI_STEPS:
            run = f"        run: {cmd}\n"
            moved = text.replace(run, "", 1).replace("      - name: R8 ran", f"      - name: moved\n{run}      - name: R8 ran", 1)
            self.assertIn(run, moved)
            self.assertIn(f"{job}: does not run {cmd}", wiring_problems(moved), (job, cmd))

    def test_verify_runs_the_scope_tests_and_the_parallel_hook_tests(self):
        verify = (ROOT / "scripts" / "verify.sh").read_text(encoding="utf-8")
        self.assertIn("python3 -I scripts/test_ci_scope.py", verify)
        self.assertIn("scripts/hooks/run_hook_tests.py --jobs 4", verify)

    def test_every_ci_step_exists_and_the_real_verify_sh_runs_it(self):
        verify = (ROOT / "scripts" / "verify.sh").read_text(encoding="utf-8")
        self.assertEqual(verify_problems(verify), [])
        for _job, cmd, source in CI_STEPS:
            self.assertTrue((ROOT / cmd.rsplit(" ", 1)[1]).is_file(), (cmd, source))

    def test_verify_sh_mutations_are_flagged(self):
        verify = (ROOT / "scripts" / "verify.sh").read_text(encoding="utf-8")
        for _job, cmd, source in CI_STEPS:
            line = next(ln for ln in verify.splitlines() if ln.endswith(f" {cmd}") and ln.startswith("step "))
            problem = f"verify.sh does not run `{cmd}` as a top-level step"
            for label, new in (
                ("removed", ""),
                ("commented out", f"# {line}"),
                ("indented (inside an if)", f"  {line}"),
                ("|| true", f"{line} || true"),
                ("other command", line.replace(cmd, "python3 -I scripts/test_nothing.py")),
            ):
                self.assertIn(problem, verify_problems(verify.replace(line, new, 1)), (source, label))


# Issue 216, owner decision 7003898899: the owner's input classes, each with paths that must run the gate self-tests.
OWNER_INPUTS = {
    "licensee config": ("config/licensee/google-sdk-terms.txt", "config/licensee/policy.gradle"),
    "licensee version and versions catalog": ("gradle/libs.versions.toml",),
    "gate scripts": ("scripts/test_warnings_gate.py", "scripts/test_jdk_release_gate.py", "scripts/ci_scope.py"),
    "gate code": ("build.gradle.kts",),
    "their fixtures": ("config/licensee/fixture/build.gradle.kts", "config/licensee/fixture/approved-a1.txt", "config/detekt/fixtures/clean/A.kt"),
    "build-logic": (
        "build-logic/src/main/kotlin/X.kt",
        "buildSrc/build.gradle.kts",
        "settings.gradle.kts",
        "gradle.properties",
        "core/domain/build.gradle.kts",
        "gradle/patched-dependencies.properties",
    ),
    "Gradle wrapper": ("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.properties", "gradle/wrapper/gradle-wrapper.jar"),
}


class OwnerInputClasses(unittest.TestCase):
    def test_a_change_to_each_owner_input_class_runs(self):
        for what, paths in OWNER_INPUTS.items():
            for p in paths:
                self.assertEqual(ci_scope.gradle_selftests([p]), "run", (what, p))
                self.assertEqual(ci_scope.gradle_selftests(["docs/a.md", p, "app/src/main/kotlin/A.kt"]), "run", (what, p))


def setUpModule():  # every temporary repository of this file goes into one directory, removed at the end
    global TMP_ROOT
    TMP_ROOT = tempfile.mkdtemp(prefix="ci-scope-tests-")
    tempfile.tempdir = TMP_ROOT


def tearDownModule():
    tempfile.tempdir = None
    shutil.rmtree(TMP_ROOT, ignore_errors=True)


def local_repo(shallow_depth=None):
    """A clone (like an agent container) with origin/main and a branch `pr` at main's tip; with `shallow_depth`, a shallow one."""
    src = tempfile.mkdtemp(prefix="ci-scope-origin-")
    git(src, "init", "-q", "-b", "main")
    for i in range(4):
        git(src, "commit", "-q", "--allow-empty", "-m", f"main {i}")
    d = tempfile.mkdtemp(prefix="ci-scope-clone-")
    depth = ["--depth", str(shallow_depth)] if shallow_depth else []
    git(d, "clone", "-q", *depth, f"file://{src}", ".")
    git(d, "checkout", "-q", "-b", "pr")
    return src, d


def write(repo, path, text="x\n"):
    full = Path(repo, path)
    full.parent.mkdir(parents=True, exist_ok=True)
    full.write_text(text, encoding="utf-8")


def local_scope(cwd):
    rc, out = run_cli(cwd, "local-scope", event=None)
    return out if rc == 0 else f"exit {rc}: {out}"


class LocalScope(unittest.TestCase):
    """`local-scope` (verify.sh): `skip` only when nothing changed since the merge base with origin/main touches a gate input."""

    def test_unrelated_changes_skip_committed_staged_unstaged_or_untracked(self):
        _src, repo = local_repo()
        write(repo, "docs/committed.md")
        git(repo, "add", "-A")
        git(repo, "commit", "-q", "-m", "docs")
        self.assertEqual(local_scope(repo), "skip")
        write(repo, "app/src/main/kotlin/Staged.kt")
        git(repo, "add", "-A")
        write(repo, "docs/committed.md", "changed\n")
        write(repo, "scripts/untracked.py")
        self.assertEqual(local_scope(repo), "skip")

    def test_each_owner_input_class_runs_committed_staged_unstaged_or_untracked(self):
        for what, paths in OWNER_INPUTS.items():
            for p in paths:
                modes = ("committed", "staged", "unstaged", "untracked", "deleted", "renamed-staged", "renamed-committed")
                for how in modes if p == paths[0] else ("committed",):
                    _src, repo = local_repo()
                    write(repo, "docs/unrelated.md")
                    if how in ("unstaged", "deleted") or how.startswith("renamed"):  # the file exists on the branch already
                        write(repo, p, "before\n")
                    git(repo, "add", "-A")
                    git(repo, "commit", "-q", "-m", "setup")
                    git(repo, "update-ref", "refs/remotes/origin/main", "HEAD")  # the setup commit is on main, not a change
                    if how == "deleted":
                        os.unlink(Path(repo, p))
                    elif how.startswith("renamed"):  # to a path that skips: only the old path makes it run (--no-renames)
                        git(repo, "mv", p, "docs/moved.txt")
                    else:
                        write(repo, p, "after\n")
                    if how in ("committed", "staged"):
                        git(repo, "add", "-A")
                    if how in ("committed", "renamed-committed"):
                        git(repo, "commit", "-q", "-m", "change")
                    self.assertEqual(local_scope(repo), "run", (what, p, how))

    def test_a_change_merged_in_from_main_is_not_a_change_of_the_branch(self):
        src, repo = local_repo()
        write(src, "build.gradle.kts")
        git(src, "add", "-A")
        git(src, "commit", "-q", "-m", "main moves on")
        git(repo, "fetch", "-q", "origin")
        git(repo, "merge", "-q", "--no-ff", "-m", "update from main", "origin/main")
        write(repo, "docs/x.md")
        self.assertEqual(local_scope(repo), "skip")

    def test_a_shallow_clone_whose_cut_is_below_the_merge_base_is_scoped(self):
        _src, repo = local_repo(shallow_depth=2)
        self.assertEqual(git_out(repo, "rev-parse", "--is-shallow-repository"), "true")
        write(repo, "docs/x.md")
        self.assertEqual(local_scope(repo), "skip")
        write(repo, "gradle/libs.versions.toml")
        self.assertEqual(local_scope(repo), "run")

    def test_a_cut_equal_to_the_merge_base_is_scoped(self):
        _src, repo = local_repo(shallow_depth=1)  # the only cut is main's tip, which is HEAD and the merge base
        write(repo, "docs/x.md")
        self.assertEqual(local_scope(repo), "skip")

    def test_the_shallow_rule_is_anchored_on_the_merge_base(self):
        """Owner rule 7060652618, amended (#455): a cut that HEAD or origin/main reaches must be an ancestor of the merge base."""
        # A branch that merged main, cloned with limited depth: cuts p2 (the branch's own, above the merge base) and m3.
        src = tempfile.mkdtemp(prefix="ci-scope-origin-")
        for args in (
            ("init", "-q", "-b", "main"),
            ("commit", "-q", "--allow-empty", "-m", "m0"),
            ("commit", "-q", "--allow-empty", "-m", "m1"),
            ("checkout", "-q", "-b", "pr"),
            ("commit", "-q", "--allow-empty", "-m", "p1"),
            ("commit", "-q", "--allow-empty", "-m", "p2"),
            ("checkout", "-q", "main"),
            ("commit", "-q", "--allow-empty", "-m", "m2"),
            ("commit", "-q", "--allow-empty", "-m", "m3"),
            ("checkout", "-q", "pr"),
            ("merge", "-q", "--no-ff", "-m", "update", "main"),
            ("commit", "-q", "--allow-empty", "-m", "p3"),
            ("commit", "-q", "--allow-empty", "-m", "p4"),
        ):
            git(src, *args)
        above_base = tempfile.mkdtemp(prefix="ci-scope-clone-")
        git(above_base, "clone", "-q", "--depth", "4", "--branch", "pr", f"file://{src}", ".")
        git(above_base, "fetch", "-q", "origin", "main:refs/remotes/origin/main")
        # main merged the branch's p2; full branch history, main fetched with depth 2: cut m2 (on main), merge base p2.
        src2 = tempfile.mkdtemp(prefix="ci-scope-origin-")
        for args in (
            ("init", "-q", "-b", "main"),
            ("commit", "-q", "--allow-empty", "-m", "m0"),
            ("checkout", "-q", "-b", "pr"),
            ("commit", "-q", "--allow-empty", "-m", "p1"),
            ("commit", "-q", "--allow-empty", "-m", "p2"),
            ("checkout", "-q", "main"),
            ("commit", "-q", "--allow-empty", "-m", "m1"),
            ("commit", "-q", "--allow-empty", "-m", "m2"),
            ("merge", "-q", "--no-ff", "-m", "m3 merges p2", "pr"),
            ("checkout", "-q", "pr"),
            ("commit", "-q", "--allow-empty", "-m", "p3"),
        ):
            git(src2, *args)
        on_main = tempfile.mkdtemp(prefix="ci-scope-clone-")
        git(on_main, "clone", "-q", "--branch", "pr", f"file://{src2}", ".")
        git(on_main, "fetch", "-q", "--depth", "2", "origin", "main:refs/remotes/origin/main")
        for what, repo, cut in (("cut on the branch above the merge base", above_base, "p2"), ("cut on main above the merge base", on_main, "m2")):
            cuts = Path(repo, git_out(repo, "rev-parse", "--git-path", "shallow")).read_text(encoding="utf-8").split()
            self.assertIn(cut, [git_out(repo, "log", "-1", "--format=%s", c) for c in cuts], what)
            write(repo, "docs/x.md")
            self.assertEqual(local_scope(repo), "run", what)

    def test_a_cut_that_no_tip_reaches_is_ignored(self):
        """Owner decision on #455 (rule 7060652618 amended): a cut of a branch that neither HEAD nor origin/main reaches (a cloud
        container's stale local main) cannot change the merge base or the diff, so it does not turn a docs-only change into `run`."""
        src, repo = local_repo(shallow_depth=2)
        git(src, "checkout", "-q", "-b", "other", "HEAD~3")
        git(src, "commit", "-q", "--allow-empty", "-m", "other")
        git(repo, "fetch", "-q", "--depth", "1", "origin", "other")  # a second cut that no tip reaches
        cuts = Path(repo, git_out(repo, "rev-parse", "--git-path", "shallow")).read_text(encoding="utf-8").split()
        self.assertIn("other", [git_out(repo, "log", "-1", "--format=%s", c) for c in cuts])
        self.assertEqual(subprocess.run(["git", "merge-base", "--is-ancestor", "FETCH_HEAD", "HEAD"], cwd=repo).returncode, 1)
        write(repo, "docs/x.md")
        self.assertEqual(local_scope(repo), "skip")
        write(repo, "gradle/libs.versions.toml")
        self.assertEqual(local_scope(repo), "run")  # still scoped by the paths

    def test_a_cut_whose_object_is_missing_runs(self):
        """Fail closed: `git merge-base --is-ancestor` exits 128 for a cut it cannot read; only an exit of 1 for both tips ignores it."""
        _src, repo = local_repo(shallow_depth=2)
        shallow = Path(repo, git_out(repo, "rev-parse", "--git-path", "shallow"))
        shallow.write_text(shallow.read_text(encoding="utf-8") + "1234567890123456789012345678901234567890\n", encoding="utf-8")
        write(repo, "docs/x.md")
        self.assertEqual(local_scope(repo), "run")

    def test_a_linked_worktree_of_a_shallow_clone_is_scoped(self):
        _src, repo = local_repo(shallow_depth=2)
        tree = os.path.join(tempfile.mkdtemp(prefix="ci-scope-tree-"), "wt")
        git(repo, "worktree", "add", "-q", "-b", "pr2", tree, "HEAD")
        write(tree, "docs/x.md")
        self.assertEqual(local_scope(tree), "skip")
        write(tree, "gradlew")
        self.assertEqual(local_scope(tree), "run")

    def test_failure_modes_run(self):
        cases = []
        _src, repo = local_repo()
        write(repo, "docs/x.md")
        git(repo, "update-ref", "-d", "refs/remotes/origin/main")
        cases.append(("no origin/main", repo))
        _src, repo = local_repo()
        git(repo, "checkout", "-q", "--orphan", "unrelated")
        write(repo, "docs/x.md")
        git(repo, "add", "-A")
        git(repo, "commit", "-q", "-m", "no common history")
        cases.append(("no merge base", repo))
        _src, repo = local_repo()
        cases.append(("nothing changed", repo))
        cases.append(("not a repository", tempfile.mkdtemp(prefix="ci-scope-nogit-")))
        src, repo = local_repo(shallow_depth=1)
        git(src, "checkout", "-q", "main")
        git(src, "commit", "-q", "--allow-empty", "-m", "main moves on")
        git(src, "commit", "-q", "--allow-empty", "-m", "and again")
        git(repo, "fetch", "-q", "--depth", "1", "origin", "main")  # origin/main is cut off above HEAD: no merge base
        write(repo, "docs/x.md")
        cases.append(("shallow, merge base not fetched", repo))
        _src, repo = local_repo()
        fd = os.open(os.path.join(os.fsencode(repo), b"docs-\xff.md"), os.O_CREAT | os.O_WRONLY)
        os.close(fd)
        cases.append(("a path that is not UTF-8", repo))
        for what, repo in cases:
            self.assertEqual(local_scope(repo), "run", what)

    def test_unknown_mode_arguments_fail(self):
        _src, repo = local_repo()
        self.assertNotEqual(run_cli(repo, "local-scope", "extra", event=None)[0], 0)


def git_out(cwd, *args):
    return subprocess.run(["git", *args], cwd=cwd, check=True, capture_output=True, text=True).stdout.strip()


# verify.sh's gate block, run with a stub `step` and a stub python3 that prints what ci_scope.py would.
VERIFY_STUB = """set -u
LOG_DIR=$(mktemp -d)
step() { echo "RAN $1"; }
verify_run() { "$@"; }  # verify.sh runs an external command in the background under `wait` (#489)
SKIPPED=0
%s
echo "EXCLUDE ${gate_exclude[*]:-}"
echo "SKIPPED $SKIPPED"
"""
GATE_STEPS = (
    "step warnings-gate-tests python3 -I scripts/test_warnings_gate.py",
    "step jdk-release-gate-tests python3 -I scripts/test_jdk_release_gate.py",
    "step java-api-level-gate-tests python3 -I scripts/test_java_api_level_gate.py",
    "step google-services-release-gate-tests python3 -I scripts/test_google_services_release_gate.py",
    "step test-settings-gate-tests python3 -I scripts/test_test_settings_gate.py",
    "step spotless-gate-tests python3 -I scripts/test_spotless_gate.py",
    "step release-build-gate-tests python3 -I scripts/test_release_build_gate.py",
)


def gate_block(verify):
    """The top-level lines from `gate_exclude=()` through the `fi` that closes the ci_scope.py if, or None."""
    head = (
        'gate_exclude=()\ngate_scope=\nverify_run python3 -I scripts/ci_scope.py local-scope >"$LOG_DIR/ci-scope.out" 2>/dev/null && '
        "IFS= read -r -d '' gate_scope <\"$LOG_DIR/ci-scope.out\"\nif [ \"${gate_scope%$'\\n'}\" = skip ]; then\n"
    )
    m = re.search(rf"(?ms)^{re.escape(head)}.*?^fi$", verify)
    return m.group(0) if m else None


def run_gate_block(block, stdout, code=0):
    bin_dir = tempfile.mkdtemp(prefix="ci-scope-bin-")
    fake = Path(bin_dir, "python3")
    fake.write_text(f"#!/bin/sh\nprintf '%s' '{stdout}'\nexit {code}\n", encoding="utf-8")
    fake.chmod(0o755)
    env = {**os.environ, "PATH": bin_dir + os.pathsep + os.environ["PATH"]}
    r = subprocess.run(["bash", "-c", VERIFY_STUB % block], env=env, capture_output=True, text=True)
    return r.stdout.splitlines()


def verify_gate_problems(verify):
    """What is wrong with how verify.sh scopes the gate self-tests (empty when right)."""
    block = gate_block(verify)
    if block is None:
        return ["verify.sh has no top-level ci_scope.py local-scope block"]
    problems = []
    run_all = [
        "RAN warnings-gate-tests",
        "RAN jdk-release-gate-tests",
        "RAN java-api-level-gate-tests",
        "RAN google-services-release-gate-tests",
        "RAN test-settings-gate-tests",
        "RAN spotless-gate-tests",
        "RAN release-build-gate-tests",
        "EXCLUDE ",
        "SKIPPED 0",
    ]
    for stdout, code in (("run", 0), ("", 0), ("skip\nskip", 0), ("skip ", 0), ("Skip", 0), ("skip", 1), ("", 1)):
        if run_gate_block(block, stdout, code) != run_all:
            problems.append(f"does not run the self-tests for scope output {stdout!r}, exit {code}")
    if run_gate_block(block, "skip") != [
        "skip  warnings-gate-tests, jdk-release-gate-tests, java-api-level-gate-tests, "
        "google-services-release-gate-tests, test-settings-gate-tests, spotless-gate-tests, release-build-gate-tests, "
        "testLicenseeGate "
        "(no gate input changed since the merge base with origin/main; scripts/ci_scope.py)",
        "EXCLUDE -x testLicenseeGate",
        "SKIPPED 1",
    ]:
        problems.append("does not skip the self-tests and testLicenseeGate for `skip`")
    for line in GATE_STEPS:
        if verify.count(line) != 1 or not re.search(rf"(?m)^  {re.escape(line)}$", block):
            problems.append(f"`{line}` is not run exactly once, inside the block")
    detekt = [ln for ln in verify.splitlines() if ln.startswith("step detekt ")]
    # ${a[@]+"${a[@]}"}: a bare "${a[@]}" of an empty array is an unbound variable under set -u in bash before 4.4 (macOS).
    if len(detekt) != 1 or not detekt[0].endswith(' ${gate_exclude[@]+"${gate_exclude[@]}"}') or verify.index(block) > verify.index(detekt[0]):
        problems.append("the detekt step does not end with the gate exclusion after the block")
    if verify.count("gate_exclude=") != 2:
        problems.append("gate_exclude is set outside the block")
    return problems


class VerifyGateWiring(unittest.TestCase):
    def verify(self):
        return (ROOT / "scripts" / "verify.sh").read_text(encoding="utf-8")

    def test_real_verify_sh_has_no_problems(self):
        self.assertEqual(verify_gate_problems(self.verify()), [])

    def test_mutations_are_flagged(self):
        verify = self.verify()
        cases = [
            ("2>/dev/null && IFS=", "2>/dev/null; IFS="),
            ("[ \"${gate_scope%$'\\n'}\" = skip ]", "[ \"${gate_scope%$'\\n'}\" != run ]"),
            ("  gate_exclude=(-x testLicenseeGate)\n", "  gate_exclude=(-x testLicenseeGate -x testDetektRules)\n"),
            ("  SKIPPED=1\n", ""),
            (f"  {GATE_STEPS[0]}\n", ""),
            (f"  {GATE_STEPS[1]}\n", f"  # {GATE_STEPS[1]}\n"),
            (f"  {GATE_STEPS[0]}\n", f"  {GATE_STEPS[0]} || true\n"),
            (' ${gate_exclude[@]+"${gate_exclude[@]}"}\n', "\n"),
            (' ${gate_exclude[@]+"${gate_exclude[@]}"}\n', ' "${gate_exclude[@]}"\n'),
            ("gate_exclude=()\ngate_scope=", "gate_exclude=(-x testLicenseeGate)\ngate_scope="),
            ("step lint gradle", "gate_exclude=(-x testLicenseeGate)\nstep lint gradle"),
        ]
        for old, new in cases:
            self.assertIn(old, verify, old)
            self.assertNotEqual(verify_gate_problems(verify.replace(old, new, 1)), [], (old, new))


class LicenseeGateInputs(unittest.TestCase):
    """Issue 216: a licensee version bump must make testLicenseeGate out of date, so the version is a declared task input."""

    @staticmethod
    def problems(build):
        m = re.search(r"(?ms)^val testLicenseeGate =\n.*?^    }$", build)
        body = m.group(0) if m else ""
        wanted = (
            "val pluginVersion = libs.versions.licensee.get()",
            'inputs.property("licenseeVersion", pluginVersion)',
            'inputs.dir(layout.projectDirectory.dir("config/licensee"))',
        )
        return [w for w in wanted if not re.search(rf"(?m)^        {re.escape(w)}$", body)]

    def test_the_real_task_declares_the_version_and_the_config(self):
        self.assertEqual(self.problems((ROOT / "build.gradle.kts").read_text(encoding="utf-8")), [])

    def test_a_missing_or_commented_input_is_flagged(self):
        build = (ROOT / "build.gradle.kts").read_text(encoding="utf-8")
        line = '        inputs.property("licenseeVersion", pluginVersion)\n'
        self.assertIn(line, build)
        for new in ("", "        // " + line.lstrip(), line.replace("licenseeVersion", "otherName")):
            self.assertNotEqual(self.problems(build.replace(line, new, 1)), [], new)
        self.assertNotEqual(self.problems(build.replace("val testLicenseeGate =", "val renamedGate =", 1)), [])


# M1-173 (owner decision 7337055374 on #490): the slow verify.sh steps hook-tests and firebase-rules run only when
# the change since the merge base reads one of their inputs. Pairs of (path, the slow steps that may be skipped when only it changed).
SLOW = ("hook-tests", "firebase-rules")
ONLY_HOOKS = ("hook-tests",)
ONLY_FIREBASE = ("firebase-rules",)
SLOW_CASES = (
    ("docs/product/wireframes.md", SLOW),
    ("docs/milestones/M2.md", SLOW),
    ("handoff/x.md", SLOW),
    ("app/src/main/kotlin/A.kt", SLOW),
    ("core/domain/src/test/kotlin/B.kt", SLOW),
    ("app/src/main/res/values-da/strings.xml", SLOW),
    ("gradle/libs.versions.toml", SLOW),
    ("config/detekt/detekt.yml", SLOW),
    ("build.gradle.kts", SLOW),
    ("site/index.html", SLOW),
    ("README.md", SLOW),
    (".github/workflows/ci.yml", ONLY_FIREBASE),
    ("docs/PLAN.md", ONLY_HOOKS),
    ("firebase/firestore.rules", ONLY_HOOKS),
    ("firebase/test/rules.test.ts", ONLY_HOOKS),
    ("firebase/package-lock.json", ONLY_HOOKS),
    ("firebase/firebase.json", ONLY_HOOKS),
    ("firebase/test/spike.rules", ONLY_HOOKS),
    ("firebase/jest.config.cjs", ONLY_HOOKS),
    (".githooks/pre-push", ONLY_FIREBASE),
    (".claude/settings.json", ONLY_FIREBASE),
    (".gitattributes", ONLY_FIREBASE),
    ("scripts/hooks/pretooluse_guard.py", ONLY_FIREBASE),
    ("scripts/guards.sh", ONLY_FIREBASE),
    ("scripts/tasks.py", ONLY_FIREBASE),
    ("agents/roles.yaml", ONLY_FIREBASE),
    ("docs/ORCHESTRATION.md", SLOW),
    ("docs/tasks.toml", SLOW),
    ("docs/tasks-done/M1.toml", SLOW),  # M2-303.1.2: as docs/tasks.toml
    ("REVIEW.md", ONLY_FIREBASE),
    ("scripts/verify.sh", ()),
    ("scripts/ci_scope.py", ()),
)


# One literal, then comma-separated literals, then an optional trailing comma: every separator is a comma, so no two quantifiers can split the
# same whitespace and nothing nests (CodeQL: polynomial or exponential backtracking).
FIREBASE_READ_CALL = re.compile(
    r"""\b(?:read\(|path\.(?:join|resolve)\(\s*__dirname\s*,)\s*"""
    r"""((?:"[^"\n]*"|'[^'\n]*')(?:\s*,\s*(?:"[^"\n]*"|'[^'\n]*'))*)"""
    r"""\s*(?:,\s*)?\)"""
)
DOT_DOT = re.compile(r"""["']\.\.["']|(?:\.\./)+""")


def firebase_literal_reads(rel, text):
    """(repo paths a firebase/ source reads through `read(...)` or `path.join(__dirname, ...)` with only string literals, the `..` segments
    that no such call explains). `rel` is the file's repo path; the literals resolve against its directory."""
    reads, explained = [], []
    for m in FIREBASE_READ_CALL.finditer(text):
        parts = re.findall(r""""([^"\n]*)"|'([^'\n]*)'""", m.group(1))
        reads.append(posixpath.normpath(posixpath.join(posixpath.dirname(rel), *(a or b for a, b in parts))))
        explained.append(range(m.start(), m.end()))
    unexplained = [
        ("a quoted .. segment: " if m.group(0)[0] in "\"'" else "a ../ segment: ") + m.group(0)
        for m in DOT_DOT.finditer(text)
        if not any(m.start() in r for r in explained)
    ]
    return reads, unexplained


class SlowSteps(unittest.TestCase):
    def test_each_input_runs_its_step_and_only_the_steps_that_read_it(self):
        for p, skippable in SLOW_CASES:
            self.assertEqual(ci_scope.slow_steps_to_skip([p]), list(skippable), p)

    def test_one_relevant_path_among_unrelated_ones_runs_its_step(self):
        self.assertEqual(ci_scope.slow_steps_to_skip(["docs/product/a.md", "firebase/firestore.rules", "app/src/main/kotlin/A.kt"]), ["hook-tests"])
        self.assertEqual(ci_scope.slow_steps_to_skip(["firebase/firestore.rules", "agents/roles.yaml", "scripts/guards.sh"]), [])
        self.assertEqual(ci_scope.slow_steps_to_skip(["docs/a.md", "scripts/verify.sh"]), [])

    def test_no_paths_odd_paths_and_unknown_locations_run_every_step(self):
        self.assertEqual(ci_scope.slow_steps_to_skip([]), [])
        for p in ("", "/abs/path", "docs/../x.md", "docs/./x.md", "new-top-level-dir/x", "Makefile", "x.kt", "src/main/A.kt"):
            self.assertEqual(ci_scope.slow_steps_to_skip(["docs/x.md", p]), [], p)

    def test_the_hook_suite_inputs_are_those_of_the_pre_push_scope(self):
        """One list of what the hook suite reads: scripts/hooks/prepush_scope.py, whose own test parses the hook code against it."""
        hooks_dir = str(ROOT / "scripts" / "hooks")
        sys.path.insert(0, hooks_dir)
        try:
            import prepush_scope
        finally:
            sys.path.remove(hooks_dir)
        for p in (
            "docs/PLAN.md",
            "docs/x.md",
            "app/src/androidTest/kotlin/dk/bjarkebjarke/tally/TallyAppTest.kt",
            "app/src/main/kotlin/A.kt",
            "core/data/build.gradle.kts",
            "core/data/src/main/kotlin/A.kt",
            "scripts/x.py",
            "app/x.py",
            ".gitattributes",
            ".gitmodules",
            "firebase/firestore.rules",
            "CLAUDE.md",
            "README.md",
            "metrics/x.json",
        ):
            self.assertEqual("hook-tests" in ci_scope.slow_steps_to_skip([p]), prepush_scope.hook_tests_scope([p]) == "skip", p)

    def test_firebase_reads_only_files_that_run_its_step(self):
        """firebase-rules skips when nothing it reads changed (R1-01): every repo file a tracked firebase/ source reads through a literal
        path call (`read("..", "..", "docs", "PLAN.md")`, `path.join(__dirname, ...)`) must run the step, and no `..` segment may stay unexplained."""
        tracked = subprocess.run(["git", "ls-files", "-z", "firebase"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.split("\0")
        outside_seen = set()
        for rel in (p for p in tracked if p.endswith((".ts", ".js", ".cjs", ".mjs", ".json")) and not p.endswith("package-lock.json")):
            text = (ROOT / rel).read_text(encoding="utf-8")
            read_paths, unexplained = firebase_literal_reads(rel, text)
            self.assertEqual(unexplained, [], rel)
            for p in read_paths:
                self.assertNotIn("firebase-rules", ci_scope.slow_steps_to_skip([p]), (rel, p))
                if not p.startswith("firebase/"):
                    outside_seen.add(p)
        self.assertEqual(outside_seen, {"docs/PLAN.md"})  # the audit: harness.ts reads the data model from the plan

    def test_the_firebase_read_scan_sees_quoted_dot_dot_segments(self):
        cases = {
            'const A = read("..", "..", "docs", "PLAN.md");': ({"docs/PLAN.md"}, []),
            'fs.readFileSync(path.join(__dirname, "..", "..", "app", "x.xml"), "utf8")': ({"app/x.xml"}, []),
            "path.join(__dirname, '..', 'firestore.rules')": ({"firebase/firestore.rules"}, []),
            'read("spike.rules")': ({"firebase/test/spike.rules"}, []),
            'const up = ".."; read(up, "docs", "PLAN.md")': (set(), ["a quoted .. segment"]),
            'path.resolve(process.cwd(), "..", "docs", "PLAN.md")': (set(), ["a quoted .. segment"]),
            'fs.readFileSync(`${__dirname}/../../docs/PLAN.md`, "utf8")': (set(), ["a ../ segment"]),
            'require("../../scripts/x.js")': (set(), ["a ../ segment"]),
        }
        for text, (want_reads, want_unexplained) in cases.items():
            reads, unexplained = firebase_literal_reads("firebase/test/x.ts", text)
            self.assertEqual((set(reads), [u.split(":")[0] for u in unexplained]), (want_reads, want_unexplained), text)

    def test_the_firebase_read_scan_is_linear_on_pathological_input(self):
        """CodeQL: no nested or overlapping quantifiers. Many repeated literals with spaces and no closing paren must finish at once."""
        import signal

        def too_slow(*_):
            raise AssertionError("firebase_literal_reads backtracks")

        old = signal.signal(signal.SIGALRM, too_slow)
        signal.alarm(10)
        try:
            for text in ("read(" + '"" ' * 40, "read(" + "'' ," * 40 + " x", "path.join(__dirname, " + '"a"  ' * 40, "read(" + '"a"' * 40 + ")"):
                firebase_literal_reads("firebase/test/x.ts", text)
            reads, unexplained = firebase_literal_reads("firebase/test/x.ts", 'read("..", "x", )')  # a trailing comma is still one literal call
            self.assertEqual((reads, unexplained), (["firebase/x"], []))
        finally:
            signal.alarm(0)
            signal.signal(signal.SIGALRM, old)

    def test_a_faulty_hook_scope_list_cannot_skip_the_hook_suite_for_its_own_change(self):
        """R1-03: the hook-tests answer comes from scripts/hooks/prepush_scope.py in the working tree; when that file (or ci_scope.py) is
        the change, hook-tests runs whatever the loaded list says (a broken or narrowed list, a module that does not load)."""
        for what, body in (("always skip", "def hook_tests_scope(paths):\n    return 'skip'\n"), ("does not load", "raise RuntimeError('x')\n")):
            top = Path(tempfile.mkdtemp(prefix="ci-scope-root-"))
            (top / "scripts" / "hooks").mkdir(parents=True)
            shutil.copy(SCRIPT, top / "scripts" / "ci_scope.py")
            (top / "scripts" / "hooks" / "prepush_scope.py").write_text(body, encoding="utf-8")
            spec = importlib.util.spec_from_file_location("ci_scope_copy", top / "scripts" / "ci_scope.py")
            copy = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(copy)
            for p in ("scripts/hooks/prepush_scope.py", "scripts/ci_scope.py", "scripts/verify.sh"):
                self.assertNotIn("hook-tests", copy.slow_steps_to_skip([p]), (what, p))
            if what == "always skip":  # the broken list is what the copy loads, so it is the file-name rule that runs the step
                self.assertIn("hook-tests", copy.slow_steps_to_skip(["docs/product/x.md"]), what)


def local_steps(cwd, **env):
    drop = ("GIT_DIR", "GITHUB_EVENT_NAME", "GITHUB_ACTIONS", "CI")
    r = subprocess.run(
        [sys.executable, "-I", str(SCRIPT), "local-steps"],
        cwd=cwd,
        capture_output=True,
        text=True,
        env={**{k: v for k, v in os.environ.items() if k not in drop}, **env},
    )
    return r.stdout.strip() if r.returncode == 0 else f"exit {r.returncode}: {r.stdout.strip()}"


ALL_SKIP = "skip hook-tests firebase-rules"


class LocalSteps(unittest.TestCase):
    """`local-steps` (verify.sh): `skip <names>` for the slow steps whose inputs did not change since the merge base, else `run`."""

    def test_unrelated_changes_skip_both_committed_staged_unstaged_or_untracked(self):
        _src, repo = local_repo()
        write(repo, "docs/committed.md")
        git(repo, "add", "-A")
        git(repo, "commit", "-q", "-m", "docs")
        self.assertEqual(local_steps(repo), ALL_SKIP)
        write(repo, "app/src/main/kotlin/Staged.kt")
        git(repo, "add", "-A")
        write(repo, "docs/committed.md", "changed\n")
        write(repo, "gradle/libs.versions.toml")
        self.assertEqual(local_steps(repo), ALL_SKIP)

    def test_each_input_runs_its_step_in_every_kind_of_change(self):
        """Every SLOW_CASES path committed; the first of each step's own inputs also staged, unstaged, untracked, deleted and renamed away."""
        firsts = {"firebase/firestore.rules", ".githooks/pre-push", "scripts/verify.sh"}
        for p, skippable in SLOW_CASES:
            for how in ("committed", "staged", "unstaged", "untracked", "deleted", "renamed-staged", "renamed-committed") if p in firsts else ("committed",):
                _src, repo = local_repo()
                write(repo, "docs/unrelated.md")
                if how in ("unstaged", "deleted") or how.startswith("renamed"):  # the file exists on the branch already
                    write(repo, p, "before\n")
                git(repo, "add", "-A")
                git(repo, "commit", "-q", "-m", "setup")
                git(repo, "update-ref", "refs/remotes/origin/main", "HEAD")  # the setup commit is on main, not a change
                if how == "deleted":
                    os.unlink(Path(repo, p))
                elif how.startswith("renamed"):  # to a path that skips: only the old path makes the step run (--no-renames)
                    git(repo, "mv", p, "docs/moved.txt")
                else:
                    write(repo, p, "after\n")
                if how in ("committed", "staged"):
                    git(repo, "add", "-A")
                if how in ("committed", "renamed-committed"):
                    git(repo, "commit", "-q", "-m", "change")
                self.assertEqual(local_steps(repo), "skip " + " ".join(skippable) if skippable else "run", (p, how))

    def test_a_change_merged_in_from_main_is_not_a_change_of_the_branch(self):
        src, repo = local_repo()
        write(src, "firebase/firestore.rules")
        git(src, "add", "-A")
        git(src, "commit", "-q", "-m", "main moves on")
        git(repo, "fetch", "-q", "origin")
        git(repo, "merge", "-q", "--no-ff", "-m", "update from main", "origin/main")
        write(repo, "docs/x.md")
        self.assertEqual(local_steps(repo), ALL_SKIP)

    def test_a_shallow_clone_whose_cut_is_below_the_merge_base_is_scoped(self):
        _src, repo = local_repo(shallow_depth=2)
        write(repo, "docs/x.md")
        self.assertEqual(local_steps(repo), ALL_SKIP)
        write(repo, "firebase/firestore.rules")
        self.assertEqual(local_steps(repo), "skip hook-tests")

    def test_an_incomplete_history_runs_every_step(self):
        """The history rules of local-scope (M1-166): no origin/main, no merge base, a merge base not fetched, a cut object missing."""
        cases = []
        _src, repo = local_repo()
        write(repo, "docs/x.md")
        git(repo, "update-ref", "-d", "refs/remotes/origin/main")
        cases.append(("no origin/main", repo))
        _src, repo = local_repo()
        git(repo, "checkout", "-q", "--orphan", "unrelated")
        write(repo, "docs/x.md")
        git(repo, "add", "-A")
        git(repo, "commit", "-q", "-m", "no common history")
        cases.append(("no merge base", repo))
        src, repo = local_repo(shallow_depth=1)
        git(src, "checkout", "-q", "main")
        git(src, "commit", "-q", "--allow-empty", "-m", "main moves on")
        git(src, "commit", "-q", "--allow-empty", "-m", "and again")
        git(repo, "fetch", "-q", "--depth", "1", "origin", "main")  # origin/main is cut off above HEAD: no merge base
        write(repo, "docs/x.md")
        cases.append(("shallow, merge base not fetched", repo))
        _src, repo = local_repo(shallow_depth=2)
        shallow = Path(repo, git_out(repo, "rev-parse", "--git-path", "shallow"))
        shallow.write_text(shallow.read_text(encoding="utf-8") + "1234567890123456789012345678901234567890\n", encoding="utf-8")
        write(repo, "docs/x.md")
        cases.append(("a cut whose object is missing", repo))
        for what, repo in cases:
            self.assertEqual(local_steps(repo), "run", what)

    def test_nothing_changed_not_a_repository_and_an_undecodable_path_run_every_step(self):
        _src, repo = local_repo()
        self.assertEqual(local_steps(repo), "run", "nothing changed")
        self.assertEqual(local_steps(tempfile.mkdtemp(prefix="ci-scope-nogit-")), "run", "not a repository")
        _src, repo = local_repo()
        fd = os.open(os.path.join(os.fsencode(repo), b"docs-\xff.md"), os.O_CREAT | os.O_WRONLY)
        os.close(fd)
        self.assertEqual(local_steps(repo), "run", "a path that is not UTF-8")

    def test_ci_runs_every_step(self):
        """CI (a push to main, a pull request) never skips: GITHUB_ACTIONS or CI set means run, whatever changed."""
        _src, repo = local_repo()
        write(repo, "docs/x.md")
        self.assertEqual(local_steps(repo), ALL_SKIP)
        for env in (
            {"GITHUB_ACTIONS": "true"},
            {"GITHUB_ACTIONS": "true", "GITHUB_EVENT_NAME": "push"},
            {"GITHUB_ACTIONS": "true", "GITHUB_EVENT_NAME": "pull_request"},
            {"CI": "true"},
        ):
            self.assertEqual(local_steps(repo, **env), "run", env)

    def test_unknown_arguments_fail(self):
        _src, repo = local_repo()
        self.assertNotEqual(run_cli(repo, "local-steps", "extra", event=None)[0], 0)


# verify.sh's real step() function and slow-scope block, run with a stub python3 that prints what ci_scope.py would.
SLOW_STUB = """set -u
LOG_DIR=$(mktemp -d)
SKIPPED=0
fail=0
slow_skip=" "
verify_run() { "$@"; }  # verify.sh runs an external command in the background under `wait` (#489)
%s
%s
for name in hook-tests firebase-rules guards; do step "$name" true; done
echo "SKIPPED $SKIPPED"
"""
SLOW_STEP_LINES = (
    "step_launch hook-tests python3 -I scripts/hooks/run_hook_tests.py --jobs 4",
    "step_launch firebase-rules bash -c 'cd firebase && npm test --silent'",
)
SLOW_SKIP_LINE = "skip  %s (nothing they read changed since the merge base with origin/main; scripts/ci_scope.py)"


def slow_parts(verify):
    """verify.sh's step runner (the block between its `step-runner:` comments, M1-167) and its top-level block from `slow_scope=` through the
    `fi` that prints the skip line, or None."""
    fn = re.search(r"(?ms)^# step-runner:begin\n.*?^# step-runner:end$", verify)
    block = re.search(r"(?ms)^slow_scope=\n.*?^fi$", verify)
    return (fn.group(0), block.group(0)) if fn and block else None


def run_slow_parts(parts, stdout, code=0):
    bin_dir = tempfile.mkdtemp(prefix="ci-scope-bin-")
    fake = Path(bin_dir, "python3")
    fake.write_text(f"#!/bin/sh\nprintf '%s\\n' '{stdout}'\nexit {code}\n", encoding="utf-8")
    fake.chmod(0o755)
    env = {**os.environ, "PATH": bin_dir + os.pathsep + os.environ["PATH"]}
    out = subprocess.run(["bash", "-c", SLOW_STUB % parts], env=env, capture_output=True, text=True).stdout.splitlines()
    return [re.sub(r"^ok    (\S+)\s+\d+s$", r"RAN \1", ln) for ln in out]


def verify_slow_problems(verify):
    """What is wrong with how verify.sh scopes the slow steps (empty when right)."""
    parts = slow_parts(verify)
    if parts is None:
        return ["verify.sh has no step runner block or no top-level `slow_scope=` block ending in `fi`"]
    problems = []
    lines = verify.splitlines()
    for line in SLOW_STEP_LINES:  # the steps keep their own lines, once each (firebase-rules in the SKIP_FIREBASE else branch)
        if len([ln for ln in lines if ln.strip() == line]) != 1:
            problems.append(f"`{line}` is not run exactly once")
    want = 'slow_scope=\nverify_run python3 -I scripts/ci_scope.py local-steps >"$LOG_DIR/ci-steps.out" 2>/dev/null && read -r slow_scope '
    if not parts[1].startswith(want):
        problems.append("the block does not read the output of `ci_scope.py local-steps`")
    if "$(" in parts[1] or "`" in parts[1]:  # no command substitution once the signal traps are set (R2-01)
        problems.append("the block runs a command substitution")
    run_all = ["RAN hook-tests", "RAN firebase-rules", "RAN guards", "SKIPPED 0"]
    for stdout, code in (
        ("run", 0),
        ("", 0),
        ("skip", 0),
        ("skip ", 0),
        ("Skip hook-tests", 0),
        ("skip hook-tests", 1),
        ("run hook-tests", 0),
        ("skip-hook-tests", 0),
        ("skiphook-tests", 0),
        ("skip hook-testsx", 0),
        ("skip guards", 0),
        ("skip unknown-step", 0),
        ("", 1),
        ("skip " + " ".join(SLOW), 2),
    ):
        if run_slow_parts(parts, stdout, code) != run_all:
            problems.append(f"does not run every step for scope output {stdout!r}, exit {code}")
    for skipped in (SLOW, ("hook-tests",), ("firebase-rules",), ("firebase-rules", "hook-tests")):
        want = [SLOW_SKIP_LINE % ", ".join(s for s in SLOW if s in skipped)] + [f"RAN {s}" for s in (*SLOW, "guards") if s not in skipped] + ["SKIPPED 1"]
        if run_slow_parts(parts, "skip " + " ".join(skipped)) != want:
            problems.append(f"does not skip exactly {skipped}")
    return problems


class VerifySlowWiring(unittest.TestCase):
    def verify(self):
        return (ROOT / "scripts" / "verify.sh").read_text(encoding="utf-8")

    def test_real_verify_sh_has_no_problems(self):
        self.assertEqual(verify_slow_problems(self.verify()), [])

    def test_mutations_are_flagged(self):
        verify = self.verify()
        cases = [
            ("2>/dev/null && read -r slow_scope", "2>/dev/null; read -r slow_scope"),
            ('  case "$slow_skip" in *" $name "*) return 0 ;; esac', ""),
            (SLOW_STEP_LINES[0], "# " + SLOW_STEP_LINES[0]),
            (SLOW_STEP_LINES[1], SLOW_STEP_LINES[1] + " || true"),
            (SLOW_STEP_LINES[1], SLOW_STEP_LINES[0]),
            ('  "skip "*)', '  "skip"*)'),
            ('slow_skip="$slow_skip$slow_name "', 'slow_skip="$slow_skip"'),
            ("hook-tests firebase-rules; do", "hook-tests firebase-rules guards; do"),
            ("; SKIPPED=1\nfi", "\nfi"),
            ('[ -n "$slow_names" ]', '[ -z "$slow_names" ]'),
        ]
        for old, new in cases:
            self.assertIn(old, verify, old)
            self.assertNotEqual(verify_slow_problems(verify.replace(old, new, 1)), [], (old, new))
        self.assertNotEqual(verify_slow_problems(verify.replace("ci_scope.py local-steps >", "ci_scope.py local-scope >", 1)), [])

    def test_ci_runs_the_steps_itself_and_never_the_scoped_script(self):
        ci = ci_text() + (ROOT / ".github/workflows/guards.yml").read_text(encoding="utf-8")
        for cmd in ("python3 -I scripts/hooks/run_hook_tests.py --jobs 8", "npm test --silent"):
            self.assertIn(cmd, ci)
        self.assertNotIn("verify.sh", "".join(ln for ln in ci.splitlines() if "run:" in ln))
        self.assertNotIn("local-steps", ci)


class WarmDaemonWiring(unittest.TestCase):
    """M1-213.1 (check-speed item 1): the gate self-tests, the PIT fixture tests and testLicenseeGate run every Gradle build on one warm
    daemon (about 1.4 s a build against 11 to 22 s cold). A script that passes --no-daemon, builds without the DAEMON arguments or has
    the daemon flag only in a comment, would silently bring the cold builds back."""

    DAEMON_DEF = 'DAEMON = ("--daemon", "-Dorg.gradle.daemon.idletimeout=60000")'
    SCRIPTS = (*ci_scope.SELFTESTS, "scripts/test_pit_task.py")
    KTS_FLAGS = ('"--daemon"', '"-Dorg.gradle.daemon.idletimeout=60000"')

    @staticmethod
    def python_code(text):
        """The text without its comments (tokenize, so a # inside a string stays)."""
        lines = text.splitlines(keepends=True)
        for tok in reversed([t for t in tokenize.generate_tokens(io.StringIO(text).readline) if t.type == tokenize.COMMENT]):
            row, col = tok.start
            lines[row - 1] = lines[row - 1][:col] + lines[row - 1][col + len(tok.string) :]
        return "".join(lines)

    @classmethod
    def python_problems(cls, text):
        code = cls.python_code(text)
        problems = []
        if "--no-daemon" in code:
            problems.append("passes --no-daemon")
        if cls.DAEMON_DEF not in code.splitlines():
            problems.append("does not define DAEMON")
        gradle_lines = [ln for ln in code.splitlines() if "gradlew" in ln]
        if not gradle_lines:
            problems.append("does not run gradlew")
        problems += [f"runs gradlew without *DAEMON: {ln.strip()}" for ln in gradle_lines if "*DAEMON" not in ln]
        return problems

    @classmethod
    def licensee_problems(cls, build):
        m = re.search(r"(?ms)^val testLicenseeGate =\n.*?^    }$", build)
        body = re.sub(r"(?m)(^|\s)//.*$", "", re.sub(r"(?s)/\*.*?\*/", "", m.group(0) if m else ""))
        problems = [] if m else ["no testLicenseeGate"]
        if "--no-daemon" in body:
            problems.append("passes --no-daemon")
        problems += [f"nested build lacks {flag}" for flag in cls.KTS_FLAGS if not re.search(rf"(?m)^\s+{re.escape(flag)},$", body)]
        return problems

    def test_the_real_scripts_use_the_warm_daemon(self):
        for script in self.SCRIPTS:
            self.assertEqual(self.python_problems((ROOT / script).read_text(encoding="utf-8")), [], script)

    def test_the_real_licensee_gate_uses_the_warm_daemon(self):
        self.assertEqual(self.licensee_problems((ROOT / "build.gradle.kts").read_text(encoding="utf-8")), [])

    def test_the_list_covers_the_six_gate_scripts_the_release_gate_and_the_pit_tests(self):
        self.assertEqual(len(set(self.SCRIPTS)), 8)
        for script in ("scripts/test_pit_task.py", "scripts/test_spotless_gate.py", "scripts/test_release_build_gate.py"):
            self.assertIn(script, self.SCRIPTS)

    GOOD = "import os\n" + DAEMON_DEF + '\ndef gradle(*args):\n    cmd = [os.path.join(ROOT, "gradlew"), "-q", "--console=plain", *DAEMON, *args]\n'

    def test_a_fixture_script_that_is_right_passes(self):
        self.assertEqual(self.python_problems(self.GOOD), [])

    def test_no_daemon_is_flagged(self):
        bad = self.GOOD.replace("*DAEMON,", '"--no-daemon",')
        self.assertIn("passes --no-daemon", self.python_problems(bad))
        self.assertTrue(any("without *DAEMON" in p for p in self.python_problems(bad)), self.python_problems(bad))
        both = self.GOOD.replace("*DAEMON,", '*DAEMON, "--no-daemon",')
        self.assertIn("passes --no-daemon", self.python_problems(both))

    def test_a_build_without_the_daemon_arguments_is_flagged(self):
        bad = self.GOOD.replace(" *DAEMON,", "")
        self.assertTrue(any("without *DAEMON" in p for p in self.python_problems(bad)), self.python_problems(bad))

    def test_a_daemon_flag_only_in_a_comment_is_flagged(self):
        bad = self.GOOD.replace(" *DAEMON,", "") + "    # *DAEMON would go here\n"
        self.assertTrue(any("without *DAEMON" in p for p in self.python_problems(bad)), self.python_problems(bad))
        commented_def = self.GOOD.replace(self.DAEMON_DEF, "# " + self.DAEMON_DEF)
        self.assertIn("does not define DAEMON", self.python_problems(commented_def))
        trailing = self.GOOD.replace(" *DAEMON,", "").replace("*args]\n", "*args]  # *DAEMON\n")
        self.assertTrue(any("without *DAEMON" in p for p in self.python_problems(trailing)), self.python_problems(trailing))

    def test_a_changed_daemon_definition_or_no_gradle_call_is_flagged(self):
        self.assertIn("does not define DAEMON", self.python_problems(self.GOOD.replace("idletimeout=60000", "idletimeout=1")))
        self.assertIn("does not run gradlew", self.python_problems(self.DAEMON_DEF + "\n"))

    def test_licensee_gate_mutations_are_flagged(self):
        build = (ROOT / "build.gradle.kts").read_text(encoding="utf-8")
        flags = '                        "--daemon",\n                        "-Dorg.gradle.daemon.idletimeout=60000",\n'
        self.assertIn(flags, build)
        cases = [
            '                        "--no-daemon",\n',
            flags + '                        "--no-daemon",\n',
            '                        "-Dorg.gradle.daemon.idletimeout=60000",\n',
            '                        "--daemon",\n',
            '                        // "--daemon",\n                        // "-Dorg.gradle.daemon.idletimeout=60000",\n',
            "                        /*\n" + flags + "                        */\n",
            '                        /* "--daemon", */\n                        "-Dorg.gradle.daemon.idletimeout=60000",\n',
        ]
        for new in cases:
            self.assertNotEqual(self.licensee_problems(build.replace(flags, new, 1)), [], new)
        self.assertIn("no testLicenseeGate", self.licensee_problems("val x = 1\n"))


# M2-121 (review T-04 on #1207): the `ui` job skips its emulator only when every changed path is on a short list of safe places.
EMULATOR_SAFE = (
    "docs/PLAN.md",
    "docs/tasks.toml",
    "docs/tasks-done/M1.toml",
    "handoff/x.md",
    "agents/prompts/reviewer.md",
    "scripts/tasks.py",
    "scripts/verify.sh",
    "scripts/hooks/pretooluse_guard.py",
    ".claude/settings.json",
    ".githooks/pre-push",
    "README.md",
    "CLAUDE.md",
    "REVIEW.md",
)
# M2-207.3: the settings of the Python linters, at the root. The python-lint job reads them, and it has no skip.
LINT_CONFIGS = ("mypy.ini", "ruff.toml")


# trace: M2-121
class EmulatorScope(unittest.TestCase):
    def test_docs_scripts_and_prompts_skip_the_emulator(self):
        for p in EMULATOR_SAFE:
            self.assertEqual(ci_scope.emulator_scope([p]), "skip", p)
        self.assertEqual(ci_scope.emulator_scope(list(EMULATOR_SAFE)), "skip")

    def test_app_core_gradle_firebase_and_workflow_paths_run_it(self):
        for p in (
            "app/src/main/kotlin/A.kt",
            "app/src/androidTest/kotlin/A.kt",
            "app/src/test/kotlin/A.kt",
            "app/build.gradle.kts",
            "app/src/main/res/values-da/strings.xml",
            "core/domain/src/main/kotlin/A.kt",
            "core/data/src/androidTest/kotlin/A.kt",
            "core/testing-android/src/main/kotlin/A.kt",
            "processdeath/src/main/kotlin/A.kt",
            "build-logic/src/main/kotlin/A.kt",
            "gradle/libs.versions.toml",
            "gradle/verification-metadata.xml",
            "gradlew",
            "gradlew.bat",
            "settings.gradle.kts",
            "build.gradle.kts",
            "gradle.properties",
            "config/detekt/detekt.yml",
            "config/licensee/policy.gradle",
            "design/tokens.json",
            "firebase/firestore.rules",
            "firebase/firebase.json",
            "firebase/package-lock.json",
            "firebase/test/rules.test.ts",
            ".github/workflows/ci.yml",
            ".github/workflows/startup.yml",
            ".github/dependabot.yml",
        ):
            self.assertEqual(ci_scope.emulator_scope([p]), "run", p)

    def test_the_mistake_of_1004_a_module_source_is_not_unrelated(self):
        # #1004: the selftests scope skips every module `src` change, although one gate test reads app/src/main. The emulator list has no
        # such rule: module sources are what the emulator tests run.
        for p in ("app/src/main/kotlin/A.kt", "core/domain/src/main/kotlin/A.kt", "core/data/src/main/kotlin/A.kt"):
            self.assertEqual(ci_scope.gradle_selftests([p]), "skip", p)  # the rule that must not be reused
            self.assertEqual(ci_scope.emulator_scope([p]), "run", p)

    def test_a_script_the_job_or_the_build_reads_runs_it(self):
        for p in (
            "scripts/ci_scope.py",
            "scripts/requirements-ci.txt",
            "scripts/failing_tests.py",
            "scripts/check_java_api_level.py",
            "scripts/check_test_results.py",
            "scripts/emulator_retries.py",
            "scripts/new.gradle.kts",
            "scripts/x.gradle",
            "docs/x.properties",
        ):
            self.assertEqual(ci_scope.emulator_scope([p]), "run", p)

    def test_unknown_and_odd_paths_run_it(self):
        for p in (
            "new-folder/x",
            "new-folder/docs/x.md",
            "newmodule/src/main/A.kt",
            "site/index.html",
            "metrics/x.csv",
            "Makefile",
            ".gitignore",
            "docs",
            "docsx/a.md",
            "Docs/a.md",
            "docs/../app/A.kt",
            "docs/./a.md",
            "/docs/a.md",
            "",
        ):
            self.assertEqual(ci_scope.emulator_scope([p]), "run", repr(p))

    def test_an_empty_or_unknown_list_and_one_other_path_among_safe_ones_run_it(self):
        self.assertEqual(ci_scope.emulator_scope([]), "run")
        self.assertEqual(ci_scope.emulator_scope(None), "run")
        for p in ("app/src/main/kotlin/A.kt", "new-folder/x", "scripts/ci_scope.py"):
            self.assertEqual(ci_scope.emulator_scope(["docs/a.md", p, "handoff/b.md"]), "run", p)


# trace: M2-207.3
class LintConfigScope(unittest.TestCase):
    """A change of the Python linters' settings reaches no emulator test and no mutation test; the documents rule stays narrower."""

    def test_the_root_lint_configs_skip_the_emulator_and_pit(self):
        paths = list(LINT_CONFIGS) + ["docs/a.md", "scripts/tasks.py"]  # the shape of #1450
        for decide in (ci_scope.emulator_scope, ci_scope.pit_scope):
            for p in LINT_CONFIGS:
                self.assertEqual(decide([p]), "skip", (decide.__name__, p))
            self.assertEqual(decide(paths), "skip", decide.__name__)

    def test_one_other_path_beside_them_runs(self):
        for decide, other in ((ci_scope.emulator_scope, "app/src/main/kotlin/A.kt"), (ci_scope.pit_scope, "core/domain/src/main/kotlin/A.kt")):
            for p in (other, "new-folder/x", "scripts/ci_scope.py"):
                self.assertEqual(decide([*LINT_CONFIGS, p]), "run", (decide.__name__, p))

    def test_only_those_two_names_at_the_root(self):
        for p in (
            "pyproject.toml",
            "setup.cfg",
            "tox.ini",
            ".editorconfig",
            ".ruff.toml",
            ".mypy.ini",
            "Mypy.ini",
            "mypy.ini.bak",
            "ruff.toml.orig",
            "new-folder/mypy.ini",
            "newmodule/ruff.toml",
            "mypy.ini/x",
            "./ruff.toml",
            "/mypy.ini",
        ):
            self.assertEqual(ci_scope.emulator_scope([p]), "run", p)
            self.assertEqual(ci_scope.pit_scope([p]), "run", p)
        self.assertEqual(ci_scope.emulator_scope(["core/domain/ruff.toml"]), "run")
        self.assertEqual(ci_scope.pit_scope(["core/domain/ruff.toml"]), "run")

    def test_screenshots_and_release_smoke_still_run(self):
        for p in LINT_CONFIGS:
            self.assertEqual(ci_scope.documents_scope([p]), "run", p)
            self.assertEqual(ci_scope.documents_scope(["docs/a.md", p]), "run", p)

    def test_the_ci_commands_say_skip_and_a_rename_away_runs(self):
        for command in ("emulator", "pit"):
            for p in LINT_CONFIGS:
                with self.subTest(command=command, path=p):
                    self.assertEqual(run_scope(merge_repo(p), command)[1], f"{command}=skip\n")
                    self.assertEqual(run_scope(rename_merge_repo(p, "moved.toml"), command)[1], f"{command}=run\n")

    def test_a_build_or_a_job_that_names_one_is_seen_by_the_input_scans(self):
        for p in LINT_CONFIGS:
            with self.subTest(p):
                self.assertEqual(places_in(f'file("$rootDir/{p}")'), {p})
                self.assertEqual(places_in_job({"steps": [{"run": f"mypy --config-file {p} x"}]}), {p})
                self.assertEqual(places_in(f'file("../../{p}")', PIT_NAMED), {p})
        self.assertEqual(places_in('file("my-ruff.toml") + "mypy.ini-old"'), set())


# trace: M2-207.4
class LintConfigGradleScope(unittest.TestCase):
    """A change of the Python linters' settings reaches no Gradle gate self-test and not testLicenseeGate."""

    def test_the_root_lint_configs_skip_the_gradle_gates(self):
        for p in LINT_CONFIGS:
            self.assertEqual(ci_scope.gradle_selftests([p]), "skip", p)
        self.assertEqual(ci_scope.gradle_selftests([*LINT_CONFIGS, "docs/tasks.toml", "scripts/tasks.py"]), "skip")  # the shape of #1450

    def test_one_gate_input_or_unknown_path_beside_them_runs(self):
        for other in ("gradle/libs.versions.toml", "build.gradle.kts", "config/detekt/detekt.yml", "scripts/ci_scope.py", "new-folder/x"):
            self.assertEqual(ci_scope.gradle_selftests([*LINT_CONFIGS, other]), "run", other)

    def test_only_those_two_names_at_the_root(self):
        for p in (
            "pyproject.toml",
            "setup.cfg",
            "tox.ini",
            ".editorconfig.bak",
            ".ruff.toml",
            ".mypy.ini",
            "Mypy.ini",
            "mypy.ini.bak",
            "ruff.toml.orig",
            "new-folder/mypy.ini",
            "core/domain/ruff.toml",
            "mypy.ini/x",
            "./ruff.toml",
            "/mypy.ini",
        ):
            self.assertEqual(ci_scope.gradle_selftests([p]), "run", p)

    def test_the_ci_commands_skip_and_a_rename_away_does_not(self):
        for p in LINT_CONFIGS:
            with self.subTest(p):
                rc, out, ran = Selftests.run_case(self, p, "ok")
                self.assertEqual((rc, ran), (0, []), out)
                self.assertEqual(run_cli(merge_repo(p), "gradle-exclude"), (0, "-x testLicenseeGate"))
                self.assertEqual(run_cli(rename_merge_repo(p, "moved.toml"), "gradle-exclude"), (0, ""))

    def test_local_scope_skips_them_and_runs_beside_a_gate_input(self):
        for p in LINT_CONFIGS:
            with self.subTest(p):
                _src, repo = local_repo()
                write(repo, p)
                self.assertEqual(local_scope(repo), "skip")
                write(repo, "gradle.properties")
                self.assertEqual(local_scope(repo), "run")

    def gate_inputs(self):
        """The tracked files that run the gates by the rule itself; the workflows are read job by job."""
        tracked = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.split("\0")
        return [
            p
            for p in tracked
            if p
            and p != "scripts/ci_scope.py"
            and not p.startswith(".github/")
            and (p in ci_scope.RUN_FILES or p.endswith(ci_scope.RUN_SUFFIXES) or p.startswith(ci_scope.RUN_PREFIXES))
        ]

    def lint_config_reads(self, jobs):
        """(file or job, name) for every lint config named by a gate input, a CI step that runs a gate or a script one of those names."""

        def places(path, text):
            return places_in(text) if path.endswith((".kts", ".gradle", ".kt", ".java", ".py")) else places_in_plain(text)

        gradle_steps = [s for s in jobs["static"]["steps"] if "gradlew" in str(s.get("run", ""))]
        self.assertTrue(gradle_steps)
        named = {(p, m) for p in self.gate_inputs() for m in places(p, (ROOT / p).read_bytes().decode(errors="replace"))}
        named |= {("selftests", m) for m in places_in_job(jobs["selftests"])}
        named |= {("static", m) for m in places_in_job({"steps": gradle_steps})}
        # One level, not scripts_run: a comment names a script whose tests name others. ci_scope.py names the two files to decide this.
        for p in {m for _, m in named if m.startswith("scripts/")} - {"scripts/ci_scope.py"}:
            text = read_script(p)
            if text is not None:
                named |= {(p, m) for m in places(p, text)}
        return {(p, m) for p, m in named if m in LINT_CONFIGS}

    def test_no_gate_input_and_no_gate_step_names_them(self):
        inputs = self.gate_inputs()
        for p in (
            "build.gradle.kts",
            "app/build.gradle.kts",
            "build-logic/src/main/kotlin/ModuleChecks.kt",
            "config/detekt/detekt.yml",
            "gradle/libs.versions.toml",
            *ci_scope.SELFTESTS,
        ):
            self.assertIn(p, inputs)
        self.assertEqual(self.lint_config_reads(yaml_load.safe_load(ci_text())["jobs"]), set())

    def test_a_gate_step_that_names_one_is_seen(self):
        for job, run, name in (("selftests", "mypy --config-file mypy.ini x", "mypy.ini"), ("static", "./gradlew -PlintSettings=ruff.toml check", "ruff.toml")):
            with self.subTest(job):
                jobs = yaml_load.safe_load(ci_text())["jobs"]
                jobs[job]["steps"].append({"run": run})
                self.assertEqual(self.lint_config_reads(jobs), {(job, name)})

    def test_a_gate_input_that_names_one_is_seen(self):
        inputs = ["scripts/lint_python.sh", "scripts/test_lint_python.py"]  # one read as plain text, one as code; both name both
        with mock.patch.object(self, "gate_inputs", return_value=inputs):
            reads = self.lint_config_reads(yaml_load.safe_load(ci_text())["jobs"])
        self.assertEqual(reads, {(p, name) for p in inputs for name in LINT_CONFIGS})

    def test_a_script_that_a_gate_step_names_is_read(self):
        jobs = yaml_load.safe_load(ci_text())["jobs"]
        jobs["selftests"]["steps"].append({"run": "scripts/lint_python.sh"})
        self.assertIn(("scripts/lint_python.sh", "mypy.ini"), self.lint_config_reads(jobs))


def empty_merge_repo():
    """A pull_request checkout whose merge changes no file."""
    d = merge_repo("docs/x.md")
    for args in (
        ("checkout", "-q", "-b", "pr2"),
        ("commit", "-q", "--allow-empty", "-m", "nothing"),
        ("checkout", "-q", "main"),
        ("merge", "-q", "--no-ff", "-m", "merge", "pr2"),
    ):
        git(d, *args)
    return d


def run_emulator(cwd, event="pull_request"):
    """(exit code, stdout, job summary) of `ci_scope.py emulator`; the summary goes to a file of its own, never to CI's."""
    with tempfile.TemporaryDirectory() as tmp:
        summary = Path(tmp, "summary.md")
        env = {k: v for k, v in os.environ.items() if k not in ("GIT_DIR", "GITHUB_EVENT_NAME")}
        env["GITHUB_STEP_SUMMARY"] = str(summary)
        if event is not None:
            env["GITHUB_EVENT_NAME"] = event
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), "emulator"], cwd=cwd, env=env, capture_output=True, text=True)
        return r.returncode, r.stdout, summary.read_text(encoding="utf-8") if summary.exists() else ""


# trace: M2-121
class EmulatorCommand(unittest.TestCase):
    """`emulator` prints the step output `emulator=skip|run` and, for a skip only, says so in the job summary."""

    def test_a_safe_pr_skips_and_the_summary_says_why(self):
        rc, out, summary = run_emulator(merge_repo("docs/x.md"))
        self.assertEqual((rc, out), (0, "emulator=skip\n"))
        for text in ("Emulator tests skipped", "docs/", "scripts/ci_scope.py", "1 changed path"):
            self.assertIn(text, summary)

    def test_everything_else_runs_the_emulator_and_writes_no_summary(self):
        single = tempfile.mkdtemp(prefix="ci-scope-")  # HEAD is not a merge commit
        git(single, "init", "-q", "-b", "main")
        git(single, "commit", "-q", "--allow-empty", "-m", "only")
        unreadable = merge_repo("docs/x.md")  # git diff cannot read the trees
        shutil.rmtree(Path(unreadable, ".git", "objects"))
        Path(unreadable, ".git", "objects").mkdir()
        not_utf8 = merge_repo(os.fsdecode(b"docs/\xff.md"))
        cases = [  # (what, repo, event)
            ("app PR", merge_repo("app/src/main/kotlin/A.kt"), "pull_request"),
            ("new unknown folder", merge_repo("new-folder/x.md"), "pull_request"),
            ("rename out of a safe folder", rename_merge_repo("docs/x.md", "moved.md"), "pull_request"),
            ("rename into a safe place", rename_merge_repo("Main.kt", "README.md"), "pull_request"),
            ("no changed file", empty_merge_repo(), "pull_request"),
            ("a file name that is not UTF-8", not_utf8, "pull_request"),
            ("unreadable objects", unreadable, "pull_request"),
            ("push to main", merge_repo("docs/x.md"), "push"),
            ("no event", merge_repo("docs/x.md"), None),
            ("not a merge commit", single, "pull_request"),
            ("not a repository", tempfile.mkdtemp(prefix="ci-scope-nogit-"), "pull_request"),
        ]
        for what, repo, event in cases:
            with self.subTest(what):
                self.assertEqual(run_emulator(repo, event), (0, "emulator=run\n", ""))


# A place of the safe list as it can be written in a path; the look-arounds keep "descriptions" and Kotlin's `$docs` out.
PLACE = r"(?:(?:docs|handoff|agents|scripts|\.claude|\.githooks)(?:/[\w./-]*)?|README\.md|CLAUDE\.md|REVIEW\.md|mypy\.ini|ruff\.toml)"
# Mentions in a message, not a read: (file, place).
IN_A_MESSAGE = {("build-logic/src/main/kotlin/DependencyFloorsPlugin.kt", "docs/SECURITY.md")}


# Kotlin and Groovy string literals.
LITERAL = re.compile(r""" "(?:[^"\\\n]|\\.)*" | '(?:[^'\\\n]|\\.)*' """, re.VERBOSE)
# A place anywhere in a string, also after a path prefix such as `../` or `$GITHUB_WORKSPACE/`.
NAMED = re.compile(rf"(?<![\w.$-])({PLACE})(?![\w-])")


def places_in(source, named=NAMED):
    """The safe-list places named anywhere inside a string literal of a build or emulator test source; comment lines do not count."""
    code = "\n".join(line for line in source.splitlines() if not line.lstrip().startswith(("//", "*", "/*")))
    return {m for literal in LITERAL.findall(code) for m in named.findall(literal[1:-1])}


def places_in_values(node, named=NAMED):
    """The safe-list places named in any value of a parsed YAML node (not a dump of it, which escapes line breaks)."""
    if isinstance(node, str):
        return {m.rstrip(".") for m in named.findall(node)}
    values = node.values() if isinstance(node, dict) else node if isinstance(node, list) else ()
    return {m for value in values for m in places_in_values(value, named)}


def places_in_job(job, named=NAMED):
    """The places a parsed job names; the names of the job and its steps are prose."""
    unnamed = [{k: v for k, v in node.items() if k not in ("name", "steps")} for node in (job, *job.get("steps", []))]
    return places_in_values(unnamed, named)


# trace: M2-121
class EmulatorInputs(unittest.TestCase):
    """The exceptions to the safe places are exactly the files there that the jobs `ui-part` and `ui` or the build name (the lesson of #1004)."""

    def build_files(self):
        tracked = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.split("\0")
        sources = re.compile(r"\.gradle(\.kts)?$|^build-logic/src/|/src/androidTest/|^processdeath/src/|^core/testing-android/src/")
        return [p for p in tracked if p and sources.search(p) and p.endswith((".kts", ".gradle", ".kt", ".java"))]

    def named(self):
        found = {m for p in self.build_files() for m in places_in((ROOT / p).read_text(encoding="utf-8")) if (p, m) not in IN_A_MESSAGE}
        jobs = yaml_load.safe_load(ci_text())["jobs"]
        return found | places_in_job(jobs["ui-part"]) | places_in_job(jobs["ui"])  # M2-260: `ui` checks the coverage floor

    def test_the_scan_reads_the_build_and_the_emulator_tests(self):
        files = self.build_files()
        for p in ("settings.gradle.kts", "app/build.gradle.kts", "build-logic/src/main/kotlin/ModuleChecks.kt"):
            self.assertIn(p, files)
        self.assertTrue([p for p in files if "/src/androidTest/" in p])

    def test_every_spelling_of_a_path_is_seen(self):
        for source, place in (
            ('file("scripts/a.py")', "scripts/a.py"),
            ("apply from: file('scripts/a.gradle')", "scripts/a.gradle"),
            ('file("$rootDir/scripts/a.py")', "scripts/a.py"),
            ('file("./docs/x.json")', "docs/x.json"),
            ('file("../../docs/x.json")', "docs/x.json"),
            ('commandLine("python3 scripts/a.py")', "scripts/a.py"),
            ('dir("docs")', "docs"),
            ('"--file=README.md"', "README.md"),
        ):
            with self.subTest(source):
                self.assertEqual(places_in(source), {place})

    def test_comments_and_look_alikes_are_not_paths(self):
        for source in (
            "// see scripts/a.py",
            ' * reads "docs/x.json"',
            'val url = "$docs/projects/x"',
            'named("descriptions")',
            'file("myscripts/a.py")',
            "val scripts = 1",
        ):
            with self.subTest(source):
                self.assertEqual(places_in(source), set())

    def test_every_spelling_of_a_path_in_the_ui_job_is_seen(self):
        for step, place in (
            ({"run": "../scripts/a.py"}, "scripts/a.py"),
            ({"run": "./scripts/a.py"}, "scripts/a.py"),
            ({"run": "python3 $GITHUB_WORKSPACE/scripts/a.py"}, "scripts/a.py"),
            ({"run": "python3 ${{ github.workspace }}/scripts/a.py"}, "scripts/a.py"),
            ({"with": {"script": "cd firebase && ../scripts/a.sh"}}, "scripts/a.sh"),
            ({"run": "echo \u00e9\nscripts/a.py"}, "scripts/a.py"),  # a dump escapes the line break to `\n`
            ({"working-directory": "scripts", "run": "./a.sh"}, "scripts"),
            ({"env": {"F": "docs/x.json"}}, "docs/x.json"),
            ({"run": "cat README.md."}, "README.md"),
            ({"with": {"name": "docs/x.json"}}, "docs/x.json"),
            ({"env": {"name": "scripts/a.py"}}, "scripts/a.py"),
        ):
            with self.subTest(step):
                self.assertEqual(places_in_job({"steps": [step]}), {place})
        self.assertEqual(places_in_job({"env": {"F": "scripts/a.py"}, "steps": []}), {"scripts/a.py"})  # outside the steps too

    def test_step_names_and_look_alikes_in_the_ui_job_are_not_paths(self):
        job = {"name": "ui scripts", "steps": [{"name": "the gate scripts", "run": "npm ci --ignore-scripts && echo $docs myscripts/a descriptions"}]}
        self.assertEqual(places_in_job(job), set())

    def test_every_named_file_runs_the_emulator_and_no_exception_is_stale(self):
        self.assertEqual(self.named(), set(ci_scope.EMULATOR_READS))
        for p in ci_scope.EMULATOR_READS:  # exact paths only: a build that names a folder needs a prefix rule in emulator_scope first
            self.assertTrue((ROOT / p).is_file(), p)


# M2-278 (owner decision 7996694984, proposal 13): `screenshots` and `release-smoke` skip their work only for a PR that changes documents.
DOCUMENTS = (
    "docs/PLAN.md",
    "docs/tasks.toml",
    "docs/tasks-done/M1.toml",
    "docs/adr/x.md",
    "docs/metrics/coverage.csv",
    "handoff/x.md",
    "agents/prompts/reviewer.md",
    "README.md",
    "CLAUDE.md",
    "REVIEW.md",
)
DOCUMENTS_JOBS = ("release-smoke", "screenshots")
DOCUMENTS_IF = "steps.scope.outputs.documents != 'skip'"
DOCUMENTS_STEP = {"name": "does this change need this job? (M2-278)", "id": "scope", "run": 'python3 -I scripts/ci_scope.py documents >> "$GITHUB_OUTPUT"'}


def is_document(place):
    return place in ci_scope.DOCUMENT_FILES or (place.rstrip("/") + "/").startswith(ci_scope.DOCUMENT_PREFIXES)


def single_commit_repo():
    """A checkout whose HEAD is not a merge commit."""
    d = tempfile.mkdtemp(prefix="ci-scope-")
    git(d, "init", "-q", "-b", "main")
    git(d, "commit", "-q", "--allow-empty", "-m", "only")
    return d


def run_documents(cwd, event="pull_request"):
    """(exit code, stdout, job summary) of `ci_scope.py documents`."""
    with tempfile.TemporaryDirectory() as tmp:
        summary = Path(tmp, "summary.md")
        env = {k: v for k, v in os.environ.items() if k not in ("GIT_DIR", "GITHUB_EVENT_NAME")}
        env["GITHUB_STEP_SUMMARY"] = str(summary)
        if event is not None:
            env["GITHUB_EVENT_NAME"] = event
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), "documents"], cwd=cwd, env=env, capture_output=True, text=True)
        return r.returncode, r.stdout, summary.read_text(encoding="utf-8") if summary.exists() else ""


# trace: M2-278
class DocumentsScope(unittest.TestCase):
    def test_documents_skip(self):
        for p in DOCUMENTS:
            self.assertEqual(ci_scope.documents_scope([p]), "skip", p)
        self.assertEqual(ci_scope.documents_scope(list(DOCUMENTS)), "skip")

    def test_everything_that_is_no_document_runs(self):
        # Also the places the `ui` job's safe list holds that are not documents: these two jobs run scripts from there.
        for p in (
            "scripts/screenshots.sh",
            "scripts/release_launch.py",
            "scripts/tasks.py",
            ".claude/settings.json",
            ".githooks/pre-push",
            "app/src/main/kotlin/A.kt",
            "app/src/test/screenshots/a.png",
            "core/domain/src/main/kotlin/A.kt",
            "design/tokens.json",
            "gradle/libs.versions.toml",
            "build.gradle.kts",
            "config/detekt/detekt.yml",
            "firebase/firestore.rules",
            ".github/workflows/ci-slow.yml",
            "site/index.html",
            "metrics/x.csv",
            "app/README.md",
            "notes.md",
            "new-folder/docs/x.md",
            "docs",
            "docsx/a.md",
            "Docs/a.md",
            "docs/../app/A.kt",
            "docs/./a.md",
            "/docs/a.md",
            "docs/x.properties",
            "docs/x.gradle",
            "docs/x.gradle.kts",
            "",
        ):
            self.assertEqual(ci_scope.documents_scope([p]), "run", repr(p))

    def test_a_missing_answer_or_one_other_path_runs(self):
        self.assertEqual(ci_scope.documents_scope([]), "run")
        self.assertEqual(ci_scope.documents_scope(None), "run")
        for p in ("app/src/main/kotlin/A.kt", "scripts/x.py", "new-folder/x"):
            self.assertEqual(ci_scope.documents_scope(["docs/a.md", p, "handoff/b.md"]), "run", p)


# trace: M2-278
class DocumentsCommand(unittest.TestCase):
    def test_a_documents_pr_skips_and_the_summary_says_why(self):
        rc, out, summary = run_documents(merge_repo("docs/x.md"))
        self.assertEqual((rc, out), (0, "documents=skip\n"))
        for text in ("M2-278", "docs/", "scripts/ci_scope.py", "1 changed path"):
            self.assertIn(text, summary)

    def test_everything_else_runs_and_writes_no_summary(self):
        unreadable = merge_repo("docs/x.md")
        shutil.rmtree(Path(unreadable, ".git", "objects"))
        Path(unreadable, ".git", "objects").mkdir()
        cases = [
            ("app PR", merge_repo("app/src/main/kotlin/A.kt"), "pull_request"),
            ("scripts PR", merge_repo("scripts/a.py"), "pull_request"),
            ("rename into a document", rename_merge_repo("Main.kt", "README.md"), "pull_request"),
            ("rename out of the documents", rename_merge_repo("docs/x.md", "moved.md"), "pull_request"),
            ("not a merge commit", single_commit_repo(), "pull_request"),
            ("no changed file", empty_merge_repo(), "pull_request"),
            ("a file name that is not UTF-8", merge_repo(os.fsdecode(b"docs/\xff.md")), "pull_request"),
            ("unreadable objects", unreadable, "pull_request"),
            ("push to main", merge_repo("docs/x.md"), "push"),
            ("no event", merge_repo("docs/x.md"), None),
            ("not a repository", tempfile.mkdtemp(prefix="ci-scope-nogit-"), "pull_request"),
        ]
        for what, repo, event in cases:
            with self.subTest(what):
                self.assertEqual(run_documents(repo, event), (0, "documents=run\n", ""))


def places_in_plain(source):
    """The places named in a shell or properties file, quoted or not; `#` comment lines do not count."""
    return places_in_values("\n".join(line for line in source.splitlines() if not line.lstrip().startswith("#")))


# It names documents to tell them apart and reads none of them.
NAMES_DOCUMENTS_ONLY = {"scripts/ci_scope.py"}
IMPORTED = re.compile(r"(?m)^\s*(?:import|from)\s+(\w+)")


def scan(path, text):
    """The places a file names: quoted strings in code, any word in a shell or properties file."""
    return places_in_plain(text) if path.endswith((".sh", ".pro", ".properties")) else places_in(text)


def scripts_run(start, read):
    """`start` and every script that one of them names or imports; `read` gives a script's text, or None when there is none."""
    found, todo = set(), set(start)
    while todo:
        path = todo.pop()
        text = read(path)
        if text is None:
            continue
        found.add(path)
        if path in NAMES_DOCUMENTS_ONLY:
            continue
        next_ones = {p for p in scan(path, text) if p.startswith("scripts/")}
        if path.endswith(".py"):
            next_ones |= {f"scripts/{module}.py" for module in IMPORTED.findall(text)}
        todo |= next_ones - found
    return found


def read_script(path):
    file = ROOT / path
    return file.read_text(encoding="utf-8") if file.is_file() else None


# trace: M2-278
class DocumentsInputs(unittest.TestCase):
    """No document may be an input of the two jobs: the build, the app's tests and sources, the jobs and their scripts name none."""

    def test_an_unquoted_path_in_a_shell_line_is_seen(self):
        self.assertEqual(places_in_plain("# see docs/a.md\ncp docs/tasks.toml build/"), {"docs/tasks.toml"})

    def document_reads(self, jobs):
        """(file or job, document) for every document named by what the two jobs run."""
        tracked = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.split("\0")
        sources = re.compile(r"\.gradle(\.kts)?$|\.(pro|properties)$|^build-logic/src/|^app/src/(main|test|debug|release)/|^core/[\w-]+/src/main/")
        files = [p for p in tracked if sources.search(p) and p.endswith((".kts", ".gradle", ".kt", ".java", ".xml", ".pro", ".properties"))]
        for p in ("app/build.gradle.kts", "app/proguard-rules.pro", "gradle.properties"):
            self.assertIn(p, files)
        self.assertTrue([p for p in files if p.startswith("app/src/test/") and p.endswith("ScreenshotTest.kt")])
        named = {(p, m) for p in files for m in scan(p, (ROOT / p).read_text(encoding="utf-8"))}
        named |= {(name, m) for name in DOCUMENTS_JOBS for m in places_in_job(jobs[name])}
        # The scripts are those that the jobs and the build name, and the ones those lead to; no list to keep up.
        scripts = scripts_run({m for _, m in named if m.startswith("scripts/")}, read_script)
        for p in (
            "scripts/release_launch.py",
            "scripts/screenshots.sh",
            "scripts/failing_tests.py",
            "scripts/check_test_results.py",
            "scripts/check_java_api_level.py",
        ):
            self.assertIn(p, scripts)
        named |= {(p, m) for p in scripts - NAMES_DOCUMENTS_ONLY for m in scan(p, read_script(p))}
        return {(p, m) for p, m in named if is_document(m)} - IN_A_MESSAGE

    def test_no_document_is_named_by_what_the_two_jobs_run(self):
        self.assertEqual(self.document_reads(yaml_load.safe_load(ci_text())["jobs"]), set())

    def test_a_script_that_only_a_job_step_names_is_scanned(self):
        for name in DOCUMENTS_JOBS:
            with self.subTest(name):
                jobs = yaml_load.safe_load(ci_text())["jobs"]
                jobs[name]["steps"].append({"run": "python3 -I scripts/tasks.py validate"})  # it reads docs/tasks.toml
                self.assertIn(("scripts/tasks.py", "docs/tasks.toml"), self.document_reads(jobs))

    def test_a_script_named_or_imported_by_a_run_script_is_run_too(self):
        texts = {
            "scripts/a.sh": "python3 -I scripts/b.py",
            "scripts/b.py": "import os\nimport c\n",
            "scripts/c.py": "from d import x\n",
            "scripts/d.py": "",
            "scripts/unused.py": "",
        }
        self.assertEqual(scripts_run({"scripts/a.sh"}, texts.get), {"scripts/a.sh", "scripts/b.py", "scripts/c.py", "scripts/d.py"})


# trace: M2-278
class DocumentsSteps(unittest.TestCase):
    """The two jobs still report under their own names; only their steps after the answer are skipped, and only on `skip`."""

    def test_the_steps_after_the_answer_skip_only_on_skip(self):
        jobs = yaml_load.safe_load((ROOT / ".github/workflows/ci-slow.yml").read_text(encoding="utf-8"))["jobs"]
        for name in DOCUMENTS_JOBS:
            with self.subTest(name):
                job = jobs[name]
                self.assertEqual((job["name"], job["if"], "needs" in job), (name, DRAFT_IF, False))
                steps = job["steps"]
                self.assertEqual(steps[0]["with"].get("fetch-depth"), 2)  # the merge commit's first parent
                self.assertEqual(steps.count(DOCUMENTS_STEP), 1)
                at = steps.index(DOCUMENTS_STEP)
                self.assertEqual([s.get("id") for s in steps].count("scope"), 1)
                for step in steps[:at]:  # before the answer: only what the answer itself needs
                    self.assertNotIn("if", step)
                    self.assertNotIn("setup-java", step.get("uses", ""))
                for step in steps[at + 1 :]:
                    want = "failure()" if "upload-artifact" in step.get("uses", "") else DOCUMENTS_IF
                    self.assertEqual(step.get("if"), want, step)


def aliased_hilt_names(root):
    """The Kotlin files under `root` that hold both a typealias and a Hilt name: such an alias, also of an imported annotation, would
    hide the name from ci_scope.HILT_NAME in the files that use it."""
    both = ["--all-match", "-e", r"(^|[[:space:]])typealias[[:space:]]", "-e", ci_scope.HILT_NAME]
    r = subprocess.run(["git", "grep", "--untracked", "-l", "-E", *both, "--", "*.kt"], cwd=root, capture_output=True, text=True)
    assert r.returncode in (0, 1), r.stderr
    return r.stdout.splitlines()


# trace: M2-217
class HiltGraph(unittest.TestCase):
    """#1004: the release gate reads the Hilt graph, so a PR that changes it runs that self-test, and only that one."""

    KT = "app/src/main/kotlin/dk/bjarkebjarke/tally/"
    MODULE = "import dagger.Module\n\n@Module\nobject SessionModule\n"
    PLAIN = "class A\n"

    def pr(self, path, before, after):
        """A pull_request merge commit that turns `before` into `after` at `path` (None: no such file)."""
        d = tempfile.mkdtemp(prefix="ci-scope-hilt-")
        self.addCleanup(shutil.rmtree, d, True)
        git(d, "init", "-q", "-b", "main")
        write(d, "app/src/main/kotlin/Untouched.kt", self.MODULE)  # only changed files are read
        if before is not None:
            write(d, path, before)
        for args in (("add", "-A"), ("commit", "-q", "-m", "base"), ("checkout", "-q", "-b", "pr")):
            git(d, *args)
        if after is None:
            os.unlink(Path(d, path))
        else:
            write(d, path, after)
        for args in (("add", "-A"), ("commit", "-q", "-m", "change"), ("checkout", "-q", "main"), ("merge", "-q", "--no-ff", "-m", "merge", "pr")):
            git(d, *args)
        return d

    def ran(self, repo, event="pull_request"):
        """Which of a fake release gate (`gate`) and a fake other gate (`other`) `selftests` runs there."""
        tmp = tempfile.mkdtemp(prefix="ci-scope-fakes-")
        self.addCleanup(shutil.rmtree, tmp, True)
        fakes = {"gate": "test_google_services_release_gate.py", "other": "test_warnings_gate.py"}
        for mark, name in fakes.items():
            write(tmp, name, MARK % mark)
        rc, out = run_cli(repo, "selftests", "--scripts", *(os.path.join(tmp, n) for n in fakes.values()), event=event)
        self.assertEqual(rc, 0, out)
        marker = Path(tmp, "marker")
        return marker.read_text(encoding="utf-8").split() if marker.exists() else []

    def test_a_change_to_the_graph_runs_the_release_gate_only(self):
        a, mod = self.KT + "A.kt", self.MODULE
        cases = [  # (what, path, before, after)
            ("a new module", self.KT + "ListModule.kt", None, mod),
            ("an edited module", self.KT + "ListModule.kt", mod, mod + "// more\n"),
            ("a deleted module", self.KT + "ListModule.kt", mod, None),
            ("the last Hilt name removed", a, mod, self.PLAIN),
            ("a new entry point", a, self.PLAIN, "import dagger.hilt.android.AndroidEntryPoint\n@AndroidEntryPoint\nclass A\n"),
            ("an injected constructor", a, self.PLAIN, "import javax.inject.Inject\nclass A @Inject constructor()\n"),
            ("jakarta", a, self.PLAIN, "import jakarta.inject.Inject\n"),
            ("androidx.hilt", a, self.PLAIN, "import androidx.hilt.work.HiltWorker\n"),
            ("a wildcard import", a, self.PLAIN, "import javax.inject.*\n"),
            ("a fully qualified name", a, self.PLAIN, "@dagger.Module\nobject A\n"),
            ("Java", "app/src/main/java/A.java", None, "import dagger.Module;\n"),
            ("the release source set", "app/src/release/kotlin/M.kt", mod, mod + "// more\n"),
            ("a core module", "core/data/src/main/kotlin/A.kt", None, "import javax.inject.Singleton\n"),
            ("an unknown source set", "app/src/shared/kotlin/A.kt", None, mod),
            ("an odd file name", self.KT + "A [1] *.kt", None, mod),
        ]
        for what, path, before, after in cases:
            with self.subTest(what):
                self.assertEqual(self.ran(self.pr(path, before, after)), ["gate"])

    def test_a_change_that_cannot_alter_the_graph_runs_nothing(self):
        cases = [  # (what, path, before, after)
            ("plain Kotlin", self.KT + "A.kt", self.PLAIN, "class B\n"),
            ("plain Kotlin deleted", self.KT + "A.kt", self.PLAIN, None),
            ("the word without a dot", self.KT + "A.kt", None, "// a dagger, to inject\n"),
            ("unit tests", "app/src/test/kotlin/M.kt", None, self.MODULE),
            ("instrumented tests", "app/src/androidTest/kotlin/M.kt", None, self.MODULE),
            ("the debug source set", "app/src/debug/kotlin/M.kt", None, self.MODULE),
            ("a resource", "app/src/main/res/values/strings.xml", None, "<!-- dagger.Module -->\n"),
            ("a document", "docs/x.md", None, self.MODULE),
        ]
        for what, path, before, after in cases:
            with self.subTest(what):
                self.assertEqual(self.ran(self.pr(path, before, after)), [])

    def test_another_gate_input_or_a_push_still_runs_every_self_test(self):
        module = self.pr(self.KT + "M.kt", None, self.MODULE)
        self.assertEqual(self.ran(module, event="push"), ["gate", "other"])
        self.assertEqual(self.ran(self.pr("build.gradle.kts", None, self.MODULE)), ["gate", "other"])

    def test_the_static_job_still_drops_the_licensee_self_test(self):
        self.assertEqual(run_cli(self.pr(self.KT + "M.kt", None, self.MODULE), "gradle-exclude"), (0, "-x testLicenseeGate"))

    def test_an_unreadable_diff_runs_everything(self):
        repo = self.pr(self.KT + "M.kt", None, self.MODULE)
        with self.assertRaises(ValueError):
            ci_scope.hilt_in([self.KT + "M.kt"], (("no-such-revision",),), repo)
        failing = mock.patch.object(ci_scope, "hilt_in", side_effect=ValueError("git grep exited 128"))
        with mock.patch.object(ci_scope, "changed_paths", return_value=[self.KT + "M.kt"]), failing:
            self.assertEqual(ci_scope.scope(), "run")

    def test_every_file_of_the_real_graph_is_seen(self):
        self.assertIn(ci_scope.RELEASE_GATE, ci_scope.SELFTESTS)
        marked = re.compile(r"(?m)^\s*@(Module|HiltAndroidApp|AndroidEntryPoint|HiltViewModel|Provides|Binds\w*|EntryPoint)\b|@Inject constructor")
        tracked = subprocess.run(
            ["git", "ls-files", "-z", "*/src/main/*.kt", "*/src/release/*.kt", "*/src/benchmark/*.kt"], cwd=ROOT, capture_output=True, text=True, check=True
        ).stdout.split("\0")
        graph = [p for p in tracked if p and marked.search((ROOT / p).read_text(encoding="utf-8"))]
        app = "app/src/main/kotlin/dk/bjarkebjarke/tally/"
        for p in (
            app + "MainActivity.kt",
            app + "TallyApplication.kt",
            app + "session/SessionModule.kt",
            "app/src/release/kotlin/dk/bjarkebjarke/tally/appcheck/AppCheckFactoryModule.kt",
        ):
            self.assertIn(p, graph)
        for p in graph:
            with self.subTest(p):
                self.assertTrue(p.startswith("app/src/benchmark/") or ci_scope.graph_source(p))  # benchmark runs every gate anyway
                self.assertTrue(ci_scope.hilt_in([p], (("--untracked",),), str(ROOT)))
        self.assertEqual(aliased_hilt_names(ROOT), [])

    def test_a_typealias_that_would_hide_a_hilt_name_is_reported(self):
        cases = [  # (what, source, reported)
            ("an imported annotation", "import javax.inject.Inject\n\ntypealias Injected = Inject\n", True),
            ("a wildcard import", "import dagger.*\n\ninternal typealias Graph = Module\n", True),
            ("a qualified one", "typealias Injected = javax.inject.Inject\n", True),
            ("an alias beside no Hilt name", "import kotlin.time.Duration\n\ntypealias Wait = Duration\n", False),
            ("a Hilt file with no alias", self.MODULE, False),
        ]
        for what, source, reported in cases:
            with self.subTest(what):
                d = tempfile.mkdtemp(prefix="ci-scope-alias-")
                self.addCleanup(shutil.rmtree, d, True)
                git(d, "init", "-q", "-b", "main")
                write(d, "app/src/main/kotlin/Alias.kt", source)
                self.assertEqual(aliased_hilt_names(d), ["app/src/main/kotlin/Alias.kt"] if reported else [])


HOOKS_IF = "steps.scope.outputs.hooks != 'skip'"
# M2-207.1 (owner decision 7985599125): paths of no PIT input.
PIT_SKIPS = (
    "docs/PLAN.md",
    "handoff/x.md",
    "agents/roles.yaml",
    "scripts/tasks.py",
    ".claude/settings.json",
    ".githooks/pre-push",
    "firebase/firestore.rules",
    "design/tokens.json",
    "metrics/x.csv",
    "site/index.html",
    "README.md",
    "CLAUDE.md",
    "REVIEW.md",
    "app/src/main/kotlin/A.kt",
    "app/src/main/res/values-da/strings.xml",
    "core/data/src/main/kotlin/A.kt",
    "core/testing-android/src/main/kotlin/A.kt",
    "processdeath/src/main/kotlin/A.kt",
    "mypy.ini",
    "ruff.toml",
)
PIT_RUNS = (
    "core/domain/src/main/kotlin/A.kt",
    "core/domain/src/test/kotlin/B.kt",
    "core/domain/build.gradle.kts",
    "core/testing/src/main/kotlin/A.kt",
    "core/testing/build.gradle.kts",
    "build-logic/src/main/kotlin/PitestPlugin.kt",
    "gradle/libs.versions.toml",
    "gradle/verification-metadata.xml",
    "gradle/wrapper/gradle-wrapper.jar",
    "config/licensee/policy.gradle",
    "settings.gradle.kts",
    "build.gradle.kts",
    "app/build.gradle.kts",
    "gradle.properties",
    "gradlew",
    "gradlew.bat",
    ".github/workflows/ci.yml",
    ".github/workflows/ci-slow.yml",
    "scripts/ci_scope.py",
    "scripts/requirements-ci.txt",
    "scripts/check_java_api_level.py",
    "firebase/firebase.json",
)


# trace: M2-207.1
class PitScope(unittest.TestCase):
    def test_paths_pit_reads_nothing_from_skip_it(self):
        for p in PIT_SKIPS:
            self.assertEqual(ci_scope.pit_scope([p]), "skip", p)
        self.assertEqual(ci_scope.pit_scope(list(PIT_SKIPS)), "skip")

    def test_every_pit_input_runs_it_alone_and_among_others(self):
        for p in PIT_RUNS:
            self.assertEqual(ci_scope.pit_scope([p]), "run", p)
            self.assertEqual(ci_scope.pit_scope(["docs/a.md", p, "app/src/main/kotlin/A.kt"]), "run", p)

    def test_unknown_odd_and_missing_answers_run_it(self):
        for paths in (None, []):
            self.assertEqual(ci_scope.pit_scope(paths), "run", paths)
        for p in (
            "new-folder/x",
            "newmodule/src/main/A.kt",
            "core/new/src/main/A.kt",
            "core/x.kt",
            ".gitattributes",
            "Makefile",
            "docs",
            "docsx/a.md",
            "docs/../core/domain/A.kt",
            "docs/./a.md",
            "/docs/a.md",
            "",
        ):
            self.assertEqual(ci_scope.pit_scope(["docs/a.md", p]), "run", repr(p))


# trace: M2-207.1
class HookScope(unittest.TestCase):
    def test_paths_no_hook_test_reads_skip_them(self):
        paths = (
            "app/src/main/kotlin/A.kt",
            "core/domain/src/main/kotlin/A.kt",
            "docs/product/x.md",
            "docs/tasks.toml",
            "docs/PLAN.md",
            "docs/ORCHESTRATION.md",
            "handoff/x.md",
            "firebase/firestore.rules",
            "gradle/libs.versions.toml",
            "site/index.html",
        )
        for p in paths:
            self.assertEqual(ci_scope.hook_scope([p]), "skip", p)
        self.assertEqual(ci_scope.hook_scope(list(paths)), "skip")

    def test_every_hook_input_runs_them(self):
        for p in (
            "scripts/guards.sh",
            "scripts/hooks/prepush_scope.py",
            "scripts/ci_scope.py",
            "scripts/requirements-ci.txt",
            ".githooks/pre-push",
            ".claude/settings.json",
            ".github/workflows/guards.yml",
            "agents/roles.yaml",
            "CLAUDE.md",
            "REVIEW.md",
            ".gitignore",
            "core/domain/build.gradle.kts",
            "handoff/TEMPLATE.md",
            "app/gen.py",
        ):
            self.assertEqual(ci_scope.hook_scope(["docs/product/x.md", p]), "run", p)

    def test_unknown_odd_and_missing_answers_run_them(self):
        for paths in (None, []):
            self.assertEqual(ci_scope.hook_scope(paths), "run", paths)
        for p in ("new-folder/x", "Makefile", "docs/../scripts/guards.sh", "/docs/a.md", ""):
            self.assertEqual(ci_scope.hook_scope(["docs/a.md", p]), "run", repr(p))


def run_scope(cwd, command, event="pull_request"):
    """(exit code, stdout, job summary) of `ci_scope.py <command>`; the summary goes to a file of its own, never to CI's."""
    with tempfile.TemporaryDirectory() as tmp:
        summary = Path(tmp, "summary.md")
        env = {k: v for k, v in os.environ.items() if k not in ("GIT_DIR", "GITHUB_EVENT_NAME")}
        env["GITHUB_STEP_SUMMARY"] = str(summary)
        if event is not None:
            env["GITHUB_EVENT_NAME"] = event
        # The script of this checkout, run in the fixture repo: it loads prepush_scope.py from beside itself.
        r = subprocess.run([sys.executable, "-I", str(SCRIPT), command], cwd=cwd, env=env, capture_output=True, text=True)
        return r.returncode, r.stdout, summary.read_text(encoding="utf-8") if summary.exists() else ""


# trace: M2-207.1
class SkipCommands(unittest.TestCase):
    """`pit` and `hooks` print the step output `<name>=skip|run` and, for a skip only, say so in the job summary."""

    COMMANDS = (("pit", "Mutation tests skipped"), ("hooks", "Hook tests skipped"))

    def test_an_unrelated_pr_skips_and_the_summary_says_why(self):
        for command, title in self.COMMANDS:
            with self.subTest(command):
                rc, out, summary = run_scope(merge_repo("docs/x.md"), command)
                self.assertEqual((rc, out), (0, f"{command}=skip\n"))
                for text in (title, "1 changed path", "scripts/ci_scope.py", "main"):
                    self.assertIn(text, summary)

    def test_everything_else_runs_and_writes_no_summary(self):
        single = tempfile.mkdtemp(prefix="ci-scope-")  # HEAD is not a merge commit
        git(single, "init", "-q", "-b", "main")
        git(single, "commit", "-q", "--allow-empty", "-m", "only")
        unreadable = merge_repo("docs/x.md")
        shutil.rmtree(Path(unreadable, ".git", "objects"))
        Path(unreadable, ".git", "objects").mkdir()
        cases = [  # (what, repo, event)
            ("new unknown folder", merge_repo("new-folder/x.md"), "pull_request"),
            ("no changed file", empty_merge_repo(), "pull_request"),
            ("a file name that is not UTF-8", merge_repo(os.fsdecode(b"docs/\xff.md")), "pull_request"),
            ("unreadable objects", unreadable, "pull_request"),
            ("push to main", merge_repo("docs/x.md"), "push"),
            ("no event", merge_repo("docs/x.md"), None),
            ("not a merge commit", single, "pull_request"),
            ("not a repository", tempfile.mkdtemp(prefix="ci-scope-nogit-"), "pull_request"),
        ]
        for command, _title in self.COMMANDS:
            for what, repo, event in cases:
                with self.subTest(command=command, what=what):
                    self.assertEqual(run_scope(repo, command, event), (0, f"{command}=run\n", ""))

    def test_an_input_of_each_runs_it(self):
        for command, path in (("pit", "core/domain/src/main/kotlin/A.kt"), ("hooks", "scripts/guards.sh")):
            with self.subTest(command):
                self.assertEqual(run_scope(merge_repo(path), command), (0, f"{command}=run\n", ""))
                self.assertEqual(run_scope(rename_merge_repo(path, "README.md"), command)[1], f"{command}=run\n")  # moved away


PIT_MODULES = ("core/domain", "core/testing")
# Ways a test or a helper reads a file; the mutation tests have none, so they read nothing outside their classpath. The architecture tests
# do (Konsist among them) and are no mutation tests, so nothing else may use their helpers.
FILE_READ = re.compile(
    r"(?<!\w)(?:File|FileInputStream|FileReader|RandomAccessFile|Path)\s*\(|Path\.of\(|Paths\.get|FileSystems|"
    r"get(?:System)?Resource|user\.dir|tally\.architecture\b|Konsist"
)
# Places the PIT build files name that the PIT task does not read, as (file, place): messages, a package name, modules that the build files only
# include or configure, and the inputs of the domain module's `test` task.
NAMED_NOT_READ_BY_PIT = {
    *((p, "app") for p in ("settings.gradle.kts", "build.gradle.kts", "config/licensee/policy.gradle", "build-logic/src/main/kotlin/ModuleChecks.kt")),
    *((p, "processdeath") for p in ("settings.gradle.kts", "build.gradle.kts")),
    *(("core/domain/build.gradle.kts", f"{m}/src/**") for m in ("app", "core/data", "core/testing-android", "processdeath")),
    ("build-logic/src/main/kotlin/DependencyFloorsPlugin.kt", "docs/SECURITY.md"),
}

MUTATION_SOURCES = r"^core/domain/src/(?!test/kotlin/dk/bjarkebjarke/tally/architecture/)|^core/testing/src/"
PIT_PLACE = (
    r"(?:(?:docs|handoff|agents|scripts|\.claude|\.githooks|firebase|app|core/data|core/testing-android|processdeath|design"
    r"|metrics|site)(?:/[\w./*-]*)?|README\.md|CLAUDE\.md|REVIEW\.md|mypy\.ini|ruff\.toml)"
)
PIT_NAMED = re.compile(rf"(?<![\w.$-])({PIT_PLACE})(?![\w-])")


def pit_places(path, source):
    """The places outside PIT's modules that the build file `path` names, less that file's exceptions."""
    return {m for m in places_in(source, PIT_NAMED) if (path, m) not in NAMED_NOT_READ_BY_PIT}


# trace: M2-207.1
class PitInputs(unittest.TestCase):
    """What holds ci_scope.pit_scope to what `:core:domain:pitest` reads: its modules, its tests' file reads and the files named.
    Not scanned: the build files of the other modules, which Gradle only configures here; a read of theirs cannot change which mutants
    die, and the other Gradle jobs run the same configuration."""

    def tracked(self, pattern):
        out = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.split("\0")
        return [p for p in out if p and re.search(pattern, p)]

    def read(self, path):
        return (ROOT / path).read_text(encoding="utf-8")

    def test_the_modules_pit_compiles_are_the_domain_and_its_test_support(self):
        found = set()
        for module in PIT_MODULES:
            text = self.read(f"{module}/build.gradle.kts")
            found |= {m.replace(":", "/").strip("/") for m in re.findall(r'project\(\s*"(:[\w:-]+)"', text)}
            self.assertNotRegex(text, r"\bprojects\.")  # the typed accessor would hide a module from the line above
        self.assertLessEqual(found, set(PIT_MODULES))
        self.assertIn('TEST_SUPPORT = ":core:testing"', self.read("build-logic/src/main/kotlin/Conventions.kt"))  # added by the convention
        for module in PIT_MODULES:
            self.assertEqual(ci_scope.pit_scope([f"{module}/src/main/kotlin/A.kt"]), "run", module)

    def test_the_mutation_tests_read_no_file(self):
        self.assertIn('targetTests.set(listOf("dk.bjarkebjarke.tally.domain.*"))', self.read("core/domain/build.gradle.kts"))
        for p, scanned in (
            ("core/domain/src/test/kotlin/dk/bjarkebjarke/tally/support/Repo.kt", True),
            ("core/testing/src/main/kotlin/A.kt", True),
            ("core/domain/src/test/kotlin/dk/bjarkebjarke/tally/architecture/A.kt", False),
            ("core/data/src/main/kotlin/A.kt", False),
        ):
            self.assertEqual(bool(re.search(MUTATION_SOURCES, p)), scanned, p)
        sources = self.tracked(MUTATION_SOURCES)
        self.assertGreater(len(sources), 40)
        self.assertEqual([p for p in sources if FILE_READ.search(self.read(p))], [])
        for line in (
            'val f = File("../../app/x")',
            'java.io.File("../../app/x")',
            'Path("../../docs/x").readText()',
            "RandomAccessFile(n, m)",
            "Paths.get(name)",
            "javaClass.getResource(n)",
            "ClassLoader.getSystemResource(n)",
            "FileSystems.getDefault().getPath(n)",
            'System.getProperty("user.dir")',
            "import dk.bjarkebjarke.tally.architecture.sourcesOf",
            'Konsist.scopeFromDirectory("app/src")',
        ):
            self.assertRegex(line, FILE_READ)
        for line in ('ExportFile("a.json", "b", c)', "val profile = load()"):
            self.assertNotRegex(line, FILE_READ)

    def build_files(self):
        return self.tracked(
            r"^(build-logic/)?(settings|build)\.gradle\.kts$|^build-logic/src/|^core/(domain|testing)/build\.gradle\.kts$"
            r"|^config/licensee/policy\.gradle$"
        )

    def test_the_scan_reads_every_build_file_that_can_change_the_pit_run(self):
        files = self.build_files()
        for p in (
            "settings.gradle.kts",
            "build.gradle.kts",
            "build-logic/settings.gradle.kts",
            "build-logic/build.gradle.kts",
            "build-logic/src/main/kotlin/PitestPlugin.kt",
            "core/domain/build.gradle.kts",
            "core/testing/build.gradle.kts",
            "config/licensee/policy.gradle",
        ):
            with self.subTest(p):
                self.assertIn(p, files)

    def test_a_place_is_seen_in_any_part_of_the_job_and_excepted_only_in_its_own_file(self):
        for step in ({"run": "cat design/a.json"}, {"env": {"X": "design/a.json"}}, {"with": {"path": "design/a.json"}}):
            self.assertEqual(places_in_job({"steps": [step]}, PIT_NAMED), {"design/a.json"}, step)
        self.assertEqual(pit_places("settings.gradle.kts", 'include(":app")'), set())
        self.assertEqual(pit_places("build-logic/src/main/kotlin/PitestPlugin.kt", 'dir("app")'), {"app"})

    def test_every_file_the_pit_job_and_its_build_name_runs_it_and_no_exception_is_stale(self):
        job = places_in_job(yaml_load.safe_load(ci_text())["jobs"]["pit-part"], PIT_NAMED)
        found = {m for p in self.build_files() for m in pit_places(p, self.read(p))}
        self.assertEqual(found | job, set(ci_scope.PIT_READS) - {"firebase/firebase.json"})
        # no stale exception
        self.assertLessEqual(NAMED_NOT_READ_BY_PIT, {(p, m) for p in self.build_files() for m in places_in(self.read(p), PIT_NAMED)})
        for p in ci_scope.PIT_READS:
            self.assertTrue((ROOT / p).is_file(), p)
            self.assertEqual(ci_scope.pit_scope([p]), "run", p)


def hook_skip_problems(text):
    """M2-207.1: what is wrong with a guards.yml text: the step `scope` asks ci_scope.py, the hook tests depend on the answer and
    nothing else does, so guards.sh runs on every PR."""
    job = (yaml_load.safe_load(text) or {}).get("jobs", {}).get("guards", {})
    steps = job.get("steps", [])
    runs = [str(s.get("run", "")).strip() for s in steps]
    scope, tests = 'python3 -I scripts/ci_scope.py hooks >> "$GITHUB_OUTPUT"', "python3 -I scripts/hooks/run_hook_tests.py --jobs 8"
    problems = []
    if scope not in runs or tests not in runs or runs.index(scope) > runs.index(tests):
        problems.append("guards: no scope step before the hook tests")
    elif steps[runs.index(scope)].get("id") != "scope" or steps[runs.index(tests)].get("if") != HOOKS_IF:
        problems.append("guards: the hook tests do not depend on the scope answer")
    if [s for s in steps if "if" in s and str(s.get("run", "")).strip() != tests] or "if" in job:
        problems.append("guards: another step or the job is conditional")
    if "./scripts/guards.sh" not in runs:
        problems.append("guards: guards.sh does not run")
    return problems


# trace: M2-207.1
class HookSkipWiring(unittest.TestCase):
    def test_the_real_guards_workflow_and_every_mutation(self):
        text = (ROOT / ".github/workflows/guards.yml").read_text(encoding="utf-8")
        self.assertEqual(hook_skip_problems(text), [])
        cases = [
            ("guards: no scope step before the hook tests", "ci_scope.py hooks", "ci_scope.py pit"),
            ("guards: no scope step before the hook tests", '>> "$GITHUB_OUTPUT"', ""),
            ("guards: the hook tests do not depend on the scope answer", "id: scope", "id: other"),
            ("guards: the hook tests do not depend on the scope answer", HOOKS_IF, "steps.scope.outputs.hooks == 'run'"),
            (
                "guards: another step or the job is conditional",
                "        run: ./scripts/guards.sh\n",
                f"        if: {HOOKS_IF}\n        run: ./scripts/guards.sh\n",
            ),
            ("guards: guards.sh does not run", "run: ./scripts/guards.sh\n", "run: 'true'\n"),
        ]
        for problem, old, new in cases:
            with self.subTest(problem=problem, new=new):
                self.assertIn(old, text)
                self.assertIn(problem, hook_skip_problems(text.replace(old, new, 1)))


# trace: M2-217.1
class ReleaseGateFiles(unittest.TestCase):
    """The release gate also asserts on the release and benchmark merged manifests: a manifest that such a build may merge, and any other
    file of app/src/release, runs that self-test by its path alone, and only that one."""

    pr = HiltGraph.pr
    ran = HiltGraph.ran
    MODULE = HiltGraph.MODULE  # what `pr` leaves untouched beside the change
    XML = "<manifest />\n"
    CHANGED = "<manifest>\n    <application />\n</manifest>\n"
    NAME = "/AndroidManifest.xml"

    def test_a_merged_manifest_or_a_release_file_runs_the_release_gate_only(self):
        main, release = "app/src/main" + self.NAME, "app/src/release" + self.NAME
        cases = [  # (what, path, before, after)
            ("the app's main manifest", main, self.XML, self.CHANGED),
            ("a new one", main, None, self.XML),
            ("a deleted one", main, self.XML, None),
            ("the app's release manifest", release, None, self.XML),
            ("a library's manifest", "core/data/src/main" + self.NAME, self.XML, self.CHANGED),
            ("a library's release manifest", "core/data/src/release" + self.NAME, None, self.XML),
            ("a library's benchmark manifest", "core/data/src/benchmark" + self.NAME, None, self.XML),
            ("a new library module", "core/sync/src/main" + self.NAME, None, self.XML),
            ("a new top-level module", "widgets/src/main" + self.NAME, None, self.XML),
            ("an unknown source set", "app/src/shared" + self.NAME, None, self.XML),
            ("a release resource", "app/src/release/res/xml/network.xml", None, "<network-security-config />\n"),
            ("a release string", "app/src/release/res/values/strings.xml", self.XML, self.CHANGED),
            ("a deleted release resource", "app/src/release/res/raw/a.txt", "a\n", None),
            ("a release asset", "app/src/release/assets/a.json", None, "{}\n"),
            ("a release Java resource", "app/src/release/resources/META-INF/services/a.B", None, "a.C\n"),
        ]
        for what, path, before, after in cases:
            with self.subTest(what):
                self.assertEqual(self.ran(self.pr(path, before, after)), ["gate"])

    def test_another_file_or_a_source_set_that_neither_build_merges_runs_nothing(self):
        cases = [  # (what, path)
            ("a library's debug manifest", "core/data/src/debug" + self.NAME),
            ("a library's instrumented tests", "core/data/src/androidTest" + self.NAME),
            ("the app's instrumented tests", "app/src/androidTest" + self.NAME),
            ("the app's unit tests", "app/src/test" + self.NAME),
            ("a main resource", "app/src/main/res/values/strings.xml"),
            ("a look-alike name", "app/src/main/res/xml/AndroidManifest.xml.txt"),
            ("another suffix", "app/src/main/OldAndroidManifest.xml"),
            ("a document", "docs" + self.NAME),
            ("release Kotlin with no Hilt name", "app/src/release/kotlin/A.kt"),
            ("release Java with no Hilt name", "app/src/release/java/A.java"),
        ]
        for what, path in cases:
            with self.subTest(what):
                self.assertEqual(self.ran(self.pr(path, None, self.XML)), [])

    def test_beside_another_change_the_scope_is_the_wider_one(self):
        repo = self.pr("app/src/main" + self.NAME, None, self.XML)
        self.assertEqual(self.ran(repo, event="push"), ["gate", "other"])
        for paths, answer in (
            (["docs/a.md", "app/src/main" + self.NAME], "release-gate"),
            (["app/src/main/kotlin/A.kt", "app/src/release/res/raw/a.txt"], "release-gate"),
            (["app/src/main" + self.NAME, "build.gradle.kts"], "run"),
            (["app/src/debug" + self.NAME], "run"),
        ):  # M2-50.2: the gate reads it, and it runs every self-test
            changed = mock.patch.object(ci_scope, "changed_paths", return_value=paths)
            with self.subTest(paths=paths), changed, mock.patch.object(ci_scope, "hilt_in", return_value=False):
                self.assertEqual(ci_scope.scope(), answer)

    def test_the_static_job_still_drops_the_licensee_self_test(self):
        self.assertEqual(run_cli(self.pr("app/src/main" + self.NAME, None, self.XML), "gradle-exclude"), (0, "-x testLicenseeGate"))

    def test_the_manifests_of_every_real_module_are_covered(self):
        settings = (ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
        modules = [m.strip(":").replace(":", "/") for line in re.findall(r"(?m)^include\((.*)\)$", settings) for m in re.findall(r'"([^"]+)"', line)]
        self.assertIn("app", modules)
        self.assertIn("core/data", modules)
        tracked = subprocess.run(["git", "ls-files", "-z", "*AndroidManifest.xml"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.split("\0")
        planned = [f"{m}/src/{s}{self.NAME}" for m in modules for s in ("main", "release", "benchmark")]
        real = [p for p in tracked if p and p.split("/")[-2] not in ("debug", "test", "androidTest")]
        self.assertIn("app/src/main" + self.NAME, real)
        for p in planned + real:
            with self.subTest(p), mock.patch.object(ci_scope, "changed_paths", return_value=[p]):
                self.assertIn(ci_scope.scope(), ("release-gate", "run"))


if __name__ == "__main__":
    unittest.main()
