# Handoff: M2-197.3 (branch m2/pin-menu-197-3)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Pin and Unpin in the open list's menu, a message for each and for the limit, the pin on the row (docs/milestones/M2.md 8).

## State: stopped before a PR, the orchestrator decides the split
798 counted lines (`scripts/pr_size.py`); a PR above 500 is split before review and CI fails above 600.

## Done
- 119db069 failing tests with compile stubs; ba335d7e implementation.
- `testDebugUnitTest :core:domain:test` passed (the pre-push hook's run); spotless and detekt passed (pre-commit); lint and the other
  `verify.sh --fast` steps passed in a run of 1257 s whose only failure was detekt, fixed since. Not rerun as a whole.
- Not done: `PinListTest` (androidTest) compiled but never run on an emulator; goldens; self-review; status in tasks.toml.

## Proposed split (counted lines, estimates)
1. Row mark, about 125: HomeScreen, ic_push_pin, `lists_pinned`, PinnedListRowTest, PinnedListsScreenshotTest
   (6 new `ListsPinned_*` goldens).
2. View model and messages, about 375: OpenListViewModel (`OpenListAsks`, `pinned`, `setPinned`), NoticeSnackbar, the
   three message strings, OpenListPinsViewModelTest, OpenListDispatcherTest, CreateListNavigationTest.
3. Menu and device test, about 305, after 1 and 2: OpenListScreen, OpenListRoute, PinEntry, `open_list_pin` and
   `open_list_unpin`, PinListMenuTest, ReadOnlyOpenListScreenTest, NoOpCallbacks, PinListTest. Goldens expected to
   change: `ListMenuNoHousehold_*`, `ListMenuShared_*`, and `OpenListReadOnly_*` (the menu button now shows).

## Record goldens
`./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true` (check `scripts/verify.sh` screenshots step first).

## Facts that save time
- The pre-commit hook compiles all test sources, so a failing-test commit needs compile stubs.
- `ksp...Kotlin` failing with "Number of loaded files in snapshots differs": `./gradlew --stop`, delete
  `app/build/kspCaches` and `app/build/generated/ksp`.
- main moved after the branch point (agents/, scripts/, firebase/test); merge it with a merge commit.
