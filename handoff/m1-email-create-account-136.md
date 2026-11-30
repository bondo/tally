# Handoff: M1-136 split into part A and part B (M1-143)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Create account (AUTH-05, wireframe 26) and the ProfileRepository interface. The full work was about 790 counted lines, so it is split (docs/ORCHESTRATION.md §7.1).

## Done
- Part A, branch `m1/email-create-account-a-136` (this PR, M1-136): ProfileRepository, FakeProfileRepository, CreateAccountViewModel with its test, the no-op ProfileRepository stand-in in GateModule (M1-39 replaces it), the SignedOutStartTest binding, tasks.toml (M1-136 done, new row M1-143, M1-17 depends on M1-143). Test-first commits; full scripts/verify.sh green.
- Part B, branch `m1/email-create-account-136` (head 77bf3bf, pushed, full verify green): everything, including part A's code. It holds the screen work for M1-143.

## Next (in order)
1. After part A squash-merges: on `m1/email-create-account-136`, `git merge origin/main` (merge commit, no rebase, no force-push). Part A's files then show no diff against main.
2. In that branch's docs/tasks.toml, drop its M1-136 edit (and take main's M1-143 row), then set only M1-143 done.
3. Run scripts/verify.sh, push, open the PR for M1-143 (about 470 counted lines): CreateAccountScreen + test, en/da strings, SignInFlow create step + test, MainActivity wiring.

## Decisions made
- SignInFlow uses one stage value (0 sign-in, 1 email, 2 create) and one BackHandler: two nested handlers did not return from create to the email screen in the Robolectric test.
- CreateAccountScreen has its own fields; the sign-in PasswordField was not reused, so EmailSignInScreen.kt (PR 449 area) is untouched.
- CreateAccountUiState.checkYourEmail is set for a new account and for an email that has one (AUTH-10); M1-17 reads it for screen 27.
- Orchestrator #74 approved the split.

## Open findings
- none

## Commands to resume
```
git fetch origin m1/email-create-account-136 && git checkout m1/email-create-account-136
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The pre-commit hook runs spotless and detekt (about 4 minutes); run `./gradlew -q spotlessApply` before committing. detekt limits: 120 columns, 60 lines per function, one emitter at the top level of a composable.
- The pre-push build compiles tests and Hilt: a ViewModel needs a binding in every Hilt test that uninstalls GateModule (SignedOutStartTest).
- scripts/verify.sh takes about 30 minutes in full; wait for it inside one call (`tail --pid`) so the turn does not end.

## Waiting on the owner
- none
