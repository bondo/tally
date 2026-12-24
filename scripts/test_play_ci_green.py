"""Tests for scripts/play_ci_green.py (M2-137, owner decision 7929668571 item 2): the Play internal workflow's first job lets a commit through when
its awaited runs are all green (M2-208: they wake it). Since M2-193 (owner decision 7985426907) main is tested one run at a time, so a commit a newer one has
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

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import play_ci_green as g  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

# trace: M2-137
SHA = "a" * 40
OTHER = "b" * 40
NEWER = "c" * 40
ENV = {"PLAY_COMMIT": SHA, "GITHUB_SHA": OTHER, "GITHUB_REPOSITORY": "o/r", "GITHUB_REF": "refs/heads/main"}


def ci_run(status="completed", conclusion="success", **over):
    return {
        "event": "push",
        "head_branch": "main",
        "head_sha": SHA,
        "head_repository": {"full_name": "o/r"},
        "repository": {"full_name": "o/r"},
        "path": ".github/workflows/ci.yml",
        "run_number": 7,
        "id": 100,
        "run_attempt": 1,
        "html_url": "https://github.com/o/r/actions/runs/1",
        "status": status,
        "conclusion": conclusion,
        **over,
    }


def guards_run(*args, **over):
    return ci_run(*args, path=".github/workflows/guards.yml", **over)


def page(*runs):
    return json.dumps({"total_count": len(runs), "workflow_runs": list(runs)})


GREEN = page(ci_run(), guards_run())  # each workflow's read takes its own run from it


def main_at(sha=OTHER, kind="commit"):
    return json.dumps({"ref": "refs/heads/main", "object": {"type": kind, "sha": sha}})


CANCELLED = page(ci_run(conclusion="cancelled"))


def jobs(total):
    """The jobs API's answer: a run that was still waiting in its concurrency group has none; a started one lists them."""
    return json.dumps({"total_count": total, "jobs": [{}] * min(total, 1)})


NO_JOBS = jobs(0)
MAIN = page(ci_run())  # the last pushes to main: this commit alone


