"""Tests for scripts/check_ci_hardening.py, the CI hardening rules of M1-44 (issues 189 and 127).

Run: python3 -I scripts/test_check_ci_hardening.py

The check runs on the real files first, then on copies with one defect each, which must each be reported: a job without a
timeout, python3 or node taken from the runner image, `npm ci` that runs install scripts, a gitleaks download without
retries or https-only redirects. M1-217 adds the rules that the dropped debug APK leaves (no test key, no tally-debug artifact, no README Debug
APK section). M1-217.1 adds the ci.yml surface rules that the deleted debug APK check (scripts/check_debug_apk.py) held, so they outlive
it: no secret anywhere in ci.yml, the three APK secret names nowhere else, read-only permissions, the triggers, the uploads.
M1-73 adds the CodeQL workflow rules (issue 189 item 7, Q6 A) and the rule that every `uses:` is
a commit sha with a version tag comment.
"""

import re
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

import yaml

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import ci_jobs_fixture as fixture  # noqa: E402  # justified: must follow the sys.path insert above
import check_ci_hardening as c  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
CI = ".github/workflows/ci.yml"
STATUS = ".github/workflows/status.yml"
GUARDS = ".github/workflows/guards.yml"
CODEQL = ".github/workflows/codeql.yml"
VERIFY = "scripts/verify.sh"
WORKFLOW_DIR = ".github/workflows"
PLAY = ".github/workflows/play-internal.yml"
PAGES = ".github/workflows/pages.yml"
ADR = "docs/adr/0003-gradle-dependency-verification.md"
REQ_CI = "scripts/requirements-ci.txt"
REQ_CI_IN = "scripts/requirements-ci.in"
REQ_LINT = "scripts/requirements-lint.txt"
REQ_LINT_IN = "scripts/requirements-lint.in"
README = "README.md"
INSTALL_CI = "pip install --require-hashes -r scripts/requirements-ci.txt"
INSTALL_LINT = "pip install --require-hashes -r scripts/requirements-lint.txt"
HASH = "--hash=sha256:" + "0123456789abcdef" * 4
SHA = "3d3c42e5aac5ba805825da76410c181273ba90b1"
BUILD = "./gradlew --no-build-cache -q --console=plain :app:assembleDebug"


# What the pull request languages read: the kinds the main run's logs list as extracted (.py, .ts, .mjs, .cjs, .html, package.json,
# tsconfig.json, every .yml and .yaml) and the other kinds those extractors take. Kept apart from the list under test.
CODEQL_READS = frozenset(
    {
        ".py",
        ".pyi",
        ".pyw",
        ".js",
        ".jsx",
        ".mjs",
        ".cjs",
        ".es",
        ".es6",
        ".ts",
        ".tsx",
        ".mts",
        ".cts",
        ".htm",
        ".html",
        ".xhtm",
        ".xhtml",
        ".vue",
        ".hbs",
        ".njk",
        ".ejs",
        ".erb",
        ".jsp",
        ".dot",
        ".xsjs",
        ".xsjslib",
        ".json",
        ".yml",
        ".yaml",
        ".raml",
    }
)
SCRIPT_SHEBANG = re.compile(rb"#![^\n]*(?:python|node)")


def codeql_reads(name):
    path = ROOT / name
    if Path(name).suffix.lower() in CODEQL_READS:
        return True
    return path.is_file() and not path.is_symlink() and bool(SCRIPT_SHEBANG.match(path.read_bytes()[:200]))


def starts_codeql(ignore, changed):
    """GitHub's paths-ignore: the workflow runs unless every changed file matches a pattern. Every pattern is `**/*.<ext>`
    (asserted below), so a match is the end of the name."""
    return not all(any(name.endswith(pattern.removeprefix("**/*")) for pattern in ignore) for name in changed)


class CodeqlPullRequestPaths(unittest.TestCase):
    """The pull request trigger of the real codeql.yml against the files of this repository. trace: M2-202"""

    def setUp(self):
        self.ignore = yaml_load.safe_load((ROOT / CODEQL).read_text())[True]["pull_request"].get("paths-ignore") or []

    def test_every_pattern_is_one_kind_of_file_no_pull_request_language_reads(self):
        self.assertTrue(self.ignore)
        for pattern in self.ignore:
            with self.subTest(pattern):
                self.assertRegex(pattern, r"\A\*\*/\*\.[a-z0-9]+\Z")
                self.assertNotIn(pattern.removeprefix("**/*"), CODEQL_READS)

    def test_no_file_codeql_reads_in_this_repository_is_ignored(self):
        tracked = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.split("\0")
        read = [name for name in tracked if name and codeql_reads(name)]
        self.assertIn("scripts/check_ci_hardening.py", read)
        self.assertEqual([name for name in read if not starts_codeql(self.ignore, [name])], [])

    def test_app_code_docs_and_task_rows_start_no_job(self):
        for name in (
            "docs/tasks.toml",
            "README.md",
            "app/src/main/kotlin/A.kt",
            "app/src/main/res/values-da/strings.xml",
            "app/build.gradle.kts",
            "app/src/test/screenshots/a.png",
            "scripts/verify.sh",
        ):
            with self.subTest(name):
                self.assertFalse(starts_codeql(self.ignore, [name, "docs/PLAN.md"]))

    def test_one_file_that_is_read_or_of_an_unknown_kind_starts_the_scan(self):
        for name in (
            "scripts/a.py",
            "firebase/test/a.ts",
            ".github/workflows/ci.yml",
            "x/action.yaml",
            "firebase/package.json",
            "site/index.html",
            "site/app.vue",
            "firebase/x.cjs",
            "tool.svelte",
            "Makefile",
            ".githooks/pre-push",
            "NOTES.MD",
        ):
            with self.subTest(name):
                self.assertTrue(starts_codeql(self.ignore, ["README.md", name]))


