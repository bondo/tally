# Handoff: M2-199.1 (branch m2/archive-data-199-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Data and domain for archiving a list and bringing it back (`docs/tasks.toml` M2-199.1, `docs/milestones/M2.md` section 8).

## Done
- The whole task is implemented, failing tests first. No PR: the counted size is far above 500, so it is split first.
- Local: full `scripts/verify.sh` passed every step but spotless and detekt (two style lines, fixed after), about 50 minutes
  wall-clock; `--fast` then passed, about 20 minutes. The emulator tests run only in CI's `ui` job.
- Self-review (verifier) found the two writes missing from the shape catalogue and one Hilt binding in a test: fixed.

## Next (in order)
1. The orchestrator decides the split. Proposed, as M2-197.1 was split (rows for docs/tasks.toml):
   - part 1, domain: `ArchivedLists.kt` and `ArchivedListsTest` (about 125 lines).
   - part 2, data: `MyListMarks`, `FirestoreArchivedLists`, payloads, `compat-3`, `compat.ts` forms, emulator tests
     (needs `big-pr` for the 587-line generated fixture, and `test:upgrade`; still above 500 by hand).
   - part 3, Lists view model: `ListsViewModel`, the two DI modules, `FakeArchivedLists`, the three view model tests and
     `OpenListOfflineBannerWiringTest` (about 240 lines; needs part 2 for the DI modules).
2. Set the row's status in the PR that finishes it.

## Decisions made
- The archive filter is in the view model (`byArchive`), not in `Lists.overview()`, so the export keeps archived lists.
- Bring back removes only the archive mark, as the task row says. If two phones left a list with both marks, its old pin
  shows again after Bring back, although LIST-06.4 says "not pinned". Say so in the PR body.
- With every list archived the Lists screen would show the first-use text until M2-199.3; nothing can archive before it.

## Open findings
- none

## Commands to resume
```
git fetch origin m2/archive-data-199-1 && git checkout m2/archive-data-199-1
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The pre-commit hook compiles and runs detekt, so a failing-test commit needs compiling stubs.
- "Number of loaded files in snapshots differs" from `:app:kspDebugKotlin`: `rm -rf app/build core/*/build`.

## Waiting on the owner
- none
