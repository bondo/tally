"""Tests for M0.5-07: ruff check (E,F,W,B,UP,SIM) and mypy (default) over scripts/, via scripts/lint_python.sh.
Wiring (config, pinned tools, verify.sh, CI, CODEOWNERS) has negative cases; the behaviour tests run the real script on
deliberate violations and check that it fails for the right rule, and on clean code and check that it passes.
Needs the pinned tools installed: pip install --require-hashes -r scripts/requirements-lint.txt. Run: python3 -I scripts/test_lint_python.py"""

import os
import re
import subprocess
import tempfile
import tomllib
import unittest
from typing import Any

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
SCRIPT = os.path.join(ROOT, "scripts", "lint_python.sh")
RULES = ["E", "F", "W", "B", "UP", "SIM"]
LINT_CMD = "./scripts/lint_python.sh"
TEST_CMD = "python3 -I scripts/test_lint_python.py"
PIN = re.compile(r"^[A-Za-z0-9_.-]+==[0-9][0-9A-Za-z.]*$")
LOCK_PIN = re.compile(r"^([A-Za-z0-9_.-]+)==([0-9][0-9A-Za-z.]*) \\$")  # a pip-compile --generate-hashes entry: name==X.Y.Z, then the hash lines
INSTALL_LINT = "pip install --require-hashes -r scripts/requirements-lint.txt"
HASH = "--hash=sha256:" + "0123456789abcdef" * 4
CLEAN = "def add(a: int, b: int) -> int:\n    return a + b\n"
# One deliberate violation per selected rule family, and one for mypy. Each must fail the script and name its rule.
VIOLATIONS = {
    "F401": "import os\n",
    "E711": "def f(x: int | None) -> bool:\n    return x == None\n",
    "W291": "x = 1  \n",
    "B006": "def f(a: list[int] = []) -> list[int]:\n    return a\n",
    "UP006": "from typing import List\n\n\ndef f(a: List[int]) -> int:\n    return len(a)\n",
    "SIM108": "def f(c: bool) -> int:\n    if c:\n        r = 1\n    else:\n        r = 2\n    return r\n",
    "[assignment]": 'x: int = "not an int"\n',
}


def read(*parts: str) -> str:
    with open(os.path.join(ROOT, *parts), encoding="utf-8") as f:
        return f.read()


def active_lines(text: str) -> list[str]:
    return [ln.strip() for ln in text.splitlines() if ln.strip() and not ln.strip().startswith("#")]


def runs(text: str, command: str) -> bool:
    """True if an active line is exactly the command as a verify.sh `step <name> <cmd>` or a workflow `run: <cmd>`."""
    pattern = re.compile(rf"^(?:step\s+[\w-]+\s+|(?:-\s+)?run:\s+){re.escape(command)}$")
    return any(pattern.match(ln) for ln in active_lines(text))


def top_level_step(text: str, command: str) -> bool:
    """Like runs(), but the line must not be indented, so a step moved into the --fast branch does not count."""
    return runs("\n".join(ln for ln in text.splitlines() if ln == ln.lstrip()), command)


def job(text: str, name: str) -> str | None:
    m = re.search(rf"^  {re.escape(name)}:\n(.*?)(?=^  [A-Za-z][\w-]*:\n|\Z)", text, re.S | re.M)
    return m.group(1) if m else None


def explicit_owners(codeowners: str, path: str) -> list[str] | None:
    for ln in active_lines(codeowners):
        parts = ln.split()
        if parts and parts[0] == "/" + path:
            return parts[1:]
    return None


def ruff_config_problems(cfg: dict[str, Any]) -> list[str]:
    """Allowlist check of a parsed ruff.toml: anything other than the agreed settings is a problem
    (a denylist would miss include, exclude, force-exclude, a huge line-length and whatever ruff adds next)."""
    problems = []
    if set(cfg) != {"line-length", "target-version", "lint"}:
        problems.append(f"top-level keys are {sorted(cfg)}")
    if cfg.get("line-length") != 160:
        problems.append(f"line-length is {cfg.get('line-length')!r}, not 160")
    if cfg.get("target-version") != "py312":
        problems.append(f"target-version is {cfg.get('target-version')!r}, not py312")
    lint_cfg = cfg.get("lint", {})
    if set(lint_cfg) != {"select"}:
        problems.append(f"[lint] keys are {sorted(lint_cfg)}")
    if lint_cfg.get("select") != RULES:
        problems.append(f"lint.select is {lint_cfg.get('select')!r}")
    return problems


