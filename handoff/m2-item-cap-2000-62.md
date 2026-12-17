# Handoff: M2-62 item cap list test (branch m2/item-cap-2000-62, PR #987)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-62: `app/src/androidTest/kotlin/dk/bjarkebjarke/tally/ItemCapListTest.kt` (2,000-item collection list on the M2-50.3 harness). See docs/tasks.toml M2-62.

## Done
- Test written, seed order fixed (last item `Åzzz`), verify.sh --fast green locally (no emulator here: the test only runs in CI's `ui` job).
- Test B (`addItemOnAListAtTheCapSaysItIsFullAndAddsNothing`) passed on ba59687 (Add's click action called directly; a touch on Add dismissed the sheet).

## Next (in order)
1. Test A (`aListAtTheCap...CanBeTicked`) still fails at the checkbox tick (`performClick`, ATF checks on): TouchTargetSizeCheck, "View with bounds [16,120][168,152]: height is 32dp". The node dump on ba59687 lists `Checkbox 'null' 32px@128` as the only clickable node there: by role and position the "Show only missing" FilterChip (OpenListScreen.kt Header, the only FilterChip in the app).
2. Two chip fixes did not change the reported bounds (minimumInteractiveComponentSize on 7884ab38; heightIn(min = Sizes.minTouchTarget) on 99d3fccd, which did change the screenshots; both reverted in 3c724d5e). Why TwoClientSyncTest (same chip, same performClick) passes is unexplained: find out first (diff its setup: list size, scroll, ATF on the same rule).
3. Do not suppress or relax the check. If the chip needs an app fix, it needs OpenListScreenshotTest goldens re-recorded (orchestrator adds the golden-update label).

## Decisions made
- No tolerance raise or skip (orchestrator instruction, #154).

## Open findings
- none yet (no review round).

## Commands to resume
```
git fetch origin m2/item-cap-2000-62 && git checkout m2/item-cap-2000-62
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- CI cuts failure messages at 300 characters; put the short facts first (ATF_CHARS in the test cut the check's text; raise it or print the cause's last lines).
- `submit-gradle` failed on ba59687 with "Plugin org.gradle.kotlin.kotlin-dsl 6.7.13 was not found" (build-logic/build.gradle.kts line 1; mirror/network): not caused by this PR, a re-run is the fix.
- Locally, verify.sh can hit Maven 429s when steps run in parallel: re-run.
