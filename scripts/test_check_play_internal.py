"""Tests for M6-03 (owner decision 7436548042 on #582): the Play internal workflow .github/workflows/play-internal.yml, frozen by
scripts/check_play_internal.py. The checker runs on the real workflow, then on copies with one defect each, which must each be
flagged. Run: python3 -I scripts/test_check_play_internal.py"""

import copy
import sys
import tempfile
import unittest
from collections.abc import Callable
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_jobs  # noqa: E402  # justified: must follow the sys.path insert above
import check_play_internal as c  # noqa: E402  # justified: must follow the sys.path insert above
import play_ci_green  # noqa: E402  # justified: must follow the sys.path insert above
import play_gate  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

ROOT = Path(__file__).resolve().parent.parent
BUILD_ON = "steps.gate.outputs.build == 'true'"
Get = Callable[..., Any]  # a short accessor: a part of a parsed workflow


def steps(w: Any, job: str) -> Any:
    return w["jobs"][job]["steps"]


def step(w: Any, job: str, word: str) -> Any:
    """The step of `job` whose run, uses or id holds `word`."""
    return next(s for s in steps(w, job) if word in str(s.get("run")) + str(s.get("uses")) + str(s.get("id")))


class Workflow(unittest.TestCase):
    def setUp(self) -> None:
        self.wf = yaml_load.safe_load((ROOT / c.WORKFLOW).read_text())

    def flagged(self, change: Callable[..., object], word: str) -> None:
        w = copy.deepcopy(self.wf)
        change(w)
        self.assertNotEqual(w, self.wf, "mutation did not apply")
        found = c.workflow_problems(w)
        self.assertTrue(any(word in p for p in found), f"no problem mentions {word!r}: {found}")

    def test_the_repository_is_clean(self) -> None:
        self.assertEqual(c.problems(ROOT), [])

    # trace: M2-208
    def test_only_a_dispatch_and_the_clock_trigger_it(self) -> None:  # a finished run of main's own workflows (the wake job), a person, or M2-410
        def on(w: Any) -> Any:
            return w[True]  # PyYAML reads the key `on` as True

        for trigger in ("push", "pull_request", "pull_request_target", "workflow_run", "release", "workflow_call"):
            with self.subTest(trigger):
                self.flagged(lambda w, t=trigger: on(w).update({t: None}), "triggers")
        self.flagged(lambda w: on(w).pop("workflow_dispatch"), "triggers")
        self.flagged(lambda w: on(w)["workflow_dispatch"]["inputs"].update(code={"type": "string"}), "triggers")
        self.flagged(lambda w: on(w)["workflow_dispatch"]["inputs"]["commit"].update(default="main"), "triggers")

    # trace: M2-410
    def test_it_looks_every_hour_and_no_start_is_critical_unless_it_says_so(self) -> None:
        def on(w: Any) -> Any:
            return w[True]

        self.assertRegex(on(self.wf)["schedule"][0]["cron"], r"^[1-9]\d? \* \* \* \*$")
        self.flagged(lambda w: on(w).pop("schedule"), "triggers")  # a held-back commit would wait for the next merge
        self.flagged(lambda w: on(w)["schedule"][0].update(cron="0 0 * * 1"), "triggers")
        self.assertIs(on(self.wf)["workflow_dispatch"]["inputs"]["critical"]["default"], False)
        self.flagged(lambda w: on(w)["workflow_dispatch"]["inputs"]["critical"].update(default=True), "triggers")
        self.flagged(lambda w: on(w)["workflow_dispatch"]["inputs"]["critical"].pop("default"), "triggers")
        self.flagged(lambda w: on(w)["workflow_dispatch"]["inputs"]["critical"].update(type="string"), "triggers")
        self.flagged(lambda w: step(w, "green", "play_ci_green")["env"].update(PLAY_CRITICAL="true"), "JOBS['green']")
        self.flagged(lambda w: step(w, "green", "play_ci_green")["env"].pop("PLAY_CRITICAL"), "JOBS['green']")
        self.assertNotIn("critical", c.WAKE_RUN)

    # trace: M2-410
    def test_the_names_by_which_an_upload_is_found_are_frozen(self) -> None:  # names are left out of JOBS; play_ci_green.py reads these two
        self.flagged(lambda w: w["jobs"]["upload"].update(name="upload"), "UPLOAD_JOB")
        self.flagged(lambda w: w["jobs"]["upload"].pop("name"), "UPLOAD_JOB")
        self.flagged(lambda w: step(w, "upload", "play_upload").update(name="upload"), "UPLOAD_STEP")
        self.flagged(lambda w: step(w, "upload", "auth").update(name=play_ci_green.UPLOAD_STEP), "UPLOAD_STEP")
        self.flagged(lambda w: w["jobs"]["build"].update(name=play_ci_green.UPLOAD_JOB), "UPLOAD_JOB")

    def test_only_main_outside_forks_builds_and_no_manual_run_uploads(self) -> None:
        self.flagged(lambda w: w["jobs"]["build"].update({"if": "!github.event.repository.fork"}), "JOBS['build']")
        self.flagged(lambda w: w["jobs"]["build"].pop("if"), "JOBS['build']")
        self.flagged(lambda w: w["jobs"]["build"].pop("outputs"), "JOBS['build']")
        self.flagged(lambda w: w["jobs"]["upload"].update({"if": "needs.build.outputs.upload == 'true'"}), "JOBS['upload']")
        self.flagged(lambda w: w["jobs"]["upload"].update({"if": "needs.green.outputs.upload == 'true'"}), "JOBS['upload']")
        self.flagged(lambda w: w["jobs"]["green"]["outputs"].update(upload="true"), "JOBS['green']")
        self.flagged(lambda w: w["jobs"]["upload"].pop("needs"), "JOBS['upload']")
        self.flagged(lambda w: w["jobs"].pop("upload"), "JOBS['upload']")

    def test_permissions_are_empty_and_a_running_upload_is_never_cancelled(self) -> None:
        self.flagged(lambda w: w.update(permissions={"contents": "read"}), "permissions")
        self.flagged(lambda w: w["concurrency"].update({"cancel-in-progress": True}), "concurrency")
        self.flagged(lambda w: w.update(env={"X": "1"}), "top-level keys")

    def test_every_job_runs_in_the_play_internal_environment(self) -> None:
        for job in ("build", "upload"):
            with self.subTest(job):
                self.flagged(lambda w, j=job: w["jobs"][j].pop("environment"), "environment")
                self.flagged(lambda w, j=job: w["jobs"][j].update(environment="firebase-prod"), "environment")
        self.flagged(lambda w: w["jobs"].update(x={"steps": []}), "job x: environment")

    # trace: M2-137
    def test_nothing_is_built_before_the_commits_own_ci_run_is_green(self) -> None:
        # M2-137 (owner decision 7929668571 item 2): the green job waits for CI on github.sha; build needs it, upload needs build.
        green: Get = lambda w: w["jobs"]["green"]  # noqa: E731  # justified: a short accessor reused by the cases below
        self.flagged(lambda w: w["jobs"].pop("green"), "JOBS['green']")
        self.flagged(lambda w: green(w).update({"if": "github.event_name == 'push'"}), "JOBS['green']")
        self.flagged(lambda w: green(w).update({"continue-on-error": True}), "JOBS['green']")
        self.flagged(lambda w: step(w, "green", "play_ci_green").update({"continue-on-error": True}), "JOBS['green']")
        self.flagged(lambda w: step(w, "green", "play_ci_green").update(run="true"), "JOBS['green']")
        self.flagged(lambda w: w["jobs"]["build"].pop("needs"), "JOBS['build']")
        self.flagged(lambda w: w["jobs"]["build"].update({"if": "always() && " + w["jobs"]["build"]["if"]}), "JOBS['build']")
        self.flagged(lambda w: w["jobs"]["upload"].update({"if": "always()"}), "JOBS['upload']")

    # trace: M2-193
    def test_a_commit_that_a_newer_one_replaced_is_not_built(self) -> None:
        # M2-193 (owner decision 7985426907): the green job ends green for it too, so the build reads its answer, and only a plain yes builds.
        w = yaml_load.safe_load((ROOT / c.WORKFLOW).read_text())
        self.assertEqual(w["jobs"]["green"]["outputs"], {n: f"${{{{ steps.wait.outputs.{n} }}}}" for n in ("tested", "sha", "upload")})
        self.assertEqual(step(w, "green", "play_ci_green")["id"], "wait")
        self.assertEqual(w["jobs"]["build"]["if"], c.MAIN_ONLY + " && needs.green.outputs.tested == 'true'")
        self.flagged(lambda w: w["jobs"]["green"].pop("outputs"), "JOBS['green']")
        self.flagged(lambda w: w["jobs"]["green"]["outputs"].update(tested="true"), "JOBS['green']")
        self.flagged(lambda w: step(w, "green", "play_ci_green").pop("id"), "JOBS['green']")
        self.flagged(lambda w: w["jobs"]["build"].update({"if": c.MAIN_ONLY}), "JOBS['build']")
        self.flagged(lambda w: w["jobs"]["build"].update({"if": c.MAIN_ONLY + " && needs.green.outputs.tested != 'false'"}), "JOBS['build']")

    def test_the_tested_commit_is_the_one_that_is_built(self) -> None:
        # github.sha is main's head when the run was started: only the green job, which runs main's own script, takes it (M2-208)
        for job in ("build", "upload"):
            with self.subTest(job):
                self.assertEqual(step(self.wf, job, "checkout")["with"]["ref"], "${{ needs.green.outputs.sha }}")
                self.flagged(lambda w, j=job: step(w, j, "checkout")["with"].pop("ref"), f"JOBS['{job}']")
        for job, ref in (("green", "${{ inputs.commit }}"), ("build", "main"), ("build", "${{ inputs.commit }}"), ("upload", "${{ github.sha }}")):
            with self.subTest(job, ref=ref):
                self.flagged(lambda w, j=job, r=ref: step(w, j, "checkout")["with"].update(ref=r), f"JOBS['{job}']")
        self.flagged(lambda w: w["jobs"]["green"]["outputs"].update(sha="${{ inputs.commit }}"), "JOBS['green']")

    # trace: M2-208
    def test_a_commit_is_claimed_before_it_is_built(self) -> None:
        # The claim is what a later wake for the same commit, or for an older one, finds (play_ci_green.py); a manual run leaves none.
        claim: Get = lambda w: step(w, "green", "upload-artifact")  # noqa: E731  # justified: a short accessor reused by the cases below
        self.assertEqual(claim(self.wf)["with"]["name"], play_ci_green.CLAIM + "${{ steps.wait.outputs.sha }}")
        self.flagged(lambda w: steps(w, "green").remove(claim(w)), "JOBS['green']")
        self.flagged(lambda w: claim(w).update({"if": "steps.wait.outputs.tested == 'true'"}), "JOBS['green']")
        self.flagged(lambda w: claim(w).update({"continue-on-error": True}), "JOBS['green']")
        self.flagged(lambda w: claim(w)["with"].update({"retention-days": 1}), "JOBS['green']")

    def test_the_green_job_reads_actions_and_reaches_no_secret(self) -> None:
        green: Get = lambda w: w["jobs"]["green"]  # noqa: E731  # justified: a short accessor reused by the cases below
        self.flagged(lambda w: green(w).update(environment="play-internal"), "JOBS['green']")
        self.flagged(lambda w: green(w)["permissions"].update(actions="write"), "JOBS['green']")
        self.flagged(lambda w: green(w)["permissions"].update({"id-token": "write"}), "only the upload job may hold id-token")
        self.flagged(lambda w: green(w).update(env={"X": "${{ secrets.GOOGLE_SERVICES_JSON }}"}), "outside the build job's steps")

    def test_id_token_is_the_upload_jobs_alone(self) -> None:
        self.flagged(lambda w: w["jobs"]["build"]["permissions"].update({"id-token": "write"}), "only the upload job may hold id-token")
        self.flagged(lambda w: w["jobs"]["build"].update(permissions="write-all"), "only the upload job may hold id-token")
        self.flagged(lambda w: w.update(permissions={"id-token": "write"}), "never the workflow")
        self.flagged(lambda w: w["jobs"].update(x={"environment": "play-internal", "permissions": {"id-token": "write"}}), "id-token")
        self.flagged(lambda w: w["jobs"]["upload"]["permissions"].pop("id-token"), "JOBS['upload']")
        self.flagged(lambda w: w["jobs"]["upload"].update(permissions="write-all"), "JOBS['upload']")

    def test_exactly_the_three_secrets_by_name_and_only_in_gated_build_steps(self) -> None:
        self.assertEqual(c.CONTEXT_NAMES, ("PLAY_UPLOAD_KEYSTORE_B64", "PLAY_UPLOAD_KEYSTORE_PASSWORD", "GOOGLE_SERVICES_JSON"))
        keys: Get = lambda w: step(w, "build", "base64 -d")  # noqa: E731  # justified: a short accessor reused by the cases below
        self.flagged(lambda w: keys(w)["env"].update(X="${{ secrets.OTHER }}"), "exactly")
        self.flagged(lambda w: keys(w)["env"].update(X="${{ toJSON(secrets) }}"), "exactly")
        self.flagged(lambda w: keys(w)["env"].update(X="${{ secrets['GOOGLE_SERVICES_JSON'] }}"), "JOBS['build']")
        self.flagged(lambda w: keys(w).pop("if"), "without the step-level if")
        self.flagged(lambda w: keys(w).update({"if": "always()"}), "without the step-level if")
        self.flagged(lambda w: step(w, "build", "bundleRelease").update({"if": BUILD_ON + " || true"}), "without the step-level if")
        self.flagged(lambda w: steps(w, "build")[-1].update(env={"X": "${{ secrets.GOOGLE_SERVICES_JSON }}"}), "without the step-level if")
        self.flagged(lambda w: w["jobs"]["build"].update(env={"X": "${{ secrets.GOOGLE_SERVICES_JSON }}"}), "outside the build job's steps")
        self.flagged(lambda w: w["jobs"]["build"].update(secrets="inherit"), "outside the build job's steps")
        self.flagged(lambda w: w["jobs"].update(x={"steps": [{"env": {"X": "${{ secrets.GOOGLE_SERVICES_JSON }}"}}]}), "outside the build job's steps")
        self.flagged(lambda w: steps(w, "upload")[-1]["env"].update(X="${{ secrets.GOOGLE_SERVICES_JSON }}"), "outside the build job's steps")
        self.flagged(lambda w: w.update(env={"X": "${{ secrets.PLAY_UPLOAD_KEYSTORE_B64 }}"}), "outside the build job's steps")

    def test_the_gate_step_gets_every_name_as_presence_only(self) -> None:
        self.assertEqual(set(c.GATE_ENV), {f"HAS_{n}" for n in play_gate.NAMES} | {"PLAY_EVENT"})
        for name in play_gate.ENV_NAMES:
            with self.subTest(name):
                self.flagged(lambda w, n=name: step(w, "build", "gate")["env"].pop(n), "gate step")
        gate: Get = lambda w: step(w, "build", "gate")  # noqa: E731  # justified: a short accessor reused by the cases below
        self.flagged(lambda w: gate(w)["env"].update(HAS_GOOGLE_SERVICES_JSON="${{ secrets.GOOGLE_SERVICES_JSON }}"), "presence only")
        self.flagged(lambda w: gate(w)["env"].update(HAS_WIF_PROVIDER="${{ vars.WIF_PROVIDER }}"), "gate step")
        self.flagged(lambda w: gate(w).update(run="true"), "gate step")
        self.flagged(lambda w: gate(w)["env"].update(PLAY_EVENT="push"), "gate step")  # a manual run would upload
        self.flagged(lambda w: steps(w, "build").append({"run": c.GATE_RUN}), "gate step")
        self.flagged(lambda w: steps(w, "build").insert(3, steps(w, "build").pop(2)), "JOBS['build']")  # the gate after setup-java

    def test_the_version_code_is_the_run_number(self) -> None:
        bundle: Get = lambda w: step(w, "build", "bundleRelease")  # noqa: E731  # justified: a short accessor reused by the cases below
        for value in ("${{ github.run_id }}", "${{ github.run_attempt }}", "1"):
            with self.subTest(value):
                self.flagged(lambda w, v=value: bundle(w)["env"].update(VERSION_CODE=v), "version code")
        self.flagged(lambda w: bundle(w).update(run=c.BUILD_RUN.replace('-Ptally.versionCode="$VERSION_CODE" ', "")), "version code")
        self.flagged(lambda w: steps(w, "build").insert(-1, {"if": BUILD_ON, "run": "./gradlew :app:bundleRelease"}), "version code")
        self.flagged(lambda w: steps(w, "upload").append({"run": "./gradlew :app:bundleRelease"}), "version code")

    def test_the_keystore_lands_outside_the_checkout_and_is_always_deleted(self) -> None:
        self.flagged(lambda w: step(w, "build", "base64 -d").update(run=c.STORE_RUN.replace("$RUNNER_TEMP", "app")), "JOBS['build']")
        self.flagged(lambda w: steps(w, "build")[-1].update({"if": BUILD_ON}), "JOBS['build']")
        self.flagged(lambda w: steps(w, "build")[-1].update(run="rm -f app/google-services.json"), "JOBS['build']")

    def test_the_aab_is_a_one_day_artifact(self) -> None:
        upload: Get = lambda w: step(w, "build", "upload-artifact")  # noqa: E731  # justified: a short accessor reused by the cases below
        self.flagged(lambda w: upload(w)["with"].update({"retention-days": 30}), "JOBS['build']")
        self.flagged(lambda w: upload(w)["with"].update({"if-no-files-found": "warn"}), "JOBS['build']")

    def test_no_name_holds_an_expression(self) -> None:
        # Self-review: names are left out of the freeze and shown in the run UI, where a value derived from a secret is not masked.
        artifact: Get = lambda w: step(w, "build", "upload-artifact")  # noqa: E731  # justified: a short accessor reused by the cases below
        self.flagged(lambda w: artifact(w).update(name="${{ secrets.PLAY_UPLOAD_KEYSTORE_PASSWORD }}"), "unmasked")
        self.flagged(lambda w: artifact(w).update(name="${{ startsWith(secrets.GOOGLE_SERVICES_JSON, '{') }}"), "unmasked")
        self.flagged(lambda w: step(w, "build", "gate").update(name="gate ${{ github.actor }}"), "unmasked")
        self.flagged(lambda w: w["jobs"]["build"].update(name="${{ github.actor }}"), "unmasked")
        self.flagged(lambda w: step(w, "upload", "auth").update(name="${{ steps.auth.outputs.access_token }}"), "unmasked")
        self.flagged(lambda w: w.update(name="${{ github.actor }}"), "unmasked")

    def test_the_upload_job_authenticates_keyless_as_the_play_account_only(self) -> None:
        auth: Get = lambda w: step(w, "upload", "auth")  # noqa: E731  # justified: a short accessor reused by the cases below
        cases = {
            "the firebase service account": lambda w: auth(w)["with"].update(service_account="${{ vars.WIF_SERVICE_ACCOUNT }}"),
            "a stored key": lambda w: auth(w)["with"].update(credentials_json="${{ vars.KEY }}"),
            "the cloud-platform scope": lambda w: auth(w)["with"].update(access_token_scopes="https://www.googleapis.com/auth/cloud-platform"),
            "a credentials file": lambda w: auth(w)["with"].pop("create_credentials_file"),
            "an unpinned action": lambda w: auth(w).update(uses="google-github-actions/auth@v3"),
            "a second step": lambda w: steps(w, "upload").append({"run": "env"}),
            "no checkout for the script": lambda w: steps(w, "upload").pop(0),
            "another artifact": lambda w: step(w, "upload", "download-artifact")["with"].update(name="tally-play"),
            "another script": lambda w: steps(w, "upload")[-1].update(run="python3 -I scripts/other.py"),
        }
        for label, change in cases.items():
            with self.subTest(label):
                self.flagged(change, "JOBS['upload']")

    def test_a_rerun_of_the_upload_job_alone_downloads_the_builds_own_artifact(self) -> None:
        # R1-02 on #626: "Re-run failed jobs" reruns the upload job alone, with a new run_attempt; the build job passes its name.
        self.assertEqual(self.wf["jobs"]["build"]["outputs"]["artifact"], step(self.wf, "build", "upload-artifact")["with"]["name"])
        self.assertEqual(step(self.wf, "upload", "download-artifact")["with"]["name"], "${{ needs.build.outputs.artifact }}")
        download: Get = lambda w: step(w, "upload", "download-artifact")  # noqa: E731  # justified: a short accessor reused by the cases below
        self.flagged(lambda w: download(w)["with"].update(name=c.ARTIFACT), "JOBS['upload']")
        self.flagged(lambda w: w["jobs"]["build"]["outputs"].pop("artifact"), "JOBS['build']")
        self.flagged(lambda w: w["jobs"]["build"]["outputs"].update(artifact="tally-play-${{ github.run_number }}"), "JOBS['build']")

    def test_a_pin_and_a_step_name_change_nothing(self) -> None:
        w = copy.deepcopy(self.wf)
        step(w, "build", "setup-java").update(uses="actions/setup-java@" + "a" * 40, name="renamed")
        step(w, "upload", "auth").update(uses="google-github-actions/auth@" + "b" * 40, name="renamed")
        self.assertEqual(c.workflow_problems(w), [])


