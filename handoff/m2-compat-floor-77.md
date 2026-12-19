# Handoff: M2-77 compat floor (branch m2/compat-floor-77)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-77: the supported floor beside the write-shape fixtures and the refusal to lower it (docs/TESTING.md section 10). Part 2, the runner, is M2-77.2.

## Done
- Part 1 on this PR after the orchestrator's split ruling: floor.json, loadShapeSets, parseFloor, setsFrom, lowered and their tests.
- Round 1 fixes that touch part 1: R1-02 (lowered compares the version code), R1-05 and S1-02 (TESTING.md says locally), R1-04 (M2-77.1 is class A).
- The runner and its fixes (S1-01, R1-03) are kept on branch m2/compat-runner-77.2 (24b7370); M2-77.2 names it.

## Next (in order)
1. After R2 of this PR, M2-77.2 opens from main after this PR squash-merges.

## Decisions made
- Split, not big-pr (orchestrator #169).

## Open findings
- R1-01, S1-03: fixed by the split. Round 2: R2-01..R2-03, R2-05, R2-06 fixed; R2-04 (an owner row for the floor version code) waits on the orchestrator.

## Commands to resume
```
git fetch origin m2/compat-floor-77 && git checkout m2/compat-floor-77
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- A full verify.sh takes about 40 minutes here (firebase-rules 1000 s+); run it in the background with the longest timeout.

## Waiting on the owner
- none
