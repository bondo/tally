# Handoff: M2-93, bug #958 (branch m2/add-item-sheet-ime-93, PR #963)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Add item sheet and keyboard rise together in one movement (bug #958). Round 1 of #963 asked for changes (R1-01, R1-02 major, R1-03 nit).

## Done
- PR #963 (draft) at 65cebdc: `Modifier.itemSheetInsets()` (nav bars union IME) on AddItemSheet and EditItemSheet, `ItemSheetInsetsTest`, M2-93 row (`status = "done"`, `pr = 963`).
- Round 1 (comment on #963) proved this does nothing inside the real sheet: Material3 1.4.0 `ModalBottomSheet` already applies `imePadding()` on its outer Box (ModalBottomSheet.kt:186) and `safeDrawing` top+bottom around the content (ModalBottomSheet.kt:362), consuming IME and nav insets. The Column's modifier adds 0 px. The test hosts the modifier outside a sheet, so it is green either way.

## Next (in order)
1. Test first (separate commit, must fail for the reported reason): host the real `AddItemSheet` in its `ModalBottomSheet`, `compose.mainClock.autoAdvance = false`, step frames with `advanceTimeByFrame`, drive IME insets per frame to the sheet window's root view (not the activity), and assert the sheet's top never moves down after it started rising and the name field is never under the IME inset. Frame-stepped approach: M2-94 plan, docs/proposals/animation-testing.md (#961). If Robolectric cannot animate IME insets, say what the test covers and leave the device check to the owner in the PR.
2. Then the fix. Candidates from R1-01: focus is requested one frame after composition (AddItemSheet.kt:64-67) while `sheetState.show()` still runs, so the keyboard starts after the sheet; request focus so keyboard and sheet start together, or await the show and then focus, or a custom `contentWindowInsets`. Prove the cause before choosing; drop `itemSheetInsets()` unless shown to matter inside the sheet (EditItemSheet shares the same code).
3. Correct the M2-93 row notes to the proven cause (the current "window resized after the keyboard finished" is not shown). If the cause cannot be proven without a device, set the row back to not done and say so on the PR.
4. R1-03: in docs/tasks.toml the M2-93 row must start directly below `# slot 3` (no blank line) and end with one blank line before the next `[[task]]`.
5. `scripts/verify.sh --fast`, push, post WORKER-RESULT on #963.

## Decisions made
- Keep the change to the insets and focus timing: M2-95 (#965) changes the same add sheet after this PR (orchestrator message).

## Open findings
- R1-01 major open, ItemSheetInsets.kt:18. R1-02 major open, ItemSheetInsetsTest.kt:42. R1-03 nit open, docs/tasks.toml:5266.

## Commands to resume
```
git fetch origin m2/add-item-sheet-ime-93 && git checkout m2/add-item-sheet-ime-93
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- A single test class runs in about 25 s: `./gradlew :app:testDebugUnitTest --tests '*ItemSheetInsetsTest' --offline -q` (verify.sh --fast skips unit tests and takes 20 to 30 min; the pre-push hook runs hook tests and all app unit tests, about 10 min).
- Insets reach Compose by `ViewCompat.dispatchApplyWindowInsets(view, ...)` on `LocalView.current`; a probe with no width has all-zero bounds.
- A killed verify run can leave a Firestore emulator that makes `firebase-rules` fail with "port taken".
- Spotless and detekt run in pre-commit (line length 120); `git checkout` is blocked with uncommitted changes.

## Waiting on the owner
- A device recording of the sheet and keyboard rise (no device in the cloud container).
