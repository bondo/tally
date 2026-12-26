# Handoff: M2-199.3.2 (branch m2/archived-screen-199-3-2)

Delete this file in the PR's final commit.

## Goal
The Archived screen, opened by the Archived row (`docs/tasks.toml` M2-199.3.2). No PR yet: the branch is over the size
limit and waits for the orchestrator's split decision.

## Done
- c142506 tests, 7b11f2f implementation (also sets M2-199.3.2 `done`: move that with the last part if split).
- `ArchivedRow` stays in `ArchivedRow.kt`; `ArchivedRoute` uses `TallyApp`'s `ReportShown` (now internal).
- Targeted tests passed: `:app:testDebugUnitTest` for `*Archived*`, `ListsScreenShownTest`, `architecture.*`.
- `scripts/verify.sh --fast`: every step ok except `detekt` (stale KSP cache); detekt alone passed after
  `rm -rf app/build/kspCaches`. Wall-clock of that run not recorded. The emulator test has not run.

## Next (in order)
1. Split as the orchestrator decides. `scripts/pr_size.py`: 596 counted lines (limit 500, CI fails above 600).
2. The row's "split the device test off" fails `ScreenCoverageTest`: every `*Screen` needs a `SCREEN_COVERAGE` entry
   naming an existing emulator test, and only `ArchivedScreenTest` opens this one.
3. Proposal (line counts are estimates): (A) behaviour-neutral refactor first: `GateEntries.kt`, `HomeEntry(hasAccount,
   onOpen)`, the guard inside `TransferFirstAfterResume`, the `close`/`open`/`show` lambdas, ~60-80 lines; (B) the screen
   without `ArchivedListsScreenshotTest`, ~480 before the fixes below; (C) screenshot test and goldens. B plus fixes may
   pass 500 again. Alternative: one PR with `big-pr`, but it has little room under 600.
4. Open the draft PR, then push this file, then record goldens and commit them last (golden files only):
   `./gradlew :app:recordRoborazziDebug` (check the task name in `scripts/verify.sh`'s screenshots step first).
   Expected: `app/src/test/screenshots/ArchivedLists_*.png`.

## Open findings (self-review by verifier, none fixed yet)
- V2 minor: goldens use `GoldenCases.online`; use `withOffline`, pass `banner = BannerState.Offline` when offline, add
  "ArchivedLists" to `GoldenCases.offlineScreens` (`ArchivedListsScreenshotTest.kt`).
- V3 minor: no test for the held order (`ArchivedRoute.kt`, `heldListRows`; model: `ListsOrderDuringOpenTransitionTest`)
  or for `notice.onOver` after the snackbar ends (model: `HomeListGoneMessageTest`).
- V4 minor, open decision: the partial-read notice does not show on the Archived screen (LIST-01.9 names the Lists
  screen; wireframe 53 shows none). Fix or say so in the PR.
- V5 nit: `NoOpCallbacks.kt` spells out `HomeNotice`'s package although it is imported.
- V6 nit: `LostElsewhere.kt:18` KDoc says only the home shows the message.

## Commands to resume
```
git fetch origin m2/archived-screen-199-3-2 && git checkout m2/archived-screen-199-3-2
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- `kspDebugAndroidTestKotlin` "Number of loaded files in snapshots differs": `rm -rf app/build/kspCaches`.
