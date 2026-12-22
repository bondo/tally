# Handoff: M2-162 (branch m2/delete-dialog-font-162)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Issue #787: no unseen cut-off text in the Delete account dialogs at 200 % font in Danish (row M2-162 in `docs/tasks.toml`).

## Done
- Tests, then fix: `DeleteAccountDialogsOverflowTest` and `DeleteAccountDialogs.kt` (commits 78e0bc91, 63013da9, 47ecda61, ae300624).

## Next (in order)
1. Record the goldens and commit them last: `scripts/screenshots.sh record`.
2. Push them only after the orchestrator has labelled the PR `golden-update` (never add the label).

## Goldens
- Screenshot tests: `DeleteAccountDialogsScreenshotTest`, the six `failed*` tests.
- Files expected (`app/src/test/screenshots/`): `DeleteAccountFailed_{en_light,en_dark,da_light,da_dark,da_light_font200,en_dark_font200}.png`.
- Why: an error now takes the place of the password note, so the whole message fits.
- The `screenshots` check is red until they are in.

## Commands to resume
```
git fetch origin m2/delete-dialog-font-162 && git checkout m2/delete-dialog-font-162
scripts/install-hooks.sh
scripts/verify.sh --fast
```
