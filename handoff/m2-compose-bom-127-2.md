# Handoff: M2-127.2 (branch m2/compose-bom-127-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Compose BOM 2026.12.00 (row M2-127.2 in `docs/tasks.toml`).

## Done
- BOM bump, verification metadata, two test fixes, row set done (a44f129); Espresso comment (next commit).
- `scripts/verify.sh --fast`: all steps passed, wall-clock 1007 s, on a44f129. `testDebugUnitTest` under the metadata run: 2522
  tests, 14 failed: 13 goldens (below) and `CreateListDialogTest`, fixed since.
- Verifier self-review: no blocker or major.
- Review round 1: R1-01 (minor) fixed, test 8b28152, fix c40a937; `verify.sh --fast` passed on it, wall-clock 860 s. It judged the 7
  non-`SignOutDeletionUnfinished` goldens intended; the 6 others are re-judged after the fix.

## Next (in order)
1. Do not push goldens yet: a re-check judges the re-recorded ones, then the orchestrator adds `golden-update` and sends the push step.
2. Then: `scripts/screenshots.sh record`, commit golden files only, push nothing else.

## Golden files expected to change (13, in `app/src/test/screenshots/`)
- `DeleteAccountConfirm`, `DeleteAccountFailed`, `DeleteAccountPasswordWrong`: `_en_dark_font200`
- `SignOutDeletionUnfinished`: `_da_dark`, `_da_light`, `_da_light_font200`, `_en_dark`, `_en_dark_font200`, `_en_light`
- `SignOutMayNotBeSent`, `SignOutNotSentYet`: `_da_light_font200`, `_en_dark_font200`

Tests: `DeleteAccountDialogsScreenshotTest`, `SignOutQuestionScreenshotTest`, `SignOutUnsentScreenshotTest`. Cause: material3
1.5.0 stacks dialog buttons closer; in the unfinished-deletion question two buttons now share the first row.
