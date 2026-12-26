"""Tests for scripts/play_gate.py, the off switch of the Play internal workflow (M6-05, owner decision 7436548042).

Run: python3 -I scripts/test_play_gate.py

The gate gets only whether each name is set (HAS_<name> = true|false, from `secrets.X != ''` and `vars.X != ''` in the step's env:)
and the event (PLAY_EVENT). It writes build= and upload= to $GITHUB_OUTPUT, one line to $GITHUB_STEP_SUMMARY and, when a
name is missing, a ::notice:: naming each missing name with its owner to-do; it exits 0 when off. Every combination of present and
missing names is checked against an oracle written here, for both events; then the bad inputs, which must fail without writing a
decision and without echoing what they were given.
"""

import functools
import io
import itertools
import os
import re
import subprocess
import sys
import tempfile
import tomllib
import unittest
from pathlib import Path
from typing import Self
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import play_gate as g  # noqa: E402  # justified: must follow the sys.path insert above
import trace_check  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = ROOT / "scripts" / "play_gate.py"

KEY = ("PLAY_UPLOAD_KEYSTORE_B64", "PLAY_UPLOAD_KEYSTORE_PASSWORD")
SERVICES = "GOOGLE_SERVICES_JSON"
WIF = ("WIF_PROVIDER", "PLAY_WIF_SERVICE_ACCOUNT")
ALL = (*KEY, SERVICES, *WIF)
TODO = {KEY[0]: "MO-O10", KEY[1]: "MO-O10", SERVICES: "M1-O1", WIF[0]: "MO-O12", WIF[1]: "MO-O12"}
EVENTS = ("push", "workflow_dispatch")


def presence_env(present: set[str], event: str = "push") -> dict[str, str]:
    env = {f"HAS_{name}": "true" if name in present else "false" for name in ALL}
    env["PLAY_EVENT"] = event
    return env


class Run:
    """One run of the real script in a subprocess, with scratch GITHUB_OUTPUT and GITHUB_STEP_SUMMARY files."""

    def __init__(self, case: unittest.TestCase, env: dict[str, str], *, output: bool = True, summary: bool = True) -> None:
        tmp = tempfile.TemporaryDirectory()
        case.addCleanup(tmp.cleanup)
        out, summ = Path(tmp.name, "output"), Path(tmp.name, "summary")
        out.write_text("earlier=1\n")  # the runner's files may already hold lines from earlier steps: append, never truncate
        summ.write_text("# earlier\n")
        full = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), **env}
        if output:
            full["GITHUB_OUTPUT"] = str(out)
        if summary:
            full["GITHUB_STEP_SUMMARY"] = str(summ)
        p = subprocess.run([sys.executable, "-I", str(SCRIPT)], env=full, capture_output=True, text=True, timeout=60)
        self.code, self.stdout, self.stderr = p.returncode, p.stdout, p.stderr
        self.output, self.summary = out.read_text(), summ.read_text()
        case.assertTrue(self.output.startswith("earlier=1\n"), "GITHUB_OUTPUT was truncated, not appended to")
        case.assertTrue(self.summary.startswith("# earlier\n"), "GITHUB_STEP_SUMMARY was truncated, not appended to")
        self.output = self.output.removeprefix("earlier=1\n")
        self.summary = self.summary.removeprefix("# earlier\n")

    def outputs(self) -> dict[str, str]:
        return dict(line.split("=", 1) for line in self.output.splitlines())

    def notices(self) -> list[str]:
        return [line for line in self.stdout.splitlines() if line.startswith("::notice")]


