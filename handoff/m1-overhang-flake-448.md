# Handoff: follow-up #448, OverhangMarkTest flake (branch m1/overhang-flake-448)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Find and fix the cause of the intermittent `OverhangMarkTest.usesThemeRolesInLight` failure (all nine samples 0xFFFAFAFA,
nothing drawn) in CI `unit` and `screenshots`; see #448. Follow-up fix, no docs/tasks.toml row.

## Done
- Cause found and reproduced locally (see "Facts"). Red test 676de35, fix 7c0e309 (`captureFreshFrame` in
  `app/src/test/kotlin/dk/bjarkebjarke/tally/FreshCapture.kt`, used by `OverhangMarkTest`).
- Evidence: a throwaway parameterized harness (not committed) of N renders per JVM: old `captureToImage` 217/300 and
  65/150 renders blank (41/150 under 4 busy CPU loops); `captureFreshFrame` 0/600 blank, 0/300 under load.
  `OverhangMarkTest` class 20 runs in a row with `--rerun`: 20/20 green (80 test executions).

- Draft PR #500. `scripts/verify.sh` at 7c0e309: all steps passed (some skipped).
- Self-review (verifier subagent): no blocker or major. Fixed in 1ead424: a test that a second fresh capture after a
  recomposition and a later window capture still show the mark (finding 1, not reproduced in 40 runs), crop rounding,
  frame recycle, KDoc limits and wording. Finding 2 (red test might fail with an NPE) did not happen: the red run
  failed with the 0xFFFAFAFA sample message. Finding 3 (Roborazzi tests share the window-PixelCopy path) is proposed
  as a follow-up in the WORKER-RESULT.

## Next (in order)
1. Review rounds: fix findings on this branch (one implementer for the PR).
2. Final commit: delete this file.

## Decisions made
- Fix in the test's capture, not Robolectric: only 4.19-beta-1 is newer than 4.18.1 (a beta, not adopted).
- The dropped-window-frame case is made certain by turning HWUI drawing off while the mark's window frame is drawn
  (`HardwareRendererCompat.setDrawingEnabled(false)`), with a precondition that the window capture is one flat colour.
  60/60 runs reproduce the stale window frame that way; the 5 ms sleep or future-vsync pre-frame did not reproduce it.

## Open findings
- none yet

## Commands to resume
```
git fetch origin m1/overhang-flake-448 && git checkout m1/overhang-flake-448
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Mechanism: Robolectric 4.18.1 at SDK 37 always runs real draw traversals (`ShadowView.areRealDrawTraversalsEnabled`,
  API >= CINNAMON_BUN), so `ShadowPixelCopy` returns the window ImageReader's last image without redrawing, and Compose's
  `captureToImage` skips `forceRedraw` under Robolectric. The rule's activity draws an empty frame (0xFFFAFAFA, the
  platform Material Light window background; the app surface is 0xFFF6FAFB) before `setContent`. HWUI then drops the
  mark's frame as already drawn when its host-adjusted vsync is 2 ms or more *earlier* than the previous synced frame's:
  `ShadowNativeHardwareRenderer.isSameHostVsync` uses `abs(delta) < 2 ms`, so that frame is not forced. Measured: every
  blank capture had a vsync gap of -2..-5 ms; a 5 ms `Thread.sleep` before `setContent` gave 0/150 blank.
- `fence()` on the window renderer does not help (the frame is dropped, not late). Exactly one draw traversal runs after
  `setContent`, with no traversal pending and no dirty view, so the display list does hold the mark.
- Roborazzi's `captureRoboImage` also goes through window `PixelCopy` (roborazzi-core `ViewScreenshot.kt`), so the golden
  screenshot tests are exposed to the same stale frame in principle; not seen failing; proposed as a follow-up, not changed here.
- In Kotlin, `RenderNode("x").apply { setPosition(0, 0, width, height) }` inside a `View` extension reads the
  RenderNode's own width/height (0): set the position outside `apply`.
- The CI artifact download (blob storage host) is blocked by this environment's network policy; job logs via
  `gh api repos/bondo/tally/actions/jobs/<id>/logs` work and already hold the assertion text.

## Waiting on the owner
- none
