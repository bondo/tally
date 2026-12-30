"""Tests for scripts/play_ci_green.py (M2-137, owner decision 7929668571 item 2): the Play internal workflow's first job lets a commit through when
its awaited runs are all green (M2-208: they wake it). Since M2-193 (owner decision 7985426907) main is tested one run at a time, so a commit a newer one has
replaced is not built.
Since M2-410 (8226218173) two uploads are at least 10 hours apart, a critical fix aside.
No network and no real waiting: the API answers, the clock and the sleep are given by the tests.
Run: python3 -I scripts/test_play_ci_green.py"""

import contextlib
import io
import json
import subprocess
import sys
import tempfile
import unittest
from collections.abc import Mapping, Sequence
from pathlib import Path
from typing import Any
from unittest import mock

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))
import play_ci_green as g  # noqa: E402  # justified: must follow the sys.path insert above
import yaml_load  # noqa: E402  # justified: must follow the sys.path insert above

# trace: M2-137
SHA = "a" * 40
OTHER = "b" * 40
NEWER = "c" * 40
FIRST = "d" * 40  # the commit of the last upload
LAST_UPLOAD = "2026-12-30T13:36:42Z"
LAST = 1798637802  # the same, in seconds
HOUR = 3600
ENV = {
    "GITHUB_EVENT_NAME": "workflow_dispatch",
    "GITHUB_RUN_ATTEMPT": "1",
    "PLAY_CRITICAL": "false",
    "PLAY_COMMIT": SHA,
    "GITHUB_SHA": OTHER,
    "GITHUB_REPOSITORY": "o/r",
    "GITHUB_REF": "refs/heads/main",
}


def ci_run(status: object = "completed", conclusion: object = "success", **over: object) -> dict[str, Any]:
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


def guards_run(*args: object, **over: object) -> dict[str, Any]:
    return ci_run(*args, path=".github/workflows/guards.yml", **over)


def page(*runs: object) -> str:
    return json.dumps({"total_count": len(runs), "workflow_runs": list(runs)})


GREEN = page(ci_run(), guards_run())  # each workflow's read takes its own run from it


def main_at(sha: str = OTHER, kind: str = "commit") -> str:
    return json.dumps({"ref": "refs/heads/main", "object": {"type": kind, "sha": sha}})


CANCELLED = page(ci_run(conclusion="cancelled"))


def jobs(total: int) -> str:
    """The jobs API's answer: a run that was still waiting in its concurrency group has none; a started one lists them."""
    return json.dumps({"total_count": total, "jobs": [{}] * min(total, 1)})


NO_JOBS = jobs(0)
UPLOADED = ci_run(head_sha=FIRST, run_number=1)
MAIN = page(ci_run(), UPLOADED)  # the last pushes to main: this commit and the uploaded one


def claims(*shas: str, **source: object) -> dict[str, str]:  # by artifact name
    source = {"head_branch": "main", "repository_id": 1, "head_repository_id": 1, "id": 500, **source}
    return {f"play-commit-{s}": json.dumps({"total_count": 1, "artifacts": [{"name": f"play-commit-{s}", "workflow_run": source}]}) for s in shas}


def upload_job(step: object = "success", conclusion: object = "success", at: object = LAST_UPLOAD, **over: object) -> dict[str, Any]:
    """The upload job of a play-internal run. `step`: how its upload step ended, "" for a job that never started."""
    steps = [{"name": "Set up job", "conclusion": "success"}, {"name": g.UPLOAD_STEP, "conclusion": step}] if step != "" else []
    return {"name": g.UPLOAD_JOB, "status": "completed", "conclusion": conclusion, "completed_at": at, "steps": steps, **over}


def play_jobs(*uploads: object) -> str:
    listed = [{"name": "check that main's runs on the commit are green", "status": "completed", "conclusion": "success", "steps": []}, *uploads]
    return json.dumps({"total_count": len(listed), "jobs": listed})


