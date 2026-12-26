# Handoff: M2-270.5 (branch m2/read-list-order-270-5)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Part 1 of "read a list's sort and its order" (docs/milestones/M2.md section 9): sort, the parser of order/hand, unconfirmed adds.

## Done
- Part 1, full `scripts/verify.sh` passed on merge commit 7c6ca78. Self-review (verifier) done, findings fixed or listed in the PR body.
- The listener was split off as M2-270.5.1 (603 counted lines together); its source is commit 2a8218a.

## Next (in order)
1. Fix rounds of the review, if any. The orchestrator holds the merge until the deploys of M2-270.2 and M2-270.2.1 are approved.

## Decisions made
- Split for size, by the implementer: the parser stays in part 1 so that part 2 is also under 500 lines.

## Open findings
- none

## Commands to resume
```
git fetch origin m2/read-list-order-270-5 && git checkout m2/read-list-order-270-5
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Gradle may fail with "Number of loaded files in snapshots differs" in :app KSP: `./gradlew --stop; rm -rf app/build`, then retry.
- A full verify took 73 minutes here (mutation 31): run it in the background with the longest timeout.
- No Android emulator in the container: instrumented tests run only in CI's `ui` job.

## Waiting on the owner
- nothing new