# What --strict switches on (`mypy --help`); mypy rejects `strict` itself inside a per-module section.
STRICT_FLAGS = [
    "disallow_any_generics",
    "disallow_subclassing_any",
    "disallow_untyped_calls",
    "disallow_untyped_defs",
    "disallow_incomplete_defs",
    "check_untyped_defs",
    "disallow_untyped_decorators",
    "warn_unused_ignores",
    "warn_return_any",
    "no_implicit_reexport",
    "strict_equality",
    "extra_checks",
]
STRICT_MODULES = [
    "gitenv",
    "rules_readback",
    "orchestrator_skill",
    "status_fetch",
    "tasks",
    "check_gradle_wrapper",
    "failing_tests",
    "test_guard_actionlint",
    "state_body",
    "test_spotless_gate",
    "test_gitignore_secrets",
    "stop_verify_guard",
    "check_pit_config",
    "test_test_settings_gate",
    "dependency_floors",
    "test_java_api_level_gate",
    "context_guard",
    "prepush_scope",
    "test_gitenv_isolation",
    "test_warnings_gate",
    "run_hook_tests",
    "test_guard_linter_dir",
    "issue_forms",
    "check_pages_deploy",
    "check_ui_emulators",
    "guards_reformat",
    "test_google_services_release_gate",
    "gh_pages",
    "check_action_pins",
    "trace_check",
    "review_block",
    "test_guard_hardening6",
    "pr_size",
    "fake_gh",
    "coverage_model",
    "status_donuts",
    "round_rows",
    "check_play_internal",
    "coverage_impact",
    "test_guard_runners",
    "test_jdk_release_gate",
    "test_settings_hooks",
    "test_update_branch",
    "check_release_smoke",
    "status_publish",
    "test_pit_task",
    "handover_check",
    "build_site",
    "check_screenshots",
    "release_launch",
    "play_upload",
    "test_gh_pages",
    "check_rules_deploy",
    "test_ruff_format",
    "test_check_startup_workflow",
    "test_design_tokens",
    "test_guard_hardening5",
    "ci_scope",
    "check_nix_shell",
    "test_guard_round1",
    "test_guard_hardening3",
    "test_guard_hardening2",
    "frame_budget",
    "test_guard_hardening4",
    "test_guard_wrapper_forms",
    "startup_upgrade",
    "docs_check",
    "test_guard_update_branch",
    "test_guards_mentions",
    "defer",
    "test_check_ui_emulators",
    "accident_check",
    "test_guard_unevaluated",
    "test_mark_ready",
    "test_repo_slug",
    "status_page",
    "test_rules_readback",
    "test_install_linters",
    "test_guards_annotations",
    "test_check_test_results",
    "test_guards_yaml_fold",
    "collab_inbox",
    "test_check_action_pins",
    "test_guard_pathname",
    "test_guard_hardening",
    "test_check_gradle_wrapper",
    "test_orch_delegation",
    "test_orchestrator_skill",
    "test_guard_forms",
    "approver_rules",
    "test_approver_rules",
    "findings",
    "test_check_prompt_labels",
    "approve_facts",
    "usage_gate",
    "test_guard_mark_ready",
    "test_wireframes_safety",
    "test_lint_workflows",
    "test_check_pit_config",
    "pr_next",
    "test_pretooluse_guard",
    "test_play_gate",
    "test_settings_permissions",
    "test_startup_measure_phone",
    "test_startup_upgrade",
    "test_run_hook_tests",
    "status_graph",
    "test_dependency_floors",
    "test_status_workflow",
    "test_guard_round2",
    "test_precommit_hook",
    "test_guard_pins",
    "test_min_version_check",
    "test_issue_forms",
    "test_release_build_gate",
    "test_tasks_wiring",
    "test_failing_tests",
    "test_pages_deploy",
    "test_run_parallel",
    "test_check_nix_shell",
    "status_visual",
    "check_ci_hardening",
    "test_process_docs",
    "test_play_upload",
    "test_guards_rewrap",
    "test_docs_check",
    "test_guard_merge_ready",
    "format_same_tree",
    "test_format_same_tree",
    "test_check_release_smoke",
    "test_verify_steps",
    "check_gradle_repos",
    "test_status_page",
    "test_golden_label",
    "test_pipeline_e2e",
    "test_status_publish",
    "test_lint_python",
    "test_startup_measure_sets",
    "test_guards_runner_options",
    "test_prepush_hook",
    "test_pr_size",
    "test_check_repeat_workflow",
    "test_findings",
    "test_frame_budget",
    "test_moved_rows",
    "test_build_site",
    "test_defer",
    "test_review_block",
    "session_sweep",
    "test_coverage_model",
    "merge_ready",
    "spawn_msg",
    "test_usage_gate",
    "test_wiring",
    "test_rules_deploy",
    "test_session_sweep_collect",
    "test_session_sweep",
    "test_trace_check",
    "startup_measure",
    "test_check_play_internal",
    "test_coverage_impact",
    "test_play_ci_green",
    "check_java_api_level",
    "agent_metrics",
    "test_prepush_scope",
    "check_build_guards",
    "orch_wake",
    "test_screenshots",
    "test_stop_verify_guard",
    "test_check_java_api_level",
    "test_release_launch",
    "test_handover_check",
    "test_session_sweep_post",
    "test_firebase_ts",
    "test_startup_measure",
    "test_session_sweep_script",
    "test_pr_next",
    "test_collab_inbox",
    "test_startup_measure_prtt",
    "test_guards_cli_flags",
]


