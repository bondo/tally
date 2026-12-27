# Handoff: M2-270.8 (branch m2/show-my-order-270-8)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
UI: choose My order, and the open list shown in it (docs/milestones/M2.md section 9; flow.md 5.3). Handles and moves are M2-270.9.

## Done
- Code and tests committed; app unit tests green; draft marks of ITEM-08 and screens 72 to 86 removed.

## Next (in order)
Split in three (orchestrator, session_013srDQfqT7b6Qe9DqayiiLu); this branch stays as the source and is not pushed over.
- M2-270.8.1: rows in My order, branch m2/my-order-rows-270-8-1.
- M2-270.8.2 (after .8.1 is merged): the choice. From 2a3392b and 36515384: SortOrderDialog.kt without OneWordTitle,
  menu entry, chooseOrder, ListMark.Order, messages, strings, Loaded.sort, the dialog cases of SortOrderTest (66b5748),
  MyOrderTest, ScreenCoverage entry; records the ListMenu goldens.
- M2-270.8.3 (after .8.2): OneWordTitle and its two tests, SortOrderDialogScreenshotTest and its goldens, the draft
  marks and wireframe pictures (a647db2, without tasks.toml and this file).

## Commands to resume
```
git fetch origin m2/show-my-order-270-8 && git checkout m2/show-my-order-270-8
scripts/install-hooks.sh
./gradlew :app:recordRoborazziDebug   # or scripts/screenshots.sh
```

## Facts that save time
- Screenshot tests: `SortOrderDialogScreenshotTest` (new: SortOrder_{en,da}_{light,dark}.png, SortOrder_da_light_font200.png,
  SortOrder_en_dark_font200.png) and `ListMenuScreenshotTest` (ListMenu*.png change: the menu has "Sort order").
- One gradle run at a time: two ran out of memory.
