# Handoff: M2-270.10.1.1 (branch m2/drag-item-fixes-270-10-1-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Part B of the split of M2-270.10.1 (orchestrator #272): the self-review fixes, screenshot tests and goldens of
wireframe 79, and the held handle's primary colour. Stacked on part A (#1912).

## Done
- All code and tests; row status `done` in docs/tasks.toml.

## Next (in order)
1. Wait for #1912 to merge. Then merge `origin/main` (a squash: expect conflicts in the files both touch; keep this
   branch's side plus whatever #1912's review changed), `scripts/verify.sh --fast`, push, open the draft PR.
2. Then the goldens: record, commit only these files in `app/src/test/screenshots/`, pushed only after the orchestrator
   labels the PR `golden-update` (never add the label): `Dragging_en_light.png`, `Dragging_en_dark.png`,
   `Dragging_da_light.png`, `Dragging_da_dark.png`, `Dragging_da_light_font200.png`, `Dragging_en_dark_font200.png`.

## Decisions made
- A row cut by the bottom edge after any move is scrolled just clear, not to the top (`KeepMovedInView`). Implementer.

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
- `verify.sh --fast` runs lint; the pre-commit hook does not.

## Waiting on the owner
- nothing
