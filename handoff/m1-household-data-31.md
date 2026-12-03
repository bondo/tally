# Handoff: M1-31.1, P6 in the self-heal (branch m1/household-data-31)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-31 split (size) into M1-31.1 to M1-31.5 (docs/tasks.toml); this PR is M1-31.1: under another owner's tombstone the
self-heal's acknowledgement deletes the member's own member doc (P6), then clears `householdId` (PLAN 3.1 Delete
household, users/{uid} self-heal order; docs/milestones/M1.md M1-18 / M1-31 Household data).

## Done
- acf5db2 the split rows; 2ea2c06 failing tests (SelfHealTest, HouseholdsEmulatorTest); 00785c4 the implementation
  (HouseholdStart.deleteOwnMember, SelfHealStep.deleteOwnMemberIn, SelfHealNotices writes in order).
- SelfHealTest green locally (12 tests); core:data androidTest compiles (emulator tests run only in CI's `ui` job).

## Next (in order)
1. Full `scripts/verify.sh`, push, open the draft PR (template), verifier subagent, WORKER-RESULT comment, send_message.
2. Review rounds on this PR. The status of M1-31.1 goes to done in this PR's final commit; M1-31 stays todo.

## Decisions made
- Two writes (delete, then clear), not one batch, because PLAN 3.1 names the order and the crash test between them.
- One timeout around both writes at acknowledgement (SelfHealNotices.TIMEOUT_MS).

## Open findings
- none yet

## Commands to resume
```
git fetch origin m1/household-data-31 && git checkout m1/household-data-31
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The pre-commit hook runs spotless and detekt (several minutes on a cold Gradle); run `git commit` with a long timeout.
- detekt LongParameterList threshold is 7 (test fakes too).
- M1-186 (m1/household-notices-186) runs in parallel; a HouseholdStart fake there needs deleteOwnMember.

## Waiting on the owner
- none
