# Handoff: M2-197.4 / PR #1547 (branch m2/pin-mark-197-4)

Delete this file in a commit after the goldens are pushed and labelled.

## Goal
The pin on a pinned list's row (docs/tasks.toml M2-197.4; docs/milestones/M2.md section 8, wireframe 03, LIST-05.1).

## Done
- 383bf077 failing tests and string, 15164a19 implementation and task status; `verify.sh --fast` passed (642 s); verifier: nits only.

## Next (in order)
1. Goldens: `./gradlew :app:recordRoborazziDebug --tests '*PinnedListsScreenshotTest'`, commit only the golden files, last.
2. Expected files, all new, in `app/src/test/screenshots`: `ListsPinned_*.png` (the cases of `GoldenCases.online`). No existing golden changes.
3. The push is refused until the orchestrator adds `golden-update`; do not add it. Screenshot test: `app/src/test/kotlin/dk/bjarkebjarke/tally/home/PinnedListsScreenshotTest.kt`.

## Decisions made
- Outlined push_pin glyph, as wireframe 03 draws it (implementer). Row gap unchanged, so no other golden changes.

## Open findings
- none

## Facts that save time
- Gradle "Number of loaded files in snapshots differs" (kspDebugUnitTestKotlin): `./gradlew --stop; rm -rf app/build/kspCaches`.
- The pre-push hook runs unit tests, so a red commit cannot be pushed alone; a push takes about 10 minutes.

## Waiting on the owner
- none
