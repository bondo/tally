# Handoff: M1-31.3 Remove member (branch m1/household-remove-31-3)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-31.3 (docs/tasks.toml; PLAN 3.1 Remove member, ADR 0002 (e)): the owner removes a member (pages, then one batch with
the marker, then the marker's delete), and the owner's next start deletes a marker a crash left. No rules change (M1-11).

## Done
- 4f507b7: failing tests and stubs (domain property tests, SelfHealTest, RemoveMemberEmulatorTest).
- a37b629: the implementation; targeted `HouseholdsTest`, `SelfHealTest`, `HouseholdLocalUserDataTest` pass, detekt
  clean, `:core:data:compileDebugAndroidTestKotlin` compiles. Emulator tests run only in CI's `ui` job.
- No PR opened: the branch is 646 counted lines (guard numstat vs main), above the 500 split limit (ORCHESTRATION §7.1)
  and the CI guard's 600. Reported to the orchestrator with the split below; waiting for its decision.

## Next (in order)
1. Apply the orchestrator's split decision. Proposed split:
   - Part A (this task, M1-31.3, ~430 lines): Remove member. `Households.removeMember`/`Removal`, `removalRefusal`,
     `writeTries`, `REMOVE_BATCH_INVITES`, `FirestoreRemoveMember` (+ shared `householdForWrite`,
     `deleteInvitesBeyond`), `FakeHouseholds`, `HouseholdsTest`, `RemoveMemberEmulatorTest` tests 1 and 3, the
     terminated/signed-out asserts. The marker delete right after the batch stays here.
   - Part B (new task, depends on Part A for the test fixture, ~240 lines): the owner's start resumes a left marker.
     `HouseholdDoc.Live(ownerUid)`, `SelfHealStep.deleteMarkersIn`, `HouseholdStart.deleteRemovedMarkers`,
     `FirestoreHouseholdStart.deleteRemovedMarkers`, `SelfHealNotices.markersDeleted`, `SelfHealTest` cases,
     `RemoveMemberEmulatorTest` test 2 (`aMarkerLeftByACrash...`).
2. Run the verifier self-review (agents/prompts/verifier.md) on the PR's diff; open the PR as a draft with the template,
   label none (no firestore.rules change); set the task's status done in docs/tasks.toml in the finishing PR.

## Decisions made
- `HouseholdsEmulatorTest` sits at detekt's LargeClass limit, so the new emulator tests are in `RemoveMemberEmulatorTest`,
  which uses a `HouseholdsEmulatorTest` instance as its fixture (helpers made `internal`), not a moved helper base (that
  move alone would cost ~260 counted lines).
- `FirestoreHouseholds` is at TooManyFunctions (11), so Remove member is in `FirestoreRemoveMember`, and Leave's
  household read and invite pages became the shared top-level `householdForWrite` and `deleteInvitesBeyond`.
- `leaveTries`/`LEAVE_ATTEMPTS` became the generic `writeTries(failed)`/`WRITE_ATTEMPTS`, used by Leave and Remove.
- A marker delete that fails after the batch still ends `Removed`: the owner's next start deletes it.
- The owner's start marker delete is a plain batch (not a one-attempt transaction): a late queued delete is harmless.
  A failed or hung one leaves the self-heal unfinished, so it runs again at the next collection.

## Open findings
- none (no review round yet)

## Commands to resume
```
git fetch origin m1/household-remove-31-3 && git checkout m1/household-remove-31-3
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Count lines with `git diff --numstat origin/main...HEAD` (adds + deletes); local `main` may be stale.
- Pre-commit runs spotless and detekt (root `:detekt` covers core/data); `./gradlew -q spotlessApply` fixes format.

## Waiting on the owner
- none
