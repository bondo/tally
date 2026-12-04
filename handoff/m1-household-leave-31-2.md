# Handoff: M1-31.2 Leave (branch m1/household-leave-31-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-31.2 (docs/tasks.toml; PLAN 3.1 Leave, HH-06 household name; ADR 0002 (e)): a plain member's Leave in the data
layer with emulator tests. PR #556 (draft).

## Done
- 04f3838 failing tests (domain property tests in HouseholdsTest, two emulator tests in HouseholdsEmulatorTest), stubs.
- 404e6e1 the code: `leaveRefusal`, `inviteDeletes`, `FirestoreHouseholds.leave` (pages, batch, retry on a denied
  write up to 3 times, name copy deleted once left).

- verify.sh passed in full (before 69a1baa). Verifier self-review: retry untested (minor) -> 69a1baa test, b5255e5
  `leaveTries` in the domain; KDoc reflow (nit) done; tasks.toml row set done with pr = 556.

## Next (in order)
1. Final commit before READY: delete this file.
2. Review rounds (fresh reviewer per round); WORKER-RESULT comment on the PR, then send_message to the orchestrator.

## Decisions made
- `leave` goes on the `Households` interface (FakeHouseholds stubs it), not a new interface: M1-21's view model takes
  `Households` already.
- The refusal check reads the household doc before any write, so the owner's Leave deletes no page of invites.

## Open findings
- R1-01 minor fixed (aeaaa08: LEAVE_ATTEMPTS pinned; emulator test of a denied query retried to NotMember)
- R1-02 minor fixed (aeaaa08: leave in the terminated-instance and signed-out tests)
- R1-03 nit fixed (8f2fbad: Owner/NotMember KDoc names invites an earlier denied try deleted)

## Commands to resume
```
git fetch origin m1/household-leave-31-2 && git checkout m1/household-leave-31-2
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The pre-push hook runs the unit tests, so a failing-test commit is pushed together with its fix.
- Never run two Gradle builds at once in a fresh container: concurrent SDK downloads corrupt build-tools 36.0.0
  ("Installed Build Tools revision 36.0.0 is corrupted"); move the directory aside and rebuild.
- The emulator tests only run in CI's `ui` job; locally `:core:data:compileDebugAndroidTestKotlin` checks they compile.

## Waiting on the owner
- none
