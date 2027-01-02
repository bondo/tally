# Handoff: M3-13.3.1.1 (branch m3/deletion-start-says-so-13-3-1-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
A start that goes on with an account deletion says so (`delete_account_running`) instead of an empty screen: the row
M3-13.3.1.1 in `docs/tasks.toml`, follow-up #1979 (R1-01 and R1-02 of #1977).

## Done
- `e581b58` the failing tests, `07b00bb` the code: `DeleteAccount.resume(deleting)`, `ResumeState.Deleting`,
  `StartUiState.Deleting`, `DeletionGoesOnScreen` and its `ScreenCoverage` entry.
- R1-01: `DeletionGoesOnScreenTest` runs the app's own start on the emulators (the reviewer's test, 8297613141).
- The two tests of R1-02 in `NextDayDialogTest`; each fails under its own fault and no other test does.
- `docs/PLAN.md` 3.1, and the row's status.

## Next (in order)
1. The six goldens of `DeletionGoesOnScreenScreenshotTest`, in one commit of golden files only, pushed after the
   orchestrator has added `golden-update`: `DeletionGoesOn_{en,da}_{light,dark}.png`, `DeletionGoesOn_da_light_font200.png`
   and `DeletionGoesOn_en_dark_font200.png` in `app/src/test/screenshots/`. No other picture changes.
2. Delete this file in the final commit.

## Decisions made
- The splash goes as soon as the deletion runs, before its ceiling of 2 seconds (implementer): a splash held over the
  text would also blank it for up to 2 seconds at each rotation, as every new activity holds it again.
- A start made while a sign-out runs keeps Account, which follows it (M2-381.2.1), as signing out cancels the deletion.

## Open findings
- R1-01, major, fixed: no integration-level test for a class A row, `DeletionGoesOnScreenTest.kt`

## Commands to resume
```
git fetch origin m3/deletion-start-says-so-13-3-1-1 && git checkout m3/deletion-start-says-so-13-3-1-1
scripts/install-hooks.sh
scripts/screenshots.sh record
```

## Facts that save time
- The pre-push hook runs every unit test (7 to 13 minutes), so a commit whose tests fail cannot be the pushed head.
- One class only: `./gradlew -q :app:testDebugUnitTest -Proborazzi.test.record=true --tests '*DeletionGoesOnScreenScreenshotTest'`.
- The goldens are also in the local branch `goldens-local` (`0055c68`) of this container: cherry-pick it on the head.
- An emulator test runs on Robolectric against the emulators in a throwaway worktree: copy `androidTest` over `test`, the
  hosts to 127.0.0.1, `application=`, `looperMode=INSTRUMENTATION_TEST` and `graphicsMode=NATIVE` in
  `robolectric.properties`, no network block in `core/testing`, online and the free space as fixed values.
- No local mutation run (the orchestrator's note): `pit` in CI does it.

## Waiting on the owner
- nothing