class Rules(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        shell = (p.relative_to(ROOT).as_posix() for p in (ROOT / "scripts").glob("*.sh"))
        workflows = (p.relative_to(ROOT).as_posix() for p in (ROOT / WORKFLOW_DIR).glob("*.y*ml"))
        for name in (CI, STATUS, CODEQL, VERIFY, README, ADR, *workflows, REQ_CI, REQ_CI_IN, REQ_LINT, REQ_LINT_IN, *shell):
            if not (ROOT / name).exists():
                continue  # a missing file is the check's finding, not the test's crash
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / name, self.root / name)
        fixture.single(ROOT, self.root)

    def edit(self, name, old, new):
        """Apply one text edit to the copied file `name` and report the problems; the old text must exist."""
        path = self.root / name
        text = path.read_text()
        self.assertIn(old, text, f"{name} no longer contains {old!r}: update the test")
        path.write_text(text.replace(old, new, 1))
        return c.problems(self.root)

    def edit_yaml(self, name, change):
        """Load the copied workflow, apply `change(workflow)`, write it back, and report the problems."""
        path = self.root / name
        workflow = yaml_load.safe_load(path.read_text())
        change(workflow)
        path.write_text(yaml.safe_dump(workflow, sort_keys=False, width=10000))
        return c.problems(self.root)

    def pip_problems(self, command):
        """The problems after one more `run: command` step in the static job; the YAML dump drops the tag comments, so the pin findings are left out."""
        found = self.edit_yaml(CI, lambda w: w["jobs"]["static"]["steps"].append({"run": command}))
        return [p for p in found if "pinned" not in p and "unreadable" not in p]

    def set_text(self, name, text):
        (self.root / name).write_text(text)
        return c.problems(self.root)

    def flagged(self, found, *words):
        self.assertTrue(any(all(w in p for w in words) for p in found), f"no problem mentions {words}: {found}")

    def test_the_repository_is_clean(self):
        self.assertEqual(c.problems(ROOT), [])

    def test_every_job_has_a_timeout_of_at_most_an_hour(self):
        for value in (None, 61, 0, "${{ vars.T }}", True, 30.5):
            with self.subTest(value=value):
                self.setUp()

                def change(w, value=value):
                    w["jobs"]["static"].pop("timeout-minutes", None)
                    if value is not None:
                        w["jobs"]["static"]["timeout-minutes"] = value

                self.flagged(self.edit_yaml(CI, change), "static", "timeout")
        self.flagged(self.edit(STATUS, "    timeout-minutes: 10\n", ""), "publish", "timeout")

    def test_python_comes_from_setup_python_in_every_job_that_runs_it(self):
        ci = yaml_load.safe_load(fixture.read_single(ROOT))
        for job in ("static", "selftests", "unit", "firebase-tooling", "tasks", "workflow-lint", "python-lint"):
            with self.subTest(job):
                self.assertTrue(any(is_use(s, "actions/setup-python@") for s in ci["jobs"][job]["steps"]), f"{job}: update the test")
                self.setUp()
                self.flagged(self.edit_yaml(CI, lambda w, job=job: drop(w, job, "actions/setup-python@")), job, "setup-python")
        self.flagged(self.edit_yaml(STATUS, lambda w: drop(w, "publish", "actions/setup-python@")), "publish", "setup-python")

    def test_the_guards_workflow_is_held_to_the_same_rules(self):
        self.flagged(self.edit_yaml(GUARDS, lambda w: drop(w, "guards", "actions/setup-python@")), "guards", "setup-python")
        self.setUp()
        self.flagged(self.edit_yaml(GUARDS, lambda w: drop_run(w, "guards", INSTALL_CI)), "guards", "requirements-ci.txt")
        self.setUp()
        self.flagged(self.edit_yaml(GUARDS, lambda w: w["jobs"]["guards"].pop("timeout-minutes")), "guards", "timeout")

    def test_a_job_that_only_calls_a_shell_script_that_runs_python_needs_it_too(self):
        script = self.root / "scripts/fixture_wrapper.sh"  # its own script: no gradlew in it, so only `python3` can ask for the pin
        script.write_text("#!/usr/bin/env bash\npython3 -I scripts/tasks.py validate\n")
        self.assertEqual(c.problems(self.root), [])

        def add(w):
            w["jobs"]["wrapper"]["steps"].append({"run": "scripts/fixture_wrapper.sh"})

        self.flagged(self.edit_yaml(CI, add), "wrapper", "setup-python")

    def test_the_python_version_must_be_one_exact_minor_everywhere(self):
        for bad in ("3.11", "3.12", "3.x", "3", "3.13.1", "latest"):
            with self.subTest(bad):
                self.setUp()
                self.flagged(self.edit_yaml(CI, set_with("tasks", "actions/setup-python@", "python-version", bad)), "python-version")
        self.flagged(self.edit_yaml(CI, lambda w: setup(w, "tasks", "actions/setup-python@").pop("with")), "python-version")

    def test_setup_python_must_come_before_the_first_step_that_runs_python(self):
        def change(w):
            steps = w["jobs"]["tasks"]["steps"]
            i = next(i for i, s in enumerate(steps) if is_use(s, "actions/setup-python@"))
            steps.append(steps.pop(i))

        self.flagged(self.edit_yaml(CI, change), "tasks", "before")

    def test_node_comes_from_setup_node_in_every_job_that_runs_it(self):
        ci = yaml_load.safe_load(fixture.read_single(ROOT))
        for job in ("firebase", "firebase-tooling", "ui-part", "tasks"):
            with self.subTest(job):
                self.assertTrue(any(is_use(s, "actions/setup-node@") for s in ci["jobs"][job]["steps"]), f"{job}: update the test")
                self.setUp()
                self.flagged(self.edit_yaml(CI, lambda w, job=job: drop(w, job, "actions/setup-node@")), job, "setup-node")

    def test_node_version_must_be_one_pinned_major(self):
        for bad in ("lts/*", "20", "22.x", "latest"):
            with self.subTest(bad):
                self.setUp()
                self.flagged(self.edit_yaml(CI, set_with("tasks", "actions/setup-node@", "node-version", bad)), "node-version")
        self.flagged(self.edit_yaml(CI, set_with("firebase", "actions/setup-node@", "node-version", 24)), "node-version")

    def test_a_job_that_does_not_run_node_needs_no_pin(self):
        found = self.edit_yaml(CI, lambda w: drop(w, "static", "actions/setup-node@"))
        self.assertEqual([p for p in found if "pinned" not in p and "unreadable" not in p], [])  # the YAML dump drops the tag comments

    def test_python_jobs_install_pyyaml_right_after_setup_python(self):
        """R1-01: setup-python's interpreter has no PyYAML (the runner image's had), and most gate scripts import yaml."""
        ci = yaml_load.safe_load(fixture.read_single(ROOT))
        for job in ("static", "selftests", "unit", "firebase-tooling", "tasks", "workflow-lint", "python-lint"):
            with self.subTest(job):
                self.assertTrue(any(s.get("run") == INSTALL_CI for s in ci["jobs"][job]["steps"]), f"{job}: update the test")
                self.setUp()
                self.flagged(self.edit_yaml(CI, lambda w, job=job: drop_run(w, job, INSTALL_CI)), job, "requirements-ci.txt")
        self.flagged(self.edit_yaml(STATUS, lambda w: drop_run(w, "publish", INSTALL_CI)), "publish", "requirements-ci.txt")

    def test_the_pyyaml_install_must_come_before_the_first_python_step(self):
        def change(workflow):
            steps = workflow["jobs"]["tasks"]["steps"]
            i = next(i for i, s in enumerate(steps) if s.get("run") == INSTALL_CI)
            steps.append(steps.pop(i))

        self.flagged(self.edit_yaml(CI, change), "tasks", "before")

    def test_the_ci_requirements_input_pins_pyyaml_exactly(self):
        """The .in holds the one top-level dependency (the other scripts use the standard library); the .txt is its hashed lock."""
        self.assertTrue(re.search(r"(?m)^PyYAML==\d+\.\d+\.\d+$", (ROOT / REQ_CI_IN).read_text()), f"{REQ_CI_IN}: update the test")
        for bad in ("PyYAML>=6\n", "PyYAML\n", "PyYAML==6.*\n", "requests==2.0.0\n", "PyYAML==6.0.3\nrequests==2.0.0\n", ""):
            with self.subTest(bad):
                self.flagged(self.set_text(REQ_CI_IN, bad), "requirements-ci.in")
        (self.root / REQ_CI_IN).unlink()
        self.flagged(c.problems(self.root), "requirements-ci.in")

    def test_the_lock_files_are_read_and_hold_what_their_input_says(self):
        for lock, locked, wanted in ((REQ_CI, "pyyaml", "PyYAML"), (REQ_LINT, "ruff", "ruff")):  # pip-compile writes the names lower case
            with self.subTest(lock):
                self.setUp()
                text = (ROOT / lock).read_text()
                self.assertTrue(re.search(rf"(?m)^{locked}==\S+ \\$", text) and "--hash=sha256:" in text, f"{lock}: update the test")
                (self.root / lock).unlink()
                self.flagged(c.problems(self.root), lock.rsplit("/", 1)[1], "missing")
                self.flagged(self.set_text(lock, "# nothing locked\n"), lock.rsplit("/", 1)[1], wanted)

    def test_every_lock_entry_is_pinned_with_equals_and_has_a_sha256_hash(self):
        for lock, name in ((REQ_CI, "pyyaml"), (REQ_LINT, "ruff")):
            text = (ROOT / lock).read_text()
            base = lock.rsplit("/", 1)[1]
            entry = re.search(rf"(?m)^({name}==[^ \n]+) \\\n(?:    --hash=sha256:[0-9a-f]{{64}}(?: \\)?\n)+", text)
            self.assertIsNotNone(entry, f"{lock}: update the test")
            whole = entry.group(0)
            ver = entry.group(1)
            hashes = re.findall(r"--hash=sha256:[0-9a-f]{64}", whole)
            for label, bad_entry in {
                "unpinned": f"{name}>=1\n",
                "no version": f"{name}\n",
                "wildcard": f"{name}==1.*\n",
                "compatible": f"{name}~=1.0\n",
                "no hash": f"{ver}\n",
                "md5 hash": f"{ver} \\\n    --hash=md5:{'0' * 32}\n",
                "short sha256": f"{ver} \\\n    --hash=sha256:abc123\n",
                "uppercase non-hex sha256": f"{ver} \\\n    --hash=sha256:{'g' * 64}\n",
                "url": f"{name} @ https://example.com/{name}.whl \\\n    {HASH}\n",
                "editable": f"-e . \\\n    {HASH}\n",
                "include": "-r other.txt\n",
                "index url": "--index-url https://example.com/simple\n",
                "extra index": "--extra-index-url https://example.com/simple\n",
                "find links": "--find-links https://example.com\n",
                "no-hashes line": "--no-hashes\n",
            }.items():
                with self.subTest(lock=lock, defect=label):
                    self.setUp()
                    self.flagged(self.set_text(lock, text.replace(whole, bad_entry, 1)), base)
            with self.subTest(lock=lock, defect="one bad hash among good ones"):
                self.setUp()
                if len(hashes) > 1:
                    self.flagged(self.set_text(lock, text.replace(hashes[1], "--hash=sha1:abc", 1)), base)
                else:
                    self.flagged(self.set_text(lock, text + "extra==1.0.0 \\\n    --hash=sha1:abc\n"), base)
        self.setUp()
        self.assertEqual(self.set_text(REQ_LINT, (ROOT / REQ_LINT).read_text()), [])

    def test_every_input_entry_is_locked_at_exactly_its_version(self):
        text = (ROOT / REQ_LINT_IN).read_text()
        self.assertTrue(re.search(r"(?m)^ruff==\d+\.\d+\.\d+$", text), f"{REQ_LINT_IN}: update the test")
        self.flagged(self.edit(REQ_LINT_IN, "ruff==", "ruff==9"), "ruff", "requirements-lint.txt")
        self.setUp()
        self.flagged(self.set_text(REQ_LINT_IN, text + "newtool==1.0.0\n"), "newtool", "requirements-lint.txt")
        self.setUp()
        self.flagged(self.set_text(REQ_LINT_IN, text.replace("ruff==", "ruff>=", 1)), "requirements-lint.in", "ruff")
        self.setUp()
        (self.root / REQ_LINT_IN).unlink()
        self.flagged(c.problems(self.root), "requirements-lint.in", "missing")

    def test_the_only_pip_install_is_a_hashed_one(self):
        """Issue 189 item 5: pip install --require-hashes -r <lock>, nothing else, in the workflows and in verify.sh."""
        self.assertTrue(INSTALL_LINT in (ROOT / CI).read_text(), "ci.yml: update the test")
        for label, old, new in (
            ("hashes off", INSTALL_LINT, "pip install -r scripts/requirements-lint.txt"),
            ("the input file", INSTALL_LINT, "pip install --require-hashes -r scripts/requirements-lint.in"),
            ("other lock", INSTALL_LINT, "pip install --require-hashes -r requirements.txt"),
            ("extra argument", INSTALL_LINT, INSTALL_LINT + " ruff"),
            ("no-deps lookalike", INSTALL_LINT, INSTALL_LINT + " --no-deps"),
        ):
            with self.subTest(label):
                self.setUp()
                self.flagged(self.edit(CI, old, new), "pip install", "ci.yml")
        for label, command in (
            ("a bare package", "pip install ruff"),
            ("pip3", "pip3 install ruff"),
            ("python -m pip", "python3 -m pip install ruff"),
            ("upgrade pip", "pip install --upgrade pip"),
            ("no hashes", "pip install -r scripts/requirements-ci.txt"),
            ("after a pipe", "echo x | pip install -r scripts/requirements-ci.txt"),
            ("in a chain", "cd scripts && pip install ruff"),
            ("global flag", "pip -q install ruff"),
            ("global option", "pip --disable-pip-version-check install ruff"),
            ("global option with a value", "pip --log pip.log install ruff"),
            ("python -m pip with a flag", "python3 -m pip -q install ruff"),
            ("versioned pip", "pip3.13 install ruff"),
            ("-mpip", "python3 -mpip install ruff"),
            ("flag on a hashed install", "pip -q install --require-hashes -r scripts/requirements-ci.txt"),
        ):
            with self.subTest(label):
                self.setUp()
                self.flagged(self.edit_yaml(CI, lambda w, command=command: w["jobs"]["static"]["steps"].append({"run": command})), "static", "pip install")
        self.setUp()
        self.flagged(self.edit_yaml(STATUS, lambda w: w["jobs"]["publish"]["steps"].append({"run": "pip install ruff"})), "publish", "pip install")
        self.setUp()
        self.flagged(self.edit(VERIFY, "set -uo pipefail\n", "set -uo pipefail\npip install ruff\n"), "verify.sh", "pip install")

    def test_a_commented_out_or_quoted_pip_install_is_not_a_command(self):
        self.assertEqual(self.pip_problems("# pip install ruff\necho done"), [])
        for harmless in ("pip --version", "pip freeze", "echo pip is not installed here", "pip-compile --version", "pip list | grep install"):
            with self.subTest(harmless):
                self.setUp()
                self.assertEqual(self.pip_problems(harmless), [])
        self.setUp()
        self.assertEqual(self.pip_problems(INSTALL_LINT), [])

    def test_the_lock_files_are_owned_by_the_owner(self):
        owners = (ROOT / ".github/CODEOWNERS").read_text()
        for path in (REQ_CI, REQ_CI_IN, REQ_LINT, REQ_LINT_IN):
            self.assertTrue(re.search(rf"(?m)^/{re.escape(path)}\s+@bondo$", owners), path)

    def test_a_gradle_job_that_reaches_a_python_task_needs_setup_python(self):
        """R1-03: :app:testDebugUnitTest is finalized by an Exec of python3 (checkUnitTestResults), so the screenshots job needs it."""
        self.flagged(self.edit_yaml(CI, lambda w: drop(w, "screenshots", "actions/setup-python@")), "screenshots", "setup-python")

    def test_the_ui_part_job_runs_failing_tests_py_so_it_needs_setup_python(self):
        """M2-84: the ui-part job's failure fallback runs scripts/failing_tests.py."""
        self.flagged(self.edit_yaml(CI, lambda w: drop(w, "ui-part", "actions/setup-python@")), "ui-part", "setup-python")

    def test_every_gradle_job_has_the_python_pin_and_the_gradle_free_ones_need_none(self):
        """Issue #336: the rule is fail-closed (any `gradlew` is python), so release-smoke has the pin too; wrapper and secrets run no Gradle."""
        ci = yaml_load.safe_load(fixture.read_single(ROOT))
        for job in ("release-smoke", "ui-part", "ui", "unit", "static", "pit", "screenshots"):
            self.assertTrue(any(is_use(s, "actions/setup-python@") for s in ci["jobs"][job]["steps"]), job)
        for job in ("wrapper", "secrets"):
            self.assertFalse(any(is_use(s, "actions/setup-python@") for s in ci["jobs"][job]["steps"]), job)
        self.assertEqual(c.problems(ROOT), [])

    def test_any_gradlew_command_needs_setup_python_not_only_a_fixed_task_list(self):
        """Issue #336: `./gradlew test`, `koverVerify`, `:app:check` and `-m` dry runs were not flagged (the build files run python3 Execs behind them)."""
        for command in (
            "./gradlew test",
            "./gradlew -m test",
            "./gradlew -m koverVerify",
            "./gradlew :app:check",
            "./gradlew build",
            "./gradlew --console=plain someNewAggregateTask",
            "bash -c './gradlew tasks'",
            "sh ./gradlew help",
            "gradle build",
            "gradle --console=plain test",
            "cd app && gradle check",
            '"$GITHUB_WORKSPACE/gradlew" testDebugUnitTest',
            "$PWD/gradlew test",
            "../gradlew detekt",
            "${{ github.workspace }}/gradlew test",
        ):
            with self.subTest(command):
                self.setUp()

                def add(w, command=command):
                    w["jobs"]["wrapper"]["steps"].append({"run": command})

                self.flagged(self.edit_yaml(CI, add), "wrapper", "setup-python")

    def test_a_gradle_command_with_the_pin_is_clean_and_a_path_that_only_looks_like_gradlew_is_not_gradle(self):
        def add(w):
            w["jobs"]["release-smoke"]["steps"].append({"run": "./gradlew test"})

        self.assertEqual([p for p in self.edit_yaml(CI, add) if "pinned" not in p and "unreadable" not in p], [])
        self.setUp()
        self.assertEqual(
            [
                p
                for p in self.edit_yaml(CI, lambda w: w["jobs"]["wrapper"]["steps"].append({"run": "echo gradlewish my-gradlew-notes"}))
                if "pinned" not in p and "unreadable" not in p
            ],
            [],
        )

    def test_a_job_that_calls_a_shell_script_that_runs_gradle_needs_setup_python(self):
        (self.root / "scripts/run_gradle_thing.sh").write_text("#!/usr/bin/env bash\n./gradlew test\n")

        def add(w):
            w["jobs"]["wrapper"]["steps"].append({"run": "scripts/run_gradle_thing.sh"})

        self.flagged(self.edit_yaml(CI, add), "wrapper", "setup-python")

    def test_the_gradle_python_rule_is_not_a_fixed_task_list(self):
        self.assertFalse(hasattr(c, "GRADLE_PYTHON_TASKS"))

    def test_the_build_files_still_run_python3_behind_gradle_tasks(self):
        """The reason for the fail-closed rule: python3 Execs sit behind ordinary Gradle tasks."""
        app = (ROOT / "app/build.gradle.kts").read_text()
        checks = (ROOT / "build-logic/src/main/kotlin/ModuleChecks.kt").read_text()
        self.assertIn('"python3"', app)
        self.assertIn('executable = "python3"', checks)

    def test_npm_ci_never_runs_install_scripts(self):
        self.flagged(self.edit(CI, "npm ci --ignore-scripts --silent", "npm ci --silent"), "npm ci", "ignore-scripts")
        self.flagged(self.edit(VERIFY, "npm ci --ignore-scripts --silent", "npm ci --silent"), "verify.sh", "ignore-scripts")

    def test_gitleaks_download_retries_and_stays_on_https(self):
        for flag in ("--proto =https ", "--proto-redir =https ", "--retry 5 "):
            with self.subTest(flag):
                self.setUp()
                self.flagged(self.edit(CI, flag, ""), "gitleaks", flag.split()[0])

    def test_gitleaks_uses_the_git_command_and_keeps_its_checksum(self):
        self.flagged(self.edit(CI, "./gitleaks git ", "./gitleaks detect "), "gitleaks", "git")
        self.setUp()
        self.flagged(self.edit(CI, "sha256sum -c -", "cat"), "gitleaks", "sha256sum")
        self.setUp()
        self.flagged(self.edit(CI, "./gitleaks git --redact --no-banner .", "./gitleaks git --source . --redact --no-banner"), "gitleaks", "--source")

    def test_every_action_is_pinned_by_sha_with_a_tag_comment(self):
        sha = "3d3c42e5aac5ba805825da76410c181273ba90b1"
        use = f"actions/checkout@{sha} # v7.0.1"
        for name in (CI, STATUS, CODEQL):
            for label, bad in (
                ("tag", "actions/checkout@v7"),
                ("branch", "actions/checkout@main"),
                ("short sha", "actions/checkout@3d3c42e # v7.0.1"),
                ("no comment", f"actions/checkout@{sha}"),
                ("comment without a version", f"actions/checkout@{sha} # latest"),
            ):
                with self.subTest(name=name, bad=label):
                    self.setUp()
                    self.flagged(self.edit(name, use, bad), "actions/checkout", "pinned")

    def test_the_codeql_workflow_exists(self):
        (self.root / CODEQL).unlink()
        self.flagged(c.problems(self.root), "codeql.yml", "missing")

    def test_codeql_runs_weekly_on_pushes_to_main_and_on_pull_requests(self):
        for label, change in (
            ("no schedule", lambda w: w[True].pop("schedule")),
            ("daily", lambda w: w[True].__setitem__("schedule", [{"cron": "17 4 * * *"}])),
            ("two schedules", lambda w: w[True]["schedule"].append({"cron": "0 5 * * 3"})),
            ("no push", lambda w: w[True].pop("push")),
            ("push to every branch", lambda w: w[True]["push"].__setitem__("branches", ["main", "dev"])),
            ("no pull_request", lambda w: w[True].pop("pull_request")),
        ):
            with self.subTest(label):
                self.setUp()
                self.flagged(self.edit_yaml(CODEQL, change), "codeql.yml", "trigger")

    def test_codeql_covers_exactly_the_four_languages_once(self):
        self.flagged(self.edit(CODEQL, "language: [actions, javascript-typescript, python]", "language: [actions, javascript-typescript]"), "python")
        self.setUp()
        four = "language: [actions, javascript-typescript, python, java-kotlin]"
        self.flagged(self.edit(CODEQL, "language: [actions, javascript-typescript, python]", four), "java-kotlin", "once")
        self.setUp()
        self.flagged(self.edit(CODEQL, "          languages: java-kotlin\n", "          languages: swift\n"), "java-kotlin")

    def test_java_kotlin_is_not_analysed_on_pull_requests(self):
        self.flagged(self.edit(CODEQL, "    if: github.event_name != 'pull_request'\n", ""), "java-kotlin", "pull_request")
        self.setUp()
        self.flagged(self.edit(CODEQL, "github.event_name != 'pull_request'", "github.event_name == 'push'"), "java-kotlin", "pull_request")

    def test_the_languages_without_a_build_run_on_pull_requests_and_build_nothing(self):
        name = "    name: analyze (${{ matrix.language }})\n"
        self.flagged(self.edit(CODEQL, name, name + "    if: github.event_name != 'pull_request'\n"), "analyze", "pull_request")
        self.setUp()
        self.flagged(self.edit(CODEQL, "          build-mode: none\n", "          build-mode: autobuild\n"), "analyze", "build-mode")
        self.setUp()
        self.flagged(self.edit(CODEQL, "          build-mode: none\n", ""), "analyze", "build-mode")

    def test_java_kotlin_builds_with_gradle_between_init_and_analyze(self):
        self.flagged(self.edit(CODEQL, "          build-mode: manual\n", "          build-mode: none\n"), "java-kotlin", "build-mode")
        self.setUp()
        self.flagged(self.edit(CODEQL, BUILD, "true"), "java-kotlin", "gradlew")

        def reorder(w):
            steps = w["jobs"]["analyze-java-kotlin"]["steps"]
            i = next(i for i, s in enumerate(steps) if "gradlew" in str(s.get("run")))
            steps.append(steps.pop(i))

        self.setUp()
        self.flagged(self.edit_yaml(CODEQL, reorder), "java-kotlin", "gradlew", "between")
        self.setUp()
        self.flagged(self.edit_yaml(CODEQL, lambda w: drop(w, "analyze-java-kotlin", "actions/setup-java@")), "java-kotlin", "setup-java")

    def test_codeql_jobs_have_the_least_permissions_that_upload_results(self):
        for label, change in (
            ("no permissions", lambda j: j.pop("permissions")),
            ("no security-events", lambda j: j["permissions"].pop("security-events")),
            ("read only", lambda j: j["permissions"].__setitem__("security-events", "read")),
            ("contents write", lambda j: j["permissions"].__setitem__("contents", "write")),
            ("extra", lambda j: j["permissions"].__setitem__("actions", "write")),
        ):
            for job in ("analyze", "analyze-java-kotlin"):
                with self.subTest(label, job=job):
                    self.setUp()
                    self.flagged(self.edit_yaml(CODEQL, lambda w, job=job, change=change: change(w["jobs"][job])), job, "permissions")

    def test_the_codeql_steps_share_one_pinned_version_and_the_jobs_have_a_timeout(self):
        sha = "536ab0cf61cdc964bbc218ac93b5274e7c297b2c"
        tail = " # v4.39.7\n        with:\n          category: /language:java-kotlin"
        self.flagged(self.edit(CODEQL, f"codeql-action/analyze@{sha}{tail}", f"codeql-action/analyze@{'a' * 40}{tail}"), "codeql-action", "one")
        self.setUp()
        self.flagged(self.edit(CODEQL, "    timeout-minutes: 45\n", ""), "analyze-java-kotlin", "timeout")

    def test_the_traced_gradle_build_never_reads_the_build_cache(self):
        """R1-01: a task restored FROM-CACHE starts no compiler, so CodeQL's tracer extracts nothing (gradle.properties turns the cache on)."""
        self.assertIn("org.gradle.caching=true", (ROOT / "gradle.properties").read_text())
        for label, run in (
            ("flag missing", "./gradlew -q --console=plain :app:assembleDebug"),
            ("cache turned back on", "./gradlew --no-build-cache --build-cache :app:assembleDebug"),
            ("property turned on", "./gradlew --no-build-cache -Dorg.gradle.caching=true :app:assembleDebug"),
        ):
            with self.subTest(label):
                self.setUp()
                self.flagged(self.edit(CODEQL, BUILD, run), "java-kotlin", "--no-build-cache")
        self.setUp()
        self.assertEqual(c.problems(self.root), [])

    def test_a_flow_style_or_odd_uses_cannot_bypass_the_pin_rule(self):
        """R1-02: `- { uses: actions/checkout@v4 }` is not a block-style line; anything the line rule cannot read fails closed."""
        step = "      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"
        for label, text, word in (
            ("flow style tag", "      - { uses: actions/checkout@v4 }\n", "unreadable"),
            ("flow style pinned", f"      - {{ uses: 'actions/checkout@{SHA}' }} # v7.0.1\n", "unreadable"),
            ("quoted", f"      - uses: 'actions/checkout@{SHA}' # v7.0.1\n", "pinned"),
            ("value on the next line", "      - uses:\n          actions/checkout@v4\n", "unreadable"),
            ("double-quoted key", '      - "uses": actions/checkout@v4\n', "unreadable"),
            ("single-quoted key", "      - 'uses': actions/checkout@v4\n", "unreadable"),
            ("hash in a flow value before uses", '      - { name: "a#b", uses: actions/checkout@v4 }\n', "unreadable"),
            ("job-level reusable workflow", None, "unreadable"),
        ):
            with self.subTest(label):
                self.setUp()
                if text is None:  # R2: a job that calls a reusable workflow has `uses` on the job, not on a step
                    reuse = (self.root / STATUS).read_text() + "  reuse: { uses: o/r/.github/workflows/w.yml@v1 }\n"
                    self.flagged(self.set_text(STATUS, reuse), "status.yml", word)
                    continue
                self.flagged(self.edit(STATUS, step, text + step), "status.yml", word)

    def test_the_only_codeql_pull_request_filter_is_the_ignore_list(self):
        """R1-03, M2-202: any other filter would silently skip the pull request analysis."""
        ignore = yaml_load.safe_load((ROOT / CODEQL).read_text())[True]["pull_request"].get("paths-ignore") or []
        for label, change in (
            ("branches", lambda p: p.__setitem__("branches", ["no-such-branch"])),
            ("branches-ignore", lambda p: p.__setitem__("branches-ignore", ["**"])),
            ("paths", lambda p: p.__setitem__("paths", ["docs/**"])),
            ("ignores everything", lambda p: p.__setitem__("paths-ignore", ["**"])),
            ("ignores python too", lambda p: p.__setitem__("paths-ignore", [*ignore, "**/*.py"])),
            ("one entry gone", lambda p: p.__setitem__("paths-ignore", ignore[1:])),
            ("no ignore list", lambda p: p.pop("paths-ignore", None)),
        ):
            with self.subTest(label):
                self.setUp()
                self.flagged(self.edit_yaml(CODEQL, lambda w, change=change: change(w[True]["pull_request"])), "codeql.yml", "trigger", "filter")

    def test_codeql_scans_every_push_to_main_unfiltered(self):
        """trace: M2-202"""
        for filt in ({"paths-ignore": ["**/*.md"]}, {"paths": ["**/*.py"]}, {"branches-ignore": ["dev"]}):
            with self.subTest(filt=filt):
                self.setUp()
                self.flagged(self.edit_yaml(CODEQL, lambda w, filt=filt: w[True]["push"].update(filt)), "codeql.yml", "trigger", "push")

    def test_the_codeql_pull_request_types_still_include_opened_synchronize_and_reopened(self):
        """R2-01: `types: [closed]` would run the pull request analysis only when a PR is closed."""
        for types in (["closed"], ["opened"], ["opened", "synchronize"], []):
            with self.subTest(types=types):
                self.setUp()
                found = self.edit_yaml(CODEQL, lambda w, types=types: w[True]["pull_request"].__setitem__("types", types))
                self.flagged(found, "codeql.yml", "trigger", "types")

    def test_the_traced_build_has_no_init_script_that_could_turn_the_cache_back_on(self):
        """R2-02: `gradle.startParameter.buildCacheEnabled = true` in an init script beats --no-build-cache."""
        for label, old, new in (
            ("-I", BUILD, BUILD + " -I on.init.gradle"),
            ("--init-script", BUILD, BUILD + " --init-script on.init.gradle"),
            ("init.d", BUILD, "cp on.init.gradle ~/.gradle/init.d/ && " + BUILD),
        ):
            with self.subTest(label):
                self.setUp()
                self.flagged(self.edit(CODEQL, old, new), "java-kotlin", "init")

    def test_verify_sh_runs_the_check_and_its_tests(self):
        self.flagged(self.edit(VERIFY, "step ci-hardening python3 -I scripts/check_ci_hardening.py\n", ""), "verify.sh", "check_ci_hardening.py")
        self.setUp()
        self.flagged(self.edit(VERIFY, f"step ci-hardening-tests {c.TESTS_CMD}\n", ""), "verify.sh", "test_check_ci_hardening.py")

    def test_ci_tasks_job_runs_the_check_and_its_tests(self):
        for cmd in ("python3 -I scripts/check_ci_hardening.py", "python3 -I scripts/test_check_ci_hardening.py"):
            with self.subTest(cmd):
                self.setUp()
                self.flagged(self.edit(CI, f"        run: {cmd}\n", "        run: 'true'\n"), "ci.yml", cmd)

    # M1-217.1: what scripts/check_debug_apk.py froze about ci.yml and the secrets, kept when M1-217 deletes that script (review R1-02 on #742).
    def put_step(self, job, step):
        return self.edit_yaml(CI, lambda w: w["jobs"][job]["steps"].append(step))

    def test_no_ci_job_names_a_secret(self):
        env = {"K": "${{ secrets.PLAY_UPLOAD_KEYSTORE_B64 }}"}
        cases = {
            "a step env": lambda w: w["jobs"]["static"]["steps"].append({"name": "x", "env": env, "run": "true"}),
            "a run line": lambda w: w["jobs"]["static"]["steps"].append({"name": "x", "run": "echo ${{ secrets.ANY_NAME }}"}),
            "a step `if`": lambda w: w["jobs"]["static"]["steps"].append({"name": "x", "if": "secrets.ANY_NAME != ''", "run": "true"}),
            "a job env": lambda w: w["jobs"]["static"].update(env=env),
            "the unit job's own env": lambda w: w["jobs"]["unit"].update(env=env),
            "the workflow env": lambda w: w["env"].update(env),
            "a `with` value": lambda w: w["jobs"]["tasks"]["steps"].append({"uses": f"actions/cache@{SHA}", "with": {"key": "${{ secrets.ANY_NAME }}"}}),
            "secrets: inherit": lambda w: w["jobs"]["static"].update(secrets="inherit"),
            "the whole context": lambda w: w["jobs"]["static"]["steps"].append({"name": "x", "run": "echo '${{ toJSON(secrets) }}'"}),
            "an index": lambda w: w["jobs"]["static"]["steps"].append({"name": "x", "run": "echo ${{ secrets['ANY_NAME'] }}"}),
            # M1-217 (R2-01 on #742): the unit job's steps are scanned too. Not an APK secret name, so debug_apk_problems cannot be what flags them.
            "a unit step env": lambda w: w["jobs"]["unit"]["steps"].append({"name": "x", "env": env, "run": "true"}),
            "a unit step run line": lambda w: w["jobs"]["unit"]["steps"].append({"name": "x", "run": "echo ${{ secrets.ANY_NAME }}"}),
            "a unit step `with`": lambda w: w["jobs"]["unit"]["steps"].append({"uses": f"actions/cache@{SHA}", "with": {"key": "${{ secrets.ANY_NAME }}"}}),
        }
        for name, change in cases.items():
            with self.subTest(name):
                self.setUp()
                self.flagged(self.edit_yaml(CI, change), "ci.yml", "needs none")
        self.setUp()
        self.assertEqual([p for p in c.problems(self.root) if "secret" in p], [])

    def test_the_guards_workflow_names_no_secret_at_any_level(self):  # R1-01 on #1304: it runs repository scripts on pull requests, as ci.yml does
        env = {"T": "${{ secrets.GITHUB_TOKEN }}"}
        cases = {
            "the workflow env": lambda w: w.update(env=env),
            "the workflow defaults": lambda w: w.update(defaults={"run": {"shell": "${{ secrets.ANY_NAME }}"}}),
            "the job env": lambda w: w["jobs"]["guards"].update(env=env),
            "a step env": lambda w: w["jobs"]["guards"]["steps"].append({"name": "x", "env": env, "run": "true"}),
            "a step `if`": lambda w: w["jobs"]["guards"]["steps"].append({"name": "x", "if": "secrets.ANY_NAME != ''", "run": "true"}),
            "secrets: inherit": lambda w: w["jobs"]["guards"].update(secrets="inherit"),
        }
        for name, change in cases.items():
            with self.subTest(name):
                self.setUp()
                self.flagged(self.edit_yaml(GUARDS, change), "guards.yml", "needs none")

    def test_the_other_workflows_name_the_apk_secrets_nowhere_but_play_internal_for_google_services(self):
        for context_name in ("TALLY_TEST_KEYSTORE_B64", "TALLY_TEST_KEYSTORE_PASSWORD", "GOOGLE_SERVICES_JSON"):
            for name in (STATUS, CODEQL):
                with self.subTest((context_name, name)):
                    self.setUp()
                    found = self.edit(name, "jobs:\n", f"jobs:\n  zz:\n    runs-on: x\n    env:\n      K: ${{{{ secrets.{context_name} }}}}\n    steps: []\n")
                    self.flagged(found, name.rsplit("/", 1)[1], "secret")
        self.setUp()  # context property names are case-insensitive
        lower = "jobs:\n  zz:\n    runs-on: x\n    env:\n      K: ${{ secrets.tally_test_keystore_b64 }}\n    steps: []\n"
        self.flagged(self.edit(STATUS, "jobs:\n", lower), "status.yml", "secret")
        for text in ("- [", "- a list\n"):  # an unreadable or non-mapping workflow cannot be shown clean
            with self.subTest(text):
                self.setUp()
                (self.root / PAGES).write_text(text)  # the other rules read every workflow too, so ask this one directly
                self.flagged(c.other_workflow_context_problems(self.root), "pages.yml", "secret")
        self.setUp()
        gs = "          GOOGLE_SERVICES_JSON: ${{ secrets.GOOGLE_SERVICES_JSON }}\n"
        self.flagged(self.edit(PLAY, gs, gs + "          T: ${{ secrets.TALLY_TEST_KEYSTORE_B64 }}\n"), "play-internal.yml", "secret")
        self.setUp()
        self.flagged(self.edit(STATUS, "jobs:\n", "jobs:\n  zz:\n    runs-on: x\n    secrets: inherit\n"), "status.yml", "secret")
        self.setUp()
        whole = "jobs:\n  zz:\n    runs-on: x\n    env:\n      K: ${{ toJSON(secrets) }}\n    steps: []\n"
        self.flagged(self.edit(STATUS, "jobs:\n", whole), "status.yml", "secret")
        # Other secrets (GITHUB_TOKEN, the Play upload key in play-internal.yml) and GOOGLE_SERVICES_JSON in play-internal.yml stay fine.
        self.setUp()
        self.assertEqual([p for p in c.problems(self.root) if "secret" in p], [])

    def test_the_workflow_keeps_read_only_permissions_and_no_unit_job_override(self):
        self.flagged(self.edit_yaml(CI, lambda w: w.pop("permissions")), "ci.yml", "permissions")
        self.setUp()
        self.flagged(self.edit_yaml(CI, lambda w: w["permissions"].update(contents="write")), "ci.yml", "permissions")
        self.setUp()
        self.flagged(self.edit_yaml(CI, lambda w: w["jobs"]["unit"].update(permissions={"contents": "read"})), "ci.yml", "permissions")

    def test_ci_triggers_on_pull_request_and_pushes_to_main_only(self):
        def trigger(w):
            w.setdefault("on", w.pop(True, None))

        for change in (
            lambda w: w["on"].update(pull_request_target={}),
            lambda w: w["on"].update(release={}),
            lambda w: w["on"].pop("pull_request"),
            lambda w: w["on"]["push"].update(branches=["main", "dev"]),
        ):
            with self.subTest(change):
                self.setUp()
                self.flagged(self.edit_yaml(CI, lambda w, change=change: (trigger(w), change(w))), "ci.yml", "trigger")

    # trace: M2-193
    def test_main_is_tested_one_run_at_a_time_and_only_a_pr_run_is_cancelled(self):
        # M2-193 (owner decision 7985426907): one group for the pushes to main, so GitHub finishes the running one and keeps only the newest
        # waiting one; a new push to a PR still cancels its old run.
        pr_only = "${{ github.event_name == 'pull_request' }}"
        self.assertEqual(c.CONCURRENCY, {"group": "ci-${{ github.ref }}", "cancel-in-progress": pr_only})
        per_run = "ci-${{ github.event_name == 'pull_request' && github.ref || github.run_id }}"
        for change in (
            lambda w: w.pop("concurrency"),
            lambda w: w["concurrency"].update({"group": per_run, "cancel-in-progress": True}),  # every merge its own run again (M2-137)
            lambda w: w["concurrency"].update(group=per_run),
            lambda w: w["concurrency"].update(group="ci-${{ github.sha }}"),
            lambda w: w["concurrency"].update(group="ci-${{ github.workflow }}"),  # every PR in one group
            lambda w: w["concurrency"].update({"cancel-in-progress": True}),  # the next merge would cancel the running run on main
            lambda w: w["concurrency"].update({"cancel-in-progress": False}),  # a new push to a PR still replaces its old run
            lambda w: w["concurrency"].update({"cancel-in-progress": "${{ github.event_name != 'pull_request' }}"}),
            lambda w: w["concurrency"].pop("cancel-in-progress"),
            lambda w: w["concurrency"].update(queue="max"),  # would keep every waiting run
            lambda w: w["jobs"]["ui"].update(concurrency={"group": "ui", "cancel-in-progress": True}),
            lambda w: w["jobs"]["ui"].update(concurrency="ui"),
        ):
            with self.subTest(change):
                self.setUp()
                self.flagged(self.edit_yaml(CI, change), "ci.yml", "concurrency")

    def test_only_the_unit_the_screenshots_and_the_ui_part_jobs_upload_an_artifact(self):
        upload = {"uses": f"actions/upload-artifact@{SHA}", "with": {"name": "x", "path": "y"}}
        self.flagged(self.edit_yaml(CI, lambda w: w["jobs"]["static"]["steps"].append(upload)), "ci.yml", "artifact upload")
        self.setUp()
        self.flagged(self.edit_yaml(CI, lambda w: w["jobs"]["screenshots"]["steps"].append(upload)), "ci.yml", "artifact upload")
        self.setUp()
        # The ui-part job has its failure-only report upload (M2-97) and the coverage of a half (M2-260); a third, and one on `ui`, is flagged.
        self.flagged(self.edit_yaml(CI, lambda w: w["jobs"]["ui-part"]["steps"].append(upload)), "ci.yml", "artifact upload")
        self.setUp()
        self.flagged(self.edit_yaml(CI, lambda w: w["jobs"]["ui"]["steps"].append(upload)), "ci.yml", "artifact upload")
        self.setUp()
        other_case = {**upload, "uses": f"Actions/Upload-Artifact@{SHA}"}
        self.flagged(self.edit_yaml(CI, lambda w: w["jobs"]["tasks"]["steps"].append(other_case)), "ci.yml", "artifact upload")
        self.setUp()  # R2-02 on #1304: the guards job left ci.yml, the rule did not
        self.flagged(self.edit_yaml(GUARDS, lambda w: w["jobs"]["guards"]["steps"].append(upload)), "guards.yml", "artifact upload")

    def test_the_report_upload_comes_after_the_unit_tests_so_failure_sees_them(self):
        def move(w):
            steps = w["jobs"]["unit"]["steps"]
            report = next(s for s in steps if s.get("if") == "failure()")
            steps.remove(report)
            steps.insert(0, report)

        self.flagged(self.edit_yaml(CI, move), "ci.yml", "test report")

    def test_the_report_upload_is_the_frozen_mapping(self):
        for key, value in (("name", "other"), ("path", "app/build/outputs/apk/debug/*.apk"), ("retention-days", 30), ("if-no-files-found", "error")):
            with self.subTest(key):
                self.setUp()

                def change(w, key=key, value=value):
                    step = next(s for s in w["jobs"]["unit"]["steps"] if s.get("if") == "failure()")
                    step["with"][key] = value

                self.flagged(self.edit_yaml(CI, change), "ci.yml", "test report")
        self.setUp()

        def continue_on_error(w):
            next(s for s in w["jobs"]["unit"]["steps"] if s.get("if") == "failure()")["continue-on-error"] = True

        self.flagged(self.edit_yaml(CI, continue_on_error), "ci.yml", "test report")

    def test_unit_conditions_ok_allows_only_the_frozen_report_upload_as_a_conditional_step(self):
        def unit(*extra, **job):
            return yaml.safe_dump({"jobs": {"unit": {"steps": [{"run": "x"}, c.EXPECTED_REPORTS, *extra], **job}}})

        self.assertTrue(c.unit_conditions_ok(unit()))
        conditional = ({"if": "github.event_name == 'push'", "run": "x"}, {"if": "failure()", "run": "x"}, {"continue-on-error": True, "run": "x"})
        for extra in (*conditional, c.EXPECTED_REPORTS):
            with self.subTest(extra):
                self.assertFalse(c.unit_conditions_ok(unit(extra)))
        self.assertFalse(c.unit_conditions_ok(unit(**{"if": "false"})))
        self.assertFalse(c.unit_conditions_ok(unit(**{"continue-on-error": True})))
        self.assertFalse(c.unit_conditions_ok(yaml.safe_dump({"jobs": {"unit": {"steps": [{"run": "x"}]}}})))
        self.assertFalse(c.unit_conditions_ok("jobs: [1"))
        self.assertFalse(c.unit_conditions_ok("jobs: {}"))
        mutated = {**c.EXPECTED_REPORTS, "with": {**c.EXPECTED_REPORTS["with"], "retention-days": 30}}
        self.assertFalse(c.unit_conditions_ok(yaml.safe_dump({"jobs": {"unit": {"steps": [mutated]}}})))

    # M1-217 (owner decision 7522837739 item 2 on #663): the Play internal build is the only install channel, so CI builds no APK to download.
    def test_ci_builds_and_uploads_no_debug_apk_and_reads_no_test_key(self):
        keystore_use = {"env": {"K": "${{ secrets.TALLY_TEST_KEYSTORE_B64 }}"}, "run": "true"}
        upload = {"uses": f"actions/upload-artifact@{SHA}", "with": {"name": "tally-debug-${{ github.sha }}", "path": "app/build/outputs/apk/debug/*.apk"}}
        cases = {
            "TALLY_TEST_KEYSTORE": keystore_use,
            "GOOGLE_SERVICES_JSON": {"env": {"G": "${{ secrets.GOOGLE_SERVICES_JSON }}"}, "run": "true"},
            "android.injected.signing": {"run": "./gradlew -Pandroid.injected.signing.store.file=x :app:assembleDebug"},
            "tally-debug": upload,
            "artifact upload": {**upload, "uses": f"Actions/Upload-Artifact@{SHA}", "with": {"name": "x", "path": "y"}},
        }
        for word, step in cases.items():
            with self.subTest(word):
                self.setUp()
                self.flagged(self.edit_yaml(CI, lambda w, step=step: w["jobs"]["unit"]["steps"].append(step)), "ci.yml", word)

    def test_no_workflow_file_names_the_test_keystore_and_the_readme_has_no_debug_apk_section(self):
        self.flagged(self.edit(STATUS, "jobs:\n", "jobs:\n  # TALLY_TEST_KEYSTORE_B64 once signed the debug APK\n"), "status.yml", "TALLY_TEST_KEYSTORE")
        self.setUp()
        self.flagged(self.set_text(README, "# Tally\n\n## Debug APK\n\nDownload it.\n"), "README.md", "Debug APK")

    def test_the_adr_records_the_checksum_only_decision(self):
        self.flagged(self.set_text(ADR, "# ADR 0003\n"), "ADR", "verify-signatures")
        (self.root / ADR).unlink()
        self.flagged(c.problems(self.root), "ADR")