def module_files(module: str) -> list[str]:
    """The scripts/**/<module>.py files mypy names `module` (the tree has no __init__.py, so the module name is the file stem)."""
    if not re.fullmatch(r"\w+", module):
        return []
    found = []
    for base, dirs, files in os.walk(os.path.join(ROOT, "scripts")):
        dirs[:] = [d for d in dirs if d != "__pycache__"]
        found += [os.path.join(base, f) for f in files if f == module + ".py"]
    return found


def mypy_sections(text: str) -> dict[str, dict[str, str]]:
    """The per-module sections of mypy.ini as {module: {key: value}}."""
    sections: dict[str, dict[str, str]] = {}
    current: dict[str, str] | None = None
    for ln in active_lines(text):
        m = re.fullmatch(r"\[mypy-([\w.]+)\]", ln)
        if m:
            current = sections.setdefault(m.group(1), {})
        elif ln == "[mypy]":
            current = None
        elif current is not None:
            key, _, value = ln.partition("=")
            current[key.strip()] = value.strip()
    return sections


def lint(source: str, requirements: str | None = None, uv: str | None = None, name: str = "sample.py") -> tuple[int, str]:
    """Run lint_python.sh on a temp file holding `source`; returns (exit code, combined output).
    `uv` is LINT_PY_UV: "" means no uv (a mismatched pin fails, nothing reaches the network); None leaves the environment's own."""
    env = dict(os.environ)
    if uv is not None:
        env["LINT_PY_UV"] = uv
    if requirements is not None:
        env["LINT_PY_REQUIREMENTS"] = requirements
    with tempfile.TemporaryDirectory() as tmp:
        target = os.path.join(tmp, name)
        with open(target, "w", encoding="utf-8") as f:
            f.write(source)
        done = subprocess.run([SCRIPT, target], cwd=ROOT, env=env, capture_output=True, text=True, check=False)
    return done.returncode, done.stdout + done.stderr


class HelperNegativeCases(unittest.TestCase):
    def test_commented_out_or_masked_command_does_not_count(self) -> None:
        self.assertFalse(runs(f"# step l {LINT_CMD}\n", LINT_CMD))
        self.assertFalse(runs(f"step l {LINT_CMD} || true\n", LINT_CMD))
        self.assertFalse(runs(f"      - run: {LINT_CMD} ; true\n", LINT_CMD))
        self.assertTrue(runs(f"step l {LINT_CMD}\n", LINT_CMD))
        self.assertTrue(runs(f"        run: {LINT_CMD}\n", LINT_CMD))

    def test_step_in_a_branch_is_not_top_level(self) -> None:
        self.assertFalse(top_level_step(f'if [ "$FAST" = 0 ]; then\n  step l {LINT_CMD}\nfi\n', LINT_CMD))
        self.assertTrue(top_level_step(f"step l {LINT_CMD}\n", LINT_CMD))

    def test_directory_pattern_is_not_an_explicit_entry(self) -> None:
        self.assertIsNone(explicit_owners("/scripts/  @bondo\n", "ruff.toml"))
        self.assertEqual(explicit_owners("/ruff.toml  @bondo\n", "ruff.toml"), ["@bondo"])


