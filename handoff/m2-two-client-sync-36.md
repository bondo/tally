# Handoff: M2-36 two-client sync UI test (branch m2/two-client-sync-36)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-36 (docs/milestones/M2.md L16, SYNC-02): androidTest with client B = the app on M2-50.3's harness, client A = a second FirebaseApp. Only the concurrent case: live update within 10 s, offline catch-up after enableNetwork.

## Done
- app/src/androidTest/kotlin/dk/bjarkebjarke/tally/TwoClientSyncTest.kt (two tests), M2-36 status = "done" in docs/tasks.toml, origin/main merged. Committed locally, NOT pushed.
- `scripts/verify.sh --fast` (about 22 min here): all green except the golden-label guard, which passed after the merge of main.

## Next (in order)
1. Wait for the orchestrator's message that #933 (M2-87, the ItemFields.kt raw-value fix) is on main.
2. `git merge --no-edit origin/main`, run the section 7.6 2(e) foreign-commit check, `git push -u origin m2/two-client-sync-36`.
3. Open a draft PR (batch M2-36); body: test evidence with the verify --fast run time (about 22 min), the note that the test never ran on an emulator here (the ui job is its first run) and that failing-first assertions are not shown for that reason.
4. Post the full WORKER-RESULT (docs/ORCHESTRATION.md section 7.3) as a PR comment; no message if status done.
5. Delete this handoff file in the final commit.

## Decisions made
- Did not bypass the pre-push hook: core:domain UiNoRawValuesTest fails on main (openlist/ItemFields.kt:172), not caused by this change.

## Commands to resume
```
git fetch origin m2/two-client-sync-36 && git checkout m2/two-client-sync-36
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- No emulator or adb in the container; the test only compiles through verify.sh.
- Test seeds users, household, list and items past the rules with EmulatorRest.seedFields; A uses FirestoreItems on a second FirebaseApp "clientA".
