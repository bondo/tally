# Handoff: M2-270.10.1 (branch m2/drag-item-on-screen-270-10-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
UI: drag an item by its handle, on the screen (docs/tasks.toml M2-270.10.1; M2.md section 9, K25; wireframe 79).

## Done
- Drag on the screen from 348d25e, joined with `main`; held handle in the primary colour (wireframe 79).
- Self-review (verifier) findings 1 to 5 fixed test-first (f95b745, b5f447b). Finding 6 (no settling at the drop, nit) left.
- `scripts/verify.sh --fast` passed at b5f447b, wall-clock 632 s. Full `verify.sh` not run (UI task).
- Screenshot tests `DragRowsScreenshotTest.kt`; status `done` in docs/tasks.toml.

## Next (in order)
1. No PR is open: about 890 counted lines (`scripts/pr_size.py`), above the 500 of a PR's first round. The orchestrator
   decides: split, or one PR with `big-pr` (CI fails above 600 without it).
   Proposed split: (A) the drag with its first tests, up to 0413761 plus the `draggedRow` lint fix from fe19ab9 (about
   500 lines; row stays `todo`); (B) the self-review fixes f95b745 and b5f447b, the screenshot tests and the goldens
   (about 390). A alone has the faults B fixes: a drop near the bottom jumps the list, a second finger takes over the row.
2. Then merge `origin/main`, open the draft PR, and only then the goldens: record, commit only these files in
   `app/src/test/screenshots/`, pushed only after the orchestrator labels the PR `golden-update` (never add the label):
   `Dragging_en_light.png`, `Dragging_en_dark.png`, `Dragging_da_light.png`, `Dragging_da_dark.png`,
   `Dragging_da_light_font200.png`, `Dragging_en_dark_font200.png`.

## Decisions made
- No draft marks to remove: screens 72 to 86 lost them in M2-270.8.3 (#1836). Implementer, checked on main.
- A row cut by the bottom edge after any move is scrolled just clear, not to the top (`KeepMovedInView`). Implementer.

## Open findings
- none from a review round

## Commands to resume
```
git fetch origin m2/drag-item-on-screen-270-10-1 && git checkout m2/drag-item-on-screen-270-10-1
scripts/install-hooks.sh
scripts/verify.sh --fast
./gradlew :app:recordRoborazziDebug --tests '*DragRowsScreenshotTest'
```

## Facts that save time
- Run one Gradle build at a time: two at once (a subagent's and this checkout's) ran out of memory.
- `verify.sh --fast` runs lint; the pre-commit hook does not.

## Waiting on the owner
- nothing
