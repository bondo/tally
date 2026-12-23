# Handoff: M2-206 (branch m2/ready-slow-jobs-206)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Marking a PR ready starts only the slow CI jobs (CI speed review, proposal 4: comment 7973387338 on #1207). Row M2-206 in `docs/tasks.toml`.

## State: a fresh session does PR A; no PR yet
The first implementer stopped above 30% context. The branch head holds the whole change except the removal from `ci.yml`, so it is
red on its own (five check names exist twice). It is material to cut PR A from, not something to open as it is.

## Decisions (orchestrator session_013srDQhPLo6hr5s9ugCw63t, 2026-12-23)
1. `guards.sh` refusing two moved `pit` lines: fixed by another session in a gate PR of its own, **M2-211**
   (`m2/guard-moved-ci-lines-211`, to an approver). Do not write the guard change here.
2. No `big-pr`: split by kind, not by job group.
   - **PR A** (this branch, M2-206): the checkers, `play_ci_green.py`, `pr_next.py` and their tests find a job in `ci.yml` or
     `ci-slow.yml`; no job moved; green on its own; about 500 counted lines or fewer. If it cannot be green on its own, tell the
     orchestrator why before choosing another cut.
   - **PR B** (new row **M2-206.1**, depends on M2-206 and M2-211): adds `ci-slow.yml`, moves the five jobs, drops
     `ready_for_review` from `ci.yml`, updates the docs.
3. "No Play build during a burst of merges" is not accepted: PR B keeps today's behaviour on `main`. Look first at `ci.yml` calling
   `ci-slow.yml` as a reusable workflow on push to `main` (one run, one commit, one queue) while `ci-slow.yml` starts by itself on a
   PR. If that breaks check names or a checker, report the options instead.

## Next (PR A, in order)
1. Move `ci-slow.yml` and everything that is PR B's out of the branch with normal commits (no force-push). Add the M2-206.1 row and
   put PR B's material in its notes; do not push a second branch without permission.
2. Cut PR A, failing tests first. Keep edits small: open PRs #1359, #1388, #1389 and #1392 touch some of the same checkers and tests.
3. Run `scripts/verify.sh`, self-review with a verifier, push, open the draft PR.

## Read before cutting PR A (from the first implementer; the GitHub behaviour is not verified)
- With decision 3, `main` is one `ci.yml` run, so `play_ci_green.py` may need **no change at all** (nor its tests, nor a second
  concurrency rule in `check_ci_hardening.py`). Settle that design first, so PR A does not carry code PR B deletes.
- If `play_ci_green.py` does wait for `ci-slow.yml`, it must not ask while the file is absent: the runs API of an unknown workflow
  fails, ten failed reads end red, and no Play build happens.
- A reusable-workflow call meets these checks: the caller job has no `timeout-minutes` or steps (`check_ci_hardening.py`), every
  `ci.yml` job must be a required check name (`test_firebase_ts.py`, `test_ci_scope.py`), and checks it starts are named
  `<caller> / <job>`. Required checks matter on PRs, where `ci-slow.yml` would run by itself under the plain names.
- The branch's `play_ci_green.py`, triggers and concurrency rules assume two queues on `main`: decision 3 replaces that.
- `scripts/merge_ready.py` must stay byte for byte: the PreToolUse guard pins its SHA-256 (even a comment edit fails 7 hook tests).
- Trace tags are one task id, then line ids (`trace: M2-206`), no commas and no second task id.

## Material (commit 399983bbbee0dee6369dc091d3118b3396c6d499 on this branch)
- `git show 399983bb:.github/workflows/ci-slow.yml` is the new file; the five job blocks are `main`'s, byte for byte.
- The `ci.yml` edit that goes with it (PR B): delete the jobs `pit`, `firebase`, `ui`, `screenshots` and `release-smoke` with the
  comment lines right above each key (`firebase-tooling` and its comment stay); take `ready_for_review` out of
  `on.pull_request.types`; replace the header comment's one line with:
  `# 7956734919 (M2-165), M2-206: firebase, pit, release-smoke, screenshots and ui are in ci-slow.yml, which marking a PR ready starts;`
  `# this file does not run again then, so there is no ready_for_review here. Labels restart only guards.yml.`
- With that edit applied, the parsed jobs of both files equalled `main`'s, and `scripts/verify.sh` failed only in `guards` once
  its trace and pin failures were fixed (rerun targeted, not the full run again).
- Verifier self-review of that state: 1 major (the two queues, now decision 3), 4 minor and 3 nit, fixed or documented.

## For the PR body (MT1, PR B)
Before: quick jobs of `ci.yml` repeated per READY, median 26.8 runner minutes (mean 25.5, min 13.9, max 43.3; 30 READY runs,
2026-12-22 to 23; mostly `tasks` 9.0, `unit` 7.8, `static` 5.8). After: 0 expected; not measurable before the merge.

## Commands to resume
```
git fetch origin m2/ready-slow-jobs-206 && git checkout m2/ready-slow-jobs-206
scripts/install-hooks.sh
scripts/verify.sh
```
No repository setting change is needed for the two-file layout: required checks are job names.