class EveryCombination(unittest.TestCase):
    """All 32 presence combinations, for both events, against the rule in the M6-05 row."""

    def test_build_and_upload_decisions(self) -> None:
        for event in EVENTS:
            for bits in itertools.product((False, True), repeat=len(ALL)):
                present = {name for name, on in zip(ALL, bits, strict=True) if on}
                with self.subTest(event=event, present=sorted(present)):
                    d = g.decide({name: name in present for name in ALL}, event)
                    build = {*KEY, SERVICES} <= present
                    self.assertEqual(d.build, build)
                    # the AAB is kept only by a manual run that builds it (R1-01)
                    self.assertEqual("keeps the AAB" in d.message, event == "workflow_dispatch" and build, d.message)
                    self.assertEqual("nothing is built" in d.message, not build, d.message)
                    self.assertEqual(d.upload, build and event == "push" and set(WIF) <= present)

    def test_the_message_names_each_missing_name_with_its_owner_todo_and_no_present_one_as_missing(self) -> None:
        for event in EVENTS:
            for bits in itertools.product((False, True), repeat=len(ALL)):
                present = {name for name, on in zip(ALL, bits, strict=True) if on}
                missing = [name for name in ALL if name not in present]
                with self.subTest(event=event, present=sorted(present)):
                    d = g.decide({name: name in present for name in ALL}, event)
                    self.assertNotIn("\n", d.message)
                    self.assertEqual(d.notice, bool(missing))
                    tail = d.message.partition(" Missing: ")[2]
                    self.assertEqual(bool(tail), bool(missing), d.message)
                    groups = tail.removesuffix(".").split("); ")  # one entry per owner to-do, each ending in its parenthesis
                    for name in missing:
                        self.assertEqual(
                            [grp for grp in groups if re.search(rf"\b{name}\b", grp)],
                            [grp for grp in groups if re.search(rf"\b{name}\b", grp) and f"owner to-do {TODO[name]}" in grp],
                        )
                        self.assertTrue(any(re.search(rf"\b{name}\b", grp) for grp in groups), d.message)
                    for name in present:
                        # a present name appears only as the set half of a half-set pair
                        for hit in re.finditer(rf"\b{name}\b", tail):
                            self.assertTrue(tail.startswith(f"{name} is set without it", hit.start()), d.message)

    def test_a_half_set_pair_is_reported_as_such_and_a_whole_one_is_not(self) -> None:
        for pair in (KEY, WIF):
            for bits in itertools.product((False, True), repeat=len(ALL)):
                present = {name for name, on in zip(ALL, bits, strict=True) if on}
                with self.subTest(pair=pair, present=sorted(present)):
                    d = g.decide({name: name in present for name in ALL}, "push")
                    have = [name for name in pair if name in present]
                    half = len(have) == 1
                    self.assertEqual(f"{have[0]} is set without it" in d.message if half else False, half, d.message)
                    if not half:
                        for name in pair:
                            self.assertNotIn(f"{name} is set without it", d.message)
                    self.assertEqual("half-set pair" in d.message, any(sum(n in present for n in p) == 1 for p in (KEY, WIF)))


