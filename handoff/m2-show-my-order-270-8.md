# Handoff: M2-270.8 (branch m2/show-my-order-270-8)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
UI: choose My order, and the open list shown in it (docs/milestones/M2.md section 9; flow.md 5.3). Handles and moves are M2-270.9.

## Done
- Code and tests committed; app unit tests green; draft marks of ITEM-08 and screens 72 to 86 removed.

## Next (in order)
1. Draft PR, then the golden commit (below), last and golden files only.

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