class Verdict(unittest.TestCase):
    def verdict(self, *runs: object) -> str:
        return g.verdict(json.loads(page(*runs)), SHA)[0]

    def test_only_a_completed_success_is_green(self) -> None:
        self.assertEqual(self.verdict(ci_run()), g.GREEN)
        self.assertEqual(self.verdict(ci_run(conclusion="cancelled")), g.CANCELLED)
        for conclusion in ("failure", "timed_out", "skipped", "neutral", "action_required", "stale", "startup_failure", None, "Success"):
            with self.subTest(conclusion):
                self.assertEqual(self.verdict(ci_run(conclusion=conclusion)), g.RED)

    def test_a_run_that_is_not_done_or_not_there_yet_is_waited_for(self) -> None:
        self.assertEqual(self.verdict(), g.WAIT)
        for status in ("queued", "in_progress", "waiting", "requested", "pending", None):
            with self.subTest(status):
                # a re-run keeps an old conclusion out of the answer, but only `completed` counts whatever the conclusion says
                self.assertEqual(self.verdict(ci_run(status=status)), g.WAIT)

    def test_a_green_run_of_anything_else_never_counts(self) -> None:
        other: dict[str, tuple[object, ...]] = {
            "head_sha": (OTHER,),
            "event": ("pull_request", "workflow_dispatch"),
            "head_branch": ("dev",),
            "path": (".github/workflows/codeql.yml", None),
        }
        other["head_repository"] = ({"full_name": "evil/r"}, None)  # M2-208: a fork's push to its own main
        for key, value in ((k, v) for k, values in other.items() for v in values):
            with self.subTest(key, value=value):
                self.assertEqual(self.verdict(ci_run(**{key: value})), g.WAIT)
                self.assertEqual(self.verdict(ci_run(**{key: value}), ci_run(conclusion="failure")), g.RED)

    def test_the_newest_run_on_the_commit_decides(self) -> None:
        old_green, new_red = ci_run(run_number=7), ci_run(run_number=8, conclusion="failure")
        self.assertEqual((self.verdict(old_green, new_red), self.verdict(new_red, old_green)), (g.RED, g.RED))
        self.assertEqual(self.verdict(ci_run(run_number=9), new_red), g.GREEN)

    def test_an_answer_of_another_shape_is_refused(self) -> None:
        shapes: tuple[object, ...] = (
            {},
            [],
            None,
            {"workflow_runs": None},
            {"message": "Not Found"},
            {"workflow_runs": ["x"]},
            {"workflow_runs": [ci_run(run_number="7")]},
        )
        for answer in shapes:
            with self.subTest(answer), self.assertRaises(g.AnswerError):
                g.verdict(answer, SHA)


class Polls(unittest.TestCase):
    """The step run on given answers, for the classes below."""

    def go(
        self,
        answers: Sequence[str | Exception],
        env: Mapping[str, str] = ENV,
        main: str | Exception = MAIN,
        taken: Mapping[str, str | Exception] | None = None,
        guards: str | Exception | None = None,
        uploads: Mapping[int, str | Exception] | None = None,
        now: float = LAST + 10 * HOUR,
    ) -> tuple[int, str, int, float]:
        """main() with one answer per poll (a string, or an exception to raise); the last one repeats. (exit code, output, polls, seconds slept)
        self.output is what the step wrote to GITHUB_OUTPUT. These answer reads that are no polls: `main` (main's last pushes in ci.yml),
        `guards` (in guards.yml, by default the same), `taken` (claims(), by default FIRST's) and `uploads` (the jobs of a claim's run by its id,
        by default one upload at LAST). `now` is the time of day."""
        self.paths: list[str] = []
        self.claim_paths: list[str] = []
        clock = [0.0]
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        output = Path(tmp.name) / "output"
        output.touch()
        env = {"GITHUB_OUTPUT": str(output), **env}
        if guards is None:
            guards = main.replace("ci.yml", "guards.yml") if isinstance(main, str) else main
        claimed: dict[str, str | Exception] = {**claims(FIRST), **(taken or {})}

        def fetch(path: str) -> str:
            answer: str | Exception | None
            if "/artifacts?" in path:
                self.claim_paths.append(path)
                answer = claimed.get(path.split("name=")[1].split("&")[0], '{"total_count": 0, "artifacts": []}')
            elif "/runs?branch=main&event=push&per_page" in path:
                self.claim_paths.append(path)
                answer = guards if "/guards.yml/" in path else main
            elif path.endswith("/jobs?filter=all&per_page=100"):
                self.claim_paths.append(path)
                answer = (uploads or {}).get(int(path.split("/")[-2]), play_jobs(upload_job()))
            else:
                self.paths.append(path)
                answer = answers[min(len(self.paths), len(answers)) - 1]
            if isinstance(answer, Exception):
                raise answer
            return answer

        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = g.main([], env, fetch, lambda s: clock.__setitem__(0, clock[0] + s), lambda: clock[0], lambda: now)
        self.output = output.read_text()
        return code, out.getvalue(), len(self.paths), clock[0]


