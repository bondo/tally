# Handoff: M3-13.2, PR #1971 (branch m3/own-logs-closed-13)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The write shape that closes a log of a list's history, with its fixture `compat-10` (M3.md H9, H13; `docs/TESTING.md` section 10).
Nothing calls the builder yet. Round 1 is done and its fix round is open.

## Done
- `62e66428`: `HistoryPayloads.closed`, `history.close.account`, `compat-10.json`, its scenario, forms and narrowed rules, the
  task rows and docs. `origin/main` was merged in `8d94385c`. Full `scripts/verify.sh` passed on `62e66428`.
- Everything is pushed; no fix of round 1 is begun.

## Next (in order)
1. Fix round 1 (below). R1-01 first: the actor of a write cannot change once `compat-10` is merged.
2. Write `compat-10.json` again (command below), run the checks, push, refresh the PR body, post the WORKER-RESULT.
3. Round 2.

## Decisions made
- #1971 keeps the write shape only; the parts go M3-13.2, M3-13, M3-13.3 (orchestrator, 8275091688). No force-push.
- The texts of the dialog of M3-13.3 are word for word wireframe 52, approved by the owner (8029096135): a changed word goes back.

## Open findings
Both reviews recommend to fix all nine now. R1: comment 8277034825, S1: comment 8276950694.
- R1-01 minor, `firebase/test/compat.ts:679`: the actor `self` is sent as Alice, the list's creator; the app always sends it as a
  member. Actor `member` (`HistoryShapes.kt`, `WriteShapesTest.kt`, the fixture), scenario `LOGGED`, a form on a PLAIN list.
- R1-02 minor, `compat-run.test.ts:513`: the tag is `M3-13.2` alone, without ITEM-06.12.
- R1-03 minor, row M3-13.3: its size (about 500 or more) and a split point; name it in `M3.md:217`.
- R1-04 minor, rows M3-13 and M3-13.3: no order between them (see the facts below).
- R1-05 nit, row M3-13.3: the words of ORCHESTRATION 4.2 for its goldens.
- R1-06 nit, row M3-12.1.2: the screen is M3-13.3.
- S1-01 minor, row M3-13.1: its own fixture (about 1,100 lines) needs a split point or a row.
- S1-02 nit, `compat.ts:663`: a form on a list that is no longer shared.
- S1-03 nit, `M3.md:217`: name M3-13.2, and the new size of M3-13.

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
- The guard takes a string that begins with `"!` and a letter for a disabled test, also in `compat-run.test.ts`: write `x == false`.

What the later rows recover from `a61dc8fa` (`git fetch origin refs/pull/1971/head`). It compiles, but one unit test fails on it:
`ScreenCoverageTest`, as `NextDayDialog` has no entry. Its emulator tests were only compiled, never run (no KVM here, CI skips `ui` on a draft).
- M3-13: `OwnLogs.kt`, `OwnLogsEmulatorTest.kt`, `PassStep.CLOSE`, `ReadEstimate.closeOwnLogs` with its test, and in
  `FirestoreAccountLists.kt` the `logs.close` in `pass` and `finishOthers`; PLAN 3.1 and 3.3.
- M3-13.3: `OwnLists` and `DeleteAccountResult.NextDay` (`Reauthentication.kt`, `DeleteAccount.kt`), `deleteOwnLists`, `inDay` and
  `ListDeletePass.left` in `FirestoreAccountLists.kt`, `NextDayDialog.kt`, the view models, the strings, and their tests (also `OwnLists`
  in place of a Boolean in seven emulator tests).
- **M3-13 stands on M3-13.3 there (R1-04).** `finishOthers` is `finish(uid, list) != OwnLists.Left && !over() && logs.close(list, uid)`,
  where `finish` answers `OwnLists`. On `main` `finish` answers a Boolean, false also for a list that only waits for the next day's
  budget. So M3-13 alone must first tell the two apart (`ListDeletePass.waits`), or else such a list still holds the account up.
- `FirestoreAccountLists` has detekt's most functions for a class (11) there, and `DeleteAccountViewModelTest` is at the size limit.
- The fixes that the self-review asks for are in the notes of both rows. The tests of M3-13.3 are tagged `M3-13 AUTH-04.5` there.

## Waiting on the owner
- None.
