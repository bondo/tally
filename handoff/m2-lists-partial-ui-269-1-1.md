# Handoff: m2/lists-partial-ui-269-1-1 (source for M2-269.1.1, PR 2, closes #1284)

Split accepted (orchestrator #226). PR 1, the state (M2-269.1.2), is #1549 on m2/lists-partial-state-269-1-2. PR 2
starts from main after #1549 merges, on the branch the orchestrator names; this branch is only its source.

Take only the screen parts from here. The state code here is outdated (self-review fixes and review rounds are on
#1549), so take it from main:
- `app/src/main/.../home/`: `PartialReadCard.kt`, `NoticedRows.kt`, the `HomeScreen.kt` changes, and class `Told`
  (end of `PartialNotice.kt` here).
- Strings `lists_partial` in `values/` and `values-da/`.
- `app/src/test/.../home/`: `HomeScreenPartialNoticeTest.kt`, `ListsPartialScreenshotTest.kt`.
- Wireframes 54 to 56: draft marks dropped in `wireframes.html` and `README.md`.
- `docs/tasks.toml`: set M2-269.1.1 done; delete this file.

`coverage-impact` listed `NoticedRows.kt:90` (the preview) as uncovered. No verifier self-review of the screen parts yet.

Goldens: record with `./gradlew :app:recordRoborazziDebug --tests '*ListsPartialScreenshotTest'`, commit the golden
files alone, last. Expected, all new, in `app/src/test/screenshots/`: `ListsPartial_{en,da}_{light,dark}.png`,
`ListsPartial_da_light_font200.png`, `ListsPartial_en_dark_font200.png`, `ListsPartialRetrying_en_light.png`.
