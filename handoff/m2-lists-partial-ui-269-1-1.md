# Handoff: m2/lists-partial-ui-269-1-1 (M2-269.1.1, #1284)

State: all code, tests, wireframe draft marks and the tasks.toml status are on this branch. No PR: the branch is over
500 counted lines, so it waits for the orchestrator's split decision (implementer prompt, ORCHESTRATION 7.1).
Not done: verifier self-review, golden files, review.

Proposed split, two PRs of about 440 and 400 counted lines:
1. State, nothing visible: `HouseholdNotices.held`, `FakeLists.fromPhone`, `PartialNotice` with `NoticeEpisode`,
   `ListsViewModel`, `ListsPartialNoticeTest`, `SelfHealTest` and the other test constructor changes.
2. Screen (depends on 1; closes #1284): `PartialReadCard`, `NoticedRows`, `HomeScreen`, `Told`, strings, the two
   screen tests, wireframes, goldens. It keeps the id M2-269.1.1's `done`; part 1 needs its own task row.

Goldens: `app/src/test/kotlin/dk/bjarkebjarke/tally/home/ListsPartialScreenshotTest.kt`. Record with
`./gradlew :app:recordRoborazziDebug --tests '*ListsPartialScreenshotTest'`, commit the golden files alone, last.
Expected, all new, in `app/src/test/screenshots/`: `ListsPartial_{en,da}_{light,dark}.png`,
`ListsPartial_da_light_font200.png`, `ListsPartial_en_dark_font200.png`, `ListsPartialRetrying_en_light.png`.
