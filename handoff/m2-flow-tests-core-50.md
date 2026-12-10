# Handoff: M2-50 (branch m2/flow-tests-core-50, PR 782)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
`:core:testing-android`: the Auth and Firestore emulator REST helpers shared by both androidTest source sets (docs/milestones/M2.md section 7, F5).

## Done
- Tests first: AdminSeedEmulatorTest, then the module, EmulatorRest and AuthEmulator, call sites moved, M2-50 done in tasks.toml.
- Round 1 fix R1-01: tallyModules in build.gradle.kts lists :core:testing-android; the module count test expects five.

## Next (in order)
1. Read the ui job result for PR 782 when the orchestrator reports it; fix what the next review round finds.

## Decisions made
- The Auth calls are their own object (AuthEmulator): detekt allows 11 functions per object.

## Open findings
- R1-01 blocker: fixed (see PR comment).

## Commands to resume
```
git fetch origin m2/flow-tests-core-50 && git checkout m2/flow-tests-core-50
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The emulator tests need an Android emulator; they run only in the CI ui job.
- Hooks (pre-commit, pre-push) take minutes; run `git commit` and `git push` in the background.

## Waiting on the owner
- none
