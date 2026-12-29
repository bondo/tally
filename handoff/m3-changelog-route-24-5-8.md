# Handoff: M3-24.5.8 (branch m3/changelog-route-24-5-8)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The route of the log of changes with its goldens (docs/tasks.toml, M3-24.5.8).

## Done
- Failing tests, then `ChangeLogRoute`, `firstNew` and `addedNothing` on the view model, focus on the first new line, the dot at a wrapped fact.
- Screenshot tests of wireframes 58 to 71 (`ChangeLogScreenScreenshotTest`, data in `ChangeLogGolden.kt`); task row set to done.
- Changelog unit tests and `ListRowSeparatorTest` passed at the second commit; an earlier recording (without en dark 200 %) was looked at and matched; no golden is committed. The `en_dark_font200` variant has not been looked at.

## Next (in order)
1. Orchestrator decides the split: the branch is above 500 counted lines, so no PR is open.
2. Self-review by a verifier subagent; a passing `scripts/verify.sh --fast` (the one full --fast run so far failed: two detekt findings since fixed, and `test-results-gate-tests` on the Gradle cache error below, which passed when run again alone).
3. Draft PR, then the goldens last, one commit of golden files only.

## Commands to resume
```
git fetch origin m3/changelog-route-24-5-8 && git checkout m3/changelog-route-24-5-8
scripts/install-hooks.sh
./gradlew :app:recordRoborazziDebug --tests '*ChangeLogScreenScreenshotTest'
```
Expected goldens: 78 files `app/src/test/screenshots/ChangeLog<State>_{en_light,en_dark,da_light,da_dark,da_light_font200,en_dark_font200}.png` (`GoldenCases.online`), State one of EveryKind, ManyInARow, SinceShare, SinceFirstRecord, OnlyCreator, SomeoneLeft, SharingStopped, NothingOlder, Offline, OfflineNone, Empty, Years, Failed.

## Facts that save time
- KSP often fails with "Number of loaded files in snapshots differs": `./gradlew --stop; rm -rf app/build/kspCaches app/build/generated/ksp`, then run again.

## Waiting on the owner
- none
