# Handoff: M2-373.1 (branch m2/check-email-not-sent-373-1)

## Goal
The unsent-email half of M2-373: text 2 of `docs/product/flow.md` 8.1 (AUTH-06.9). Split by the orchestrator (#249);
the other half ("Signing in…") is on `m2/sign-in-says-so-373`.

## Done
- Code and tests, self-review findings fixed (AUTH-10: a second sign-up and a throttled sign-in answer as a sent email).

## Next (in order)
1. Record the goldens and commit only them, as a local last commit: `scripts/screenshots.sh record`, then
   `git add app/src/test/screenshots`. Only new files are expected; an existing golden that changes is a bug.
2. Push them when the orchestrator says so, after it added `golden-update`. Never add the label.
3. After the first half has landed: merge `origin/main`, set the row M2-373.1 `done` in `docs/tasks.toml`, change the
   trace tags of this branch's tests from M2-373 to M2-373.1, and delete this file. Not while goldens are held back:
   push nothing else until the orchestrator has re-noted.

## Screenshot tests and golden files
- The `VerifyEmailUnsent` state of `VerifyEmailScreenScreenshotTest`.
- 6 files in `app/src/test/screenshots/`: `VerifyEmailUnsent_`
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