# trace: M2-208
class Wake(unittest.TestCase):
    def setUp(self) -> None:
        self.workflows = {p.name: yaml_load.safe_load(p.read_text()) for p in (ROOT / ".github/workflows").glob("*.yml")}

    def flagged(self, change: Callable[..., object], word: str) -> None:
        workflows = copy.deepcopy(self.workflows)
        change(workflows)
        self.assertNotEqual(workflows, self.workflows, "mutation did not apply")
        found = c.wake_problems(workflows)
        self.assertTrue(any(word in p for p in found), f"no problem mentions {word!r}: {found}")

    def test_every_awaited_workflow_ends_with_the_frozen_wake_job(self) -> None:
        for file in (Path(p).name for p in play_ci_green.AWAITED):
            wake: Get = lambda w, f=file: w[f]["jobs"]["play-wake"]  # noqa: E731  # justified: a short accessor reused by the cases below
            cases = {
                "no such file": lambda w, f=file: w.pop(f),
                "no wake job": lambda w, f=file: w[f]["jobs"].pop("play-wake"),
                "on pull requests too": lambda w, wake=wake: wake(w).update({"if": "always()"}),
                "also after a failed job": lambda w, wake=wake: wake(w).update({"if": wake(w)["if"].replace(" && !failure()", "")}),
                "more rights": lambda w, wake=wake: wake(w)["permissions"].update(contents="write"),
                "a red main when it fails": lambda w, wake=wake: wake(w).pop("continue-on-error"),
                "another commit": lambda w, wake=wake: wake(w)["steps"][0].update(run=c.WAKE_RUN.replace("$GITHUB_SHA", "main")),
                "before a job that still runs": lambda w, f=file: w[f]["jobs"].update(late={"steps": []}),
                "one job not waited for": lambda w, wake=wake: wake(w)["needs"].pop(),
            }
            for label, change in cases.items():
                with self.subTest(file, case=label):
                    self.flagged(change, file)