class Messages(unittest.TestCase):
    """The exact wording of the main cases, so a reviewer reads what the owner will see."""

    def message(self, present: set[str], event: str = "push") -> str:
        return g.decide({name: name in present for name in ALL}, event).message

    def test_nothing_set_on_a_push(self) -> None:
        self.assertEqual(
            self.message(set()),
            "Play internal track: build off, upload off (push; nothing is built). Missing: secrets PLAY_UPLOAD_KEYSTORE_B64 and"
            " PLAY_UPLOAD_KEYSTORE_PASSWORD (owner to-do MO-O10); secret GOOGLE_SERVICES_JSON (owner to-do M1-O1); variables WIF_PROVIDER"
            " and PLAY_WIF_SERVICE_ACCOUNT (owner to-do MO-O12).",
        )

    def test_everything_set_on_a_push(self) -> None:
        self.assertEqual(self.message(set(ALL)), "Play internal track: build on, upload on (push).")

    def test_everything_set_on_a_dispatch(self) -> None:
        self.assertEqual(
            self.message(set(ALL), "workflow_dispatch"),
            "Play internal track: build on, upload off (workflow_dispatch; a manual run uploads nothing and keeps the AAB as an artifact).",
        )

    def test_nothing_set_on_a_dispatch_promises_no_artifact(self) -> None:
        self.assertEqual(
            self.message(set(), "workflow_dispatch"),
            "Play internal track: build off, upload off (workflow_dispatch; nothing is built). Missing: secrets PLAY_UPLOAD_KEYSTORE_B64 and"
            " PLAY_UPLOAD_KEYSTORE_PASSWORD (owner to-do MO-O10); secret GOOGLE_SERVICES_JSON (owner to-do M1-O1); variables WIF_PROVIDER"
            " and PLAY_WIF_SERVICE_ACCOUNT (owner to-do MO-O12).",
        )

    def test_build_only_on_a_push(self) -> None:
        self.assertEqual(
            self.message({*KEY, SERVICES}),
            "Play internal track: build on, upload off (push). Missing: variables WIF_PROVIDER and PLAY_WIF_SERVICE_ACCOUNT (owner to-do MO-O12).",
        )

    def test_half_set_pairs(self) -> None:
        self.assertEqual(
            self.message({KEY[0], SERVICES, WIF[1]}),
            "Play internal track: build off, upload off (push; nothing is built). Missing: secret PLAY_UPLOAD_KEYSTORE_PASSWORD (half-set pair:"
            " PLAY_UPLOAD_KEYSTORE_B64 is set without it; owner to-do MO-O10); variable WIF_PROVIDER (half-set pair: PLAY_WIF_SERVICE_ACCOUNT"
            " is set without it; owner to-do MO-O12).",
        )

    def test_the_owner_todos_are_owner_rows_in_tasks_toml(self) -> None:
        rows = {t["id"]: t for t in tomllib.loads(trace_check.task_text(ROOT))["task"]}
        for todo in sorted(set(TODO.values())):
            with self.subTest(todo=todo):
                self.assertIn(todo, rows)
                self.assertEqual(rows[todo].get("assignee"), "owner")

    def test_the_module_lists_exactly_the_five_names(self) -> None:
        self.assertEqual(g.NAMES, ALL)
        self.assertEqual(g.ENV_NAMES, tuple(f"HAS_{name}" for name in ALL))


class Script(unittest.TestCase):
    """The real script in a subprocess: what lands in the runner's files and on stdout."""

    def test_off_writes_the_decision_the_summary_line_and_a_notice_and_exits_zero(self) -> None:
        r = Run(self, presence_env(set()))
        self.assertEqual(r.code, 0, r.stdout + r.stderr)
        self.assertEqual(r.outputs(), {"build": "false", "upload": "false"})
        msg = g.decide(dict.fromkeys(ALL, False), "push").message
        self.assertEqual(r.summary, msg + "\n")
        self.assertEqual(r.notices(), [f"::notice title=Play internal track setup incomplete::{msg}"])
        self.assertEqual(r.stderr, "")

    def test_on_writes_true_true_and_no_notice(self) -> None:
        r = Run(self, presence_env(set(ALL)))
        self.assertEqual(r.code, 0, r.stdout + r.stderr)
        self.assertEqual(r.outputs(), {"build": "true", "upload": "true"})
        self.assertEqual(r.summary, "Play internal track: build on, upload on (push).\n")
        self.assertEqual(r.notices(), [])

    def test_a_dispatch_with_everything_set_builds_without_upload_and_no_notice(self) -> None:
        r = Run(self, presence_env(set(ALL), "workflow_dispatch"))
        self.assertEqual(r.code, 0, r.stdout + r.stderr)
        self.assertEqual(r.outputs(), {"build": "true", "upload": "false"})
        self.assertEqual(r.notices(), [])

    def test_upload_variables_missing_builds_and_names_them(self) -> None:
        r = Run(self, presence_env({*KEY, SERVICES}))
        self.assertEqual(r.code, 0, r.stdout + r.stderr)
        self.assertEqual(r.outputs(), {"build": "true", "upload": "false"})
        self.assertEqual(len(r.notices()), 1)
        self.assertIn("WIF_PROVIDER and PLAY_WIF_SERVICE_ACCOUNT (owner to-do MO-O12)", r.notices()[0])

    def test_the_output_file_is_appended_to(self) -> None:
        r = Run(self, presence_env(set(ALL)))
        self.assertEqual(r.output, "build=true\nupload=true\n")


