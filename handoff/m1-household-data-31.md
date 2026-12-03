# Handoff: M1-31.1, P6 in the self-heal (branch m1/household-data-31)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-31 split (size) into M1-31.1 to M1-31.5 (docs/tasks.toml); this PR is M1-31.1: under another owner's tombstone the
self-heal's acknowledgement deletes the member's own member doc (P6), then clears `householdId` (PLAN 3.1 Delete
household, users/{uid} self-heal order; docs/milestones/M1.md M1-18 / M1-31 Household data).

## Done
- acf5db2 the split rows; 2ea2c06 failing tests (SelfHealTest, HouseholdsEmulatorTest); 00785c4 the implementation
  (HouseholdStart.deleteOwnMember, SelfHealStep.deleteOwnMemberIn, SelfHealNotices writes in order); 9fd3bfa the
  self-review fixes (verifier: 2 minors, 5 nits; all fixed except nit 7, a compile-red test commit, which is test-first).
- Full `scripts/verify.sh` green before the first push; `--fast` green after the fixes. Draft PR 549.
- WORKER-RESULT posted on PR 549; the orchestrator told.
- Round 1 (comment 7393507178, changes_requested at 884e3d4): fix round done. 0c44976 merges main after #548 (the
  SelfHeal.kt conflict kept #548's comment next to writes(seen); RemovedStart got deleteOwnMember); a637074 R1-01;
  1b2312c R1-03. Full `scripts/verify.sh` green before the push.

## Next (in order)
1. Review rounds on PR 549 (fresh reviewer per round, started by the orchestrator on push): fix or dispute each finding.
2. Final commit: M1-31.1 `status = "done"` in docs/tasks.toml (M1-31 stays todo) and delete this file; refresh the
   PR body (review table), full `scripts/verify.sh`, CI green, then ready.

## Decisions made
- Two writes (delete, then clear), not one batch, because PLAN 3.1 names the order and the crash test between them.
- One timeout around both writes at acknowledgement (SelfHealNotices.TIMEOUT_MS).

## Open findings
- R1-01 blocker, fixed in a637074 (awaiting the round 2 check; CI ui must show the crash test green),
  HouseholdsEmulatorTest.kt:396
- R1-02 minor, fixed in 0c44976, SelfHeal.kt:143
- R1-03 minor, fixed in 1b2312c, docs/tasks.toml:1612

## Commands to resume
```
git fetch origin m1/household-data-31 && git checkout m1/household-data-31
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Emulator tests: under a tombstone a plain member may get only their own member path; the owner may get any.
- The pre-commit hook runs spotless and detekt (several minutes on a cold Gradle); run `git commit` with a long timeout.
- detekt LongParameterList threshold is 7 (test fakes too).
- M1-186 (m1/household-notices-186) runs in parallel; a HouseholdStart fake there needs deleteOwnMember.

## Waiting on the owner
- none
