"""Tests for scripts/play_ci_green.py (M2-137, owner decision 7929668571 item 2): the Play internal workflow's first job waits until the
CI run on its own commit is green. Since M2-193 (owner decision 7985426907) main is tested one run at a time, so a commit a newer one has
replaced is not built. No network and no real waiting: the API answers, the clock and the sleep are given by the tests.
Run: python3 -I scripts/test_play_ci_green.py"""

import contextlib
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

# trace: M2-137
SHA = "a" * 40
OTHER = "b" * 40
ENV = {"GITHUB_SHA": SHA, "GITHUB_REPOSITORY": "o/r", "GITHUB_REF": "refs/heads/main"}


def ci_run(status="completed", conclusion="success", **over):
    return {
        "event": "push",
        "head_branch": "main",
        "head_sha": SHA,
        "path": ".github/workflows/ci.yml",
        "run_number": 7,
        "id": 100,
        "run_attempt": 1,
        "html_url": "https://github.com/o/r/actions/runs/1",
        "status": status,
        "conclusion": conclusion,
        **over,
    }


def slow_run(*args, **over):
    return ci_run(*args, path=".github/workflows/ci-slow.yml", **over)


def guards_run(*args, **over):
    return ci_run(*args, path=".github/workflows/guards.yml", **over)


def page(*runs):
    return json.dumps({"total_count": len(runs), "workflow_runs": list(runs)})


GREEN = page(ci_run(), slow_run(), guards_run())  # each workflow's read takes its own run from it


def main_at(sha=OTHER, kind="commit"):
    return json.dumps({"ref": "refs/heads/main", "object": {"type": kind, "sha": sha}})


CANCELLED = page(ci_run(conclusion="cancelled"))


def jobs(total):
    """The jobs API's answer: a run that was still waiting in its concurrency group has none; a started one lists them."""
    return json.dumps({"total_count": total, "jobs": [{}] * min(total, 1)})


NO_JOBS = jobs(0)


class Verdict(unittest.TestCase):
    def verdict(self, *runs):
        return g.verdict(json.loads(page(*runs)), SHA)[0]

    def test_only_a_completed_success_is_green(self):
        self.assertEqual(self.verdict(ci_run()), g.GREEN)
        self.assertEqual(self.verdict(ci_run(conclusion="cancelled")), g.CANCELLED)
        for conclusion in ("failure", "timed_out", "skipped", "neutral", "action_required", "stale", "startup_failure", None, "Success"):
            with self.subTest(conclusion):
                self.assertEqual(self.verdict(ci_run(conclusion=conclusion)), g.RED)

    def test_a_run_that_is_not_done_or_not_there_yet_is_waited_for(self):
        self.assertEqual(self.verdict(), g.WAIT)
        for status in ("queued", "in_progress", "waiting", "requested", "pending", None):
            with self.subTest(status):
                # a re-run keeps an old conclusion out of the answer, but only `completed` counts whatever the conclusion says
                self.assertEqual(self.verdict(ci_run(status=status)), g.WAIT)

    def test_a_green_run_of_anything_else_never_counts(self):
        other = {"head_sha": (OTHER,), "event": ("pull_request", "workflow_dispatch"), "head_branch": ("dev",), "path": (".github/workflows/codeql.yml", None)}
        for key, value in ((k, v) for k, values in other.items() for v in values):
            with self.subTest(key, value=value):
                self.assertEqual(self.verdict(ci_run(**{key: value})), g.WAIT)
                self.assertEqual(self.verdict(ci_run(**{key: value}), ci_run(conclusion="failure")), g.RED)

    def test_the_newest_run_on_the_commit_decides(self):
        old_green, new_red = ci_run(run_number=7), ci_run(run_number=8, conclusion="failure")
        self.assertEqual((self.verdict(old_green, new_red), self.verdict(new_red, old_green)), (g.RED, g.RED))
        self.assertEqual(self.verdict(ci_run(run_number=9), new_red), g.GREEN)

    def test_an_answer_of_another_shape_is_refused(self):
        for answer in ({}, [], None, {"workflow_runs": None}, {"message": "Not Found"}, {"workflow_runs": ["x"]}, {"workflow_runs": [ci_run(run_number="7")]}):
            with self.subTest(answer), self.assertRaises(g.AnswerError):
                g.verdict(answer, SHA)


