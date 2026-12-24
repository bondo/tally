# Handoff: M2-198.2 (branch m2/type-filter-ui-198-2, PR #1447)

## Goal
Make the `ui` job green: `TypeFilterTest` fails on 60ce5cc1 (run 51586124099, job 159439852807). Everything else is done; R1 and R2 are clean.

## Root cause (from the CI report and the code; not yet reproduced by a test)
The app is wrong, not the filter. The failing wait is the FIRST `awaitOnlyTheCollection` (TypeFilterTest.kt:70, before the restart); the screen shows
"Could not read your lists. Try again." (`ListsUiState.Loaded.failed`). Full screen dump: artifact `connected-test-reports` of that run.
- `MainActivity` collects `listsModel.uiState` from `setContent`, so also before the gates pass.
- A new email account may read its own `users/{uid}` unverified, so `lists.overview()` registers `createdBy == uid` with `email_verified` false;
  the rules refuse (`signedIn()` in firestore.rules) and the listener emits null for good (`FirestoreLists.listener`).
- Verification refreshes the ID token, but nothing restarts the listener: the overview restarts only when `me.current()` or `retries` emits.
  The users doc is written at account creation, so usually nothing changes after verification.
- `JourneyTest` signs out and in before it looks at rows, so no earlier test saw it. So a real new user likely sees the error too, until Try again.

## Next
1. Failing test first in `ListsViewModelTest`: the overview gives null until verification, then rows, without `retry()`.
2. Likely fix: inject `EmailVerification` (`core/domain/.../start/StartGates.kt`, `verified()`, fake in `FakeStartGates.kt`) into `ListsViewModel`
   and restart the overview when it turns true (beside `retries`). Check the negative case (stays unverified) and that a signed-in verified
   start reads once. Alternative: collect the state only on the Lists route (larger: `TallyApp` takes the value).
3. Keep `TypeFilterTest` as it is; do not raise the timeout or sign out and in to hide this. Goldens should not change.
4. Update the PR body, delete this file, post the WORKER-RESULT, message the orchestrator (#1454 waits for this PR).

## Facts that save time
- The PR was at 499 counted lines; this fix takes it past 500 (CI fails above 600). Tell the orchestrator.
- KSP "Number of loaded files in snapshots differs": `rm -rf app/build/kspCaches`.
- `scripts/verify.sh --fast` takes about 1000 s, mostly hook tests. No Android emulator was used here.
