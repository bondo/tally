# Handoff: M2-336 (branch m2/lists-not-read-yet-336)

Delete in the PR's final commit. Code, tests, M2.md note (3 s wait) and task status are done; the self-review findings are fixed.

## Next
1. Record the goldens last, commit only them, push nothing else (the push needs the orchestrator's `golden-update` label).
   - Record: `./gradlew -q --console=plain :app:recordRoborazziDebug --tests '*ListsNotOnPhoneScreenshotTest'`
   - Expected: `app/src/test/screenshots/ListsNotOnPhone_{en,da}_{light,dark}.png`, `_en_dark_font200.png`, `_da_light_font200.png`

## Facts
- `verify.sh --fast` takes about 26 min; a KSP "loaded files in snapshots differs" error goes with `rm -rf app/build/kspCaches`.
- PR #1732 was still open: merge origin/main when it lands.
