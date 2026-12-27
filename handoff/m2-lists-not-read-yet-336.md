# Handoff: M2-336 (branch m2/lists-not-read-yet-336)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-336 (LIST-01.16): a phone that has not read any lists does not say there are none. PR body has the scope.

## Done
- Code, tests, M2.md note, task status done; self-review (major and minors) fixed.

## Next (in order)
1. Record the goldens last, in one commit of golden files only, then push that commit and nothing else.
   - Tests: `ListsNotOnPhoneScreenshotTest` (6 cases).
   - Record: `./gradlew -q --console=plain :app:recordRoborazziDebug --tests '*ListsNotOnPhoneScreenshotTest'`
   - Expected files: `app/src/test/screenshots/ListsNotOnPhone_{en_light,en_dark,da_light,da_dark,en_dark_font200,da_light_font200}.png`
2. The push needs the orchestrator's `golden-update` label (the guard refuses it before). Never add it yourself.

## Decisions made
- The wait is 3 s (M2.md, L14 bullet); implementer. Words from `docs/product/flow.md` section 8.

## Commands to resume
```
git fetch origin m2/lists-not-read-yet-336 && git checkout m2/lists-not-read-yet-336
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- `verify.sh --fast` took 26m29s here; a corrupted KSP cache ("loaded files in snapshots differs") goes with `rm -rf app/build/kspCaches`.
- PR #1732 (archive menu) was still open; merge origin/main when it lands.
