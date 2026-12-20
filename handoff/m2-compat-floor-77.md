# Handoff: M2-77 compat floor (branch m2/compat-floor-77)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-77: the supported floor beside the write-shape fixtures and the refusal to lower it (docs/TESTING.md section 10). The parser, world and scenarios are M2-77.2 and the runner is M2-77.3.

## Done
- Part 1 on this PR after the orchestrator's split ruling: floor.json, loadShapeSets, parseFloor, setsFrom, lowered and their tests.
- Round 1 fixes that touch part 1: R1-02 (lowered compares the version code), R1-05 and S1-02 (TESTING.md says locally), R1-04 (M2-77.1 is class A).
- Rounds 2 to 4 fixed (R2-01..R2-06, R3-01..R3-04, S3-01, S3-02); MO-O21 records the floor's version code (null until then).
- Escalation ruling `fix`: the M2-77.2 and M2-77.3 notes name the exact line ranges; S2-01 dropped.
- The runner and its fixes (S1-01, R1-03) are kept on branch m2/compat-runner-77.2 (24b7370); M2-77.2 and M2-77.3 name it.

## Next (in order)
1. Round 5 of this PR; then M2-77.2 opens from main after it squash-merges, M2-77.3 after that.

## Decisions made
- Split, not big-pr (orchestrator #169).

## Open findings
- None above nit after the ruling's fixes; round 5 pending.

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
