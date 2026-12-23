"""Tests for scripts/play_ci_green.py (M2-137, owner decision 7929668571 item 2; M2-208, 7996694984): the Play internal workflow's first job
names the newest commit of main that every awaited workflow passed on and that no earlier run took, or none. No network and no real
waiting: a fake API answers and the tests give the sleep and the time. Run: python3 -I scripts/test_play_ci_green.py"""

import contextlib
import datetime
import io
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import yaml

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import play_ci_green as g  # noqa: E402  # justified: must follow the sys.path insert above

# trace: M2-137, M2-208
OLD, MID, NEW = "a" * 40, "b" * 40, "c" * 40  # three commits of main, in the order of their merges
NUMBER = {OLD: 7, MID: 8, NEW: 9}
NOW = datetime.datetime(2026, 12, 23, 12, tzinfo=datetime.UTC)
CI, GUARDS = "ci.yml", "guards.yml"


def run(sha, conclusion="success", **over):
    """One run of the runs API; a conclusion of None is a run in progress."""
    return {
        "event": "push",
        "head_branch": "main",
        "head_sha": sha,
        "head_repository": {"full_name": "o/r"},
        "run_number": NUMBER.get(sha, 1),
        "created_at": "2026-12-23T11:00:00Z",
        "status": "completed" if conclusion else "in_progress",
        "conclusion": conclusion,
        **over,
    }


def artifact(sha, **source):
    return {"name": f"play-commit-{sha}", "workflow_run": {"head_branch": "main", "repository_id": 1, "head_repository_id": 1, **source}}


class Api:
    """The runs per workflow and the artifacts. `fail`: path word -> what a read of it gives instead (an exception or a text)."""

    def __init__(self, runs, artifacts=(), fail=None):
        self.runs, self.artifacts, self.fail, self.paths = {w.rsplit("/", 1)[1]: [] for w in g.AWAITED} | runs, list(artifacts), fail or {}, []

    def __call__(self, path):
        self.paths.append(path)
        for word, answer in self.fail.items():
            if word in path:
                if isinstance(answer, Exception):
                    raise answer
                return answer
        if "/artifacts?" in path:
            found = [a for a in self.artifacts if f"name={a['name']}&" in path]
            return json.dumps({"total_count": len(found), "artifacts": found})
        file = path.split("/workflows/")[1].split("/")[0]
        return json.dumps({"total_count": 1, "workflow_runs": [{"path": f".github/workflows/{file}", **r} for r in self.runs[file]]})


def everywhere(*runs, **over):
    """The same runs in every awaited workflow; `over` replaces one workflow's: guards=[...]."""
    return {w.rsplit("/", 1)[1]: list(runs) for w in g.AWAITED} | {f"{k}.yml": v for k, v in over.items()}


class Case(unittest.TestCase):
    def go(self, api, kind="tested-main", on_sleep=lambda _: None, **env):
        with tempfile.TemporaryDirectory() as tmp, contextlib.redirect_stdout(io.StringIO()) as out:
            output, self.slept = Path(tmp) / "output", []
            output.touch()
            env = {"GITHUB_REPOSITORY": "o/r", "GITHUB_REF": "refs/heads/main", "GITHUB_OUTPUT": str(output), "PLAY_KIND": kind, **env}
            code = g.main([], env, api, lambda s: (self.slept.append(s), on_sleep(api)), NOW)
            self.out, self.written = out.getvalue(), output.read_text()
        return code

    def builds(self, sha, api, **kw):
        self.assertEqual((self.go(api, **kw), self.written), (0, f"sha={sha}\n"), self.out)

    def builds_nothing(self, api, **kw):
        """A green end without a sha: the workflow's build job is skipped."""
        self.assertEqual((self.go(api, **kw), self.written), (0, ""), self.out)
        self.assertIn("::notice title=No Play upload::", self.out)

    def refuses(self, api, word, **kw):
        self.assertEqual((self.go(api, **kw), self.written), (1, ""), self.out)
        self.assertIn("::error title=No Play upload::", self.out)
        self.assertIn(word, self.out)


