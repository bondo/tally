# Handoff: M2-24 the AUTH-04 list steps in DeleteAccount (branch m2/account-delete-lists-24)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
docs/tasks.toml M2-24, PLAN 3.1 Account deletion: DeleteAccount calls M2-40's own-uid anonymise before the leave or
the household delete and the delete of every own list after leaving, before `users/{uid}`; the port is bound.

## Done
- Failing tests: 793bfdb (DeleteAccountTest over the server model, AppGraphTest binding, 4 emulator crash tests).
- Implementation: 9682173 (DeleteAccount, AccountDeletion's two calls, FirebaseAccountDeletion over FirestoreAccountLists).
- tasks.toml M2-24 done: a9c9684. Full verify green (1733 s) before the first push.
- Verifier self-review V-01..V-07 (046e3c5's message calls them S1-01..S1-05): V-01 minor, V-02..V-05 nits fixed in
  046e3c5; V-06, V-07 nits kept (below).
- Round 1: R1-01 minor fixed in 945321e (the fake counts anonymise calls); R1-02 nit (PLAN 3.3 row, ReadEstimate stays
  with #909), R1-03 nit (V- ids), S1-01 nit (PLAN 3.1 note on the anonymise before a transfer first) in the next commit.

## Next (in order)
1. Round 1 fixed (945321e, 7df5804); PR body and WORKER-RESULT refreshed. Check CI on 7df5804: `firebase-rules` (local
   runs fail only on two suites' beforeAll emulator-start timeout, environmental per ci-triage) and a `ui` rerun
   (main's CountedRacesEmulatorTest). Then round 2; a green full `scripts/verify.sh` before ready; delete this file last.

## Decisions made
- The anonymise runs only for a live household (plain member before the leave, last member before Delete household,
  never before transfer first); removed or under a tombstone the lazy anonymise (M2-25) covers it.
- The Hilt module is unchanged: FirebaseAccountDeletion builds FirestoreAccountLists on its own Auth and session.

## Open findings
- V-06 nit (USERS_DOC emulator case overlaps the M1-32.3 one; kept: it adds the list asserts), V-07 nit (no
  emulator case for the last member's anonymise; fakes cover it, as the task asks): not changed.

## Commands to resume
```
git fetch origin m2/account-delete-lists-24 && git checkout m2/account-delete-lists-24
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Emulator tests run only in CI's `ui` job; locally compile them with `:core:data:compileDebugAndroidTestKotlin`.
- The app unit tests have no firebase-auth on the classpath: compare Auth fields as `Any` in AppGraphTest.

## Waiting on the owner
- none