def is_use(step, prefix):
    return isinstance(step, dict) and str(step.get("uses", "")).startswith(prefix)


def setup(workflow, job, prefix):
    return next(s for s in workflow["jobs"][job]["steps"] if is_use(s, prefix))


def set_with(job, prefix, key, value):
    def change(workflow):
        setup(workflow, job, prefix).setdefault("with", {})[key] = value

    return change


def drop_run(workflow, job, command):
    workflow["jobs"][job]["steps"] = [s for s in workflow["jobs"][job]["steps"] if s.get("run") != command]


def drop(workflow, job, prefix):
    workflow["jobs"][job]["steps"] = [s for s in workflow["jobs"][job]["steps"] if not is_use(s, prefix)]


def runner_job(*lines, header=None, after="", before="", run="run: |"):
    """A job whose one step is the runner step of M2-224, with `lines` as its list."""
    body = "".join(f"          {ln}\n" for ln in (header or ci_jobs.RUNNER, *lines, "EOF"))
    return f"jobs:\n  tasks:\n    steps:\n      - name: script tests\n{before}        {run}\n{body}{after}  next:\n    steps: []\n"


def runs(text):
    return [s.get("run") for s in yaml_load.safe_load(text)["jobs"]["tasks"]["steps"]]


# The checkers that ask for a command of the `tasks` job, and the test file whose command each asks for.
TASKS_CHECKERS = {
    "check_ci_hardening": "test_check_ci_hardening",
    "check_nix_shell": "test_check_nix_shell",
    "check_pages_deploy": "test_pages_deploy",
    "check_pit_config": "test_check_pit_config",
    "check_play_internal": "test_check_play_internal",
    "check_release_smoke": "test_check_release_smoke",
    "check_rules_deploy": "test_rules_deploy",
    "check_screenshots": "test_screenshots",
    "check_startup_workflow": "test_check_startup_workflow",
    "check_ui_emulators": "test_check_ui_emulators",
}