class BadInput(unittest.TestCase):
    """A broken gate step fails the run (exit 1, an ::error::), writes no decision, and never echoes a value it was given."""

    SECRETISH = "never-print-" * 3  # low entropy on purpose: the secrets job (gitleaks) scans every commit

    def assert_refused(self, r: Run, needle: str) -> None:
        self.assertEqual(r.code, 1, r.stdout + r.stderr)
        self.assertEqual(r.output, "")
        self.assertEqual(r.summary, "")
        errors = [line for line in r.stdout.splitlines() if line.startswith("::error")]
        self.assertEqual(len(errors), 1, r.stdout)
        self.assertIn(needle, errors[0])
        self.assertEqual(r.notices(), [])
        self.assertNotIn(self.SECRETISH, r.stdout + r.stderr)

    def test_each_presence_variable_must_be_given(self) -> None:
        for name in ALL:
            with self.subTest(name=name):
                env = presence_env(set(ALL))
                del env[f"HAS_{name}"]
                r = Run(self, env)
                self.assert_refused(r, f"HAS_{name} is not set")
                context = "vars" if name in WIF else "secrets"  # the hint names the context the M6-03 step reads (S1-03)
                self.assertIn(f"${{{{ {context}.{name} != '' }}}}", r.stdout)
                self.assertNotIn("secrets" if context == "vars" else "vars.", r.stdout)

    def test_a_presence_value_other_than_true_or_false_is_refused_unechoed(self) -> None:
        for value in ("", "True", "FALSE", "1", "0", "yes", " true", "true\n", self.SECRETISH):
            for name in (KEY[0], WIF[1]):
                with self.subTest(name=name, value=value):
                    env = presence_env(set(ALL))
                    env[f"HAS_{name}"] = value
                    r = Run(self, env)
                    self.assert_refused(r, f"HAS_{name}")

    def test_an_event_other_than_push_or_workflow_dispatch_is_refused_unechoed(self) -> None:
        for event in ("pull_request", "pull_request_target", "schedule", "Push", "", self.SECRETISH):
            with self.subTest(event=event):
                self.assert_refused(Run(self, presence_env(set(ALL), event)), "PLAY_EVENT")

    def test_a_missing_event_is_refused(self) -> None:
        env = presence_env(set(ALL))
        del env["PLAY_EVENT"]
        self.assert_refused(Run(self, env), "PLAY_EVENT")

    def test_the_runner_files_must_be_given(self) -> None:
        r = Run(self, presence_env(set(ALL)), output=False)
        self.assert_refused(r, "GITHUB_OUTPUT")
        r = Run(self, presence_env(set(ALL)), summary=False)
        self.assert_refused(r, "GITHUB_STEP_SUMMARY")

    def test_an_unopenable_summary_leaves_no_decision_behind(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp, "output")
            env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), **presence_env(set(ALL)), "GITHUB_OUTPUT": str(out), "GITHUB_STEP_SUMMARY": tmp}
            p = subprocess.run([sys.executable, "-I", str(SCRIPT)], env=env, capture_output=True, text=True, timeout=60)
            self.assertNotEqual(p.returncode, 0)
            self.assertEqual(out.read_text() if out.exists() else "", "")

    def test_an_unopenable_runner_file_is_an_error_annotation_not_a_traceback(self) -> None:
        # Issue 611: a directory for either runner file fails with the ::error:: line (the variable named, no value), never a traceback.
        for broken in ("GITHUB_OUTPUT", "GITHUB_STEP_SUMMARY"):
            with self.subTest(broken=broken), tempfile.TemporaryDirectory() as tmp:
                files = {"GITHUB_OUTPUT": str(Path(tmp, "output")), "GITHUB_STEP_SUMMARY": str(Path(tmp, "summary"))}
                files[broken] = tmp
                env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), **presence_env(set(ALL)), **files}
                p = subprocess.run([sys.executable, "-I", str(SCRIPT)], env=env, capture_output=True, text=True, timeout=60)
                self.assertEqual(p.returncode, 1, p.stderr)
                self.assertTrue(p.stdout.startswith("::error title=Play gate::"), p.stdout)
                self.assertIn(broken, p.stdout)
                self.assertNotIn(tmp, p.stdout)  # the path is a value too
                self.assertNotIn("Traceback", p.stderr)
                self.assertEqual(len(p.stdout.splitlines()), 1, p.stdout)  # the error line alone, no notice after it
                self.assertEqual(Path(files["GITHUB_OUTPUT"]).read_text() if Path(files["GITHUB_OUTPUT"]).is_file() else "", "")

    def test_a_failing_write_or_close_is_an_error_annotation_not_a_traceback(self) -> None:
        # Issue 611 (self-review): both files open, then the write or the close fails (a full disk): the same ::error:: line, exit 1.
        class Broken:
            def __init__(self, fail_on: str) -> None:
                self.fail_on = fail_on

            def __enter__(self) -> Self:
                return self

            def __exit__(self, *exc: object) -> None:
                if self.fail_on == "close":
                    raise OSError("No space left on device: /secret/path")

            def write(self, text: str) -> None:
                if self.fail_on == "write":
                    raise OSError("No space left on device: /secret/path")

        for fail_on in ("write", "close"):
            with self.subTest(fail_on=fail_on), mock.patch.object(g, "open", functools.partial(lambda mode, *a, **k: Broken(mode), fail_on), create=True):
                env = {**presence_env(set(ALL)), "GITHUB_OUTPUT": "/runner/out", "GITHUB_STEP_SUMMARY": "/runner/sum", "PLAY_EVENT": "push"}
                buf = io.StringIO()
                self.assertEqual(g.run(env, buf), 1)
                self.assertTrue(buf.getvalue().startswith("::error title=Play gate::"), buf.getvalue())
                self.assertEqual(len(buf.getvalue().splitlines()), 1, buf.getvalue())
                self.assertNotIn("/secret/path", buf.getvalue())
                self.assertNotIn("/runner", buf.getvalue())

    def test_arguments_are_refused(self) -> None:
        env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), **presence_env(set(ALL))}
        p = subprocess.run([sys.executable, "-I", str(SCRIPT), "--upload"], env=env, capture_output=True, text=True, timeout=60)
        self.assertEqual(p.returncode, 2, p.stderr)
        self.assertTrue(p.stderr.startswith("usage: python3 -I scripts/play_gate.py"), p.stderr)
        self.assertEqual(p.stdout, "")

    def test_the_decision_function_refuses_an_unknown_event_and_a_short_mapping(self) -> None:
        with self.assertRaises(g.GateError):
            g.decide(dict.fromkeys(ALL, True), "pull_request")
        with self.assertRaises(g.GateError):
            g.decide(dict.fromkeys(ALL[:-1], True), "push")


class Wiring(unittest.TestCase):
    """verify.sh and the CI scripts job run these tests."""

    def test_verify_sh_runs_the_tests(self) -> None:
        self.assertIn("step play-gate-tests python3 -I scripts/test_play_gate.py\n", (ROOT / "scripts" / "verify.sh").read_text())

    def test_the_ci_scripts_job_runs_the_tests(self) -> None:
        ci = yaml_load.safe_load(ci_jobs.expand((ROOT / ".github" / "workflows" / "ci.yml").read_text()))
        steps = ci["jobs"]["tasks"]["steps"]  # the job that runs the scripts/ tests
        self.assertIn("python3 -I scripts/test_play_gate.py", [s.get("run") for s in steps])
        self.assertNotIn("if", ci["jobs"]["tasks"])


if __name__ == "__main__":
    unittest.main()
