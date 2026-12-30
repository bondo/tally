# Handoff: M2-270.10.1.2 (branch m2/drag-screenshots-270-10-1-2)

Delete this file in a commit after the orchestrator's push step for the goldens (nothing is pushed between the golden commit and the new note).

## Goal
Screenshots of dragging a row (docs/milestones/M2.md section 9, K25; wireframe 79).

## Done
- `app/src/test/kotlin/dk/bjarkebjarke/tally/openlist/DragRowsScreenshotTest.kt` (from c1addd6, trace tag moved), task set done.

## Next (in order)
1. Record the goldens and commit them last, one commit of golden files only. The orchestrator labels the PR `golden-update`; do not add the label.

## Golden files expected (app/src/test/screenshots/)
Dragging_en_light.png, Dragging_en_dark.png, Dragging_da_light.png, Dragging_da_dark.png, Dragging_da_light_font200.png, Dragging_en_dark_font200.png

## Commands to resume
```
git fetch origin m2/drag-screenshots-270-10-1-2 && git checkout m2/drag-screenshots-270-10-1-2
scripts/install-hooks.sh
./gradlew :app:recordRoborazziDebug --tests '*DragRowsScreenshotTest'
```
