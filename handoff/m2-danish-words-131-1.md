# Handoff: M2-131.1 and M2-131.2 (branch m2/danish-words-131-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
One PR for the decided Danish words (U-07): rows M2-131.1 and M2-131.2 in `docs/tasks.toml`.

## Done
- Failing tests first (8545fbf, 19aa65c), then the two text changes; both rows `done`.

## Next (in order)
1. Record the goldens, commit only the three files below, push. If the pre-push guard refuses (no `golden-update` label),
   post a WORKER-RESULT with status blocked and stop; the orchestrator adds the label and sends the push step.

## Goldens
- Test: `AccountScreenScreenshotTest` (`danishLight`, `danishDark`, `danishLightAt200PercentFontScale`)
- Record: `scripts/screenshots.sh record`
- Expected to change: `app/src/test/screenshots/AccountScreen_da_light.png`, `AccountScreen_da_dark.png`,
  `AccountScreen_da_light_font200.png`

## Decisions made
- The site test is in `scripts/test_build_site.py` (runs in `verify.sh --fast` and CI, no new Gradle input); it repeats
  the word list of `DanishWordingTest.kt`.

## Open findings
- none yet

## Commands to resume
```
git fetch origin m2/danish-words-131-1 && git checkout m2/danish-words-131-1
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Waiting on the owner
- none
