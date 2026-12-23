"""M2-137 (owner decision 7929668571 item 2 on #1088): name the commit that testers may get, or none.

The first job of .github/workflows/play-internal.yml runs this with no arguments; the build and the upload need that job. M2-208
(7996694984): no runner waits for main's tests. The last job of each workflow in AWAITED wakes play-internal.yml with its commit as the
input `commit` (PLAY_COMMIT here), which is untrusted: only what the API says of it counts. It writes `tested=true` and `sha=<commit>` to
GITHUB_OUTPUT, the one answer the build job builds on, only when for each workflow in AWAITED the newest run for a push of this
repository to main on that commit is completed with the conclusion success. A run that still goes on, or is not there, is asked for again
for DEADLINE seconds only, as the waking run ends just after its last job; then `tested=false`: that run's own end wakes this again.
At most once: before a build the workflow claims the commit (the artifact CLAIM + sha). When it, or a newer commit of main, has a claim, the
answer is `tested=false`, so testers get no commit twice and never go back to an older one that a re-run turned green.
Without PLAY_COMMIT (a manual run, which uploads nothing) it asks for GITHUB_SHA, main's head, and reads no claim.
M2-193 (owner decision 7985426907): main is tested one run at a time, and GitHub cancels a waiting run when a newer one arrives; it
never cancels a running one. A run that was still waiting for its turn has no jobs. So a cancelled run without jobs while main is at a
newer commit was replaced: exit 0 with `tested=false`, nothing is built, and the newer commit's own play-internal run takes over. A
cancelled run with jobs (by hand, a job timeout) or with main still at the commit is red. Any other conclusion,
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
GUARDS_PATH = ".github/workflows/guards.yml"  # M2-165: a required check outside ci.yml, so main is green only with it
AWAITED = (CI_PATH, GUARDS_PATH)  # the one list; check_play_internal.py wants the wake job in each, and each workflow that belongs here
GREEN, RED, WAIT, CANCELLED, REPLACED, TAKEN = "green", "red", "wait", "cancelled", "replaced", "taken"
CLAIM = "play-commit-"
PUSHES = 100  # how many of main's last pushes are searched for the commit and the newer ones
INTERVAL = 5
DEADLINE = 30
MAX_FAILED_READS = 3
READ_TIMEOUT = 60
COMMIT = re.compile(r"[0-9a-f]{40}")
ENV_RULES = (
    ("PLAY_COMMIT", re.compile(rf"({COMMIT.pattern})?")),
    ("GITHUB_SHA", COMMIT),
    ("GITHUB_REPOSITORY", re.compile(r"[\w.-]+/[\w.-]+", re.ASCII)),
    ("GITHUB_REF", re.compile(r"refs/heads/main")),
    ("GITHUB_OUTPUT", re.compile(r".+")),
)


class AnswerError(Exception):
    """A read that failed or gave something else than what was asked for."""


def verdict(answer: Any, sha: str, workflow: str = CI_PATH) -> tuple[str, str, dict[str, Any]]:
    """(GREEN, RED, WAIT or CANCELLED, what was seen, the run it was seen on) from one answer of the runs API. A run of another commit, event,
    branch, workflow or repository (a fork) never counts."""
    runs = answer.get("workflow_runs") if isinstance(answer, dict) else None
    if not isinstance(runs, list) or not all(isinstance(r, dict) and type(r.get("run_number")) is int for r in runs):
        raise AnswerError("the answer is not a list of workflow runs")
    want = {"event": "push", "head_branch": "main", "head_sha": sha, "path": workflow}
    ours = [r for r in runs if all(r.get(k) == v for k, v in want.items())]
    ours = [r for r in ours if (r.get("head_repository") or {}).get("full_name") == (r.get("repository") or {}).get("full_name", "")]
    if not ours:
        return WAIT, "no CI run on this commit yet", {}
    newest = max(ours, key=lambda r: int(r["run_number"]))
    if newest.get("status") != "completed":
        return WAIT, f"the CI run is {newest.get('status')}", newest
    seen = f"the CI run ended with {newest.get('conclusion')}: {newest.get('html_url')}"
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


def not_older(answer: Any, sha: str) -> list[str]:
    """`sha` and the newer commits of main, from one answer of the runs API for the last pushes."""
    run = verdict(answer, sha)[2]
    if not run:
        raise AnswerError(f"the commit is not among the last {PUSHES} pushes to main")
    newer = [r for r in answer["workflow_runs"] if r["run_number"] > run["run_number"]]
    return [sha, *(str(r["head_sha"]) for r in newer if verdict({"workflow_runs": [r]}, str(r.get("head_sha")))[2])]


def claimed(answer: Any, sha: str) -> bool:
    """Whether a run on main took `sha`, from one answer of the artifacts API. An artifact of another branch or of a fork is no claim."""
    listed = answer.get("artifacts") if isinstance(answer, dict) else None
    if not isinstance(listed, list) or answer.get("total_count") != len(listed) or not all(isinstance(a, dict) for a in listed):
        raise AnswerError("the answer is not the whole list of artifacts")
    sources = [a.get("workflow_run") or {} for a in listed if a.get("name") == CLAIM + sha]
    return any(s.get("head_branch", "main") == "main" and s.get("head_repository_id") == s.get("repository_id") for s in sources)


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
    say(f'::error title=No Play upload::{why}. When a run on main is red, "Re-run its failed jobs" wakes this again; else the next merge does.')
    return 1


def answer(env: Mapping[str, str], sha: str | None) -> int:
    try:
        with open(env["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
            f.write(f"tested=true\nsha={sha}\n" if sha else "tested=false\n")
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
    repo, sha = env["GITHUB_REPOSITORY"], env["PLAY_COMMIT"] or env["GITHUB_SHA"]
    end, failed, todo = clock() + DEADLINE, 0, list(AWAITED)
    run: dict[str, Any] = {}
    while True:
        try:
            if not todo:  # every run is green: is it still to be built?
                pushes = json.loads(fetch(f"repos/{repo}/actions/workflows/ci.yml/runs?branch=main&event=push&per_page={PUSHES}"))
                taken = [s for s in not_older(pushes, sha) if claimed(json.loads(fetch(f"repos/{repo}/actions/artifacts?name={CLAIM}{s}&per_page=100")), s)]
                if not taken:
                    return answer(env, sha)
                state, seen, run = TAKEN, f"an earlier run took {taken[0]}", run
            else:
                path = f"repos/{repo}/actions/workflows/{todo[0].rsplit('/', 1)[1]}/runs?branch=main&event=push&head_sha={sha}&per_page=100"
                state, seen, run = verdict(json.loads(fetch(path)), sha, todo[0])
            if state == CANCELLED:
                state = RED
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
            if not todo and not env["PLAY_COMMIT"]:
                return answer(env, sha)
            continue
        if state == TAKEN:
            say(f"::notice title=No Play upload::{seen}, so {sha} is not built (again)")
            return answer(env, None)
        if state == REPLACED:
            say(f"::notice title=No Play upload::{sha} was replaced by a newer commit on main, whose own runs take over; {seen}")
            return answer(env, None)
        if state == RED or failed == MAX_FAILED_READS:
            return refuse(seen)
        if clock() + INTERVAL > end:
            if failed:
                return refuse(seen)
            say(f"::notice title=No Play upload::not every run on {sha} has finished ({todo[0]}: {seen}); the last one to end wakes this again")
            return answer(env, None)
        say(f"waiting: {seen}")
        sleep(INTERVAL)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
