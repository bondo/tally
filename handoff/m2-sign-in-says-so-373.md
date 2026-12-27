# Handoff: M2-373 (branch m2/sign-in-says-so-373)

Delete this file in a commit after the goldens are pushed (squash merge would otherwise take it to `main`).

## Goal
`docs/tasks.toml` M2-373, texts 1 and 2 of `docs/product/flow.md` 8.1 (AUTH-07.6, AUTH-06.9).

## Done
- Code and tests, self-review findings fixed (AUTH-10: a second sign-up and a throttled sign-in answer as a sent email).
- Full `scripts/verify.sh` on f04b815: all steps pass except `screenshots` (the 18 goldens below are not recorded).
  Its three `firebase` steps failed once on a `firebase/fixture-tmp-*` directory left by a stopped run; rerun alone, they pass.

## Next (in order)
0. **First: the orchestrator decides the split.** 615 counted lines, above 500, so no PR is open and no golden is
   recorded. Proposal, two independent PRs of about 300 counted lines each:
   - A, AUTH-07.6 "Signing in…": `GoogleSignIn`, `SignInViewModel`, `SigningInLine`, `SignInScreen`,
     `EmailSignInScreen`, their tests, `SigningInScreenshotTest` (12 goldens), string `signin_signing_in` (en, da).
   - B, AUTH-06.9 unsent email: `PasswordAccount`, `VerifyEmailViewModel`, `VerifyEmailScreen`, their tests
     (6 goldens), string `verify_body_unsent` (en, da).
   This branch can hold either; the other needs its own branch. Only the later PR sets M2-373 `done` (set here now).
1. Record the goldens and commit only them, last: `scripts/screenshots.sh record`, then
   `git add app/src/test/screenshots`. Only new files are expected; an existing golden that changes is a bug.
2. Push after the orchestrator has added `golden-update` (the guard refuses before). Never add the label.

## Screenshot tests and golden files
- `SigningInScreenshotTest` (new) and the `VerifyEmailUnsent` state of `VerifyEmailScreenScreenshotTest`.
- 18 files in `app/src/test/screenshots/`: `{SignInSigningIn,EmailSignInSigningIn,VerifyEmailUnsent}_`
  `{en_light,en_dark,da_light,da_dark,da_light_font200,en_dark_font200}.png`.

## Decisions made
- The unsent address is one slot in `PasswordAccount` (in memory), cleared by any Send again that works (implementer).
- Sign-up's email refused as too many attempts counts as unsent. The existing account's try to sign in refused the same
  way answers as sent, as wrong passwords can cause it (AUTH-10; implementer, from the self-review).
- A lost or failed try to sign in answers as unsent, as a cut connection does for a new account.

## Open findings
- none

## Waiting on the owner
- nothing
