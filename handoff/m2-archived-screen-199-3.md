# Handoff: M2-199.3.1, the Archived row (branch m2/archived-screen-199-3)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The Archived row on the Lists screen (M2.md 8.5, LIST-06.2). M2-199.3 is split in three, see `docs/tasks.toml`.

## Done
- Row, strings, tests; the screen and navigation are written at 3bb3bb1 and left to M2-199.3.2 (removed in 7c1e20e).

## Goldens (recorded last, alone in one commit, after the draft PR exists)
- Test: `ArchivedRowScreenshotTest`. Record: `scripts/screenshots.sh record`.
- Expected new files only, in `app/src/test/screenshots/`: `ListsArchivedRow_{en,da}_{light,dark}[_font200].png` (6).
  No existing golden should change.

## Next (in order)
1. Round 1 fixed. After a clean re-check the orchestrator sets `golden-update` and asks for the goldens push (local branch `local/goldens-199-3`, d8045ca; if lost, record again).

## Decisions made
- Split at the size limit (the whole task was 800 counted lines); implementer, per the split point in the task row.
- `TallyApp` passes `onOpenArchive = {}` until M2-199.3.2: no build can archive before M2-199.3.3.

## Facts that save time
- Gradle's KSP sometimes fails with "Number of loaded files in snapshots differs": `rm -rf app/build` and run again.

## Waiting on the owner
- none