class Config(unittest.TestCase):
    def test_ruff_config_is_exactly_the_agreed_settings(self) -> None:
        self.assertEqual(ruff_config_problems(tomllib.loads(read("ruff.toml"))), [])

    def test_ruff_config_allowlist_rejects_every_other_change(self) -> None:
        good = {"line-length": 160, "target-version": "py312", "lint": {"select": RULES}}
        self.assertEqual(ruff_config_problems(good), [])
        mutations = {
            "include": {**good, "include": ["nothing_here.py"]},
            "huge line-length": {**good, "line-length": 10000},
            "lower line-length": {**good, "line-length": 120},
            "exclude": {**good, "exclude": ["scripts"]},
            "force-exclude": {**good, "force-exclude": True},
            "format section": {**good, "format": {"quote-style": "double"}},
            "target-version": {**good, "target-version": "py39"},
            "lint.exclude": {**good, "lint": {"select": RULES, "exclude": ["a.py"]}},
            "lint.ignore": {**good, "lint": {"select": RULES, "ignore": ["E501"]}},
            "extend-per-file-ignores": {**good, "lint": {"select": RULES, "extend-per-file-ignores": {"a.py": ["F"]}}},
            "fewer rules": {**good, "lint": {"select": ["E", "F"]}},
            "extra rule": {**good, "lint": {"select": [*RULES, "ANN"]}},
            "no lint table": {"line-length": 160, "target-version": "py312"},
        }
        for name, cfg in mutations.items():
            with self.subTest(name):
                self.assertNotEqual(ruff_config_problems(cfg), [])

    def test_ruff_default_target_covers_every_python_file_in_scripts(self) -> None:
        done = subprocess.run(["ruff", "check", "--config", "ruff.toml", "--show-files", "scripts"], cwd=ROOT, capture_output=True, text=True, check=False)
        listed = {os.path.relpath(ln.strip(), ROOT) for ln in done.stdout.splitlines() if ln.strip()}
        expected = set()
        for base, dirs, files in os.walk(os.path.join(ROOT, "scripts")):
            dirs[:] = [d for d in dirs if d != "__pycache__"]
            expected |= {os.path.relpath(os.path.join(base, f), ROOT) for f in files if f.endswith(".py")}
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertGreater(len(expected), 30)
        self.assertEqual(expected - listed, set())

    def test_mypy_is_default_and_relaxes_nothing(self) -> None:
        text = read("mypy.ini")
        self.assertIn("[mypy]", text)
        for ln in active_lines(text):
            self.assertRegex(ln, r"^(\[mypy\]|\[mypy-[\w.]+\]|[a-z_]+\s*=\s*True|files\s*=\s*scripts|cache_dir\s*=\s*\S+)$", ln)

    def test_the_fifty_strict_modules_have_exactly_a_strict_section(self) -> None:
        self.assertEqual(mypy_sections(read("mypy.ini")), {m: dict.fromkeys(STRICT_FLAGS, "True") for m in STRICT_MODULES})

    def test_every_strict_module_is_exactly_one_real_file(self) -> None:
        """R1-01: a misnamed or renamed module would leave a dead section and silently drop strict mode for it."""
        for module in STRICT_MODULES:
            self.assertEqual(len(module_files(module)), 1, module)
        for hostile in ("test_spotless_gates", "tasks_", "", "state_body.py", "../tasks"):
            self.assertNotEqual(len(module_files(hostile)), 1, hostile)

    def test_section_parser_negative_cases(self) -> None:
        self.assertEqual(mypy_sections("[mypy]\nstrict = True\n"), {})
        self.assertEqual(mypy_sections("[mypy-tasks]\nstrict = False\n"), {"tasks": {"strict": "False"}})
        self.assertEqual(mypy_sections("[mypy-a.b]\nstrict = True\n[mypy]\nx = 1\n"), {"a.b": {"strict": "True"}})

    def test_tools_are_pinned_exactly(self) -> None:
        lines = active_lines(read("scripts", "requirements-lint.in"))
        for ln in lines:
            self.assertRegex(ln, PIN, ln)
        names = {ln.split("==")[0].lower() for ln in lines}
        self.assertTrue({"ruff", "mypy", "types-pyyaml"} <= names, names)

    def test_the_lock_holds_every_input_tool_at_its_pin_with_hashes(self) -> None:
        locked: dict[str, list[Any]] = {}  # name -> [version, number of hashes]
        previous = None
        for ln in active_lines(read("scripts", "requirements-lint.txt")):
            m = LOCK_PIN.match(ln)
            if m:
                previous = m.group(1).lower()
                locked[previous] = [m.group(2), 0]
            elif ln.startswith("--hash=sha256:"):
                self.assertIsNotNone(previous, ln)
                assert previous is not None
                locked[previous][1] += 1
            else:
                self.fail(f"not a pinned, hashed lock line: {ln}")
        for ln in active_lines(read("scripts", "requirements-lint.in")):
            name, version = ln.split("==")
            self.assertEqual(locked.get(name.lower(), [None])[0], version, name)
        self.assertEqual([n for n, (_, count) in locked.items() if count == 0], [])
        self.assertGreater(len(locked), 3)  # the tools and what they pull in (ruff, mypy, types-PyYAML and their dependencies)

    def test_the_wiring_never_runs_ruff_format_itself(self) -> None:
        """The format check has its own test script, which only passes --check; a direct call here could rewrite files."""
        for rel in (("scripts", "verify.sh"), ("scripts", "lint_python.sh"), (".github", "workflows", "ci.yml")):
            self.assertNotRegex(read(*rel), r"ruff\s+format", rel)