def claims(*shas, **source):  # by artifact name
    source = {"head_branch": "main", "repository_id": 1, "head_repository_id": 1, **source}
    return {f"play-commit-{s}": json.dumps({"total_count": 1, "artifacts": [{"name": f"play-commit-{s}", "workflow_run": source}]}) for s in shas}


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
        other["head_repository"] = ({"full_name": "evil/r"}, None)  # M2-208: a fork's push to its own main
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
    def go(self, answers, env=ENV, main=MAIN, taken=None):
        """main() with one answer per poll (a string, or an exception to raise); the last one repeats. (exit code, output, polls, seconds slept)
        self.output is what the step wrote to GITHUB_OUTPUT. `main` (main's last pushes) and `taken` (claims()) answer reads that are no polls."""
        self.paths, self.claim_paths, clock = [], [], [0.0]
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        output = Path(tmp.name) / "output"
        output.touch()
        env = {"GITHUB_OUTPUT": str(output), **env}

        def fetch(path):
            if "/artifacts?" in path or "/runs?branch=main&event=push&per_page" in path:
                self.claim_paths.append(path)
                none = '{"total_count": 0, "artifacts": []}'
                answer = (taken or {}).get(path.split("name=")[1].split("&")[0], none) if "/artifacts?" in path else main
            else:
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
        self.assertEqual((code, polls, slept), (0, 5, 3 * g.INTERVAL), out)
        self.assertIn(f"CI on {SHA} is green", out)

    def test_it_asks_for_the_ci_runs_of_pushes_to_main_on_this_commit(self):
        self.go([GREEN])
        want = [f"repos/o/r/actions/workflows/{w}/runs?branch=main&event=push&head_sha={SHA}&per_page=100" for w in ("ci.yml", "guards.yml")]
        self.assertEqual(self.paths, want)

    def test_guards_must_be_green_too(self):  # 7956734919 (M2-165): guards left ci.yml, and main is green only with it
        for label, answer, want in (
            ("red", page(guards_run(conclusion="failure")), (1, 2)),
            ("no run of its own, only ci.yml's", page(ci_run()), (0, 2 + g.DEADLINE // g.INTERVAL)),
            ("queued, then green", None, (0, 3)),
        ):
            with self.subTest(label):
                answers = [answer] if answer else [page(guards_run("queued", None)), page(guards_run())]
                code, out, polls, _ = self.go([page(ci_run()), *answers])
                self.assertEqual((code, polls), want, out)

    def test_a_red_run_fails_at_once_and_says_what_to_do(self):
        code, out, polls, _ = self.go([page(ci_run(conclusion="failure"))])
        self.assertEqual((code, polls), (1, 1))
        self.assertIn("::error title=No Play upload::", out)
        for word in ("failure", "https://github.com/o/r/actions/runs/1", "Re-run failed jobs", "only when no run is waiting"):
            self.assertIn(word, out)

    # trace: M2-208
    def test_it_holds_no_runner_for_a_run_that_goes_on(self):  # that run wakes this again when it ends
        for label, answers in (
            ("ci.yml runs", [page(ci_run("in_progress", None))]),
            ("guards.yml runs", [page(ci_run()), page(guards_run("in_progress", None))]),
        ):
            with self.subTest(label):
                code, out, _, slept = self.go(answers)
                self.assertEqual((code, self.output), (0, "tested=false\n"), out)
                self.assertLessEqual(slept, g.DEADLINE)
        self.assertLessEqual(g.DEADLINE, 60)

    def test_a_few_failed_reads_are_retried_and_many_in_a_row_fail(self):
        bad = g.AnswerError("HTTP 502")
        self.assertEqual(self.go([bad] * (g.MAX_FAILED_READS - 1) + [GREEN])[0], 0)
        self.assertEqual(self.go(["not json", GREEN])[0], 0)
        code, out, polls, _ = self.go([bad])
        self.assertEqual((code, polls), (1, g.MAX_FAILED_READS), out)
        self.assertIn("HTTP 502", out)
        code, out, _, _ = self.go([page(ci_run("in_progress", None))] * 5 + [bad])  # failing at the deadline is no "not finished"
        self.assertEqual((code, self.output), (1, ""), out)
        # the count is of reads in a row: a good read in between starts it again
        mixed = ([bad] * (g.MAX_FAILED_READS - 1) + [page()]) * 2 + [GREEN]
        self.assertEqual(self.go(mixed)[0], 0)

    def test_a_bad_environment_asks_nothing(self):
        bad = {"GITHUB_SHA": ("", "main", SHA + "\n"), "GITHUB_REPOSITORY": ("", "o/r/../x"), "GITHUB_REF": ("refs/heads/dev", "refs/tags/main")}
        bad["PLAY_COMMIT"] = ("main", SHA[1:], SHA + "\n", SHA + "\nsha=x", None)  # None: not set
        for name, value in ((n, v) for n, values in bad.items() for v in values):
            with self.subTest(name, value=value):
                code, out, polls, _ = self.go([page(ci_run())], {k: v for k, v in {**ENV, name: value}.items() if v is not None})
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
        self.assertEqual((code, self.output), (0, f"tested=true\nsha={SHA}\n"), out)

    def test_a_waiting_run_that_a_newer_commit_replaced_ends_green_without_a_build(self):
        for label, answers, polls in (
            ("ci.yml", [CANCELLED, NO_JOBS, main_at()], 3),
            ("guards.yml, after a green CI", [page(ci_run()), page(guards_run(conclusion="cancelled")), NO_JOBS, main_at()], 4),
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
            ("guards.yml", [page(ci_run()), page(guards_run(conclusion="cancelled")), jobs(1), main_at()]),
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
            ("guards.yml", [page(ci_run()), page(guards_run(conclusion="cancelled")), NO_JOBS, main_at(SHA)]),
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


# trace: M2-208
class AtMostOnce(unittest.TestCase):
    """Every awaited run that ends wakes the workflow: one of them builds the commit, and testers never go back to an older one."""

    go = Waiting.go
    PR = ci_run(head_sha=OTHER, run_number=11, event="pull_request")
    MAIN = page(PR, ci_run(head_sha=NEWER, run_number=8), ci_run(), ci_run(head_sha=OTHER, run_number=5))

    def nothing(self, word, *args, **kw):
        code, out, _, _ = self.go(*args, **kw)
        self.assertEqual((code, self.output), (0, "tested=false\n"), out)
        self.assertIn("::notice title=No Play upload::", out)
        self.assertIn(word, out)

    def test_a_commit_an_earlier_run_took_is_not_built_again(self):
        self.nothing("took", [GREEN], taken=claims(SHA))
        want = ["workflows/ci.yml/runs?branch=main&event=push&per_page=100", f"artifacts?name=play-commit-{SHA}&per_page=100"]
        self.assertEqual(self.claim_paths, [f"repos/o/r/actions/{w}" for w in want])

    def test_a_commit_older_than_one_that_was_taken_is_not_built(self):  # a re-run turned the old one green after the newer upload
        self.nothing("took", [GREEN], main=self.MAIN, taken=claims(NEWER))
        code, out, _, _ = self.go([GREEN], main=self.MAIN, taken=claims(OTHER))  # an older one was: the usual case
        self.assertEqual((code, self.output), (0, f"tested=true\nsha={SHA}\n"), out)

    def test_an_artifact_of_another_branch_or_a_fork_is_no_claim_and_one_without_a_source_is(self):
        other_name = {f"play-commit-{SHA}": claims(OTHER)[f"play-commit-{OTHER}"]}
        for taken in (claims(SHA, head_branch="dev"), claims(SHA, head_repository_id=2), other_name):
            with self.subTest(taken):
                self.assertEqual(self.go([GREEN], taken=taken)[0], 0)
                self.assertIn("tested=true", self.output)
        unknown = json.dumps({"total_count": 1, "artifacts": [{"name": f"play-commit-{SHA}", "workflow_run": None}]})
        self.nothing("took", [GREEN], taken={f"play-commit-{SHA}": unknown})

    def test_a_claim_or_a_list_of_main_that_cannot_be_read_builds_nothing(self):
        error, name = g.AnswerError("HTTP 502"), f"play-commit-{SHA}"
        bad = [{"taken": {name: a}} for a in (error, "not json", "{}", "[]", '{"artifacts": []}', '{"total_count": 1, "artifacts": []}')]
        bad += [{"main": a} for a in (error, "not json", "{}", page(), page(ci_run(head_sha=NEWER)))]  # also one without this commit
        for kw in bad:
            with self.subTest(kw):
                code, out, _, _ = self.go([GREEN], **kw)
                self.assertEqual((code, self.output), (1, ""), out)

    def test_a_manual_run_takes_mains_head_and_reads_no_claim(self):  # it uploads nothing: the bundle for MO-O11
        env, head = {**ENV, "PLAY_COMMIT": ""}, page(ci_run(head_sha=OTHER), guards_run(head_sha=OTHER))
        code, out, _, _ = self.go([head], env, taken=claims(OTHER))
        self.assertEqual((code, self.output, self.claim_paths), (0, f"tested=true\nsha={OTHER}\n", []), out)
        self.nothing("no CI run", [GREEN], env)  # green on another commit only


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
    def test_the_deadline_ends_before_the_jobs_timeout(self):
        job = yaml_load.safe_load((ROOT / ".github/workflows/play-internal.yml").read_text())["jobs"]["green"]
        self.assertLess(g.DEADLINE + 5 * 60, job["timeout-minutes"] * 60)

    def test_the_workflows_it_waits_for_run_on_every_push_to_main(self):
        self.assertLessEqual({g.CI_PATH, g.GUARDS_PATH}, set(g.AWAITED))
        for path in g.AWAITED:  # no path filter: every main commit gets a run
            self.assertEqual(yaml_load.safe_load((ROOT / path).read_text())[True]["push"], {"branches": ["main"]}, path)

    # trace: M2-206.1
    def test_the_slow_jobs_are_waited_for_as_part_of_the_ci_run(self):
        """ci-slow.yml has no run of its own on main: in AWAITED it would stop every upload."""
        self.assertNotIn(".github/workflows/ci-slow.yml", g.AWAITED)
        jobs = yaml_load.safe_load((ROOT / g.CI_PATH).read_text())["jobs"]
        self.assertIn("ci-slow.yml", jobs["slow"]["uses"])
        self.assertIn("slow", jobs["play-wake"]["needs"])


if __name__ == "__main__":
    unittest.main()
