# Handoff: M3-13.3.1 (branch m3/account-deletion-days-dialog-13-3-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The dialog of an account deletion whose history takes days (wireframe 52, AUTH-04.5, `docs/milestones/M3.md` H16), and the four fixes in the row's notes in `docs/tasks.toml`.

## Done
- Failing tests, then the dialog, its strings (word for word wireframe 52), `CloseWhenLeft` on Account and at the start, and the flags before the first page (`FirestoreAccountLists.deleteOwnLists`).
- `ScreenCoverage` entry with its emulator test in `UpdateBeforeDeletionTest`. PLAN 3.1, task row `done`.

## Next (in order)
1. Review round 1. The goldens are not on the branch: the `screenshots` check is red till then.
2. After the orchestrator has added `golden-update` with its note: record the goldens and commit them last, in one commit of golden files only, and push.

## Goldens
- Test: `DeleteAccountRequiredDialogsScreenshotTest`, its six `nextDay...` cases.
- Record: `scripts/screenshots.sh record`, then commit only these six new files: `DeleteAccountNextDay_en_light.png`, `DeleteAccountNextDay_en_dark.png`, `DeleteAccountNextDay_da_light.png`, `DeleteAccountNextDay_da_dark.png`, `DeleteAccountNextDay_da_light_font200.png`, `DeleteAccountNextDay_en_dark_font200.png`. No other golden may change.
- This handoff file has to go before the goldens, as they are the last commit.

## Decisions made
- A run that ends as "takes days" in the background closes the app then, so the next opening is a new start that goes on with the deletion (implementer; fix 1 of the row).
- On a day that was over before the deletion began (a page without an answer earlier that day) no list is flagged, as the row says; the dialog's words are unchanged (row, fix 4).

## Open findings
- none

## Commands to resume
```
git fetch origin m3/account-deletion-days-dialog-13-3-1 && git checkout m3/account-deletion-days-dialog-13-3-1
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- No Android emulator here: the emulator tests are only compiled locally; CI's emulator jobs run them.
- `scripts/verify.sh --help` starts a full run.

## Waiting on the owner
- none