class VerifyAndCiWiring(unittest.TestCase):
    def test_verify_runs_lint_and_its_tests_even_in_fast_mode(self) -> None:
        verify = read("scripts", "verify.sh")
        self.assertTrue(top_level_step(verify, LINT_CMD))
        self.assertTrue(top_level_step(verify, TEST_CMD))

    def test_ci_job_installs_pinned_tools_and_runs_both(self) -> None:
        body = job(read(".github", "workflows", "ci.yml"), "python-lint")
        self.assertIsNotNone(body, "ci.yml needs a python-lint job")
        assert body is not None
        self.assertIn("actions/checkout", body)
        self.assertIn("actions/setup-python", body)
        self.assertTrue(runs(body, INSTALL_LINT))
        self.assertTrue(runs(body, LINT_CMD))
        self.assertTrue(runs(body, TEST_CMD))
        self.assertNotRegex(body, r"(?m)^\s*if:")
        self.assertNotIn("continue-on-error", body)

    def test_codeowners_name_the_config_files_explicitly(self) -> None:
        owners = read(".github", "CODEOWNERS")
        for path in ("ruff.toml", "mypy.ini", "scripts/requirements-lint.in", "scripts/requirements-lint.txt", "scripts/lint_python.sh"):
            self.assertEqual(explicit_owners(owners, path), ["@bondo"], path)


