# Handoff: M2-62 item cap list test (branch m2/item-cap-2000-62, PR #987)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-62: `app/src/androidTest/kotlin/dk/bjarkebjarke/tally/ItemCapListTest.kt` (2,000-item collection list on the M2-50.3 harness). See docs/tasks.toml M2-62.

## Done
- Test written; verify --fast green locally (no emulator here: the test runs only in CI's `ui` job).
- Test A (tick the last item) failed on TouchTargetSizeCheck of the "Show only missing" chip after a scroll: a cut list row took the chip's touch area in the accessibility tree. Fixed by `Modifier.zIndex(1f)` on the open list's Header (c0caefb).
- Review round 1 (R1-01 to R1-04) fixed in the following commits: a field that reports the text it already has no longer clears the full-list message (ItemSheetViewModel, with a unit test); the chip diagnostics are gone from the test; Add is tapped once the sheet is idle.

## Next (in order)
1. Read the `ui` job of the latest push: test B (full list) must pass with a real tap on Add.
2. Delete this file in the last commit.

## Facts that save time
- CI cuts failure messages at 300 characters; put the short facts first.
- Locally, verify.sh can hit Maven 429s: re-run.
