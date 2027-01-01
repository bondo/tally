# Handoff: M3-13.2, PR #1971 (branch m3/own-logs-closed-13)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The write shape that closes a log of a list's history, with its fixture `compat-10` (M3.md H9, H13; `docs/TESTING.md` section 10).
Nothing calls the builder yet. The fixes of round 1 are in; round 2 is next.

## Done
- `62e66428`: `HistoryPayloads.closed`, `history.close.account`, `compat-10.json`, its scenario, forms and narrowed rules, the
  task rows and docs. `origin/main` was merged in `8d94385c`.
- Fix round 1, all nine findings (R1-01 to R1-06, S1-01 to S1-03): `88388128` the failing tests, `947a28d8` the actor `member`,
  the forms and `compat-10.json` again, and the commit after it the docs and the rows.

## Next (in order)
1. Round 2, by fresh reviewers.

## Decisions made
- #1971 keeps the write shape only (orchestrator, 8275091688). The order of the other parts was turned round in the fix round:
  M3-13.3, then M3-13, then M3-13.4 (the next fixture, a row of its own) and M3-13.1. No force-push.
- The texts of the dialog of M3-13.3 are word for word wireframe 52, approved by the owner (8029096135): a changed word goes back.

## Open findings
- None.

## Commands to resume
```
git fetch origin m3/own-logs-closed-13 && git checkout m3/own-logs-closed-13
scripts/install-hooks.sh
TALLY_WRITE_FIXTURE=compat-10 ./gradlew -q :core:data:testDebugUnitTest --tests '*WriteShapesTest*' --rerun   # writes compat-10.json
./gradlew :core:data:testDebugUnitTest --tests '*shape*'
cd firebase && npm ci && npx firebase emulators:exec --only firestore --project demo-tally "npx jest --maxWorkers=2 compat-run compat.test"
```
The run that writes the fixture can itself fail, as its tests may read the old file first: run the shape tests once more after it.

## Facts that save time
Times here (4 cores, 15 GB):
- The shape tests: under a minute warm. A narrowed compat run (`-t 'compat-10|close of a log|My order are all|scenario|every'`): 30 s.
- A commit with Kotlin 1 to 2.5 min (4 min the first time); a push 8 to 9 min, for its unit tests.
- Full `scripts/verify.sh`: 67 min, of them `mutation` 47 (`core/domain`, which this PR does not change) and `firebase-rules` 14.
  The kernel killed a Gradle daemon for memory during it; the run went on and passed.
- Read git's own exit code after a push: a pipe into `grep` or `tail` hides a refused one.
- In a fresh container let one Gradle run finish first: two at once break the install of the Android SDK packages.
- The guard takes a string that begins with `"!` and a letter for a disabled test, also in `compat-run.test.ts`: write `x == false`.

What the later rows recover from `a61dc8fa` (`git fetch origin refs/pull/1971/head`). It compiles, but one unit test fails on it:
`ScreenCoverageTest`, as `NextDayDialog` has no entry. Its emulator tests were only compiled, never run (no KVM here, CI skips `ui` on a draft).
- M3-13: `OwnLogs.kt`, `OwnLogsEmulatorTest.kt`, `PassStep.CLOSE`, `ReadEstimate.closeOwnLogs` with its test, and in
  `FirestoreAccountLists.kt` the `logs.close` in `pass` and `finishOthers`; PLAN 3.1 and 3.3.
- M3-13.3: `OwnLists` and `DeleteAccountResult.NextDay` (`Reauthentication.kt`, `DeleteAccount.kt`), `deleteOwnLists`, `inDay` and
  `ListDeletePass.left` in `FirestoreAccountLists.kt`, `NextDayDialog.kt`, the view models, the strings, and their tests (also `OwnLists`
  in place of a Boolean in seven emulator tests).
- M3-13 stands on M3-13.3 there (`finishOthers` uses `OwnLists`), so M3-13.3 goes first: commits `1fc5e9c3`, `7078d6de` and
  `9ad9f696`, and the dialog's tests in `a7c5ced3`. M3-13 is the rest of `a7c5ced3` and `7eb103a2`, and then applies as written.
- `FirestoreAccountLists` has detekt's most functions for a class (11) there, and `DeleteAccountViewModelTest` is at the size limit.
- The fixes that the self-review asks for are in the notes of both rows. The tests of M3-13.3 are tagged `M3-13 AUTH-04.5` there.

## Waiting on the owner
- None.
