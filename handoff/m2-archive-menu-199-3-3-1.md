# Handoff: M2-199.3.3.1 (branch m2/archive-menu-199-3-3-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Part 2 of the split of M2-199.3.3: Archive and Bring back in the list's menu, the way back to Lists, the menu goldens and
the `ArchivedScreenTest` device run (`docs/tasks.toml` M2-199.3.3.1; `docs/product/stories.md` LIST-06.1 to .4).

## Done
- This branch starts at 6b39069, the whole work before the split: menu entries, `onShowLists`, tests, self-review fixes.
  Its unit tests passed; nothing here has been reviewed by a PR reviewer.
- Part 1 (branch `m2/archive-bring-back-199-3-3`) takes the view model, the messages, their strings and their tests.

## Next (in order)
1. After part 1 has merged: merge `origin/main` (a merge commit). Part 1 is squashed, so expect conflicts in the files
   both touch; keep main's text and add the menu parts from here.
2. Part 1 moved the message tests to `ArchiveMessagesTest`: drop the same tests (`says`) from `ArchiveListMenuTest`.
3. Set M2-199.3.3.1 and M2-199.3 done; `scripts/verify.sh --fast`; open the draft PR.
4. Run `ArchivedScreenTest` on a device (CI `ui`); it has compiled but never run with the menu steps.
5. Goldens last, in one commit of golden files only; push nothing after it until `golden-update` is re-noted.

## Goldens
- Test: `app/src/test/kotlin/dk/bjarkebjarke/tally/openlist/ListMenuScreenshotTest.kt`.
- Record: `scripts/screenshots.sh record`, then commit only the files below from `app/src/test/screenshots/`.
- Expected: `ListMenuNoHousehold_*` (6, changed), `ListMenuShared_*` (6, changed), `ListMenuArchived_*` (6, new), each
  `en_light`, `en_dark`, `da_light`, `da_dark`, `da_light_font200`, `en_dark_font200`.

## Decisions made
- An archive leaves through its own `onShowLists`, which also closes the Archived screen (LIST-06.1; implementer).
- The split (orchestrator #246, 2026-12-26).

## Commands to resume
```
git fetch origin m2/archive-menu-199-3-3-1 && git checkout m2/archive-menu-199-3-3-1
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- A KSP error "Number of loaded files in snapshots differs": `./gradlew --stop`, delete the `kspCaches` folder under the
  app module's build output.

## Waiting on the owner
- none