class TestedCommit(Case):
    def test_the_newest_commit_that_passed_everything_is_built(self):
        self.builds(NEW, Api(everywhere(run(NEW), run(MID), run(OLD))))
        self.builds(NEW, Api(everywhere(run(OLD), run(NEW), run(MID))))  # whatever the order of the answer

    def test_a_newer_untested_commit_is_never_built_in_its_place(self):
        for label, newer in (("in progress", run(NEW, None)), ("queued", run(NEW, None, status="queued")), ("pending", run(NEW, None, status="pending"))):
            with self.subTest(label):
                self.builds(MID, Api(everywhere(newer, run(MID))))
                self.builds_nothing(Api(everywhere(newer)))

    def test_a_red_cancelled_replaced_or_unknown_run_builds_nothing_in_whichever_workflow(self):
        bad = ("failure", "cancelled", "timed_out", "skipped", "neutral", "action_required", "stale", "startup_failure", "Success")
        for file in (w.rsplit("/", 1)[1] for w in g.AWAITED):
            for conclusion in bad:
                with self.subTest(file, conclusion=conclusion):
                    self.builds_nothing(Api(everywhere(run(NEW)) | {file: [run(NEW, conclusion)]}))
                    self.builds(MID, Api(everywhere(run(NEW), run(MID)) | {file: [run(NEW, conclusion), run(MID)]}))

    def test_a_missing_run_of_any_awaited_workflow_builds_nothing(self):
        for file in (w.rsplit("/", 1)[1] for w in g.AWAITED):
            with self.subTest(file):
                self.builds_nothing(Api(everywhere(run(NEW)) | {file: []}))
        self.builds_nothing(Api({}))

    def test_a_completed_status_is_wanted_whatever_the_conclusion_says(self):
        self.builds_nothing(Api(everywhere(run(NEW, status="in_progress"))))

    def test_the_newest_run_on_a_commit_decides(self):
        again = run(NEW, "failure", run_number=12)
        self.builds_nothing(Api(everywhere(run(NEW), guards=[run(NEW), again])))
        self.builds(NEW, Api(everywhere(run(NEW), guards=[run(NEW, "failure"), run(NEW, run_number=12)])))

    def test_a_run_of_a_pull_request_a_fork_or_another_branch_never_counts(self):
        foreign = {
            "a pull request": {"event": "pull_request"},
            "a manual run": {"event": "workflow_dispatch"},
            "another branch": {"head_branch": "dev"},
            "a fork's main": {"head_repository": {"full_name": "evil/r"}},
            "no repository": {"head_repository": None},
            "another workflow": {"path": ".github/workflows/codeql.yml"},
        }
        for label, over in foreign.items():
            with self.subTest(label):
                self.builds_nothing(Api(everywhere(run(NEW, **over))))
                self.builds_nothing(Api(everywhere(run(NEW), guards=[run(NEW, **over)])))
                self.builds(MID, Api(everywhere(run(NEW, **over), run(MID))))

    def test_an_old_commit_is_not_built(self):  # its claim could be gone (kept 30 days)
        self.builds(NEW, Api(everywhere(run(NEW, created_at="2026-12-16T12:00:01Z"))))
        self.builds_nothing(Api(everywhere(run(NEW, created_at="2026-12-16T12:00:00Z"))))

    def test_it_reads_the_runs_of_pushes_to_main_and_the_claim(self):
        api = Api(everywhere(run(NEW)))
        self.go(api)
        want = [f"repos/o/r/actions/workflows/{f}/runs?branch=main&event=push&per_page=100" for f in (CI, GUARDS)]
        self.assertEqual([p for p in api.paths if "/workflows/" in p][:2], want)
        self.assertEqual(api.paths[-1], f"repos/o/r/actions/artifacts?name=play-commit-{NEW}&per_page=100")


class AtMostOnce(Case):
    def test_a_claimed_commit_is_not_built_again(self):
        self.builds_nothing(Api(everywhere(run(NEW)), [artifact(NEW)]))

    def test_nothing_older_than_a_claimed_commit_is_built(self):  # testers never go back, also when the claimed one turned red in a re-run
        for conclusion in ("success", "failure", None):
            with self.subTest(conclusion):
                self.builds_nothing(Api(everywhere(run(NEW, conclusion), run(MID)), [artifact(NEW)]))
        self.builds(NEW, Api(everywhere(run(NEW), run(MID)), [artifact(MID)]))

    def test_each_awaited_workflow_wakes_it_and_one_run_takes_the_commit(self):
        api, taken = Api(everywhere(run(NEW, None), guards=[run(NEW)])), []
        for ci in (None, "success", "success"):  # guards ends first, then ci.yml, then one more wake
            api.runs[CI] = [run(NEW, ci)]
            self.assertEqual(self.go(api), 0, self.out)
            if self.written:
                taken.append(self.written)
                api.artifacts.append(artifact(NEW))  # the workflow's claim step
        self.assertEqual(taken, [f"sha={NEW}\n"])

    def test_an_artifact_of_another_branch_or_a_fork_is_no_claim_and_one_without_a_source_is(self):
        for source in ({"head_branch": "dev"}, {"head_repository_id": 2}):
            with self.subTest(source):
                self.builds(NEW, Api(everywhere(run(NEW)), [artifact(NEW, **source)]))
                self.builds_nothing(Api(everywhere(run(NEW)), [artifact(NEW, **source), artifact(NEW)]))
        self.builds_nothing(Api(everywhere(run(NEW)), [{**artifact(NEW), "workflow_run": None}]))

    def test_a_manual_run_reads_no_claim(self):  # it uploads nothing: MO-O11's bundle, also of a commit the testers have
        api = Api(everywhere(run(NEW)), [artifact(NEW)])
        self.builds(NEW, api, kind="manual")
        self.assertFalse([p for p in api.paths if "artifacts" in p])
        self.builds_nothing(Api(everywhere(run(NEW, "failure"))), kind="manual")


