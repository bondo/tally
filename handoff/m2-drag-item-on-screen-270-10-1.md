# Handoff: M2-270.10.1 (branch m2/drag-item-on-screen-270-10-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
UI: drag an item by its handle, on the screen (docs/tasks.toml M2-270.10.1; M2.md section 9, K25; wireframe 79).

## Done
- `DragRows.kt` and the screen wiring from 348d25e, joined with `main` (M2-403's full-height handle button).
- Component tests `DragRowsTest.kt`; the held row's handle in the primary colour (wireframe 79).
- Screenshot tests `DragRowsScreenshotTest.kt`; status `done` in docs/tasks.toml.

## Next (in order)
1. Goldens: one commit of the golden files only, pushed only after the orchestrator labels the PR `golden-update`
   (never add the label). If the commit is gone, record again (command below) and commit only these files in
   `app/src/test/screenshots/`: `Dragging_en_light.png`, `Dragging_en_dark.png`, `Dragging_da_light.png`,
   `Dragging_da_dark.png`, `Dragging_da_light_font200.png`, `Dragging_en_dark_font200.png`.

## Decisions made
- No draft marks to remove: screens 72 to 86 lost them in M2-270.8.3 (#1836). Implementer, checked on main.

## Open findings
- none yet

## Commands to resume
```
git fetch origin m2/drag-item-on-screen-270-10-1 && git checkout m2/drag-item-on-screen-270-10-1
scripts/install-hooks.sh
scripts/verify.sh --fast
./gradlew :app:recordRoborazziDebug --tests '*DragRowsScreenshotTest'
```

## Facts that save time
- A test that lifts in the same `performTouchInput` block as the moves drops at the start place: no frame runs between.

## Waiting on the owner
- nothing
