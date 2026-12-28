# Handoff: M2-270.8.1 (branch m2/my-order-rows-270-8-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The open list shown in My order (docs/milestones/M2.md section 9, K7, K13, K22; tasks.toml M2-270.8.1). PR #1801.

## Done
- Built, self-reviewed, main merged at 1168abf (M2-344 kept: `ItemSorter` sorts today's order, `HandOrder` My order).
- On 1168abf: `scripts/verify.sh --fast` passed (942 s), pre-push unit tests green. CI not checked.

## Next (in order)
1. Fix round 1 of PR #1801, not started by the first implementer (context 36 %). Findings: the PR's comments through
   8133767328. The orchestrator: the merge of main already did the code part of R1-01; the rest is mostly tests that
   must fail on the wrong code.
2. After the fixes: refresh the PR body and post a WORKER-RESULT on the PR.

## Decisions made
- While the order of a list already on screen is read, the screen keeps what it showed (PR body, implementer).

## Commands to resume
```
git fetch origin m2/my-order-rows-270-8-1 && git checkout m2/my-order-rows-270-8-1
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- One Gradle run at a time (two ran out of memory). `verify.sh --fast` takes about 16 minutes: longer than a
  foreground command, so run it in the background and wait.
- A test-first commit must compile: the pre-commit hook builds the tests.
- After switching branches, `./gradlew :app:clean` if KSP complains about snapshots.
- `OpenListViewModel.kt` is at detekt's limits (function length, functions per file). #1798 (M2-386) changes it soon.
