# Handoff: M2-206.1 (branch m2/ready-slow-jobs-206-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Marking a PR ready starts only the slow CI jobs (proposal 4, part 2: comment 7973387338 on #1207; part 1 is #1412). Row M2-206.1 in `docs/tasks.toml`.

## State: blocked on the call form, nothing implemented
Only this file is on the branch. No workflow, script or linter rule was changed.

## Findings (2026-12-24; pinned actionlint 1.7.12 and zizmor 1.32.0, on a scratch copy with the five jobs moved and `play-wake` needing `slow`)
| Form | actionlint | zizmor | Verdict |
|---|---|---|---|
| `./.github/workflows/ci-slow.yml` | 0 | 12, `self-repository` (1.33.1 too) | refused |
| `$/.github/workflows/ci-slow.yml` | 1, `workflow-call` | 0 | refused |
| `bondo/tally/...@main` | 0 | 14, `unpinned-uses` (high) | refused |
| `bondo/tally/...@<sha>` | 0 | 0 | not used: `main` would run the slow jobs as they were at the pinned commit, not as in the commit under test, until a second PR moves the pin |
| no call, `ci-slow.yml` with its own `push` trigger | 0 | 0 | two runs and two queues per commit, not one |

* Step 1: no actionlint release reads `$/`; 1.7.12 is the newest. Support is the open pull request 732 in rhysd/actionlint.
* Step 2: no form gives one run per commit with the commit's own jobs and passes both linters.
* Step 3, not approved and not written. The narrowest exception found: use `$/` and give actionlint, in `scripts/lint_workflows.sh`, one flag:
  `-ignore '^reusable workflow call "\$/\.github/workflows/ci-slow\.yml" at "uses" is not following the format '`
  It hides that one message for that one path; a `$/` call of `guards.yml` is still refused (tried). zizmor stays as it is, no config file.
  `test_nothing_weakens_the_check` in `scripts/test_lint_workflows.py` refuses `-ignore`, so it would have to allow exactly this one string.
  Remove the flag when an actionlint release reads `$/`.

## Decision needed
* A: the exception above. One run per commit on `main`.
* B: `ci-slow.yml` with its own `push` trigger, in `AWAITED` and with its own `play-wake`. No exception. While merges come faster than the runs end,
  `ci.yml` and `ci-slow.yml` can pick different commits, so testers may get no build until merging pauses. It also changes the layout #1412 pinned
  (`SLOW_ON` and `ci_jobs.CALLER`).
* C: wait for an actionlint release with `$/`.

## Next (in order)
1. After the decision, tests first, then the steps in the notes of the row.
2. `AWAITED` depends on the decision. With A, `ci-slow.yml` must NOT be in it: the called jobs are part of the `ci.yml` run and `ci-slow.yml` never has a
   push run, so `play_ci_green.py` answers `tested=false` for every commit (tried with stubbed API answers). `play-wake` in `ci.yml` needs `slow` instead.
   With B it must be in it, with the job `play-wake`.

## Tried on GitHub (commit b831d158, removed again in cb705a9a)
* `$/` works for a job that calls a workflow: run 51544433157, green. The called file came from the commit under test (the PR's merge commit).
* The called job's check is `slow / probe`; the same file started by the pull request itself gives `probe`. So on a PR the required names come from
  `ci-slow.yml`'s own run, and on `main` they are `slow / <job>`.
* Not tried: a push to `main`, a red called job, and the skipped check `slow` on a PR.

## Commands to resume
```
git fetch origin m2/ready-slow-jobs-206-1 && git checkout m2/ready-slow-jobs-206-1
scripts/install-hooks.sh
git fetch origin refs/pull/1412/head   # has 399983bb
```