class Behaviour(unittest.TestCase):
    def test_clean_code_passes(self) -> None:
        code, out = lint(CLEAN)
        self.assertEqual(code, 0, out)

    def test_each_deliberate_violation_fails_with_its_rule(self) -> None:
        for rule, source in VIOLATIONS.items():
            with self.subTest(rule=rule):
                code, out = lint(source)
                self.assertNotEqual(code, 0, out)
                self.assertIn(rule, out)

    def test_a_pin_that_does_not_match_the_installed_tool_fails(self) -> None:
        for label, text in {
            "plain pins": "ruff==0.0.1\nmypy==0.0.1\n",
            "hashed pins": f"ruff==0.0.1 \\\n    {HASH}\nmypy==0.0.1 \\\n    {HASH}\n",
        }.items():
            with self.subTest(label), tempfile.TemporaryDirectory() as tmp:
                reqs = os.path.join(tmp, "reqs.txt")
                with open(reqs, "w", encoding="utf-8") as f:
                    f.write(text)
                code, out = lint(CLEAN, requirements=reqs, uv="")
            self.assertNotEqual(code, 0, out)
            self.assertIn("requirements-lint.txt", out)
            self.assertIn("--require-hashes", out)

    def test_the_version_is_read_from_the_hashed_lock_format(self) -> None:
        """The version is read from the `tool==X \\` line: other entries around it do not matter, and mypy-extensions is not mypy."""
        have = {tool: subprocess.run([tool, "--version"], capture_output=True, text=True, check=True).stdout.split()[1] for tool in ("ruff", "mypy")}
        with tempfile.TemporaryDirectory() as tmp:
            reqs = os.path.join(tmp, "reqs.txt")
            body = f"# comment\nmypy-extensions==1.0.0 \\\n    {HASH}\n    # via mypy\nmypy=={have['mypy']} \\\n    {HASH} \\\n    {HASH}\n"
            with open(reqs, "w", encoding="utf-8") as f:
                f.write(f"{body}ruff=={have['ruff']} \\\n    {HASH}\n")
            code, out = lint(CLEAN, requirements=reqs, uv="")
            self.assertEqual(code, 0, out)
            with open(reqs, "w", encoding="utf-8") as f:
                f.write(f"{body}ruff=={have['ruff']}.1 \\\n    {HASH}\n")
            code, out = lint(CLEAN, requirements=reqs, uv="")
            self.assertNotEqual(code, 0, out)
            self.assertIn("ruff", out)

    def test_an_unannotated_function_fails_in_a_strict_module_only(self) -> None:
        source = "def add(a, b):\n    return a + b\n"
        code, out = lint(source, name="state_body.py")
        self.assertNotEqual(code, 0, out)
        self.assertIn("no-untyped-def", out)
        code, out = lint(source, name="not_a_strict_module.py")
        self.assertEqual(code, 0, out)

    def test_missing_requirements_file_fails(self) -> None:
        code, out = lint(CLEAN, requirements="/nonexistent/requirements.txt")
        self.assertNotEqual(code, 0, out)


def fake_uv(directory: str, exit_code: int = 0) -> tuple[str, str]:
    """A stand-in for uv that logs its arguments (one line per call) to <directory>/uv.log and exits with `exit_code`."""
    path = os.path.join(directory, "fake-uv")
    with open(path, "w", encoding="utf-8") as f:
        f.write(f'#!/usr/bin/env bash\necho "uv $*" >>"{directory}/uv.log"\necho "fake-uv ran"\nexit {exit_code}\n')
    os.chmod(path, 0o755)
    return path, os.path.join(directory, "uv.log")


def uv_calls(log: str) -> list[str]:
    if not os.path.exists(log):
        return []
    with open(log, encoding="utf-8") as f:
        return f.read().splitlines()


