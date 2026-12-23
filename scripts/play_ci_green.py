"""M2-137 (owner decision 7929668571 item 2 on #1088): wait until the CI run on this commit is green, or fail.

The first job of .github/workflows/play-internal.yml runs this with no arguments; the build and the upload need that job, so testers
get only a commit whose own CI runs on main passed. It asks for the runs of ci.yml for a push to main on GITHUB_SHA, the commit the same
workflow run then builds, and never for another commit's. It writes `tested=true` to GITHUB_OUTPUT, the one answer the build job builds
on, only when the newest such run is completed with the conclusion success. A run that is not done, or not there yet, is asked for
again every INTERVAL seconds. Then the same must hold for ci-slow.yml, which has the five jobs a draft skips (M2-206), and for guards.yml
(M2-165): both hold required checks outside ci.yml. Each workflow has its own queue on main, so any one of them can be replaced.
M2-193 (owner decision 7985426907): main is tested one run at a time, and GitHub cancels a waiting run when a newer one arrives; it
never cancels a running one. A run that was still waiting for its turn has no jobs. So a cancelled run without jobs while main is at a
newer commit was replaced: exit 0 with `tested=false`, nothing is built, and the newer commit's own play-internal run takes over. A
cancelled run with jobs (by hand, a job timeout) or with main still at GITHUB_SHA is red. Any other conclusion, DEADLINE seconds without an answer,
MAX_FAILED_READS failed reads in a row and a bad environment all exit 1 with one ::error:: line.
It reads the API through `gh` with GH_TOKEN, the job's own token (actions: read), and reaches no secret. Standard library only.
Run: python3 -I scripts/play_ci_green.py   Tests: scripts/test_play_ci_green.py."""

import json
import os
import re
import subprocess
import sys
import time
from collections.abc import Callable, Mapping
from typing import Any

CI_PATH = ".github/workflows/ci.yml"
SLOW_PATH = ".github/workflows/ci-slow.yml"  # M2-206: firebase, pit, release-smoke, screenshots and ui
GUARDS_PATH = ".github/workflows/guards.yml"  # M2-165: a required check outside ci.yml, so main is green only with it
GREEN, RED, WAIT, CANCELLED, REPLACED = "green", "red", "wait", "cancelled", "replaced"
INTERVAL = 60
# CI takes about 30 minutes; a commit can wait for the run before its own, and for runners. The job's timeout is 180 minutes.
DEADLINE = 170 * 60
MAX_FAILED_READS = 10
READ_TIMEOUT = 60
COMMIT = re.compile(r"[0-9a-f]{40}")
ENV_RULES = (
    ("GITHUB_SHA", COMMIT),
    ("GITHUB_REPOSITORY", re.compile(r"[\w.-]+/[\w.-]+", re.ASCII)),
    ("GITHUB_REF", re.compile(r"refs/heads/main")),
    ("GITHUB_OUTPUT", re.compile(r".+")),
)


class AnswerError(Exception):
    """A read that failed or gave something else than what was asked for."""


def verdict(answer: Any, sha: str, workflow: str = CI_PATH) -> tuple[str, str, dict[str, Any]]:
    """(GREEN, RED, WAIT or CANCELLED, what was seen, the run it was seen on) from one answer of the runs API. A run of another commit, event,
    branch or workflow never counts."""
    runs = answer.get("workflow_runs") if isinstance(answer, dict) else None
    if not isinstance(runs, list) or not all(isinstance(r, dict) and type(r.get("run_number")) is int for r in runs):
        raise AnswerError("the answer is not a list of workflow runs")
    want = {"event": "push", "head_branch": "main", "head_sha": sha, "path": workflow}
    ours = [r for r in runs if all(r.get(k) == v for k, v in want.items())]
    name = workflow.rsplit("/", 1)[1]
    if not ours:
        return WAIT, f"no {name} run on this commit yet", {}
    newest = max(ours, key=lambda r: int(r["run_number"]))
    if newest.get("status") != "completed":
        return WAIT, f"the {name} run is {newest.get('status')}", newest
    seen = f"the {name} run ended with {newest.get('conclusion')}: {newest.get('html_url')}"
    return {"success": GREEN, "cancelled": CANCELLED}.get(str(newest.get("conclusion")), RED), seen, newest


