# Handoff: M2-199.3.3 (branch m2/archive-bring-back-199-3-3)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Archive and Bring back in the list's menu, with their messages (`docs/tasks.toml` M2-199.3.3, `docs/product/stories.md` LIST-06).

## Done
- Tests (f79d8da, 8fdd1dc) and implementation (de34d19, 83dc76a), tasks set done, self-review done: its blocker (size),
  major (stale message after Bring back) and minors are fixed, except the size.

## Next (in order)
1. Orchestrator decision on the size (above 600 counted lines): split, or `big-pr` on the draft PR.
2. Draft PR, then the goldens in one commit of golden files only, last. Push nothing after it until the orchestrator has
   re-noted `golden-update`.

## Goldens
- Test: `app/src/test/kotlin/dk/bjarkebjarke/tally/openlist/ListMenuScreenshotTest.kt`.
- Record: `scripts/screenshots.sh record`, then commit only the files below from `app/src/test/screenshots/`.
- Expected: `ListMenuNoHousehold_*` (6, changed), `ListMenuShared_*` (6, changed), `ListMenuArchived_*` (6, new), each
  `en_light`, `en_dark`, `da_light`, `da_dark`, `da_light_font200`, `en_dark_font200`.

## Decisions made
- The message after Archive names the list and is the home's (implementer).
- An archive leaves through its own `onShowLists`, which also closes the Archived screen (LIST-06.1; implementer).

## Commands to resume
```
git fetch origin m2/archive-bring-back-199-3-3 && git checkout m2/archive-bring-back-199-3-3
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- `kspDebugUnitTestKotlin` "Number of loaded files in snapshots differs": `./gradlew --stop`, delete
  the `kspCaches` folder under the app module's build output.

## Waiting on the owner
- none
