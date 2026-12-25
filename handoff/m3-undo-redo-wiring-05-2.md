# Handoff: M3-05.2, Undo and Redo on the open list (branch m3/undo-redo-wiring-05-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Row M3-05.2 of `docs/tasks.toml`; `docs/milestones/M3.md` step 1, ITEM-06 and ITEM-07.

## Done
- Tests, then the view model and route wiring (from 70d12ed of #1585). Starts at 397af95, the head of #1585.

## Next (in order)
1. No PR before #1585 is in `main`: the orchestrator says when. Then merge `main` (merge commit) and open the draft PR.
2. Record the goldens and commit them last, alone, then push nothing until the orchestrator has re-noted.

## Goldens
Screenshot tests: `app/src/test/kotlin/dk/bjarkebjarke/tally/openlist/OpenListScreenshotTest.kt`.
Record: `scripts/screenshots.sh record`, then commit only the PNGs under `app/src/test/screenshots/`.
Expected (compared before the merge of `main`), 39 files:
- 33 changed, each gets the two buttons: `OpenListCollection_*` (7), `OpenListPlain_*` (7), `OpenListEmpty_*` (7),
  `OpenListDropped_*` (6), `OpenListNoneHad_*` (6).
- 6 new: `OpenListUndone_{en,da}_{light,dark}`, `OpenListUndone_da_light_font200`, `OpenListUndone_en_dark_font200`.
- Unchanged: `OpenListReadOnly_*`, `OpenListNotOnPhone_*`.

## Decisions made
- The failing-test commit also holds the screen's `onStep` and buttons: the pre-commit hook compiles the tests.

## Open findings
- none

## Waiting on the owner
- none
