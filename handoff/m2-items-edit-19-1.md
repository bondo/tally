# Handoff: M2-19.1, PR #805 (branch m2/items-edit-19-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).
Write it when the context hook reminds you (60% of a 1M window, 40% of a 200k one; hard stage 70% / 60%), commit it, and end the session. The next session starts from this file.

## Goal
M2-19.1 (docs/tasks.toml, docs/milestones/M2.md section 1, PLAN 3.1 Items and 3.2): a Save of the edit sheet is an `update()` of
the changed fields, and a changed have is M2-06's counted batch of its own.

## Done
- `ItemSavePlan.of(opened, fields, have)` (core/domain `Items.kt`) with a property test (`ItemSavePlanTest`).
- `Items.save(listId, opened, fields, have)`, `ItemSave`, and `FirestoreItems.save`/`send`. The plan diffs against the item as the sheet opened it. The flip is counted on the copy's have and skipped when the copy already holds it.
- Emulator tests in `ItemsEmulatorTest`:
  - the split save, with the stale-sheet, stale-tick and no-change steps;
  - the race with another phone's delete (rules off on reconnect);
  - the Save's refusals.
- `EmulatorRest.commitAsAdmin`/`document`.
- Split before review (536 counted lines): FakeItems and ItemsTest moved to the new task M2-19.1.1. Their first version is at 916d457 (`git fetch origin pull/805/head`).
- Review rounds:
  - Round 1: all six findings fixed (5e4f54e).
  - Round 2: R2-01 fixed by merging main (3aef759).
  - The PR is approved (7623720538).
- Merge of main for #798's tasks.toml conflict: 8568fd8. M2-39's row takes main's lines plus `"M2-19.1.1"`. `tasks.py validate` ok, `verify.sh --fast` passed (10m29s).
- M2-19.1 status is done in docs/tasks.toml.

## Next (in order)
1. Delete this handoff file in the PR's final commit, before the merge. It was added after approval at the orchestrator's request.
2. Merge (the orchestrator).

## Decisions made
- The diff base is the opened item, not the copy at Save time (self-review major). M2-32's notes say the sheet passes the opened `ListItem`.
- `cached` is top-level and `send` is a member, to keep FirestoreItems at detekt's 11 functions.
- The new task id is M2-19.1.1 (S1-02, `tasks.py next-id M2-19.1`).

## Open findings
- none

## Commands to resume
```
git fetch origin m2/items-edit-19-1 && git checkout m2/items-edit-19-1
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The pre-push hook runs the unit tests, so a red test-first commit is pushed together with its fix.
- The emulator tests run only in CI's `ui` job. Locally, check that they compile: `./gradlew -q :core:data:compileDebugAndroidTestKotlin`.
- The full `scripts/verify.sh` takes 11 to 25 min here and `--fast` about 10 min. Run it in the background and wait on its log.

## Waiting on the owner
- none