class TheWakingRunEnds(Case):
    def test_a_run_about_to_end_is_looked_at_again(self):
        def ends(api):
            api.runs[CI] = [run(NEW), run(MID)]

        self.builds(NEW, Api(everywhere(run(NEW), run(MID), ci=[run(NEW, None), run(MID)])), on_sleep=ends)
        self.assertEqual(self.slept, [g.PAUSE])

    def test_it_never_waits_for_the_tests_themselves(self):  # the point of M2-208: no runner is held
        self.builds(MID, Api(everywhere(run(NEW, None), run(MID))))
        self.assertEqual(self.slept, [g.PAUSE] * (g.POLLS - 1))
        self.assertLessEqual(sum(self.slept), 30)
        self.builds_nothing(Api(everywhere(run(NEW, None, status="pending"))))
        self.assertEqual(self.slept, [])


class Unreadable(Case):
    def test_a_read_that_keeps_failing_builds_nothing_and_a_passing_one_is_tried_again(self):
        for word in (CI, GUARDS, "artifacts"):
            for bad in (g.AnswerError("HTTP 502"), "not json"):
                with self.subTest(word, bad=bad):
                    self.refuses(Api(everywhere(run(NEW)), fail={word: bad}), "reads failed")
                    self.builds(NEW, Api(everywhere(run(NEW)), fail={word: bad}), on_sleep=lambda api: api.fail.clear())

    def test_an_answer_of_another_shape_builds_nothing(self):
        shapes = ("{}", "[]", "null", '{"message": "Not Found"}')
        runs = ('{"workflow_runs": null}', '{"workflow_runs": ["x"]}', '{"workflow_runs": [{"run_number": "7"}]}')
        claims = ('{"artifacts": []}', '{"total_count": 1, "artifacts": []}', '{"total_count": 1, "artifacts": ["x"]}')
        for word, answers in ((CI, shapes + runs), (GUARDS, shapes + runs), ("artifacts", shapes + claims)):
            for answer in answers:
                with self.subTest(word, answer=answer):
                    self.refuses(Api(everywhere(run(NEW)), fail={word: answer}), "the answer is not")

    def test_a_run_without_a_commit_or_a_time_builds_nothing(self):
        for over in ({"head_sha": "main"}, {"head_sha": None}, {"head_sha": NEW + "\nx=y"}, {"created_at": None}, {"created_at": "2026-12-23"}):
            with self.subTest(over):
                self.refuses(Api(everywhere(run(NEW, **over))), "a run ")

    def test_a_bad_environment_asks_nothing(self):
        bad = {
            "GITHUB_REPOSITORY": ("", "o/r/../x"),
            "GITHUB_REF": ("", "refs/heads/dev", "refs/tags/main"),
            "GITHUB_OUTPUT": ("",),
            "PLAY_KIND": ("", "push", "manual\n"),
        }
        for name, value in ((n, v) for n, values in bad.items() for v in values):
            with self.subTest(name, value=value):
                api = Api(everywhere(run(NEW)))
                self.refuses(api, name, **{name: value})
                self.assertEqual(api.paths, [])

    def test_an_output_file_that_cannot_be_written_fails(self):
        self.refuses(Api(everywhere(run(NEW))), "Nothing is built", GITHUB_OUTPUT=str(ROOT))  # a directory

    def test_output_from_the_api_cannot_start_a_workflow_command(self):
        self.builds_nothing(Api(everywhere(run(NEW, "x\n::set-output name=sha::b"))))
        self.assertEqual([line.split(":")[0] for line in self.out.splitlines()], [NEW, ""])

    def test_arguments_are_refused(self):
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(g.main(["--skip"], {}, lambda _: self.fail("asked the API")), 2)


class Fetch(unittest.TestCase):
    def test_a_failing_or_hanging_gh_is_a_failed_read(self):
        failed = subprocess.CompletedProcess([], 1, "", "gh: Bad credentials (HTTP 401)")
        for effect in ({"return_value": failed}, {"side_effect": subprocess.TimeoutExpired("gh", 60)}, {"side_effect": FileNotFoundError("gh")}):
            with self.subTest(effect), mock.patch.object(g.subprocess, "run", **effect), self.assertRaises(g.AnswerError):
                g.gh_api("repos/o/r")

    def test_a_good_answer_is_returned_and_the_call_has_a_timeout(self):
        with mock.patch.object(g.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, "{}", "")) as called:
            self.assertEqual(g.gh_api("repos/o/r"), "{}")
        self.assertEqual(called.call_args.args[0], ["gh", "api", "repos/o/r"])
        self.assertGreater(called.call_args.kwargs["timeout"], 0)


class Fits(unittest.TestCase):
    def test_every_awaited_workflow_runs_on_every_push_to_main(self):
        self.assertEqual({w.rsplit("/", 1)[1] for w in g.AWAITED} & {CI, GUARDS}, {CI, GUARDS})
        for path in g.AWAITED:
            with self.subTest(path):
                self.assertEqual(yaml.safe_load((ROOT / path).read_text())[True]["push"], {"branches": ["main"]})  # no path filter


if __name__ == "__main__":
    unittest.main()
