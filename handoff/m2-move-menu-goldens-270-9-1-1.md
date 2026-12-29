# Handoff: M2-270.9.1.1 (branch m2/move-menu-goldens-270-9-1-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Screenshot tests and goldens of the handle and its menu (`docs/milestones/M2.md` section 9, wireframes 75, 76, 85).

## Done
- `app/src/test/kotlin/dk/bjarkebjarke/tally/openlist/MoveHandleScreenshotTest.kt`; row set done in `docs/tasks.toml`.

## Left
- The goldens: one commit of golden files only, pushed after the orchestrator has noted `golden-update`.
- Record: `./gradlew -q --console=plain :app:testDebugUnitTest -Proborazzi.test.record=true --tests '*MoveHandleScreenshotTest'`
- Expected in `app/src/test/screenshots/`, 12 new files, no existing one changes:
  `OpenListMyOrder_` and `MoveMenu_`, each with `en_light`, `en_dark`, `da_light`, `da_dark`, `da_light_font200`, `en_dark_font200` (`.png`).
- Until they are pushed, CI's `screenshots` job is red.
