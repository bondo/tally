# Handoff: M3-12.1.2, the second part (branch m3/log-delete-budget-rest-12-1-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The pass over a deleted list's history keeps to the daily budget and goes on the next day (row M3-12.1.2, `docs/milestones/M3.md` H11 and H16). The count itself
(`HistoryBudget`, `DeletedEntriesStore`, `PreferencesDeletedEntries` and their tests) is M3-12.1.2.1, on branch `m3/log-delete-budget-12-1-2`, and merges first.

## Done
- This branch holds a draft of the whole, both parts, in one commit. Not reviewed.
- Compiled: all of it, with the emulator tests. Passed on the JVM: `HistoryBudgetTest` (7), `ListsTest` (20), `StartListDeletesTest` (24), `PreferencesDeletedEntriesTest` (1), `AppGraphTest` (23).
- Never run: `HistoryBudgetEmulatorTest`, every other emulator test with these changes, `scripts/verify.sh`.

## Next (in order)
1. After the first PR is merged, merge `origin/main` here. Its version of the files of M3-12.1.2.1 wins; what is left is about 460 lines.
2. Run `HistoryBudgetEmulatorTest` and the classes that delete lists (history, resume, full phone, accounts); see "Facts". Fix what they find.
3. Show that each part is needed: change one at a time and see a test fail. Known gap: no test fails when `inDay` is taken out of `anonymiseOwnItems`.
4. Docs: PLAN 3.1 "Delete list, items" (a run that stopped for the budget runs again on a later day, M2-173) and the new test in the "Delete a list" row of `docs/OUTSIDE-CALLS.md`.
5. Full `scripts/verify.sh`, the verifier subagent, status `done`, the PR.

## Decisions made
- The day ends at midnight Pacific (PLAN 3.3). A count of another day, also a later one, is no longer used, so a wrong clock holds nothing up. (implementer)
- An entry counts before its page is sent, so a process that ends never deletes more than the limit. (implementer)
- An unanswered page or `historyCleared` ends the day for every limit, also in a new process: the run's other lists end as `Left` and nothing of them is sent. A user's own delete still deletes the items of its list. (H16; implementer)
- `FinishedDeletes.waiting` names the lists that stopped for the budget, so `complete` is true for them and still false when another list stopped for another reason. (implementer)
- `StartListDeletes` runs again on a later day also in the same process, as a phone can keep one for days. It gets a `Clock` from `ListStartModule`. (implementer)

## Open findings
- none yet

## Commands to resume
```
git fetch origin m3/log-delete-budget-rest-12-1-2 && git checkout m3/log-delete-budget-rest-12-1-2
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- No KVM here. The emulator tests can run under Robolectric from a throwaway copy that is never pushed: `npm ci` in `firebase/`, `npx firebase emulators:start --only firestore,auth --project demo-tally`,
  `EmulatorRest.HOST` as 127.0.0.1, the `BLOCKING` provider flags out of `Conventions.kt`, `NoNetworkSessionListener` a no-op, `core/data`'s `src/androidTest` sources in `src/test`,
  `FirebaseEmulator.projectRules` reading `firebase/firestore.rules`, Robolectric with the vintage engine and the android-all jar in `core/data`, and `looperMode=INSTRUMENTATION_TEST`. I had not run it yet.
- The first Gradle run in a fresh container takes about 4 minutes; the pre-commit hook includes one.

## Waiting on the owner
- none
