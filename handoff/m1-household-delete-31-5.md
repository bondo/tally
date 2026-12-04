# Handoff: M1-31.5 Delete household (branch m1/household-delete-31-5)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
docs/tasks.toml M1-31.5 (PLAN 3.1 Delete household, HH-06 household name): the owner's soft delete, the cleanup in
pages, the owner's clear and the copy's deletion, and the resume at the tombstone owner's next start. Also sets M1-31 done.

## Done
- 4c6842d: failing tests and stubs (domain property and example tests, `DeleteHouseholdEmulatorTest`, the owner part
  of `HouseholdsEmulatorTest.underATombstoneAMembersStartDeletesTheOwnMemberDocThenClears` moved out).
- The next commit: the code. `deletionRefusal`, `Deletion`; `SelfHealStep.cleanUpIn` and `SelfHealNotices.writtenAtOnce`;
  `HouseholdStart.cleanUpDeleted`; `FirestoreDeleteHousehold` (soft delete in `writeTries`, `cleanUpTombstone`,
  `deletePaged`, the clear, the copy); `FirestoreHouseholdStart.cleanUpDeleted` and `deleteRemovedMarkers` over `deletePaged`.
- Size: about 596 counted lines in full, over 500: split proposed to the orchestrator, no PR opened yet.

## Next (in order)
1. Wait for the orchestrator's split decision. Proposed: M1-31.5 = Delete household from the owner's client (domain
   `Deletion`, `FirestoreDeleteHousehold`, FakeHouseholds, emulator tests 1, 3 (minus the start negatives), 4);
   new M1-31.5.1 = the resume at the owner's start (SelfHeal parts, `cleanUpDeleted`, SelfHealTest,
   HouseholdsEmulatorTest change, emulator test 2 and the `cleanUpDeleted` negatives). Park the part-2 code in a
   revert commit (as #571 did), so it is reachable through the PR's history.
2. tasks.toml: status/pr lines; M1-31 done only with the last part.
3. Verifier self-review (agents/prompts/verifier.md), PR as draft with the template, WORKER-RESULT.

## Decisions made
- `invite`/`readInvite` in FirestoreHouseholds merged: the class was at detekt's TooManyFunctions threshold (11).
- The owner's start cleanup runs within the collection, bounded by `timeoutMs`, like the marker delete (#574 is about
  that wait; only a tombstone owner's start adds to it).

## Facts that save time
- Emulator tests run only in CI's `ui` job; locally compile with `:core:data:compileDebugAndroidTestKotlin`.
- Counted lines: `git add -N <new files>; git diff --numstat origin/main | awk '{s+=$1+$2} END {print s}'`.
