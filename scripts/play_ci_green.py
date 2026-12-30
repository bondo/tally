"""M2-137 (owner decision 7929668571 item 2 on #1088): name the commit that testers may get, or none.

The first job of play-internal.yml runs this with no arguments. M2-208 (7996694984): the last job of each workflow in AWAITED starts it with
its commit (PLAY_COMMIT), which is untrusted: only what the API says of it counts. It writes `tested=true` and `sha=<commit>` to GITHUB_OUTPUT
only when the newest run of each of them for a push of this repository to main on that commit ended with success. An unfinished or missing run
is asked for again for DEADLINE seconds only (the waking run ends just after its last job), then `tested=false`: its own end starts this again.
A commit is claimed (the artifact CLAIM + sha) before the build; when it or a newer one of main has a claim, the answer is `tested=false`.
Without PLAY_COMMIT (a manual run, no upload: `upload=false`) it asks for GITHUB_SHA, main's head, and reads no claim.
M2-410 (owner decision 8226218173): uploads are at least PAUSE apart. The last one is found through the claims: the newest claimed commit
whose run (jobs API, every attempt) has the step UPLOAD_STEP that did not fail; a cancelled or lost one may have gone up, so it counts. Known
gap: play_upload.py also fails when only Play's answer to the commit was lost; the upload may then be up, and does not count. Before
the time is over the answer is `tested=false` with a notice that says until when; after it the newest commit whose runs are all green is built,
which is the given one or a newer one. The hourly start (event schedule, no commit) does the same, so a commit held back needs no later merge.
PLAY_CRITICAL=true, a person's choice, builds the given commit without the wait and skips no other check. No known time: exit 1.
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
from datetime import UTC, datetime
from typing import Any

CI_PATH = ".github/workflows/ci.yml"
GUARDS_PATH = ".github/workflows/guards.yml"  # M2-165: a required check outside ci.yml, so main is green only with it
AWAITED = (CI_PATH, GUARDS_PATH)  # the one list; check_play_internal.py wants the wake job in each, and each workflow that belongs here
GREEN, RED, WAIT, CANCELLED, REPLACED, SKIP = "green", "red", "wait", "cancelled", "replaced", "skip"
CLAIM = "play-commit-"
PUSHES = 100  # how many of main's last pushes are searched for the commit, the newer ones and the last upload
PAUSE = 10 * 60 * 60  # seconds between two uploads
UPLOAD_JOB = "upload to the Play internal track"  # the names in play-internal.yml, tied by check_play_internal.py
UPLOAD_STEP = "upload the AAB to the internal track (M6-02)"
INTERVAL = 5
DEADLINE = 30
MAX_FAILED_READS = 3
READ_TIMEOUT = 60
COMMIT = re.compile(r"[0-9a-f]{40}")
ENV_RULES = (
    ("GITHUB_EVENT_NAME", re.compile(r"workflow_dispatch|schedule")),
    ("GITHUB_RUN_ATTEMPT", re.compile(r"[1-9][0-9]*")),
    ("PLAY_COMMIT", re.compile(rf"({COMMIT.pattern})?")),
    ("PLAY_CRITICAL", re.compile(r"(true|false)?")),
    ("GITHUB_SHA", COMMIT),
    ("GITHUB_REPOSITORY", re.compile(r"[\w.-]+/[\w.-]+", re.ASCII)),
    ("GITHUB_REF", re.compile(r"refs/heads/main")),
    ("GITHUB_OUTPUT", re.compile(r".+")),
)


class AnswerError(Exception):
    """A read that failed or gave something else than what was asked for."""


def pushed(answer: Any, workflow: str = CI_PATH) -> list[dict[str, Any]]:
    """The runs of `workflow` for a push to main, newest first, from one answer of the runs API. A run of another event, branch, workflow or
    repository (a fork) never counts."""
    runs = answer.get("workflow_runs") if isinstance(answer, dict) else None
    if not isinstance(runs, list) or not all(isinstance(r, dict) and type(r.get("run_number")) is int for r in runs):
        raise AnswerError("the answer is not a list of workflow runs")
    want = {"event": "push", "head_branch": "main", "path": workflow}
    ours = [r for r in runs if all(r.get(k) == v for k, v in want.items())]
    ours = [r for r in ours if (r.get("head_repository") or {}).get("full_name") == (r.get("repository") or {}).get("full_name", "")]
    return sorted(ours, key=lambda r: int(r["run_number"]), reverse=True)


def verdict(answer: Any, sha: str, workflow: str = CI_PATH) -> tuple[str, str, dict[str, Any]]:
    """(GREEN, RED, WAIT or CANCELLED, what was seen, the run it was seen on): how the newest run on `sha` went, from one answer of the runs API."""
    newest = next((r for r in pushed(answer, workflow) if r.get("head_sha") == sha), None)
    if newest is None:
        return WAIT, "no CI run on this commit yet", {}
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


def claims(answer: Any, sha: str) -> list[dict[str, Any]]:
    """The runs on main that took `sha`, from one answer of the artifacts API. An artifact of another branch or of a fork is no claim."""
    listed = answer.get("artifacts") if isinstance(answer, dict) else None
    if not isinstance(listed, list) or answer.get("total_count") != len(listed) or not all(isinstance(a, dict) for a in listed):
        raise AnswerError("the answer is not the whole list of artifacts")
    sources = [a.get("workflow_run") or {} for a in listed if a.get("name") == CLAIM + sha]
    return [s for s in sources if s.get("head_branch", "main") == "main" and s.get("head_repository_id") == s.get("repository_id")]


def play_jobs_path(source: Mapping[str, Any]) -> str:
    """The API path of the jobs of every attempt of the run that made a claim: a later attempt can hide the one that uploaded."""
    run_id = source.get("id")
    if type(run_id) is not int or run_id < 1:
        raise AnswerError("a claim names no run")
    return f"actions/runs/{run_id}/jobs?filter=all&per_page=100"


def went_up(answer: Any) -> list[float]:
    """When the uploads of a run ended (seconds since 1970), from one answer of the jobs API; empty when it put nothing on Play."""
    listed = answer.get("jobs") if isinstance(answer, dict) else None
    if not isinstance(listed, list) or answer.get("total_count") != len(listed) or not all(isinstance(j, dict) for j in listed):
        raise AnswerError("the answer is not the whole list of jobs")
    uploads = [j for j in listed if j.get("name") == UPLOAD_JOB]
    if not uploads:
        raise AnswerError(f"the run lists no job {UPLOAD_JOB!r}")
    ends = []
    for job in uploads:
        steps = job.get("steps")
        if job.get("status") != "completed" or not isinstance(steps, list):
            raise AnswerError("an upload job is not completed or lists no steps")
        ended = {s.get("name"): s.get("conclusion") for s in steps if isinstance(s, dict)}
        if "success" not in ended.values() and job.get("conclusion") in ("skipped", "cancelled", "failure"):
            continue  # it never started, or failed while it was set up, when GitHub may not list the later steps yet
        if UPLOAD_STEP not in ended:
            raise AnswerError(f"an upload job lists no step {UPLOAD_STEP!r}")
        if ended[UPLOAD_STEP] not in ("failure", "skipped"):
            ends.append(datetime.strptime(str(job.get("completed_at")), "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=UTC).timestamp())
    return ends


def choose(read: Callable[[str], Any], sha: str, critical: bool, now: float) -> tuple[str, str]:
    """(GREEN, the commit to build and upload), or (SKIP or RED, why none is). `sha` is green on its own runs, or "" for the hourly start."""
    pushes = {w: read(f"actions/workflows/{w.rsplit('/', 1)[1]}/runs?branch=main&event=push&per_page={PUSHES}") for w in AWAITED}
    on_main = {w: [str(r.get("head_sha")) for r in pushed(pushes[w], w)] for w in AWAITED}  # every list, so one that cannot be read is refused
    commits = on_main[CI_PATH]
    if sha and sha not in commits:
        raise AnswerError(f"the commit is not among the last {PUSHES} pushes to main")
    if not critical:
        sha = next((c for c in commits if c == sha or all(verdict(pushes[w], c, w)[0] == GREEN for w in AWAITED)), "")
    if not sha:
        return SKIP, f"none of the last {PUSHES} pushes to main has passed its checks"
    for i, commit in enumerate(commits):
        taken = claims(read(f"actions/artifacts?name={CLAIM}{commit}&per_page=100"), commit)
        if taken and i <= commits.index(sha):
            return SKIP, f"an earlier run took {commit}, so {sha} is not built (again)"
        if critical and commit == sha:
            return GREEN, sha
        ends = [end for source in taken for end in went_up(read(play_jobs_path(source)))]
        if ends:
            due = max(ends) + PAUSE
            if now >= due:
                return GREEN, sha
            until = datetime.fromtimestamp(due, UTC).strftime("%Y-%m-%d %H:%M:%S UTC")
            return SKIP, f"uploads are at least {PAUSE // 3600} hours apart: {sha} waits until {until}, and the next hourly start takes the newest green commit"
    how = "start this by hand with the commit and `critical` ticked"
    return RED, f"the time of the last upload is not known: no commit of the last {PUSHES} pushes to main went up; {how}"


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
    how = '"Re-run failed jobs" there starts this again once green (only when no run is waiting there: a re-run cancels it)'
    other = "Otherwise start this again or leave it to the next hourly start: a re-run of this run uploads nothing"
    say(f"::error title=No Play upload::{why}. If a run on main is red, {how}. {other}.")
    return 1


def answer(env: Mapping[str, str], sha: str | None, upload: bool = False) -> int:
    try:
        with open(env["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
            f.write(f"tested=true\nsha={sha}\nupload={str(upload).lower()}\n" if sha else "tested=false\n")
    except OSError:
        return refuse("GITHUB_OUTPUT cannot be written")
    return 0


def main(
    argv: list[str],
    env: Mapping[str, str] = os.environ,
    fetch: Callable[[str], str] = gh_api,
    sleep: Callable[[float], None] = time.sleep,
    clock: Callable[[], float] = time.monotonic,
    now: Callable[[], float] = time.time,
) -> int:
    if argv:
        print("usage: python3 -I scripts/play_ci_green.py   (no arguments; input is the GITHUB_* environment)", file=sys.stderr)
        return 2
    for name, rule in ENV_RULES:
        if not rule.fullmatch(env.get(name, "\n")):  # no rule takes a newline: not set is refused
            return refuse(f"{name} is missing or not as expected (a commit on main, run as a workflow step)")
    hourly, critical = env["GITHUB_EVENT_NAME"] == "schedule", env["PLAY_CRITICAL"] == "true"
    if (critical and not env["PLAY_COMMIT"]) or (hourly and (critical or env["PLAY_COMMIT"])):
        return refuse("only a start by hand that names a commit can be critical, and the hourly start names none")
    if env["GITHUB_RUN_ATTEMPT"] != "1" and (hourly or env["PLAY_COMMIT"]):  # S1-01 on #1934: Play may refuse its old version code
        say("::notice title=No Play upload::a re-run keeps its old version code, so it uploads nothing: start this again or leave it to the next hourly start")
        return answer(env, None)
    repo, sha = env["GITHUB_REPOSITORY"], env["PLAY_COMMIT"] or env["GITHUB_SHA"]
    end, failed, todo = clock() + DEADLINE, 0, [] if hourly else list(AWAITED)
    run: dict[str, Any] = {}
    while True:
        try:
            if not todo:  # every run is green: is it, or a newer one, to be built now?
                state, seen = choose(lambda path: json.loads(fetch(f"repos/{repo}/{path}")), "" if hourly else sha, critical, now())
                if state == GREEN:
                    say(f"to be built and uploaded: {seen}")
                    return answer(env, seen, upload=True)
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
        if state == SKIP:
            say(f"::notice title=No Play upload::{seen}")
            return answer(env, None)
        if state == REPLACED:
            say(f"::notice title=No Play upload::{sha} was replaced by a newer commit on main, whose own runs take over; {seen}")
            return answer(env, None)
        if state == RED or failed == MAX_FAILED_READS:
            return refuse(seen)
        if clock() + INTERVAL > end:
            if failed:
                return refuse(seen)
            again = "start it again as critical when they have" if critical else "its job play-wake starts this again"
            say(f"::notice title=No Play upload::not every run on {sha} has finished ({todo[0]}: {seen}); {again}")
            return answer(env, None)
        say(f"waiting: {seen}")
        sleep(INTERVAL)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
