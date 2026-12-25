# Handoff: M3-05 (branch m3/undo-redo-ui-05)

## Goal
M3-05 of `docs/tasks.toml` (flow.md 5.1, M3.md H1 to H4, step 1): Undo and Redo on the open list. No PR yet: the work is
834 counted lines, above the 500 of docs/ORCHESTRATION.md 7.1, so a split goes to the orchestrator first.

## Done
- 35ddf67 failing tests; 70d12ed the whole feature. `scripts/verify.sh --fast` passed at 70d12ed (about 25 minutes);
  `./gradlew :app:testDebugUnitTest --tests '*openlist*'` passed.
- Self-review (verifier) on the first version: its points 1 to 6 are addressed in 70d12ed; no second run.

## Next (in order), once the split is decided
Proposed: three PRs, each from the code of 70d12ed.
1. Texts and buttons, not on screen yet, about 360 lines: `StepText.kt`, `StepTextTest.kt`, `StepButtons.kt` (with a small test
   to write), the two icons, the strings, `OpenListNotice.Here` and `Stepped`, `NoticeSnackbar.kt`.
2. Wiring, about 410 lines and the goldens: the rest of `OpenListViewModel.kt`, `OpenListScreen.kt`, `OpenListRoute.kt`,
   `ItemFilterChips.kt`, `NoOpCallbacks.kt`, `UndoRedoScreenTest.kt`, the cases added to `OpenListScreenshotTest.kt`.
3. `UndoRedoTest.kt` (androidTest, about 95 lines); it sets M3-05 done. It has not been run on a device.
The new task rows and their dependencies are not in `docs/tasks.toml` yet: the names are the orchestrator's choice.

## Decisions made
- The "needs a connection" and conflict messages stay with M3-18: `ItemStep` has no such answer in step 1.
- A tap leaves a message of something lost (SYNC-02) in place, as pinning does; the step is then not said (implementer).

## Goldens (part 2)
Record last, in one commit of golden files only, after the draft PR and everything else is pushed:
`./gradlew :app:recordRoborazziDebug` (check the task name in `scripts/verify.sh`). Expected: the existing open-list goldens
of screens that are not read-only change (two buttons, off); new `OpenListUndone_{en,da}_{light,dark}.png`,
`OpenListUndone_da_light_font200.png`, `OpenListUndone_en_dark_font200.png`. Compare with wireframes 46 and 47.

## Commands to resume
```
git fetch origin m3/undo-redo-ui-05 && git checkout m3/undo-redo-ui-05
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- The pre-commit hook compiles the tests (detekt), so a failing-test commit needs compiling stubs that detekt accepts.
- `scripts/pr_size.py` counts commits only, not staged files.

## Waiting on the owner
- nothing
