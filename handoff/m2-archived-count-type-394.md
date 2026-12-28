# Handoff: M2-394 / PR #1812 (branch m2/archived-count-type-394)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Fix round 1 of #1812: R1-01, goldens of the Archived screen with the filter chip.

## Done
- Capture test `ArchivedListsScreenshotTest.theArchivedScreenWithAFilterOn` (this commit). It fails under
  `scripts/screenshots.sh verify` until the goldens are recorded.

## Next (in order)
1. `scripts/screenshots.sh record`, commit only the new golden files, as the last commit.
2. Push once the orchestrator has added `golden-update` (do not add the label).

## Open findings
- R1-01, minor, fix in progress, app/src/test/kotlin/dk/bjarkebjarke/tally/home/ArchivedListsScreenshotTest.kt

## Golden files expected (in app/src/test/screenshots)
`ArchivedListsFiltered_{en_light,en_dark,da_light,da_dark,da_light_font200,en_dark_font200_offline,da_light_offline}.png`

## Commands to resume
```
git fetch origin m2/archived-count-type-394 && git checkout m2/archived-count-type-394
scripts/install-hooks.sh
scripts/screenshots.sh record
```