class PinnedToolFallback(unittest.TestCase):
    """M1-206: a ruff or mypy that differs from the lock is replaced by `uv tool run --from tool==pin tool`, so python-lint
    runs the pinned version whatever is installed; with no uv it still fails with the install command."""

    HAVE = {tool: subprocess.run([tool, "--version"], capture_output=True, text=True, check=True).stdout.split()[1] for tool in ("ruff", "mypy")}

    def lock(self, tmp: str, ruff: str | None = None, mypy: str | None = None, stubs: str = "types-pyyaml==6.0.12.20250915") -> str:
        path = os.path.join(tmp, "reqs.txt")
        body = f"ruff=={ruff or self.HAVE['ruff']} \\\n    {HASH}\nmypy=={mypy or self.HAVE['mypy']} \\\n    {HASH}\n"
        if stubs:
            body += f"{stubs} \\\n    {HASH}\n"
        with open(path, "w", encoding="utf-8") as f:
            f.write(body)
        return path

    def test_a_mismatched_ruff_runs_through_uv_at_the_pinned_version(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            uv, log = fake_uv(tmp)
            code, out = lint(CLEAN, requirements=self.lock(tmp, ruff="9.9.9"), uv=uv)
            calls = uv_calls(log)
        self.assertEqual(code, 0, out)
        self.assertEqual(len(calls), 1, calls)  # mypy matches the lock and runs as installed
        self.assertRegex(calls[0], r"^uv tool run --from ruff==9\.9\.9 ruff check --config ruff\.toml ")

    def test_a_mismatched_mypy_runs_through_uv_resolving_exactly_the_lock(self) -> None:
        """R1-01: `--from mypy==pin` alone leaves mypy's other locked dependencies (typing-extensions, librt, ...) to resolve fresh."""
        with tempfile.TemporaryDirectory() as tmp:
            uv, log = fake_uv(tmp)
            reqs = self.lock(tmp, mypy="9.9.9")
            code, out = lint(CLEAN, requirements=reqs, uv=uv)
            calls = uv_calls(log)
        self.assertEqual(code, 0, out)
        self.assertEqual(len(calls), 1, calls)
        self.assertEqual(calls[0].split()[:8], ["uv", "tool", "run", "--from", "mypy==9.9.9", "--with-requirements", reqs, "mypy"], calls[0])
        self.assertIn(" mypy --config-file mypy.ini ", calls[0])

    def test_a_fallback_is_announced_on_stderr(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            uv, _ = fake_uv(tmp)
            code, out = lint(CLEAN, requirements=self.lock(tmp, ruff="9.9.9"), uv=uv)
        self.assertEqual(code, 0, out)
        self.assertRegex(out, rf"lint_python: ruff {re.escape(self.HAVE['ruff'])} is installed, running the pinned 9\.9\.9 through uv")

    def test_matching_tools_do_not_call_uv(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            uv, log = fake_uv(tmp)
            code, out = lint(CLEAN, requirements=self.lock(tmp), uv=uv)
            calls = uv_calls(log)
        self.assertEqual(code, 0, out)
        self.assertEqual(calls, [])

    def test_a_failing_uv_run_fails_the_script(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            uv, log = fake_uv(tmp, exit_code=1)
            code, out = lint(CLEAN, requirements=self.lock(tmp, ruff="9.9.9"), uv=uv)
        self.assertNotEqual(code, 0, out)

    def test_both_mismatched_run_both_through_uv(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            uv, log = fake_uv(tmp)
            code, out = lint(CLEAN, requirements=self.lock(tmp, ruff="9.9.9", mypy="9.9.8"), uv=uv)
            calls = uv_calls(log)
        self.assertEqual(code, 0, out)
        self.assertEqual(len(calls), 2, calls)
        self.assertIn("--from ruff==9.9.9 ", calls[0])
        self.assertIn("--from mypy==9.9.8 ", calls[1])

    def test_without_uv_a_mismatch_still_fails_with_the_install_command(self) -> None:
        for label, uv in {"no uv": "", "uv not on the path": "/nonexistent/uv"}.items():
            with self.subTest(label), tempfile.TemporaryDirectory() as tmp:
                code, out = lint(CLEAN, requirements=self.lock(tmp, ruff="9.9.9"), uv=uv)
            self.assertNotEqual(code, 0, out)
            self.assertIn("--require-hashes", out)
            self.assertIn("uv was not found", out)  # R1-02: the reason the fallback was skipped, and that installing uv would pass

    def test_a_pin_that_is_not_a_version_never_reaches_uv(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            uv, log = fake_uv(tmp)
            code, out = lint(CLEAN, requirements=self.lock(tmp, ruff="9.9.9--index-url=http://evil"), uv=uv)
            calls = uv_calls(log)
        self.assertNotEqual(code, 0, out)
        self.assertEqual(calls, [])
        self.assertIn("not a plain version", out)  # R1-02: the pin was refused, not just uv missing

    def test_a_tool_missing_from_the_lock_fails_without_calling_uv(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            uv, log = fake_uv(tmp)
            reqs = os.path.join(tmp, "reqs.txt")
            with open(reqs, "w", encoding="utf-8") as f:
                f.write(f"mypy=={self.HAVE['mypy']} \\\n    {HASH}\n")
            code, out = lint(CLEAN, requirements=reqs, uv=uv)
            calls = uv_calls(log)
        self.assertNotEqual(code, 0, out)
        self.assertEqual(calls, [])

    def test_the_default_is_the_uv_on_the_path(self) -> None:
        text = read("scripts", "lint_python.sh")
        self.assertRegex(text, r"LINT_PY_UV-uv\b")
        self.assertIn("tool run --from", text)


if __name__ == "__main__":
    unittest.main()
