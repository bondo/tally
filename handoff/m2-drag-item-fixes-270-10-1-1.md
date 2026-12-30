# Handoff: M2-270.10.1.1 (branch m2/drag-item-fixes-270-10-1-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Part B of the split of M2-270.10.1 (orchestrator #272): the self-review fixes, screenshot tests and goldens of
wireframe 79, and the held handle's primary colour. Stacked on part A (#1912).

## Done
- All code and tests; row status `done` in docs/tasks.toml.
- Part A's fixes of review rounds 1 and 2 (R1-01, R2-01) are merged in, up to 48a06ebf; so is `origin/main` with #1900.
- Tests run at 98d55aef: `scripts/verify.sh --fast` passed (549 s), `:app:testDebugUnitTest --tests '*openlist.*'`
  passed. Full `verify.sh` not run; nothing tried on a device.
- No draft PR for this branch yet.

## State of part A
- #1912 at 48a06ebf, under re-check. A further fix there goes to a fresh implementer (orchestrator #273) and is then
  merged into this branch with a merge commit.

## Next (in order)
1. Wait for #1912 to merge. Then merge `origin/main` (a squash: expect conflicts in the files both touch; keep this
   branch's side plus whatever #1912's review changed), `scripts/verify.sh --fast`, push, open the draft PR.
2. Then the goldens: record, commit only these files in `app/src/test/screenshots/`, pushed only after the orchestrator
   labels the PR `golden-update` (never add the label): `Dragging_en_light.png`, `Dragging_en_dark.png`,
   `Dragging_da_light.png`, `Dragging_da_dark.png`, `Dragging_da_light_font200.png`, `Dragging_en_dark_font200.png`.

## Decisions made
- A row cut by the bottom edge after any move is scrolled just clear, not to the top (`KeepMovedInView`). Implementer.

## Open findings
- none from a review round of this PR
- R1-01 and R2-01 were found on #1912; their tests are on this branch too.

## Commands to resume
```
git fetch origin m2/drag-item-fixes-270-10-1-1 && git checkout m2/drag-item-fixes-270-10-1-1
scripts/install-hooks.sh
scripts/verify.sh --fast
./gradlew :app:recordRoborazziDebug --tests '*DragRowsScreenshotTest'
```

## Facts that save time
- Run one Gradle build at a time: two at once ran out of memory.
- `verify.sh --fast` runs lint; the pre-commit hook does not.
- The goldens are not committed anywhere (held): record them again with the command above.
- A screen test whose row must be visible needs a `@Config(qualifiers = ...)`: the default is 320x470 dp.
- A finger that rests sends still moves the handle does not consume; `userScrollEnabled = held == null` covers it.

## Waiting on the owner
- nothing
