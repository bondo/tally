# Handoff: M2-199.3.3.1 (branch m2/archive-menu-199-3-3-1, draft PR #1732)

A squash merge keeps a handoff file on `main`: delete it in a commit before the merge, when a push is allowed again.

## Goal
Archive and Bring back in the list's menu (`docs/tasks.toml` M2-199.3.3.1; `docs/product/stories.md` LIST-06.1 to .4).

## Done
- `origin/main` merged after #1719; status set done; self-review findings fixed; draft PR #1732.
- `scripts/verify.sh --fast` passed after the merge (1129 s); the touched unit tests passed after the self-review fixes.

## Next (in order)
1. Record the goldens, commit only the golden files, push. The guard refuses it without `golden-update`: then post a
   WORKER-RESULT (status blocked) and stop. Push nothing after the goldens until the orchestrator has re-noted.
2. `ArchivedScreenTest` with the menu steps runs in CI `ui`; it has not run on a device from this session.

## Goldens
- Test: `app/src/test/kotlin/dk/bjarkebjarke/tally/openlist/ListMenuScreenshotTest.kt`.
- Record: `scripts/screenshots.sh record`, then commit only the files below from `app/src/test/screenshots/`.
- Expected: `ListMenuNoHousehold_*` (6, changed), `ListMenuShared_*` (6, changed), `ListMenuArchived_*` (6, new), each
  `en_light`, `en_dark`, `da_light`, `da_dark`, `da_light_font200`, `en_dark_font200`.

## Decisions made
- An archive leaves through its own `onShowLists`, which also closes the Archived screen (LIST-06.1; implementer).

## Facts that save time
- A KSP error "Number of loaded files in snapshots differs": `./gradlew --stop`, delete the `kspCaches` folder under the
  app module's build output.
- The pre-commit hook takes about 5 minutes and the pre-push hook about 10: run them in the background.

## Waiting on the owner
- none
