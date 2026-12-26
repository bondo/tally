# Handoff: M2-199.3.3 (branch m2/archive-bring-back-199-3-3)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Archive and Bring back in the list's menu, with their messages (`docs/tasks.toml` M2-199.3.3, `docs/product/stories.md` LIST-06).

## Done
- Failing tests (f79d8da), implementation (de34d19), tasks set done.

## Next (in order)
1. Draft PR, then the goldens in one commit of golden files only, last. Push nothing after it until the orchestrator has
   re-noted `golden-update`.

## Goldens
- Test: `app/src/test/kotlin/dk/bjarkebjarke/tally/openlist/ListMenuScreenshotTest.kt`.
- Record: `scripts/screenshots.sh record`, then commit only the files below from `app/src/test/screenshots/`.
- Expected: `ListMenuNoHousehold_*` (6, changed), `ListMenuShared_*` (6, changed), `ListMenuArchived_*` (6, new), each
  `en_light`, `en_dark`, `da_light`, `da_dark`, `da_light_font200`, `en_dark_font200`.

## Decisions made
- The message after Archive names the list and is the home's (implementer).
- That message also closes the Archived screen, so an archive from there lands on Lists (LIST-06.1; implementer).

## Commands to resume
```
git fetch origin m2/archive-bring-back-199-3-3 && git checkout m2/archive-bring-back-199-3-3
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- `kspDebugUnitTestKotlin` "Number of loaded files in snapshots differs": `./gradlew --stop`, delete
  `app/build/kspCaches`.

## Waiting on the owner
- none
