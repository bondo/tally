# Handoff: M3-11.1.3 / PR #1738 (branch m3/undo-two-phones-11-1-3)

Delete this file in the PR's final commit.

## Goal
A late Undo or Redo of mine that replaced something of the others unseen is one more step (M3.md H3 to H5). First part of the row; the rest is in the new rows M3-11.1.3.1 and M3-11.1.3.2.

## Done
- Code, tests, task rows; self-review and its fixes. 058aeb4 is the head with code. Test evidence is in the PR text.

## Next (in order)
1. Review round 1: fix what is above nit, tests first.
2. Refresh the PR text (review table), delete this file, full `scripts/verify.sh` before ready.

## Decisions made
- Split on size at 500 lines: what needs both my phones goes to M3-11.1.3.1. Its patch is comment 8110780730 on #1738; port it when `StackFold.kt` changes here.
- After an edit of mine and my add are both undone late, undoing all ends on the value from before both, so that it ends the same way twice.

## Open findings
- none yet

## Commands to resume
```
git fetch origin m3/undo-two-phones-11-1-3 && git checkout m3/undo-two-phones-11-1-3
scripts/install-hooks.sh
./gradlew -q :core:domain:test --tests '*ConflictsTest'
```

## Facts that save time
- "Number of loaded files in snapshots differs" from a `ksp` task: delete `app/build/kspCaches` and run again.
- Run nothing heavy beside the `mutation` step (30 minutes): it ran out of memory once.
- The generator of random histories and its check are in the same comment. Compare with `main` after each change of `StackFold.kt`; most small repairs trade one history for another.

## Waiting on the owner
- nothing
