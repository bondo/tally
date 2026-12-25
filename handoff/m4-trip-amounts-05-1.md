# Handoff: M4-05.1 (branch m4/trip-amounts-05-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M4-05.1 of `docs/tasks.toml`: how many of each thing a trip needs (`docs/PLAN.md` 4, `docs/milestones/M4.md` K1, K2, K4, K13).

## Done
- `TripNumbers` and its tests, self-review fixed, row set done, PLAN 4's sentence on exact arithmetic reworded.
- Full `scripts/verify.sh` passed (hook and gate-wiring tests skipped by scope). PIT: `TripNumbers.kt` 38 of 38 killed, module 88%.

## Next (in order)
1. Wait for the orchestrator to say #1584 is in `main`; open no PR before that.
2. Merge `origin/main` with a merge commit (the branch starts at cfb838df of `m4/plan-stories-04`), delete this file, run `scripts/verify.sh`, push.
3. Open the draft PR, post the WORKER-RESULT on it.

## Decisions made
- Plain `Long` arithmetic on range-checked input: `Math.` is refused by `DomainNoFloatingPointTest`.
- Out-of-range input is an `IllegalArgumentException`; field errors (TRIP-01.5) belong to a later row.

## Facts that save time
- `:app:ksp*` failed with "Number of loaded files in snapshots differs": `./gradlew --stop`, remove `app/build`, run again.