def jobs_path(repo: str, run: Mapping[str, Any]) -> str:
    """The API path of the jobs of this attempt of the run."""
    run_id, attempt = run.get("id"), run.get("run_attempt")
    if not (type(run_id) is int and type(attempt) is int and run_id > 0 and attempt > 0):
        raise AnswerError("the cancelled run names no id and attempt")
    return f"repos/{repo}/actions/runs/{run_id}/attempts/{attempt}/jobs?per_page=1"


def job_count(answer: Any) -> int:
    """How many jobs the run has, from one answer of the jobs API."""
    total, listed = (answer.get("total_count"), answer.get("jobs")) if isinstance(answer, dict) else (None, None)
    if type(total) is not int or total < 0 or not isinstance(listed, list) or (total == 0 and listed):
        raise AnswerError("the answer is not a list of jobs")
    return total


def main_head(answer: Any) -> str:
    """The commit main is at, from one answer of the git refs API."""
    obj = answer.get("object") if isinstance(answer, dict) else None
    sha = obj.get("sha") if isinstance(obj, dict) and obj.get("type") == "commit" else None
    if not isinstance(sha, str) or not COMMIT.fullmatch(sha):
        raise AnswerError("the answer is not the head of main")
    return sha


def gh_api(path: str) -> str:
    try:
        res = subprocess.run(["gh", "api", path], capture_output=True, text=True, timeout=READ_TIMEOUT)
    except (OSError, subprocess.TimeoutExpired) as e:
        raise AnswerError(type(e).__name__) from None
    if res.returncode != 0:
        raise AnswerError(res.stderr[-300:] or f"gh exited {res.returncode}")
    return res.stdout


def say(text: str) -> None:
    print(" ".join(text.split()), flush=True)  # one line, so nothing from an answer can start a workflow command


def refuse(why: str) -> int:
    say(f'::error title=No Play upload::{why}. Once CI is green here and no newer play-internal run is running or waiting, "Re-run failed jobs" uploads it.')
    return 1


def answer(env: Mapping[str, str], tested: bool) -> int:
    try:
        with open(env["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
            f.write(f"tested={str(tested).lower()}\n")
    except OSError:
        return refuse("GITHUB_OUTPUT cannot be written")
    return 0


def main(
    argv: list[str],
    env: Mapping[str, str] = os.environ,
    fetch: Callable[[str], str] = gh_api,
    sleep: Callable[[float], None] = time.sleep,
    clock: Callable[[], float] = time.monotonic,
) -> int:
    if argv:
        print("usage: python3 -I scripts/play_ci_green.py   (no arguments; input is the GITHUB_* environment)", file=sys.stderr)
        return 2
    for name, rule in ENV_RULES:
        if not rule.fullmatch(env.get(name, "")):
            return refuse(f"{name} is missing or not as expected (a commit on main, run as a workflow step)")
    sha = env["GITHUB_SHA"]
    end, failed, todo = clock() + DEADLINE, 0, [CI_PATH, SLOW_PATH, GUARDS_PATH]
    while True:
        path = f"repos/{env['GITHUB_REPOSITORY']}/actions/workflows/{todo[0].rsplit('/', 1)[1]}/runs?branch=main&event=push&head_sha={sha}&per_page=100"
        try:
            state, seen, run = verdict(json.loads(fetch(path)), sha, todo[0])
            if state == CANCELLED:
                state, repo = RED, env["GITHUB_REPOSITORY"]
                if job_count(json.loads(fetch(jobs_path(repo, run)))):
                    seen = f"{seen}; it has jobs, so it was not waiting for its turn and no newer commit replaced it"
                elif main_head(json.loads(fetch(f"repos/{repo}/git/ref/heads/main"))) != sha:
                    state = REPLACED
            failed = 0
        except (AnswerError, ValueError) as e:
            failed += 1
            state, seen = WAIT, f"read {failed} of at most {MAX_FAILED_READS} failed: {e}"
        if state == GREEN:
            say(f"CI on {sha} is green ({todo.pop(0)}); {seen}")
            if not todo:
                return answer(env, tested=True)
            continue
        if state == REPLACED:
            say(f"::notice title=No Play upload::{sha} was replaced by a newer commit on main, whose own run takes over; {seen}")
            return answer(env, tested=False)
        if state == RED or failed == MAX_FAILED_READS:
            return refuse(seen)
        if clock() + INTERVAL > end:
            return refuse(f"gave up after {DEADLINE // 60} minutes; {seen}")
        say(f"waiting: {seen}")
        sleep(INTERVAL)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
