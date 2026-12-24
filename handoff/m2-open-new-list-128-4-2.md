# Handoff: M2-128.4.2 / PR #1502 (branch m2/open-new-list-128-4-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The fix round of review round 1 on PR #1502 (head reviewed: `57d0f739`). The row is M2-128.4.2 in `docs/tasks.toml`; the PR text says what the change does.

## Done
- The change itself, with its tests. `scripts/verify.sh` (full) passed on `57d0f739`, and `unit` and the other quick CI checks are green there.
- Nothing of the fix round is started.

## Next (in order)
1. Merge `origin/main` in (asked for by the orchestrator, #221). `git merge-tree` showed no conflict at the time of writing.
2. R1-01, R1-02 and R1-03: a failing test first for each, then the fix (see Open findings).
3. The nits S1-01 and R1-04: two clauses in the notes of row M2-128.4.2.2.
4. PR text: the parts named under Open findings, the review table (`python3 -I scripts/round_rows.py --pr 1502 --table`) and the test evidence.
5. Full `scripts/verify.sh`, push, WORKER-RESULT on the PR with the range `57d0f739..<last commit>`.

## Decisions made
- Keeping the refused items on the screen (`ShownList`, commit `b891ad4`) is out of this PR, for its size: row M2-128.4.2.2. The app flow test (`4aafdbe`) is row M2-128.4.2.1. Both by the implementer.
- `OpenList.NeverSaved` is a state of its own, so that the view model need not guess from a `Rejected` with no item id, which a refused rename sends too.

## Open findings
Full texts: comments 8046325319 (R1) and 8046284931 (S1).
- R1-01, minor, open, `FirestoreLists.kt` `delete`: also call `commits.deleted(listId)` when the copy has no list and `session.deniedLists.creates.value[listId]` is `Held`. The test must delete through `FirestoreLists.delete`; `anOpenNewListDeletedHereWhileItIsRefusedIsAccessLostAndNotToldOf` calls `ListCommits.deleted` itself.
- R1-02, minor, open, `FirestoreItems.kt` `removed`: when `refused`, also `session.told.tryEmit(ItemDenial(listId, opened.id, DeniedWrite.Rejected))`. Adapt `aSaveOfAnItemOfAListSentAgainIsNotToldOfAsRemoved`: its `assertThere` checks that nothing is told of. The PR text and row M2-128.4.2.2 say that such a Save is lost with no message: correct both.
- R1-03, minor, open, same function: after the read-back found the list, `Held` is gone while the items wait for read-backs of their own. An idea, not tried: a query on `DeniedCreates` (state `Denied` or `Found` for that item), reached through `ItemCommits`, with a component test in `DeniedCreatesTest`. Note that `DeniedLists.back` clears `Held` before `ItemCommits.follow` calls `creates.denied`. If it is more than a small fix, the reviewer accepts a clause in row M2-128.4.2.2 and a corrected PR text.
- S1-01, nit, open, row M2-128.4.2.2: name the add too. It answers `ItemAdd.Failed` until the list is sent again; the sheet keeps its text and shows no message.
- R1-04, nit, open, same row and "Still visible to the user" in the PR text: "about two round trips for each refused change" in place of "a few round trips".

## Commands to resume
```
git fetch origin m2/open-new-list-128-4-2 && git checkout m2/open-new-list-128-4-2
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- **Size:** 489 counted lines at `57d0f739`, 544 with this file. The CI guard fails above 600.
- **`ui` has not run on this PR.** It is the only Android run of the 7 tests in `NewListOpenEmulatorTest` and has to be green before the merge.
- **If verify or the pre-push run fails on `OpenHistoryTest` "random changes of two people, snapshots late":** that is bug #1503 on `main`, says the orchestrator. Tell it, and do not clear the saved seed.
- **KSP fault:** `:app:kspDebugKotlin` "Number of loaded files in snapshots differs" is a stale cache, not the code. `./gradlew --stop`, then delete the app module's build folder (generated, git-ignored). Deleting only `kspCaches` helps once.
- **Times:** full verify about 30 min; a push with a merge of `main` about 10 min in its hook. Run both in the background with no time limit of your own.
- **Emulator tests without Android**, about 1 min for a class: a copy of the repo outside the checkout, never pushed, with the Firebase emulators.
  - Emulators: `npm ci --ignore-scripts` in a copy of `firebase/`, then `npx firebase emulators:start --only auth,firestore --project demo-tally`.
  - In the copy's `Conventions.kt`: no `jvmArgs` of the network block, no `CRITICAL_SEVERITY` property, no `dependsOn(check)` for test tasks, warnings not as errors. Remove `core/testing/src/main/resources/META-INF/services`.
  - `EmulatorRest.HOST` = `127.0.0.1`; `FirebaseEmulator.projectRules()` reads the rules file by its path.
  - `core/data/build.gradle.kts`: `isIncludeAndroidResources`, `src/androidTest/kotlin` as a source folder of `test`, and robolectric, junit4, the vintage engine, androidx.test junit and runner, and `:core:testing-android` as test dependencies.
  - A new `robolectric.properties` in the test resources of `core/data`: `sdk=35` and `looperMode=INSTRUMENTATION_TEST`. Without the second line every test hangs.
  - Run: `:core:data:testDebugUnitTest --tests '*NewListOpenEmulatorTest'`.
  - Start any script that patches the copy with `set -euo pipefail` and a check of its folder: mine once patched the real checkout, as its `cd` had failed.
  - `aCheckThatIsNeverAnsweredOnACopyOfTheKnownVersionGivesBack` always fails there: it needs a clock that Robolectric does not advance.

## Waiting on the owner
- none
