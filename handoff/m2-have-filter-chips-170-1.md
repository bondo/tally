# Handoff: M2-170.1 (branch m2/have-filter-chips-170-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The chips Missing and Have on the open list, remembered per list (docs/tasks.toml M2-170.1, scope #1303).

## Done
- Tests and code from commit 15cee950 (PR #1380), privacy section 2 (en, da), task row set to done, self-review.

## Next (in order)
1. Record the goldens with `scripts/screenshots.sh record` and commit them last. The push then needs the `golden-update` label (the orchestrator adds it).

## Screenshot tests and expected goldens
- Tests: `OpenListScreenshotTest` and the other `*ScreenshotTest` classes of `app/src/test/kotlin/dk/bjarkebjarke/tally/openlist/`.
- Record: `scripts/screenshots.sh record`
- Expected files in `app/src/test/screenshots/`: every open list with items, plus the new `OpenListNoneHad_en_light` and `OpenListNoneHad_da_dark_font200`.

## Decisions made
- Privacy approval header and footer left as they are: only the owner or approver records an approval.

## Open findings
- none

## Waiting on the owner
- none
