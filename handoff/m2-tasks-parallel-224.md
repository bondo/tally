# Handoff: M2-224 (source branch m2/tasks-parallel-224)

This branch is the source for three PRs. No PR is opened from it, so this file never reaches `main`.

## Goal
The `tasks` CI job runs its script commands four at a time (#1207 comment 7973387338, proposal 6).

## Done
- The whole change is here and green (last code commit and `main` merge: below 45e51e8). Full `scripts/verify.sh` passed at
  9d83c306 (`firebase-rules` skipped); after it `tasks.py validate` moved to its own step and `main` was merged: all 93 listed
  commands, the linters and the pre-push hook tests (1102) passed.
- Verifier self-review of the whole change: 1 blocker, 1 major, 4 nits, all fixed.

## Decisions made
- Orchestrator #212 (session_013srDQjve2injHqcuFP8PHx), 10:39Z: split into three PRs, not `big-pr`; one at a time, no stacking,
  each branch from `main` after the one before merged. Parts and branches below. M2-224 is done with part 3.
- This session did not push those branches: its spawn task names only this branch, and it was past 30% context.

## Next (in order), files taken from 45e51e8
1. `m2/tasks-parallel-runner-224a`: `scripts/hooks/run_parallel.py` and `test_run_parallel.py`, test commit first. Change the
   runner's docstring to say the `tasks` job uses it from part 3 on. Code and tests are 470 counted lines: with three new rows
   (M2-224.1 from `tasks.py next-id M2-224` for this part, done; a second derived row for part 2; M2-224 itself for part 3, with
   dependencies) it passes 500, so trim about 10 lines or add fewer rows here. Full verify, draft PR, WORKER-RESULT on it.
2. `m2/tasks-parallel-expand-224b` (about 200): `scripts/ci_jobs.py`, `ci_jobs_fixture.py`, the `check_*.py` changes,
   `test_check_nix_shell.py`, the `ci_jobs.expand` wrappers in the other `test_*.py` and `hooks/test_tasks_wiring.py` (all no-ops
   while `ci.yml` has no runner step), and in `test_check_ci_hardening.py` `runner_job`, `runs` and the two tests of the step's form.
3. `m2/tasks-parallel-job-224c` (about 360): the `tasks` job of `ci.yml`, `TASKS_STEP` in `test_ci_scope.py`, the rest of
   `RunnerList`. Build the list from `main`'s job as it is then (diff the commands old against new), do not copy this `ci.yml`.
   Change only that job: M2-206.1 (#1431) moves others.

## For the part 3 PR body (MT1 and the shared-file check)
- Before: median 205 s for the whole `tasks` job over 40 green CI runs (170 to 384 s). Same container, same commands: 599 s one
  at a time, 278 s four at a time.
- Each command ran alone under `strace` (writes, renames, removes, ports), here and in a depth-1 clone with `CI=true`, and every
  `git fetch` of the list was logged: no path written by two commands. One shared file: in CI `tasks.py validate` fetches and
  reads `.git/FETCH_HEAD`, and `test_merge_ready.py` runs a real `git fetch` in the checkout, so `validate` runs alone first.
- `verify.sh` has no runner to share (`step_launch` has no limit; `run_hook_tests.py` shards unittest files only). Native
  `parallel:`/`background:` steps: actionlint 1.7.12 rejects them.

## Open findings
- none. Not changed, possible follow-up: `test_merge_ready.py` runs `git fetch --unshallow` in the real checkout.

## Commands to resume
```
git fetch origin main m2/tasks-parallel-224 && git checkout -b <part branch> origin/main
scripts/install-hooks.sh
git checkout 45e51e8 -- <files of the part>
scripts/verify.sh
```

## Facts that save time
- Full verify here takes about 45 minutes (hook tests 1000 s, mutation 840 s); the pre-push hook tests about 10.
- A depth-1 clone with a file:// origin fails 4 commands (repo slug) and `test_yaml_load` (no libyaml here): not this change.

## Waiting on the owner
- none
