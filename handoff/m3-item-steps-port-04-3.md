# Handoff: M3-04.3 / PR #1480 (branch m3/item-steps-port-04-3)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The `ItemSteps` port, undo and redo in `FakeItems`, and their contract tests (docs/milestones/M3.md section 5, step 1). `Items` gets its steps only in M3-04.4.

## Done
- The port, the fake and 11 tests in `ItemStepsTest`; M3-04.3 is `done` in `docs/tasks.toml`.
- Round 1 (R1-01 to R1-04, S1-01 to S1-03): c39f27b7 and f18084b8.
- Round 2 (R2-01, R2-02, S2-01, S2-02): the commits after fc8a9835, which merges `main` with #1461, #1476 and #1479.
- New row M3-04.1.1: a fault of `OpenHistory` that is on `main` since #1452.

## Next (in order)
1. Review round 3, of the small round 2 fixes.
2. Fix what it finds, then delete this file in the final commit.

## Decisions made
- `big-pr` is set: one concern, and no tests cut for size (orchestrator, round 1).
- `OpenHistory` and `OpenHistoryTest` stay as they are here; their fault is M3-04.1.1 (implementer).

## Open findings
- None known.

## Commands to resume
```
git fetch origin m3/item-steps-port-04-3 && git checkout m3/item-steps-port-04-3
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- `kspDebugKotlin` failing with "Number of loaded files in snapshots differs" after a change in `core/`, also in the pre-commit hook: delete the folder kspCaches in the build folder of the app module and run again.
- `OpenHistoryTest`, "random changes of two people, snapshots late", fails on rare seeds (M3-04.1.1). Kotest then replays the seed from `~/.kotest/seeds` on that machine till its file is moved away. The mutation step writes files there too, for its mutants.
- Full `scripts/verify.sh`: 40 to 46 minutes. The pre-push hook: 5 to 7 minutes.

## Waiting on the owner
- Nothing.
