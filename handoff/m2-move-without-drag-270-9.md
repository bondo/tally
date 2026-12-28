# Handoff: M2-270.9 (branch m2/move-without-drag-270-9)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-270.9 (docs/milestones/M2.md section 9, K23, K24, K26; flow.md 5.3; wireframes 75 to 78, 85): move an item without dragging.

## Done
- 3374d81 failing tests (`MoveRowsTest`); 8e19065 the handle, its menu, row actions, announcement, scroll into view; f6a679a gate fixes (required `onMove`, preview, token size).
- The pre-push unit tests passed on f6a679a. `scripts/verify.sh` itself has not run. No PR opened.

## Next (in order)
1. Wait for the orchestrator's split decision: 730 counted lines, above the 500 of ORCHESTRATION 7.1.
2. Screenshot tests `MyOrderScreenshotTest` (wireframe 75 list with handles, 76 menu open with `captureScreenRoboImage` as `ListMenuScreenshotTest` does, 85 Danish at 200 %): en and da, light and dark, and da light 200 %. Goldens `app/src/test/screenshots/MyOrderList_*.png` and `MyOrderMenu_*.png`, recorded with `scripts/screenshots.sh record`, committed last and alone, after the draft PR is open. No existing golden should change.
3. androidTest in `TwoClientSyncTest` (M2-57 harness): the app moves a row up, the second client sees the order (`FirestoreItemOrders.choose` then `open`).
4. In the PR that finishes the task, set it `done` in docs/tasks.toml.

## Proposed split (not decided)
1. View model glue: `Moves.kt`, `OpenListUiState.Loaded.hand`, `move()`, tests on the model. About 250 lines, nothing calls it yet.
2. The handle and its menu, scroll into view, strings, icons, goldens. About 450 lines.
3. Row actions for TalkBack and switches, the announcement, the 200 % Danish test, the androidTest step. About 250 lines.

## Decisions made
- The announcement is a polite live region (`MovedAnnouncement`), as `announceForAccessibility` is deprecated (implementer).
- No focus code: the handle keeps the focus by itself; the test for it passes without any (implementer).

## Commands to resume
```
git fetch origin m2/move-without-drag-270-9 && git checkout m2/move-without-drag-270-9
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- If `kspDebugUnitTestKotlin` fails with "Number of loaded files in snapshots differs", add `-Pksp.incremental=false`. A run that fails there runs no tests and leaves old result files.
- The keyboard focus test needs `LocalInputModeManager.requestInputMode(Keyboard)`; `setInTouchMode(false)` does nothing for Compose.

## Waiting on the owner
- M2-O5 covers the draft screens and texts; nothing new.