class RunnerList(unittest.TestCase):
    """The `tasks` job lists its commands in one step, which the checks read as one `run:` step per command. trace: M2-224"""

    setUp, edit, flagged = Rules.setUp, Rules.edit, Rules.flagged

    def test_the_runner_step_reads_as_one_step_per_command(self):
        text = runner_job("python3 -I scripts/a.py", "# a comment", "", "python3 -I scripts/b.py --check")
        self.assertEqual(runs(ci_jobs.expand(text)), ["python3 -I scripts/a.py", "python3 -I scripts/b.py --check"])
        self.assertEqual(ci_jobs.expand(ci_jobs.expand(text)), ci_jobs.expand(text))
        followed = runner_job("python3 -I scripts/a.py", after="\n      # next\n      - run: echo done\n")
        self.assertEqual(runs(ci_jobs.expand(followed)), ["python3 -I scripts/a.py", "echo done"])

    def test_any_other_form_of_the_step_is_left_as_it_is(self):
        line = "python3 -I scripts/a.py"
        forms = {
            "if after": runner_job(line, after="        if: false\n"),
            "if after a blank line": runner_job(line, after="\n        if: false\n"),
            "if after a line with a tab": runner_job(line, after="\t\n        if: false\n"),
            "if before": runner_job(line, before="        if: false\n"),
            "continue-on-error": runner_job(line, after="        continue-on-error: true\n"),
            "shell": runner_job(line, after="        shell: cat {0}\n"),
            "env": runner_job(line, after="        env:\n          X: 1\n"),
            "a command after the list": runner_job(line, after="          true\n"),
            "one at a time": runner_job(line, header=ci_jobs.RUNNER.replace("--jobs 4", "--jobs 1")),
            "softened": runner_job(line, header=ci_jobs.RUNNER + " || true"),
            "another program": runner_job(line, header=ci_jobs.RUNNER.replace("python3", "echo")),
            "folded": runner_job(line, run="run: >"),
            "no end": runner_job(line).replace("          EOF\n", ""),
            "ended early, then exit": runner_job(line, "EOF", "exit 0", "python3 -I scripts/b.py"),
            "ended early, then a command": runner_job(line, "EOF", "true"),
            "ended early twice": runner_job("EOF", line),
            # A list line that is not a plain script command: a check could then read another command than the runner runs.
            "an install beside the tests": runner_job("pip install -r scripts/requirements-ci.txt", line),
            "another interpreter": runner_job("node scripts/a.mjs"),
            "a comment after a command": runner_job(f"{line} # off"),
            "a yaml mapping": runner_job(f"{line} a: b"),
            # `expand` drops these lines, and GitHub fills an expression in there too.
            "an expression in a list comment": runner_job("# ${{ secrets.ANY_NAME }}", line),
            "an expression in the name": runner_job(line).replace("script tests", "script tests ${{ secrets.ANY_NAME }}"),
            # A quoted name reads its escapes (here to `${{`) and may run on over the lines below (here the whole list).
            "an escaped expression in a quoted name": runner_job(line).replace("script tests", '"script tests $\\x7B{ secrets.ANY_NAME }}"'),
            "a quoted name over the list": runner_job(line, after='      - # "\n        run: echo nothing\n').replace("script tests", '"x'),
            # PyYAML ends a line at these too, so the step would carry an `if:` the pattern does not see.
            **{f"a key behind {c!r}": runner_job(line).replace("script tests", f"script tests{c}        if: false") for c in "\x85\u2028\u2029"},
        }
        for name, text in forms.items():
            with self.subTest(name):
                self.assertEqual(ci_jobs.expand(text), text)

    def test_an_expression_where_expand_drops_text_is_still_reported(self):
        listed = (ROOT / CI).read_text()
        line = "          python3 -I scripts/test_check_ci_hardening.py\n"
        name = re.search(r"- name: [^\n]*(?=\n        run: \|\n          " + re.escape(ci_jobs.RUNNER) + ")", listed)[0]
        for expression in ("${{ secrets.ANY_NAME }}", "${{ toJSON(secrets) }}"):
            for old, new in ((line, f"          # {expression}\n{line}"), (name, f"{name} {expression}")):
                with self.subTest(new):
                    self.assertEqual(listed.count(old), 1, old)
                    (self.root / CI).write_text(listed.replace(old, new))
                    self.assertTrue(any("ci.yml names a secret" in p for p in c.ci_context_problems(self.root)))

    def test_every_checker_of_the_tasks_job_reads_the_list(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for entry in ROOT.iterdir():
                if entry.name in ("scripts", ".github"):
                    shutil.copytree(entry, root / entry.name)
                else:
                    (root / entry.name).symlink_to(entry)
            listed = (ROOT / CI).read_text()
            for checker, test in TASKS_CHECKERS.items():
                line = f"          python3 -I scripts/{test}.py\n"
                self.assertEqual(listed.count(line), 1, line)
                for dropped in (False, True):
                    with self.subTest(checker, dropped=dropped):
                        (root / CI).write_text(listed.replace(line, "") if dropped else listed)
                        script = str(root / f"scripts/{checker}.py")
                        done = subprocess.run([sys.executable, "-I", script], cwd=root, capture_output=True, text=True, check=False)
                        out = done.stdout + done.stderr
                        if dropped:
                            self.assertEqual(done.returncode, 1, out)
                            self.assertIn(f"scripts/{test}.py", out)
                        else:
                            self.assertEqual(done.returncode, 0, out)

    def test_a_cancel_sent_to_the_steps_shell_reaches_the_runner(self):
        with tempfile.TemporaryDirectory() as tmp:
            mark, child = Path(tmp) / "pid", Path(tmp) / "child.py"
            child.write_text(f"import os, time\nopen({str(mark)!r}, 'w').write(str(os.getpid()))\ntime.sleep(30)\n")
            script = Path(tmp) / "step.sh"
            script.write_text(f"{ci_jobs.RUNNER}\npython3 -I {child}\nEOF\n")
            shell = subprocess.Popen(["bash", "-e", str(script)], cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
            self.addCleanup(shell.kill)
            end = time.time() + 20
            while not (mark.exists() and mark.read_text()) and time.time() < end:
                time.sleep(0.02)
            shell.send_signal(signal.SIGINT)
            out = shell.communicate(timeout=20)[0]
        self.assertEqual(shell.returncode, 1, out)
        self.assertIn("stopped by SIGINT", out)

    def test_the_tasks_job_runs_its_commands_through_the_runner(self):
        ci = (ROOT / CI).read_text()
        self.assertEqual(ci.count(ci_jobs.RUNNER), 1)
        commands = [r for r in runs(ci_jobs.expand(ci)) if r and r.startswith("python3 -I scripts/")]
        self.assertGreater(len(commands), 80)
        self.assertEqual(len(commands), len(set(commands)))
        outside = [r for r in runs(ci) if r and r.startswith("python3 -I scripts/") and "\n" not in r]
        self.assertEqual(outside, [ALONE], "a script test runs outside the list")

    def test_a_command_that_shares_a_file_with_one_in_the_list_runs_alone_before_it(self):
        # In CI's depth-1 checkout `tasks.py validate` fetches the base and then reads .git/FETCH_HEAD, and test_merge_ready.py's
        # `git fetch` in the same checkout rewrites that file.
        steps = runs((ROOT / CI).read_text())
        listed = next((i for i, r in enumerate(steps) if r and r.startswith(ci_jobs.RUNNER)), None)
        self.assertIsNotNone(listed, "the tasks job has no runner step")
        self.assertIn(ALONE, steps[:listed])
        self.assertNotIn(ALONE, steps[listed].splitlines())

    def test_a_command_taken_out_of_the_list_is_reported(self):
        self.flagged(self.edit_raw(f"          {c.CHECK_CMD}\n", ""), "tasks job has no step running", c.CHECK_CMD)

    def test_a_softened_runner_step_is_reported(self):
        self.flagged(self.edit_raw("          EOF\n", "          EOF\n        continue-on-error: true\n"), "tasks job has no step running", c.CHECK_CMD)

    def edit_raw(self, old, new):
        """Like edit, on ci.yml as it is in the repository (setUp's copy has the list already read)."""
        shutil.copy(ROOT / CI, self.root / CI)
        return self.edit(CI, old, new)


ALONE = "python3 -I scripts/tasks.py validate"


class SlowWorkflow(unittest.TestCase):
    """ci-slow.yml, the workflow ci.yml calls on a push to main and a ready PR starts by itself. trace: M2-206"""

    setUp, edit, flagged = Rules.setUp, Rules.edit, Rules.flagged

    def moved(self, old="", new="", name=fixture.SLOW):
        self.setUp()
        fixture.move(self.root)
        return self.edit(name, old, new) if old else c.problems(self.root)

    def test_a_job_is_found_in_exactly_one_of_the_two_workflows(self):
        files = {"ci.yml": "jobs:\n  a: {}\n  b: {}\n", "ci-slow.yml": "jobs:\n  b: {}\n  c: {}\n"}
        self.assertEqual(ci_jobs.find(files, "a"), ("ci.yml", files["ci.yml"], []))
        self.assertEqual(ci_jobs.find(files, "c"), ("ci-slow.yml", files["ci-slow.yml"], []))
        for job, where in (("b", "both ci.yml and ci-slow.yml"), ("d", "neither ci.yml nor ci-slow.yml")):
            self.assertEqual(ci_jobs.find(files, job), ("ci.yml", "", [f"job {job} is in {where}: it must be in exactly one"]))
        self.assertEqual(ci_jobs.duplicates(files), ["b"])
        self.assertEqual(sorted(ci_jobs.read(ROOT)), sorted(p.name for p in (ROOT / WORKFLOW_DIR).glob("ci*.yml")))

    def test_every_rule_of_ci_yml_holds_in_the_slow_workflow(self):
        pit = "  pit:\n    name: pit\n"
        step = "      - name: mutation tests"
        cases = (
            ("    timeout-minutes: 30\n", "", "ci-slow.yml job pit", "timeout-minutes"),  # pit is its first job
            ("uses: actions/setup-python@", "uses: actions/cache@", "ci-slow.yml job pit", "setup-python"),
            (pit, pit + "    env:\n      T: ${{ secrets.T }}\n", "ci-slow.yml names a secret"),
            (pit, pit + "    env:\n      T: tally-debug\n", "ci-slow.yml: names tally-debug"),
            (pit, pit + "    permissions:\n      contents: write\n", "ci-slow.yml", "with none on a job"),
            (pit, pit + "    concurrency: x\n", "ci-slow.yml concurrency"),
            ("  contents: read\n", "  contents: write\n", "ci-slow.yml", "permissions: contents: read"),
            ("group: ci-slow-", "group: ci-", "ci-slow.yml concurrency"),
            ("cancel-in-progress: ${{ github.event_name == 'pull_request' }}", "cancel-in-progress: true", "ci-slow.yml concurrency"),
            (", ready_for_review]", "]", "ci-slow.yml trigger"),
            ("  workflow_call:\n", "", "ci-slow.yml trigger"),
            ("  workflow_call:\n", "  workflow_call:\n  push:\n    branches: [main]\n", "ci-slow.yml trigger"),
            ("    types: [", "    paths: [docs]\n    types: [", "ci-slow.yml trigger"),
            ("daemon=false", "daemon=true", "ci-slow.yml `env`"),
            (step, "      - uses: actions/upload-artifact@v7\n" + step, "ci-slow.yml: artifact upload"),
        )
        self.assertEqual(self.moved(), [])
        for old, new, *words in cases:
            with self.subTest(new=new or old, words=words):
                self.flagged(self.moved(old, new), *words)

    def test_neither_workflow_has_another_top_level_key_or_defaults_on_a_job(self):
        for name in (fixture.CI, fixture.SLOW):
            for key in ("defaults: {run: {shell: 'true {0}'}}\n", "run-name: x\n"):  # the first makes every `run` step do nothing
                with self.subTest(name=name, key=key):
                    self.flagged(self.moved("jobs:\n", key + "jobs:\n", name), f"{name.rsplit('/', 1)[1]}: top-level key `{key.split(':')[0]}`")
            with self.subTest(name=name, on="a job"):
                job = "wrapper" if name == fixture.CI else "pit"
                old = f"  {job}:\n    name: {job}\n"
                self.flagged(self.moved(old, old + "    defaults: {run: {shell: 'true {0}'}}\n", name), f"{name.rsplit('/', 1)[1]} job {job}: `defaults`")

    def test_ci_yml_must_call_the_slow_workflow_exactly_so(self):
        caller = "    if: github.event_name == 'push'\n    uses: $/.github/workflows/ci-slow.yml\n"
        cases = (
            (fixture.CALLER, ""),
            (caller, caller + "    secrets: inherit\n"),
            (caller, caller.replace("push", "pull_request")),
            (caller, caller.replace("    if: github.event_name == 'push'\n", "")),
            (caller, caller.replace("ci-slow.yml", "guards.yml")),
            (caller, caller.replace("$/", "./")),  # zizmor refuses it (self-repository)
            (fixture.CALLER, fixture.CALLER.replace("  slow:", "  later:")),
        )
        for old, new in cases:
            with self.subTest(new=new):
                self.flagged(self.moved(old, new, fixture.CI), "ci.yml must call ci-slow.yml")

    def test_no_job_in_both_no_other_call_and_the_call_needs_the_file(self):
        again = fixture.CALLER + fixture.CALLER.replace("  slow:", "  again:")
        self.flagged(self.moved(fixture.CALLER, again, fixture.CI), "ci.yml job again", "timeout")
        self.moved()
        fixture.copy_job(self.root, "pit")
        self.flagged(c.problems(self.root), "job pit is in both")
        (self.root / fixture.SLOW).unlink()
        self.flagged(c.problems(self.root), "ci.yml job slow", "timeout-minutes")

    def test_the_slow_workflow_holds_exactly_the_jobs_a_draft_skips(self):
        words = "ci-slow.yml must hold exactly the jobs a draft skips"
        self.setUp()
        fixture.move(self.root, "pit")  # marking a PR ready would then leave the other four skipped
        self.flagged(c.problems(self.root), words)
        extra = "jobs:\n  fake:\n    name: static\n    runs-on: ubuntu-latest\n    timeout-minutes: 5\n"
        for old, new in (("jobs:\n", extra), ("    name: pit\n", "    name: static\n")):  # a stand-in for a required check
            with self.subTest(new=new):
                self.flagged(self.moved(old, new), words)
        with self.subTest("no ui-part"):  # M2-260: `ui` waits for it
            self.setUp()
            fixture.move(self.root, *(j for j in fixture.SLOW_JOBS if j != "ui-part"))
            self.flagged(c.problems(self.root), words)


class Cli(unittest.TestCase):
    def test_exit_status_is_zero_on_the_repository(self):
        done = subprocess.run([sys.executable, "-I", str(ROOT / "scripts/check_ci_hardening.py")], cwd=ROOT, capture_output=True, text=True, check=False)
        self.assertEqual((done.returncode, done.stdout), (0, ""), done.stderr)


if __name__ == "__main__":
    unittest.main()
