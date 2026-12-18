# Handoff: M2-52 (branch m2/flow-journey-lists-52)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Journey part 3 (docs/milestones/M2.md section 7): shared and private list, the second user sees the shared list.

## Done
- b9857fd4: steps and journey extension, M2-52 done in tasks.toml. Round 1 fix (R1-01) in the next commit.

## Next (in order)
1. R1-02: the failing-once evidence per assertion needs emulator runs (CI only runs on pull requests); owner or orchestrator decides how.

## Open findings
- R1-01 minor, fixed (JourneySteps.kt tickHave waits for the box On).
- R1-02 minor, open (evidence, not code).

## Commands to resume
```
git fetch origin m2/flow-journey-lists-52 && git checkout m2/flow-journey-lists-52
scripts/install-hooks.sh
scripts/verify.sh --fast
```
