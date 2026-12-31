# Handoff: M2-412.1 (branch m2/offline-bar-over-list-412-1)

## Goal
docs/tasks.toml M2-412.1 (part 1 of its split; the moved, focused and dragged row are M2-412.5).

## Done
- Bar and room, tests; draft PR. Goldens are the last step.

## Goldens
- Screenshot tests: `openlist/OpenListScreenshotTest` (cases with the bar), plus any golden `verifyRoborazzi` reports.
- Record: `./gradlew :app:recordRoborazziDebug --tests '*openlist.*ScreenshotTest'`, then commit only the changed PNGs.
- Expected files: `app/src/test/screenshots/OpenList*_offline.png` and `OpenListNotOnPhone_*.png`.
- Push them only after the orchestrator has added `golden-update` (the pre-push guard refuses before).
