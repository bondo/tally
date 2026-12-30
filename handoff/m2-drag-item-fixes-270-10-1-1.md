# Handoff: M2-270.10.1.1 (branch m2/drag-item-fixes-270-10-1-1, draft PR #1917)

Delete this file before the merge (squash keeps it off `main`); not in the golden commit.

## Goal
Part B of the split of M2-270.10.1: the self-review fixes, screenshot tests and goldens of wireframe 79, and the held
handle's primary colour. Part A (#1912) is merged.

## Done
- All code and tests; row status `done` in docs/tasks.toml. `origin/main` merged in (9a73a90), with #1912's R3-01.
- Self-review fixes (dde8ed4 failing tests, 6cdc7ae): a flick in a scrolled list no longer scrolls it; a row taller
  than the list is shown from its top after a move.
- At 6cdc7ae `scripts/verify.sh --fast` passed (573 s) and `:app:testDebugUnitTest --tests '*openlist.*'` passed.
  Full `verify.sh` not run (UI task); nothing tried on a device.

## Next (in order)
1. Review round 1 of #1917.
2. Goldens, only when the orchestrator says (label `golden-update`, never add it yourself): record, commit only these
   files in `app/src/test/screenshots/`, in one commit of golden files only: `Dragging_en_light.png`,
   `Dragging_en_dark.png`, `Dragging_da_light.png`, `Dragging_da_dark.png`, `Dragging_da_light_font200.png`,
   `Dragging_en_dark_font200.png`. Recorded once at 6cdc7ae to look at them, then removed: they showed wireframe 79.

## Decisions made
- A row cut by the bottom edge after any move is scrolled just clear, not to the top (`KeepMovedInView`). Implementer.
- Self-review said a handle that leaves with the finger on it keeps the drag owner: not reproduced, Compose calls
  `onDragCancel` then (test `a handle that leaves with the finger on it gives the finger up`). No code change.

## Open findings
- none from a review round of this PR

## Commands to resume
```
git fetch origin m2/drag-item-fixes-270-10-1-1 && git checkout m2/drag-item-fixes-270-10-1-1
scripts/install-hooks.sh
scripts/verify.sh --fast
./gradlew :app:recordRoborazziDebug --tests '*DragRowsScreenshotTest'
```

## Facts that save time
- Run one Gradle build at a time: two at once ran out of memory.
- A screen test whose row must be visible needs a `@Config(qualifiers = ...)`: the default is 320x470 dp.
- A flick in a test needs `delayMillis = 0` on `moveBy`: else a frame runs between the moves.

## Waiting on the owner
- nothing
