# Handoff: M3-24.5.8 (branch m3/changelog-goldens-24-5-8)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The goldens of the log of changes (docs/tasks.toml, M3-24.5.8).

## Done
- `ChangeLogScreenScreenshotTest` and its data `ChangeLogGolden.kt` (both in `app/src/test/kotlin/dk/bjarkebjarke/tally/changelog/`), task row done.
- A local recording was looked at (da_light and en_dark_font200 all states, re-checked after the self-review fixes).

## Next
1. Goldens last, one commit of golden files only. The push needs the `golden-update` label, which the orchestrator adds.

## Commands to resume
```
scripts/install-hooks.sh
./gradlew :app:recordRoborazziDebug --tests '*ChangeLogScreenScreenshotTest'
```
Expected: 78 files `app/src/test/screenshots/ChangeLog<State>_{en_light,en_dark,da_light,da_dark,da_light_font200,en_dark_font200}.png`,
State one of EveryKind, ManyInARow, SinceShare, SinceFirstRecord, OnlyCreator, SomeoneLeft, SharingStopped, NothingOlder, Offline, OfflineNone, Empty, Years, Failed.

## Facts that save time
- If KSP fails with "Number of loaded files in snapshots differs": `./gradlew --stop; rm -rf app/build/kspCaches app/build/generated/ksp`, then run again.

## Waiting on the owner
- none
