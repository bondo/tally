# Handoff: M2-218.1.1 (branch m2/too-many-card-218-1-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Too-many-attempts card (wireframe 25) on the code step, create account, reset password and two-step setup: row M2-218.1.1 of `docs/tasks.toml`.

## Done
- Code, Compose and view-model tests, screenshot test states, row set to done. Self-review (verifier) done; its minor and two nits fixed.
- `scripts/verify.sh --fast`: all steps passed, 1142 s.

## Next (in order)
1. Record the goldens (`scripts/screenshots.sh record`) and commit them alone, golden files only.
2. Push. If the guard refuses (no `golden-update` label), post a blocked WORKER-RESULT and stop; do not add the label.

## Goldens expected (`app/src/test/screenshots`, six cases each)
| Files | Why | Test |
|---|---|---|
| `SecondFactorError_*` (changed) | state is now a connection error, so the plain line keeps a golden | `SecondFactorScreenScreenshotTest` |
| `SecondFactorTooManyAttempts_*` (new) | card | same |
| `CreateAccountTooManyAttempts_*` (changed) | card replaces the line, button disabled | `CreateAccountScreenScreenshotTest` |
| `ResetPasswordTooManyAttempts_*` (new) | card | `ResetPasswordScreenScreenshotTest` |
| `TotpEnrolSetupTooManyAttempts_*` (new) | card | `TotpEnrolScreenScreenshotTest` |

Any other changed golden is unexpected: do not commit it.

## Decisions made
- Reset password: the card sits where the error line was, under "Send link" (implementer).

## Open findings
- none

## Commands to resume
```
git fetch origin m2/too-many-card-218-1-1 && git checkout m2/too-many-card-218-1-1
scripts/install-hooks.sh
scripts/screenshots.sh record
```
