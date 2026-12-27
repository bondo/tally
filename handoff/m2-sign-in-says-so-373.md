# Handoff: M2-373 (branch m2/sign-in-says-so-373)

Delete this file in a commit after the goldens are pushed (squash merge would otherwise take it to `main`). Push
nothing while the goldens are held back until the orchestrator has re-noted.

## Goal
`docs/tasks.toml` M2-373, text 1 of `docs/product/flow.md` 8.1 (AUTH-07.6). The unsent-email text is M2-373.1 on
`m2/check-email-not-sent-373-1` (split by the orchestrator, #249).

## Done
- Code and tests; self-review done.

## Next (in order)
1. Record the goldens and commit only them, as a local last commit: `scripts/screenshots.sh record`, then
   `git add app/src/test/screenshots`. Only new files are expected; an existing golden that changes is a bug.
2. Push them when the orchestrator says so, after it added `golden-update`. Never add the label.

## Screenshot tests and golden files
- `SigningInScreenshotTest`.
- 12 files in `app/src/test/screenshots/`: `{SignInSigningIn,EmailSignInSigningIn}_`
  `{en_light,en_dark,da_light,da_dark,da_light_font200,en_dark_font200}.png`.

## Decisions made
- The line sits under the Google button on Sign-in, and under "Sign in" on Email sign-in (implementer).

## Open findings
- none

## Waiting on the owner
- nothing
