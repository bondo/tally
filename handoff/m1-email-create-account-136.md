# Handoff: M1-143 create-account screen (branch m1/email-create-account-136, part B of M1-136)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The create-account screen (AUTH-05, wireframe 26) for M1-143: CreateAccountScreen + test, en/da strings, the SignInFlow create step + test, the MainActivity wiring. About 470 counted lines. M1-136 (part A, PR 452) holds ProfileRepository, FakeProfileRepository, CreateAccountViewModel and its test, and the GateModule stand-in.

## Done
- This branch (head 77bf3bf plus this file) is the full original work of M1-136 and had a green full `scripts/verify.sh`. It still has the first CreateAccountViewModel; PR 452 changed that file in review (checkYourEmailShown, SavedStateHandle, empty form after sign-up).

## Next (in order)
1. Wait until PR 452 is merged to `main`. Do not merge main before.
2. `git fetch origin && git merge origin/main` (merge commit; never rebase or force-push). The part A files (ProfileRepository, FakeProfileRepository, CreateAccountViewModel + test, GateModule, SignedOutStartTest) conflict or differ: take main's version of each (`git checkout --theirs` is main's side in a merge only when main is the merged branch, so check with `git diff origin/main -- <file>` and make it empty).
3. docs/tasks.toml: drop this branch's M1-136 edit and take main's rows; mark only M1-143 done and set `pr = <number>`.
4. Check the screen against the new view model: it reads `checkYourEmail` and the form, and the "check your email" screen (M1-17) calls `checkYourEmailShown()`; the screen needs no change if it only reads state. Run `./gradlew -q spotlessApply`, then the full `scripts/verify.sh` (about 30 minutes; wait inside one call).
5. Push, open the PR for M1-143 (counted lines must be 500 or fewer; main may have more), mirror `.github/pull_request_template.md`.

## Decisions made
- SignInFlow uses one stage value (0 sign-in, 1 email, 2 create account) and one BackHandler: two nested handlers did not return from create to the email screen in the Robolectric test.
- CreateAccountScreen has its own fields; the sign-in PasswordField was not reused, so EmailSignInScreen.kt (PR 449 area) is untouched.
- The screen is a stateless composable over CreateAccountUiState; field errors show under their field, the one error (offline, too many attempts, failed) under the form.

## Open findings
- none for this branch (PR 452 findings R1-01..R1-04 and R2-01 are fixed on part A)

## Commands to resume
```
git fetch origin m1/email-create-account-136 && git checkout m1/email-create-account-136
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- The pre-commit hook runs spotless and detekt (about 4 minutes); run `./gradlew -q spotlessApply` first. detekt limits: 120 columns, 60 lines per function, one emitter at the top level of a composable.
- The pre-push build compiles tests and Hilt: every Hilt test that uninstalls GateModule needs a ProfileRepository binding.
- No goldens in this PR; never add the golden-update label.

## Waiting on the owner
- none
