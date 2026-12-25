# Handoff: M2-197.5 (branch m2/pin-menu-197-5)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Pin and Unpin in the open list's menu with PinListTest (docs/milestones/M2.md 8, wireframe 10), and nit R1-01 of #1547
(16 dp from a row's pin to the chevron).

## State
- Code and tests are done. Left: goldens (below), then the push step the orchestrator sends.
- `PinListTest` (androidTest) is compiled, never run on an emulator here: CI's `ui` job is its first run.

## Goldens
Record last, in one commit of golden files only, after the draft PR is open; add no label.

    ./gradlew :app:recordRoborazziDebug --tests '*ListMenuScreenshotTest' --tests '*ReadOnlyScreenshotTest' --tests '*PinnedListsScreenshotTest'
    ./gradlew :app:verifyRoborazziDebug

Expected to change (`git status` shows which did; nothing else should):
- `ListMenuNoHousehold_*` and `ListMenuShared_*` (ListMenuScreenshotTest): the Pin entry.
- `OpenListReadOnly_*` (ReadOnlyScreenshotTest): the menu button now shows.
- `ListsPinned_*` (PinnedListsScreenshotTest): the wider gap after the pin.

## Facts that save time
- `ksp...Kotlin` failing with "Number of loaded files in snapshots differs": `./gradlew --stop`, then delete the KSP
  caches and generated sources under the app module's build directory.
