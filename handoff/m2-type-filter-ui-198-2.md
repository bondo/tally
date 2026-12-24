# Handoff: M2-198.2 (branch m2/type-filter-ui-198-2)

## Goal
M2-198.2, `docs/milestones/M2.md` 8.5 (N17, N20, N21). Code, tests, wireframe 03, flow.md section 4 and the task row are done.

## Next
Record the goldens and commit them last, golden files only; push them once the PR carries `golden-update`.
- Tests: `TypeFilterScreenshotTest` (`app/src/test/kotlin/dk/bjarkebjarke/tally/home/`).
- Command: `scripts/screenshots.sh record`
- Expected: 12 new files in `app/src/test/screenshots/`, `ListsFiltered_*` and `ListsNoneOfType_*` (6 each); no other changes.

## Facts that save time
- `Number of loaded files in snapshots differs` from KSP: `rm -rf app/build/kspCaches` and rerun.
- Delete this file in the PR's final commit.
