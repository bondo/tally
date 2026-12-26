# Handoff: M2-199.3.2 (branch m2/archived-screen-199-3-2)

Delete this file in the PR's final commit.

## Goal
The Archived screen, opened by the Archived row (`docs/tasks.toml` M2-199.3.2). Draft PR open; part A (M2-199.3.2.1,
#1690) is merged and `origin/main` is merged in.

## Done
- Screen, route, navigation, unit and device tests, screenshot test; the four self-review findings of the first
  implementer and those of the second self-review are fixed. The partial-read notice stays off the Archived screen
  (LIST-01.9 names the Lists screen, wireframe 53 shows none): said in the PR.
- Targeted tests and `scripts/verify.sh --fast` pass. The device test `ArchivedScreenTest` has run nowhere yet.

## Next (in order)
1. Record the goldens: `./scripts/screenshots.sh record`, commit only the files below, in one commit of golden files.
2. The pre-push guard refuses that push until the orchestrator adds `golden-update`; post WORKER-RESULT blocked.
3. After the push step: delete this file in a last commit.

## Goldens expected (`ArchivedListsScreenshotTest`), in `app/src/test/screenshots/`
`ArchivedLists_en_light.png`, `ArchivedLists_en_dark.png`, `ArchivedLists_da_light.png`, `ArchivedLists_da_dark.png`,
`ArchivedLists_da_light_font200.png`, `ArchivedLists_en_dark_font200_offline.png`,
`ArchivedLists_da_light_offline.png`

## Facts that save time
- `ksp*Kotlin` "Number of loaded files in snapshots differs": `rm -rf app/build/kspCaches`, then retry.