class Wiring(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        for n in (c.WORKFLOW, "scripts/verify.sh", *play_ci_green.AWAITED, "README.md"):
            (self.root / n).parent.mkdir(parents=True, exist_ok=True)
            (self.root / n).write_text(ci_jobs.expand((ROOT / n).read_text()))  # M2-224: the list as one step per command
        self.addCleanup(self._tmp.cleanup)

    def edit(self, name: str, old: str, new: str) -> list[str]:
        text = (self.root / name).read_text()
        self.assertIn(old, text)
        (self.root / name).write_text(text.replace(old, new))
        return c.problems(self.root)

    def test_the_copy_is_clean(self) -> None:
        self.assertEqual(c.problems(self.root), [])

    def test_verify_sh_and_the_tasks_job_run_the_check_and_its_tests(self) -> None:
        for cmd in c.COMMANDS:
            with self.subTest(cmd):
                self.assertIn(f"verify.sh must run `{cmd}` as a step", self.edit("scripts/verify.sh", cmd, "true"))
                self.edit("scripts/verify.sh", "true", cmd)
                self.assertIn(f"ci.yml job tasks must run `{cmd}`", self.edit(".github/workflows/ci.yml", f"run: {cmd}\n", "run: true\n"))
                self.edit(".github/workflows/ci.yml", "run: true\n", f"run: {cmd}\n")

    # trace: M2-208
    def test_the_wake_rule_holds_for_every_workflow_file_there_is(self) -> None:
        # GitHub runs both suffixes and takes on: as a name, a list or a mapping
        both = "{pull_request: null, push: {branches: [main]}}"
        for name, text in (("a.yml", f"on: {both}"), ("b.yaml", f"on: {both}"), ("c.yml", f'"on": {both}'), ("d.yml", "on: [push, pull_request]")):
            with self.subTest(text, file=name):
                file = (self.root / c.WORKFLOW).with_name(name)
                file.write_text(text + "\njobs: {}\n")
                found = c.problems(self.root)
                file.write_text("on: push\njobs: {}\n")
                self.assertEqual(c.problems(self.root), [])
                self.assertTrue(any(name in p for p in found), found)

    def test_the_wake_rule_is_one_of_the_problems(self) -> None:
        self.assertIn("guards.yml: the job play-wake", str(self.edit(play_ci_green.GUARDS_PATH, "  play-wake:", "  other:")))

    def test_the_readme_section_names_every_owner_todo(self) -> None:
        for todo in c.DOC_TODOS:
            with self.subTest(todo):
                found = self.edit("README.md", todo, "M6-OX")
                self.assertTrue(any(todo in p for p in found), found)
                (self.root / "README.md").write_text((ROOT / "README.md").read_text())
        self.edit("README.md", c.DOC_HEADING + "\n", "## Something else\n")
        self.assertEqual(len([p for p in c.problems(self.root) if "README" in p]), len(c.DOC_TODOS))

    def test_an_unreadable_workflow_fails(self) -> None:
        (self.root / c.WORKFLOW).unlink()
        self.assertTrue(any("unreadable" in p for p in c.problems(self.root)))
        (self.root / c.WORKFLOW).write_text("jobs: [")
        self.assertTrue(any("unreadable" in p for p in c.problems(self.root)))


if __name__ == "__main__":
    unittest.main()