class Waiting(Polls):
    def test_it_waits_through_no_run_queued_and_running_until_green(self) -> None:
        code, out, polls, slept = self.go([page(), page(ci_run("queued", None)), page(ci_run("in_progress", None)), GREEN])
        self.assertEqual((code, polls, slept), (0, 5, 3 * g.INTERVAL), out)
        self.assertIn(f"CI on {SHA} is green", out)

    def test_it_asks_for_the_ci_runs_of_pushes_to_main_on_this_commit(self) -> None:
        self.go([GREEN])
        want = [f"repos/o/r/actions/workflows/{w}/runs?branch=main&event=push&head_sha={SHA}&per_page=100" for w in ("ci.yml", "guards.yml")]
        self.assertEqual(self.paths, want)

    def test_guards_must_be_green_too(self) -> None:  # 7956734919 (M2-165): guards left ci.yml, and main is green only with it
        for label, answer, want in (
            ("red", page(guards_run(conclusion="failure")), (1, 2)),
            ("no run of its own, only ci.yml's", page(ci_run()), (0, 2 + g.DEADLINE // g.INTERVAL)),
            ("queued, then green", None, (0, 3)),
        ):
            with self.subTest(label):
                answers = [answer] if answer else [page(guards_run("queued", None)), page(guards_run())]
                code, out, polls, _ = self.go([page(ci_run()), *answers])
                self.assertEqual((code, polls), want, out)

    def test_a_red_run_fails_at_once_and_says_what_to_do(self) -> None:
        code, out, polls, _ = self.go([page(ci_run(conclusion="failure"))])
        self.assertEqual((code, polls), (1, 1))
        self.assertIn("::error title=No Play upload::", out)
        for word in ("failure", "https://github.com/o/r/actions/runs/1", "Re-run failed jobs", "only when no run is waiting"):
            self.assertIn(word, out)

    # trace: M2-208
    def test_it_holds_no_runner_for_a_run_that_goes_on(self) -> None:  # that run wakes this again when it ends
        for label, answers in (
            ("ci.yml runs", [page(ci_run("in_progress", None))]),
            ("guards.yml runs", [page(ci_run()), page(guards_run("in_progress", None))]),
        ):
            with self.subTest(label):
                code, out, _, slept = self.go(answers)
                self.assertEqual((code, self.output), (0, "tested=false\n"), out)
                self.assertLessEqual(slept, g.DEADLINE)
        self.assertLessEqual(g.DEADLINE, 60)

    def test_a_few_failed_reads_are_retried_and_many_in_a_row_fail(self) -> None:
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

    def test_a_bad_environment_asks_nothing(self) -> None:
        bad: dict[str, tuple[str | None, ...]] = {
            "GITHUB_SHA": ("", "main", SHA + "\n"),
            "GITHUB_REPOSITORY": ("", "o/r/../x"),
            "GITHUB_REF": ("refs/heads/dev", "refs/tags/main"),
        }
        bad["GITHUB_EVENT_NAME"] = ("", "push", "workflow_run", None)
        bad["GITHUB_RUN_ATTEMPT"] = ("", "0", "x", None)
        bad["PLAY_CRITICAL"] = ("True", "yes", "1", "true\n", None)
        bad["PLAY_COMMIT"] = ("main", SHA[1:], SHA + "\n", SHA + "\nsha=x", None)  # None: not set
        for name, value in ((n, v) for n, values in bad.items() for v in values):
            with self.subTest(name, value=value):
                code, out, polls, _ = self.go([page(ci_run())], {k: v for k, v in {**ENV, name: value}.items() if v is not None})
                self.assertEqual((code, polls), (1, 0), out)
                self.assertIn(name, out)

    def test_output_from_the_api_cannot_start_a_workflow_command(self) -> None:
        code, out, _, _ = self.go([page(ci_run(conclusion="x\n::set-output name=a::b", html_url="y\n::warning::z"))])
        self.assertEqual((code, len(out.splitlines())), (1, 1), out)

    def test_arguments_are_refused(self) -> None:
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(g.main(["--skip"], ENV, lambda _: self.fail("asked the API")), 2)


# trace: M2-193
class Replaced(Polls):
    """A cancelled run on main: replaced by a newer commit's (green end, nothing built) or really cancelled (red)."""

    def test_green_runs_say_that_the_commit_is_tested(self) -> None:
        code, out, _, _ = self.go([GREEN])
        self.assertEqual((code, self.output), (0, f"tested=true\nsha={SHA}\nupload=true\n"), out)

    def test_a_waiting_run_that_a_newer_commit_replaced_ends_green_without_a_build(self) -> None:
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

    def test_the_jobs_asked_for_are_those_of_the_cancelled_attempt(self) -> None:
        self.go([page(ci_run(conclusion="cancelled", id=12, run_attempt=3)), NO_JOBS, main_at()])
        self.assertEqual(self.paths[1], "repos/o/r/actions/runs/12/attempts/3/jobs?per_page=1")

    # R1-01 on #1360: a merge never cancels a running run, so one with jobs was ended by something else (a person, a job timeout)
    def test_a_run_cancelled_after_it_started_is_red_even_with_a_newer_commit_on_main(self) -> None:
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

    def test_a_cancelled_run_with_nothing_newer_is_red(self) -> None:
        for label, answers in (
            ("ci.yml", [CANCELLED, NO_JOBS, main_at(SHA)]),
            ("guards.yml", [page(ci_run()), page(guards_run(conclusion="cancelled")), NO_JOBS, main_at(SHA)]),
        ):
            with self.subTest(label):
                code, out, asked, _ = self.go(answers)
                self.assertEqual((code, asked, self.output), (1, len(answers), ""), out)
                self.assertIn("::error title=No Play upload::", out)
                self.assertIn("cancelled", out)

    def test_only_cancelled_can_mean_replaced(self) -> None:
        for conclusion in ("failure", "timed_out", "startup_failure", "skipped", None):
            with self.subTest(conclusion):
                code, out, asked, _ = self.go([page(ci_run(conclusion=conclusion)), NO_JOBS, main_at()])
                self.assertEqual((code, asked, self.output), (1, 1, ""), out)

    def never_replaced(self, label: str, reads: list[str | Exception]) -> None:
        """`reads`: the answers of one poll, the last of them unusable. Retried, and red when it stays so."""
        with self.subTest(label, reads=reads[-1]):
            code, out, asked, _ = self.go([*reads, CANCELLED, NO_JOBS, main_at()])
            self.assertEqual((code, asked, self.output), (0, len(reads) + 3, "tested=false\n"), out)
            code, out, asked, _ = self.go(reads * g.MAX_FAILED_READS)
            self.assertEqual((code, asked, self.output), (1, len(reads) * g.MAX_FAILED_READS, ""), out)
            self.assertIn("failed", out)

    def test_a_read_of_the_jobs_that_fails_or_says_nothing_never_means_replaced(self) -> None:
        answers: list[str | Exception] = [g.AnswerError("HTTP 502"), "not json", "{}", "[]", '{"message": "Not Found"}', '{"total_count": 0}']
        answers += [json.dumps({"total_count": n, "jobs": []}) for n in ("0", -1, None, False)] + ['{"total_count": 0, "jobs": [{}]}']
        for answer in answers:
            self.never_replaced("jobs", [CANCELLED, answer])

    def test_a_cancelled_run_without_an_id_or_attempt_never_means_replaced(self) -> None:
        for over in ({"id": None}, {"id": "100"}, {"id": 0}, {"run_attempt": None}, {"run_attempt": "1"}, {"run_attempt": 0}):
            self.never_replaced("run", [page(ci_run(conclusion="cancelled", **over))])

    def test_a_read_of_main_that_fails_or_says_nothing_is_retried_and_never_means_replaced(self) -> None:
        bad = (g.AnswerError("HTTP 502"), "not json", "{}", "[]", '{"message": "Not Found"}', '{"object": null}', main_at("main"), main_at(OTHER, "tag"))
        for answer in bad:
            self.never_replaced("main", [CANCELLED, NO_JOBS, answer])

    def test_without_an_output_file_nothing_is_asked_or_one_that_cannot_be_written_fails(self) -> None:
        code, out, asked, _ = self.go([GREEN], {**ENV, "GITHUB_OUTPUT": ""})
        self.assertEqual((code, asked), (1, 0), out)
        code, out, _, _ = self.go([GREEN], {**ENV, "GITHUB_OUTPUT": str(ROOT)})  # a directory
        self.assertEqual(code, 1, out)
        self.assertIn("::error title=No Play upload::", out)


# trace: M2-208
class AtMostOnce(Polls):
    """Every awaited run that ends wakes the workflow: one of them builds the commit, and testers never go back to an older one."""

    PR = ci_run(head_sha=OTHER, run_number=11, event="pull_request")
    MAIN = page(PR, ci_run(head_sha=NEWER, run_number=8), ci_run(), ci_run(head_sha=OTHER, run_number=5))

    def nothing(self, word: str, *args: Any, **kw: Any) -> None:
        code, out, _, _ = self.go(*args, **kw)
        self.assertEqual((code, self.output), (0, "tested=false\n"), out)
        self.assertIn("::notice title=No Play upload::", out)
        self.assertIn(word, out)

    def test_a_commit_an_earlier_run_took_is_not_built_again(self) -> None:
        self.nothing("took", [GREEN], taken=claims(SHA))
        want = [f"workflows/{w}.yml/runs?branch=main&event=push&per_page=100" for w in ("ci", "guards")] + [f"artifacts?name=play-commit-{SHA}&per_page=100"]
        self.assertEqual(self.claim_paths, [f"repos/o/r/actions/{w}" for w in want])

    def test_a_commit_older_than_one_that_was_taken_is_not_built(self) -> None:  # a re-run turned the old one green after the newer upload
        self.nothing("took", [GREEN], main=self.MAIN, taken=claims(NEWER))
        main = self.MAIN.replace('"completed"', '"in_progress"', 2)  # the pull request's run and NEWER's
        code, out, _, _ = self.go([GREEN], main=main, taken=claims(OTHER))  # an older one was: the usual case
        self.assertEqual((code, self.output), (0, f"tested=true\nsha={SHA}\nupload=true\n"), out)

    def test_an_artifact_of_another_branch_or_a_fork_is_no_claim_and_one_without_a_source_is(self) -> None:
        other_name = {f"play-commit-{SHA}": claims(OTHER)[f"play-commit-{OTHER}"]}
        for taken in (claims(SHA, head_branch="dev"), claims(SHA, head_repository_id=2), other_name):
            with self.subTest(taken):
                self.assertEqual(self.go([GREEN], taken=taken)[0], 0)
                self.assertIn("tested=true", self.output)
        unknown = json.dumps({"total_count": 1, "artifacts": [{"name": f"play-commit-{SHA}", "workflow_run": None}]})
        self.nothing("took", [GREEN], taken={f"play-commit-{SHA}": unknown})

    def test_a_claim_or_a_list_of_main_that_cannot_be_read_builds_nothing(self) -> None:
        error, name = g.AnswerError("HTTP 502"), f"play-commit-{SHA}"
        bad: list[dict[str, Any]] = [{"taken": {name: a}} for a in (error, "not json", "{}", "[]", '{"artifacts": []}', '{"total_count": 1, "artifacts": []}')]
        bad += [{"main": a} for a in (error, "not json", "{}", page(), page(ci_run(head_sha=NEWER)))]  # also one without this commit
        for kw in bad:
            with self.subTest(kw):
                code, out, _, _ = self.go([GREEN], **kw)
                self.assertEqual((code, self.output), (1, ""), out)

    def test_a_manual_run_takes_mains_head_and_reads_no_claim(self) -> None:  # it uploads nothing: the bundle for MO-O11
        env, head = {**ENV, "PLAY_COMMIT": ""}, page(ci_run(head_sha=OTHER), guards_run(head_sha=OTHER))
        code, out, _, _ = self.go([head], env, taken=claims(OTHER))
        self.assertEqual((code, self.output, self.claim_paths), (0, f"tested=true\nsha={OTHER}\nupload=false\n", []), out)
        self.nothing("no CI run", [GREEN], env)  # green on another commit only


# trace: M2-410
class Pause(Polls):
    """Owner decision 8226218173: at least 10 hours between two uploads to Play, unless a person says that the commit is a critical fix."""

    HOURLY = {**ENV, "GITHUB_EVENT_NAME": "schedule", "PLAY_COMMIT": "", "PLAY_CRITICAL": ""}
    CRITICAL = {**ENV, "PLAY_CRITICAL": "true"}
    STARTS = (("woken for a commit", ENV), ("hourly", HOURLY))
    SOON = LAST + 60

    def builds(self, sha: str, *args: Any, **kw: Any) -> None:
        code, out, _, _ = self.go([GREEN], *args, **kw)
        self.assertEqual((code, self.output), (0, f"tested=true\nsha={sha}\nupload=true\n"), out)

    def nothing(self, word: str, *args: Any, code: int = 0, **kw: Any) -> None:
        got, out, _, _ = self.go([GREEN], *args, **kw)
        self.assertEqual((got, self.output), (code, "" if code else "tested=false\n"), out)
        self.assertIn("::error title=No Play upload::" if code else "::notice title=No Play upload::", out)
        self.assertIn(word, out)

    def test_nothing_goes_up_before_ten_hours_have_passed(self) -> None:
        for label, env in self.STARTS:
            for after in (-HOUR, 0, 1, 10 * HOUR - 1, 10 * HOUR - 0.001):
                with self.subTest(label, seconds_after=after):
                    self.nothing("until 2026-12-30 23:36:42 UTC", env, now=LAST + after)
            for after in (10 * HOUR, 10 * HOUR + 1, 90 * HOUR):
                with self.subTest(label, seconds_after=after):
                    self.builds(SHA, env, now=LAST + after)

    def test_the_newest_green_commit_goes_up_when_the_time_is_over(self) -> None:
        def main(**newer: object) -> str:
            return page(UPLOADED, ci_run(), ci_run(head_sha=NEWER, run_number=8, **newer), ci_run(head_sha=OTHER, run_number=5))

        for label, env in self.STARTS:
            with self.subTest(label):
                self.builds(NEWER, env, main=main())
                self.builds(SHA, env, main=main(conclusion="failure"))
                self.builds(SHA, env, main=main(status="in_progress", conclusion=None))
                self.builds(SHA, env, main=main(), guards=page(guards_run()))  # NEWER has no Guards run yet
                self.builds(SHA, env, main=main(), guards=page(guards_run(), guards_run(head_sha=NEWER, run_number=8, conclusion="cancelled")))
                self.builds(SHA, env, main=main(head_repository={"full_name": "evil/r"}))
        self.assertEqual(self.paths, [], "the hourly start names no commit to ask for")

    def test_a_re_run_uploads_nothing(self) -> None:
        """S1-01 on #1934: it would claim the newest commit under its old version code, which Play refuses once a newer run has uploaded."""
        for env in (ENV, self.HOURLY, self.CRITICAL):
            with self.subTest(env):
                self.nothing("re-run", {**env, "GITHUB_RUN_ATTEMPT": "2"})
                self.assertEqual((self.paths, self.claim_paths), ([], []))
        self.go([page(ci_run(head_sha=OTHER), guards_run(head_sha=OTHER))], {**ENV, "PLAY_COMMIT": "", "GITHUB_RUN_ATTEMPT": "2"})
        self.assertEqual(self.output, f"tested=true\nsha={OTHER}\nupload=false\n")  # a manual run, for its AAB alone
        self.assertIn("a re-run of this run uploads nothing", self.go([page(ci_run(conclusion="failure"))])[1])

    def test_a_commit_just_seen_green_is_not_passed_over_for_an_older_one(self) -> None:  # the lists of pushes can lag behind
        self.builds(SHA, ENV, guards=page(guards_run(head_sha=FIRST, run_number=1)))

    def test_the_hourly_start_builds_nothing_twice_and_nothing_that_is_not_green(self) -> None:
        self.nothing("took", self.HOURLY, taken=claims(SHA))
        self.nothing("took", self.HOURLY, main=page(ci_run(), ci_run(head_sha=NEWER, run_number=8, status="queued")), taken=claims(NEWER))
        self.nothing("none of the last", self.HOURLY, main=page(ci_run(conclusion="failure")))

    def test_a_run_that_put_nothing_on_play_does_not_start_the_time(self) -> None:
        main = page(ci_run(head_sha=NEWER, run_number=8), ci_run(), UPLOADED)
        for label, job in (
            ("refused by Play", upload_job("failure", "failure")),
            ("failed before the upload", upload_job("skipped", "failure")),
            ("cancelled before the upload", upload_job("skipped", "cancelled")),
            ("the build failed, or the upload is off", upload_job("", "skipped")),
            ("never got a runner", upload_job("", "cancelled")),
            ("its set-up failed, with no later step listed", {**upload_job("", "failure"), "steps": [{"name": "Set up job", "conclusion": "failure"}]}),
        ):
            with self.subTest(label):
                kw: dict[str, Any] = {"main": main, "taken": claims(SHA, id=501), "uploads": {501: play_jobs({**job, "completed_at": "2026-12-30T23:00:00Z"})}}
                self.builds(NEWER, self.HOURLY, **kw)
                self.nothing("until 2026-12-30 23:36:42 UTC", self.HOURLY, now=LAST + 10 * HOUR - 1, **kw)  # the upload before it still counts

    def test_an_upload_that_went_up_or_may_have_counts_however_its_job_ended(self) -> None:
        for step, conclusion in (("success", "success"), ("success", "failure"), ("success", "cancelled"), ("cancelled", "cancelled"), (None, "failure")):
            with self.subTest(step, job=conclusion):
                self.nothing("until 2026-12-30 23:36:42 UTC", self.HOURLY, now=self.SOON, uploads={500: play_jobs(upload_job(step, conclusion))})

    def test_the_attempt_that_went_up_counts_whichever_it_was(self) -> None:
        early, off = upload_job("failure", "failure", "2026-12-30T01:00:00Z"), upload_job("", "skipped", "2026-12-30T20:00:00Z")
        for jobs_ in (
            (early, upload_job()),
            (upload_job(), off),
            (upload_job(at="2026-12-29T01:00:00Z"), upload_job()),
            (upload_job(), upload_job(at="2026-12-29T01:00:00Z")),
        ):
            with self.subTest(jobs_):
                self.nothing("until 2026-12-30 23:36:42 UTC", self.HOURLY, now=LAST + 10 * HOUR - 1, uploads={500: play_jobs(*jobs_)})
                self.builds(SHA, self.HOURLY, uploads={500: play_jobs(*jobs_)})

    def test_every_claim_on_a_commit_is_looked_at(self) -> None:
        name = f"play-commit-{FIRST}"
        listed = [json.loads(claims(FIRST, id=i)[name])["artifacts"][0] for i in (501, 500)]
        taken = {name: json.dumps({"total_count": 2, "artifacts": listed})}
        self.nothing("until 2026-12-30 23:36:42 UTC", self.HOURLY, now=self.SOON, taken=taken, uploads={501: play_jobs(upload_job("failure", "failure"))})

    def test_an_unknown_time_of_the_last_upload_uploads_nothing_and_says_why(self) -> None:
        one = play_jobs(upload_job())
        jobs_: tuple[str | Exception, ...] = (
            g.AnswerError("HTTP 502"),
            "not json",
            "{}",
            "[]",
            '{"total_count": 0, "jobs": []}',
            '{"total_count": 1, "jobs": [null]}',
        )
        jobs_ += (one.replace('"total_count": 2', '"total_count": 3'), play_jobs(), one.replace(g.UPLOAD_STEP, "renamed"), one.replace(g.UPLOAD_JOB, "renamed"))
        jobs_ += tuple(play_jobs(upload_job(at=at)) for at in (None, "", "yesterday", 5, "2026-12-30T13:36:42+01:00"))
        jobs_ += (play_jobs(upload_job(status="in_progress")), play_jobs(upload_job(""))) + (play_jobs({**upload_job(), "steps": None}),)
        # a readable upload lies behind it, more than 10 hours old: taking the unreadable one for "nothing went up" would upload
        before = claims(OTHER, id=501)
        cases: list[dict[str, Any]] = [{"uploads": {500: a}, "taken": before} for a in jobs_]
        cases += [{"taken": {**before, **claims(FIRST, id=i)}} for i in (None, "500", 0, True)]
        cases += [{"taken": {**before, f"play-commit-{FIRST}": g.AnswerError("HTTP 502")}}]
        cases += [{"guards": a} for a in (g.AnswerError("HTTP 502"), "{}")]
        for (label, env), kw in ((s, c) for s in self.STARTS for c in cases):
            with self.subTest(label, **kw):
                main = page(ci_run(), ci_run(head_sha=FIRST, run_number=3), ci_run(head_sha=OTHER, run_number=1))
                self.nothing(f"read {g.MAX_FAILED_READS} of at most", env, code=1, main=main, now=LAST + 90 * HOUR, **kw)

    def test_no_upload_among_the_last_pushes_is_no_known_time(self) -> None:
        failed = {500: play_jobs(upload_job("failure", "failure"))}
        for label, env in self.STARTS:
            for kw in ({"main": page(ci_run())}, {"uploads": failed}):
                with self.subTest(label, **kw):
                    self.nothing("critical", env, code=1, now=LAST + 90 * HOUR, **kw)

    def test_a_critical_fix_goes_up_at_once_and_is_the_commit_that_was_named(self) -> None:
        self.builds(SHA, self.CRITICAL, now=self.SOON)
        self.builds(SHA, self.CRITICAL, now=self.SOON, main=page(ci_run(head_sha=NEWER, run_number=8), ci_run()))
        self.builds(SHA, self.CRITICAL, now=self.SOON, uploads={500: g.AnswerError("HTTP 502")})  # it does not ask for the time

    def test_critical_skips_the_wait_and_no_other_check(self) -> None:
        for conclusion in ("failure", "timed_out"):
            for answers in ([page(ci_run(conclusion=conclusion))], [page(ci_run()), page(guards_run(conclusion=conclusion))]):
                self.assertEqual((self.go(answers, self.CRITICAL)[0], self.output), (1, ""))
        for env, again in ((self.CRITICAL, "start it again as critical"), (ENV, "play-wake starts this again")):  # the wake is never critical
            code, out, _, _ = self.go([page(ci_run("in_progress", None))], env)
            self.assertEqual((code, self.output), (0, "tested=false\n"), out)
            self.assertIn(again, out)
        self.nothing("took", self.CRITICAL, taken=claims(SHA))
        self.nothing("took", self.CRITICAL, main=page(ci_run(head_sha=NEWER, run_number=8), ci_run()), taken=claims(NEWER))
        between = page(ci_run(head_sha=NEWER, run_number=9), ci_run(head_sha=OTHER, run_number=8), ci_run())
        self.nothing("took", self.CRITICAL, main=between, taken=claims(OTHER))
        self.nothing("not among the last", self.CRITICAL, code=1, main=page(UPLOADED))

    def test_only_a_start_by_hand_for_a_named_commit_can_be_critical(self) -> None:
        for env in ({**self.CRITICAL, "PLAY_COMMIT": ""}, {**self.HOURLY, "PLAY_CRITICAL": "true"}, {**self.HOURLY, "PLAY_COMMIT": SHA}):
            with self.subTest(env):
                code, out, polls, _ = self.go([GREEN], env)
                self.assertEqual((code, polls, self.claim_paths, self.output), (1, 0, [], ""), out)


class Fetch(unittest.TestCase):
    def test_a_failing_or_hanging_gh_is_a_failed_read(self) -> None:
        failed = subprocess.CompletedProcess([], 1, "", "gh: Bad credentials (HTTP 401)")
        effects: tuple[dict[str, Any], ...] = (
            {"return_value": failed},
            {"side_effect": subprocess.TimeoutExpired("gh", 60)},
            {"side_effect": FileNotFoundError("gh")},
        )
        for effect in effects:
            with self.subTest(effect), mock.patch.object(subprocess, "run", **effect), self.assertRaises(g.AnswerError):
                g.gh_api("repos/o/r")

    def test_a_good_answer_is_returned_and_the_call_has_a_timeout(self) -> None:
        with mock.patch.object(subprocess, "run", return_value=subprocess.CompletedProcess([], 0, "{}", "")) as run:
            self.assertEqual(g.gh_api("repos/o/r"), "{}")
        self.assertEqual(run.call_args.args[0], ["gh", "api", "repos/o/r"])
        self.assertGreater(run.call_args.kwargs["timeout"], 0)


class Fits(unittest.TestCase):
    def test_the_deadline_ends_before_the_jobs_timeout(self) -> None:
        job = yaml_load.safe_load((ROOT / ".github/workflows/play-internal.yml").read_text())["jobs"]["green"]
        self.assertLess(g.DEADLINE + 5 * 60, job["timeout-minutes"] * 60)

    def test_the_workflows_it_waits_for_run_on_every_push_to_main(self) -> None:
        self.assertLessEqual({g.CI_PATH, g.GUARDS_PATH}, set(g.AWAITED))
        for path in g.AWAITED:  # no path filter: every main commit gets a run
            self.assertEqual(yaml_load.safe_load((ROOT / path).read_text())[True]["push"], {"branches": ["main"]}, path)

    # trace: M2-206.1
    def test_the_slow_jobs_are_waited_for_as_part_of_the_ci_run(self) -> None:
        """ci-slow.yml has no run of its own on main: in AWAITED it would stop every upload."""
        self.assertNotIn(".github/workflows/ci-slow.yml", g.AWAITED)
        jobs = yaml_load.safe_load((ROOT / g.CI_PATH).read_text())["jobs"]
        self.assertIn("ci-slow.yml", jobs["slow"]["uses"])
        self.assertIn("slow", jobs["play-wake"]["needs"])


if __name__ == "__main__":
    unittest.main()
