# Handoff: M2-24 the AUTH-04 list steps in DeleteAccount (branch m2/account-delete-lists-24)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
docs/tasks.toml M2-24, PLAN 3.1 Account deletion: DeleteAccount calls M2-40's own-uid anonymise before the leave or
the household delete and the delete of every own list after leaving, before `users/{uid}`; the port is bound.

## Done
- Failing tests: 793bfdb (DeleteAccountTest over the server model, AppGraphTest binding, 4 emulator crash tests).
- Implementation: 9682173 (DeleteAccount, AccountDeletion's two calls, FirebaseAccountDeletion over FirestoreAccountLists).
- tasks.toml M2-24 done: a9c9684.

## Next (in order)
1. Full `scripts/verify.sh`, verifier self-review, fix findings above nit; push; open the draft PR (labels
   area:sync-merge, risk:high are the orchestrator's); post the WORKER-RESULT on the PR.

## Decisions made
- The anonymise runs only for a live household (plain member before the leave, last member before Delete household,
  never before transfer first); removed or under a tombstone the lazy anonymise (M2-25) covers it.
- The Hilt module is unchanged: FirebaseAccountDeletion builds FirestoreAccountLists on its own Auth and session.

## Open findings
- none yet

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
