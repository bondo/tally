# Handoff: M1-32.1 (branch m1/delete-account-32)

Delete this file in the PR's final commit (squash merge keeps it off `main`).
Write it when the context hook reminds you (60% of a 1M window, 40% of a 200k one; hard stage 70% / 60%), commit it, and end the session. The next session starts from this file.

## Goal
M1-32.1: `Reauthentication`, the recent sign-in before account deletion's first write (AUTH-04, docs/PLAN.md "Account deletion"),
and the split of M1-32 into M1-32.1 to M1-32.6 in docs/tasks.toml.

## Done
- e3beba8 first split; 4b0bb6f failing tests (API stubs with temporary justified suppressions, removed in 5990ba3);
  5990ba3 the full domain (DeleteAccount + Reauthentication, tests green) = the PARKED commit for M1-32.2;
  4436887 trims the PR to Reauthentication only (about 280 counted lines) and renumbers the parts.
- Draft PR #635. Full verify.sh green on 6bc476c. b5dd44e: self-review fixes (names, docs, M1-32.2 notes); no behaviour change.

## Next (in order)
1. Review rounds: fix findings above nit, minors of about 30 lines or fewer.
2. Final commit: set M1-32.1 `status = "done"` in docs/tasks.toml and delete this file.

## Decisions made
- Split again by size (the whole domain part was about 700 counted lines): M1-32.2 restores 5990ba3 (DeleteAccount).
- The re-auth runs before every deletion (PLAN 3.1: before it starts), not only on FirebaseAuthRecentLoginRequiredException.
- DeleteAccount's household step reuses selfHealStep for a tombstone or removal an earlier run left; a run again resumes (P7).

## Open findings
- Self-review: R0-01..R0-06 fixed in b5dd44e, except R0-04 (nit: picker NoAccount stays Failed, as M1-32.5 may decide).

## Commands to resume
```
git fetch origin m1/delete-account-32 && git checkout m1/delete-account-32
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The pre-commit's typed detekt compiles tests, so a failing-test commit needs the API stubbed (it compiles, the tests fail).
- Gradle plugin resolution failed once (network); a rerun worked. `--offline` lacks ktlint in the cache.

## Waiting on the owner
- The password prompt of the recent sign-in has no wireframe (needs_owner in the WORKER-RESULT on the PR).
