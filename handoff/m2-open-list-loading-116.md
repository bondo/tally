# Handoff: M2-116 / PR #1215 (branch m2/open-list-loading-116)

Delete this file in the PR's final commit (the golden commit).

## Goal
Fix round of review round 1 (comment 7932116243): R1-01 to R1-03 and R1-05.

## Done
- R1-01: new wording, test first. R1-02: six screenshot tests (`notOnPhone*` in `OpenListScreenshotTest`).
- R1-03, R1-05: already fixed in ef77b197.

## Next (in order)
1. `scripts/screenshots.sh record`, commit only the six new `app/src/test/screenshots/OpenListNotOnPhone_*.png`
   (`en_light`, `en_dark`, `da_light`, `da_dark`, `da_light_font200`, `en_dark_font200`; all rendered offline)
   together with this file's deletion.
2. The push is refused until the orchestrator sets `golden-update`; do not set it. Report blocked.

## Decisions made
- R1-04 (nit, optional) left: it needs the names kept per open, not a trivial change.

## Open findings
- none above nit

## Commands to resume
```
git fetch origin m2/open-list-loading-116 && git checkout m2/open-list-loading-116
scripts/install-hooks.sh
scripts/screenshots.sh record
```

## Facts that save time
- CI `screenshots` is expected to fail until the goldens are pushed.

## Waiting on the owner
- none