class Waiting(unittest.TestCase):
    def go(self, answers, env=ENV):
        """main() with one answer per poll (a string, or an exception to raise); the last one repeats. (exit code, output, polls, seconds slept)
        self.output is what the step wrote to GITHUB_OUTPUT."""
        self.paths, clock = [], [0.0]
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        output = Path(tmp.name) / "output"
        output.touch()
        env = {"GITHUB_OUTPUT": str(output), **env}

        def fetch(path):
            self.paths.append(path)
            answer = answers[min(len(self.paths), len(answers)) - 1]
            if isinstance(answer, Exception):
                raise answer
            return answer

        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = g.main([], env, fetch, lambda s: clock.__setitem__(0, clock[0] + s), lambda: clock[0])
        self.output = output.read_text()
        return code, out.getvalue(), len(self.paths), clock[0]

    def test_it_waits_through_no_run_queued_and_running_until_green(self):
        code, out, polls, slept = self.go([page(), page(ci_run("queued", None)), page(ci_run("in_progress", None)), GREEN])
        self.assertEqual((code, polls, slept), (0, 6, 3 * g.INTERVAL), out)
        self.assertIn(f"CI on {SHA} is green", out)

    def test_it_asks_for_the_ci_runs_of_pushes_to_main_on_this_commit(self):
        self.go([GREEN])
        want = [f"repos/o/r/actions/workflows/{w}/runs?branch=main&event=push&head_sha={SHA}&per_page=100" for w in ("ci.yml", "ci-slow.yml", "guards.yml")]
        self.assertEqual(self.paths, want)

    def test_guards_must_be_green_too(self):  # 7956734919 (M2-165): guards left ci.yml, and main is green only with it
        for label, answer, want in (
            ("red", page(guards_run(conclusion="failure")), (1, 3)),
            ("no run of its own, only ci.yml's", page(ci_run()), (1, 3 + g.DEADLINE // g.INTERVAL)),
            ("queued, then green", None, (0, 4)),
        ):
            with self.subTest(label):
                answers = [answer] if answer else [page(guards_run("queued", None)), page(guards_run())]
                code, out, polls, _ = self.go([page(ci_run()), page(slow_run()), *answers])
                self.assertEqual((code, polls), want, out)

    # trace: M2-206
    def test_the_slow_jobs_must_be_green_too(self):  # ci-slow.yml holds firebase, pit, release-smoke, screenshots and ui
        for label, answer, want in (
            ("red", page(slow_run(conclusion="failure")), (1, 2)),
            ("timed out", page(slow_run(conclusion="timed_out")), (1, 2)),
            ("every job skipped", page(slow_run(conclusion="skipped")), (1, 2)),
            ("a broken workflow file", page(slow_run(conclusion="startup_failure")), (1, 2)),
            ("no run of its own, only ci.yml's and guards'", page(ci_run(), guards_run()), (1, 2 + g.DEADLINE // g.INTERVAL)),
            ("still running at the deadline", page(slow_run("in_progress", None)), (1, 2 + g.DEADLINE // g.INTERVAL)),
        ):
            with self.subTest(label):
                code, out, polls, _ = self.go([page(ci_run()), answer])
                self.assertEqual((code, polls, self.output), (*want, ""), out)
                self.assertIn("::error title=No Play upload::", out)
                self.assertNotIn("guards.yml", " ".join(self.paths))  # guards is not asked before the slow jobs are green

    # trace: M2-206
    def test_the_message_names_the_workflow_that_is_missing_or_red(self):
        for answer in (page(ci_run(), guards_run()), page(slow_run(conclusion="failure"))):
            with self.subTest(answer):
                out = self.go([page(ci_run()), answer])[1]
                self.assertIn("ci-slow.yml", out.strip().splitlines()[-1], out)

    # trace: M2-206
    def test_it_waits_for_slow_jobs_that_finish_after_the_quick_ones(self):
        answers = [page(ci_run()), page(), page(slow_run("queued", None)), page(slow_run("in_progress", None)), GREEN]
        code, out, polls, slept = self.go(answers)
        self.assertEqual((code, polls, slept, self.output), (0, 6, 3 * g.INTERVAL, "tested=true\n"), out)

    def test_a_red_run_fails_at_once_and_says_what_to_do(self):
        code, out, polls, _ = self.go([page(ci_run(conclusion="failure"))])
        self.assertEqual((code, polls), (1, 1))
        self.assertIn("::error title=No Play upload::", out)
        for word in ("failure", "https://github.com/o/r/actions/runs/1", "Re-run failed jobs", "no newer play-internal run is running or waiting"):
            self.assertIn(word, out)

    def test_it_gives_up_at_the_deadline_without_a_green(self):
        code, out, _, slept = self.go([page(ci_run("in_progress", None))])
        self.assertEqual(code, 1)
        self.assertIn("::error title=No Play upload::", out)
        self.assertLessEqual(slept, g.DEADLINE)

    def test_a_few_failed_reads_are_retried_and_many_in_a_row_fail(self):
        bad = g.AnswerError("HTTP 502")
        self.assertEqual(self.go([bad] * (g.MAX_FAILED_READS - 1) + [GREEN])[0], 0)
        self.assertEqual(self.go(["not json", GREEN])[0], 0)
        code, out, polls, _ = self.go([bad])
        self.assertEqual((code, polls), (1, g.MAX_FAILED_READS), out)
        self.assertIn("HTTP 502", out)
        # the count is of reads in a row: a good read in between starts it again
        mixed = ([bad] * (g.MAX_FAILED_READS - 1) + [page()]) * 2 + [GREEN]
        self.assertEqual(self.go(mixed)[0], 0)

    def test_a_bad_environment_asks_nothing(self):
        bad = {"GITHUB_SHA": ("", "main", SHA + "\n"), "GITHUB_REPOSITORY": ("", "o/r/../x"), "GITHUB_REF": ("refs/heads/dev", "refs/tags/main")}
        for name, value in ((n, v) for n, values in bad.items() for v in values):
            with self.subTest(name, value=value):
                code, out, polls, _ = self.go([page(ci_run())], {**ENV, name: value})
                self.assertEqual((code, polls), (1, 0), out)
                self.assertIn(name, out)

    def test_output_from_the_api_cannot_start_a_workflow_command(self):
        code, out, _, _ = self.go([page(ci_run(conclusion="x\n::set-output name=a::b", html_url="y\n::warning::z"))])
        self.assertEqual((code, len(out.splitlines())), (1, 1), out)

    def test_arguments_are_refused(self):
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(g.main(["--skip"], ENV, lambda _: self.fail("asked the API")), 2)


# trace: M2-193
class Replaced(unittest.TestCase):
    """A cancelled run on main: replaced by a newer commit's (green end, nothing built) or really cancelled (red)."""

    go = Waiting.go

    def test_green_runs_say_that_the_commit_is_tested(self):
        code, out, _, _ = self.go([GREEN])
        self.assertEqual((code, self.output), (0, "tested=true\n"), out)

    def test_a_waiting_run_that_a_newer_commit_replaced_ends_green_without_a_build(self):
        for label, answers, polls in (
            ("ci.yml", [CANCELLED, NO_JOBS, main_at()], 3),
            ("ci-slow.yml, after a green CI", [page(ci_run()), page(slow_run(conclusion="cancelled")), NO_JOBS, main_at()], 4),
            ("guards.yml, after a green CI", [page(ci_run()), page(slow_run()), page(guards_run(conclusion="cancelled")), NO_JOBS, main_at()], 5),
            ("seen waiting first", [page(ci_run("pending", None)), CANCELLED, NO_JOBS, main_at()], 4),
        ):
            with self.subTest(label):
                code, out, asked, _ = self.go(answers)
                self.assertEqual((code, asked, self.output), (0, polls, "tested=false\n"), out)
                self.assertIn("::notice title=No Play upload::", out)
                self.assertIn("replaced", out)
                self.assertEqual(self.paths[-2:], ["repos/o/r/actions/runs/100/attempts/1/jobs?per_page=1", "repos/o/r/git/ref/heads/main"])

    def test_the_jobs_asked_for_are_those_of_the_cancelled_attempt(self):
        self.go([page(ci_run(conclusion="cancelled", id=12, run_attempt=3)), NO_JOBS, main_at()])
        self.assertEqual(self.paths[1], "repos/o/r/actions/runs/12/attempts/3/jobs?per_page=1")

    # R1-01 on #1360: a merge never cancels a running run, so one with jobs was ended by something else (a person, a job timeout)
    def test_a_run_cancelled_after_it_started_is_red_even_with_a_newer_commit_on_main(self):
        for label, answers in (
            ("one job", [CANCELLED, jobs(1), main_at()]),
            ("ci.yml", [CANCELLED, jobs(14), main_at()]),
            ("ci-slow.yml", [page(ci_run()), page(slow_run(conclusion="cancelled")), jobs(5), main_at()]),
            ("guards.yml", [page(ci_run()), page(slow_run()), page(guards_run(conclusion="cancelled")), jobs(1), main_at()]),
        ):
            with self.subTest(label):
                code, out, asked, _ = self.go(answers)
                self.assertEqual((code, asked, self.output), (1, len(answers) - 1, ""), out)
                self.assertIn("::error title=No Play upload::", out)
                self.assertIn("cancelled", out)
                self.assertNotIn("replaced by", out)

    def test_a_cancelled_run_with_nothing_newer_is_red(self):
        for label, answers in (
            ("ci.yml", [CANCELLED, NO_JOBS, main_at(SHA)]),
            ("ci-slow.yml", [page(ci_run()), page(slow_run(conclusion="cancelled")), NO_JOBS, main_at(SHA)]),
            ("guards.yml", [page(ci_run()), page(slow_run()), page(guards_run(conclusion="cancelled")), NO_JOBS, main_at(SHA)]),
        ):
            with self.subTest(label):
                code, out, asked, _ = self.go(answers)
                self.assertEqual((code, asked, self.output), (1, len(answers), ""), out)
                self.assertIn("::error title=No Play upload::", out)
                self.assertIn("cancelled", out)

    def test_only_cancelled_can_mean_replaced(self):
        for conclusion in ("failure", "timed_out", "startup_failure", "skipped", None):
            with self.subTest(conclusion):
                code, out, asked, _ = self.go([page(ci_run(conclusion=conclusion)), NO_JOBS, main_at()])
                self.assertEqual((code, asked, self.output), (1, 1, ""), out)

    def never_replaced(self, label, reads):
        """`reads`: the answers of one poll, the last of them unusable. Retried, and red when it stays so."""
        with self.subTest(label, reads=reads[-1]):
            code, out, asked, _ = self.go([*reads, CANCELLED, NO_JOBS, main_at()])
            self.assertEqual((code, asked, self.output), (0, len(reads) + 3, "tested=false\n"), out)
            code, out, asked, _ = self.go(reads * g.MAX_FAILED_READS)
            self.assertEqual((code, asked, self.output), (1, len(reads) * g.MAX_FAILED_READS, ""), out)
            self.assertIn("failed", out)

    def test_a_read_of_the_jobs_that_fails_or_says_nothing_never_means_replaced(self):
        answers = [g.AnswerError("HTTP 502"), "not json", "{}", "[]", '{"message": "Not Found"}', '{"total_count": 0}']
        answers += [json.dumps({"total_count": n, "jobs": []}) for n in ("0", -1, None, False)] + ['{"total_count": 0, "jobs": [{}]}']
        for answer in answers:
            self.never_replaced("jobs", [CANCELLED, answer])

    def test_a_cancelled_run_without_an_id_or_attempt_never_means_replaced(self):
        for over in ({"id": None}, {"id": "100"}, {"id": 0}, {"run_attempt": None}, {"run_attempt": "1"}, {"run_attempt": 0}):
            self.never_replaced("run", [page(ci_run(conclusion="cancelled", **over))])

    def test_a_read_of_main_that_fails_or_says_nothing_is_retried_and_never_means_replaced(self):
        bad = (g.AnswerError("HTTP 502"), "not json", "{}", "[]", '{"message": "Not Found"}', '{"object": null}', main_at("main"), main_at(OTHER, "tag"))
        for answer in bad:
            self.never_replaced("main", [CANCELLED, NO_JOBS, answer])

    def test_without_an_output_file_nothing_is_asked_or_one_that_cannot_be_written_fails(self):
        code, out, asked, _ = self.go([GREEN], {**ENV, "GITHUB_OUTPUT": ""})
        self.assertEqual((code, asked), (1, 0), out)
        code, out, _, _ = self.go([GREEN], {**ENV, "GITHUB_OUTPUT": str(ROOT)})  # a directory
        self.assertEqual(code, 1, out)
        self.assertIn("::error title=No Play upload::", out)


class Fetch(unittest.TestCase):
    def test_a_failing_or_hanging_gh_is_a_failed_read(self):
        failed = subprocess.CompletedProcess([], 1, "", "gh: Bad credentials (HTTP 401)")
        for effect in ({"return_value": failed}, {"side_effect": subprocess.TimeoutExpired("gh", 60)}, {"side_effect": FileNotFoundError("gh")}):
            with self.subTest(effect), mock.patch.object(g.subprocess, "run", **effect), self.assertRaises(g.AnswerError):
                g.gh_api("repos/o/r")

    def test_a_good_answer_is_returned_and_the_call_has_a_timeout(self):
        with mock.patch.object(g.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, "{}", "")) as run:
            self.assertEqual(g.gh_api("repos/o/r"), "{}")
        self.assertEqual(run.call_args.args[0], ["gh", "api", "repos/o/r"])
        self.assertGreater(run.call_args.kwargs["timeout"], 0)


class Fits(unittest.TestCase):
    def test_the_deadline_ends_before_the_jobs_timeout_and_covers_the_longest_ci_job(self):
        job = yaml.safe_load((ROOT / ".github/workflows/play-internal.yml").read_text())["jobs"]["green"]
        jobs = [j for path in (g.CI_PATH, g.SLOW_PATH) for j in yaml.safe_load((ROOT / path).read_text())["jobs"].values()]
        self.assertLess(g.DEADLINE + 5 * 60, job["timeout-minutes"] * 60)
        self.assertGreater(g.DEADLINE, 2 * 60 * max(j["timeout-minutes"] for j in jobs))

    def test_the_workflows_it_waits_for_run_on_every_push_to_main(self):
        for path in (g.CI_PATH, g.SLOW_PATH, g.GUARDS_PATH):
            with self.subTest(path):
                self.assertEqual(yaml.safe_load((ROOT / path).read_text())[True]["push"], {"branches": ["main"]})  # no path filter


if __name__ == "__main__":
    unittest.main()
