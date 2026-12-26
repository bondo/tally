# Handoff: M2-367 part A (branch m2/sign-in-form-stays-367)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-367, split by orchestrator #242: A (here) keeps the sign-in forms until the app leaves them. B carries the email to and from Reset password.

## Next (in order)
1. When #1664 is merged: merge `main`; rows in `docs/tasks.toml`: M2-367 becomes A (done), B is a new child row (`tasks.py next-id`)
   depending on M2-367 with AUTH-08.5; check whether M2-368 needs B. Delete this file.

## Part B (not in this PR; starts from main after A is merged)
- Its full work is in commit 3bda521 (in this branch's history, and in the PR's head ref). No branch of its own was pushed.
- Take from there: `carryEmail` in `SignInFlow`, `carried()` in `EmailSignInViewModel` and `ResetPasswordViewModel`, the wiring and
  `resetPasswordModel.screenLeft()` in `MainActivity`, the whole `ResetPasswordViewModel` diff (nothing saved while signed in: the fix for the
  self-review major), the ADR 0005 Reset row, and the tests tagged AUTH-08.5 or named `...Carried...` / `...ResetPassword...`.

## Open findings
- Self-review nit 4, accepted and noted in KDoc: a recreation during the leave animation skips `screenLeft()`.
- Self-review nit 5, open: the rotation check covers only the email form.

## Facts that save time
- `verify.sh --fast` takes about 15 minutes here: run it in the background.
- `trace` and `trace-tests` fail until #1664 is in main.
