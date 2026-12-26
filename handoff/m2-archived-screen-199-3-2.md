# Handoff: M2-199.3.2 (branch m2/archived-screen-199-3-2)

Delete this file in the PR's final commit.

## Goal
The Archived screen, opened by the Archived row (`docs/tasks.toml` M2-199.3.2). No PR yet: waits for part A below.

## Done
- c142506 tests, 7b11f2f implementation (also sets M2-199.3.2 `done`: move that with the last part if split).
- `ArchivedRow` stays in `ArchivedRow.kt`; `ArchivedRoute` uses `TallyApp`'s `ReportShown` (now internal).
- Targeted tests passed: `:app:testDebugUnitTest` for `*Archived*`, `ListsScreenShownTest`, `architecture.*`.
- `scripts/verify.sh --fast`: every step ok except `detekt` (stale KSP cache); detekt alone passed after
  `rm -rf app/build/kspCaches`. Wall-clock of that run not recorded. The emulator test has not run.

## Decisions made
- Two PRs (orchestrator #242, session_013srDQgaRktJy6vz3HHbo8G, 2026-12-26):
  - A: the behaviour-neutral `TallyApp` refactor with `GateEntries.kt` (~60-80 lines) from `origin/main` on
    `m2/tally-app-gate-entries-199-3-2-1`, with its own child row (`tasks.py next-id`; M2-199.3.2 depends on it). Draft PR.
    A's PR also corrects the M2-199.3.2 row's note about splitting the device test off.
  - The screen stays one PR (M2-199.3.2) on this branch: screen, device test, screenshot test, goldens, with the open
    findings below fixed. A fresh implementer takes it after A is merged. If still over 500 counted lines, the
    orchestrator gives it `big-pr` (limit 1500): without its device test the screen fails `ScreenCoverageTest`.
- A is not started: the implementer of this branch was assigned this branch only (`agents/prompts/implementer.md`:
  "never push elsewhere"), so A needs a session spawned for its branch.

## Next (in order)
1. A (separate session). Its source is the refactor part of 7b11f2f: `GateEntries.kt`, `HomeEntry(hasAccount, onOpen)`,
   the guard inside `TransferFirstAfterResume`, the `close`/`open`/`show` lambdas; not the Archived parts.
2. After A is merged, on this branch: merge `origin/main` (merge commit) first; conflicts expected in `TallyApp.kt`,
   `GateEntries.kt` and `docs/tasks.toml`.
3. Fix the open findings, open the draft PR, push, then record goldens and commit them last (golden files only):
   `./gradlew :app:recordRoborazziDebug` (check the task name in `scripts/verify.sh`'s screenshots step first).
   Expected: `app/src/test/screenshots/ArchivedLists_*.png`.

## Open findings (four self-review groups: V2, V3, V4, V5+V6; none fixed yet)
- V2 minor: goldens use `GoldenCases.online`; use `withOffline`, pass `banner = BannerState.Offline` when offline, add
  "ArchivedLists" to `GoldenCases.offlineScreens` (`ArchivedListsScreenshotTest.kt`).
- V3 minor: no test for the held order (`ArchivedRoute.kt`, `heldListRows`; model: `ListsOrderDuringOpenTransitionTest`)
  or for `notice.onOver` after the snackbar ends (model: `HomeListGoneMessageTest`).
- V4 minor, open decision: the partial-read notice does not show on the Archived screen (LIST-01.9 names the Lists
  screen; wireframe 53 shows none). Fix or say so in the PR.
- V5 nit: `NoOpCallbacks.kt` spells out `HomeNotice`'s package although it is imported.
- V6 nit: `LostElsewhere.kt:18` KDoc says only the home shows the message.

## Commands to resume
```
git fetch origin m2/archived-screen-199-3-2 && git checkout m2/archived-screen-199-3-2
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- `kspDebugAndroidTestKotlin` "Number of loaded files in snapshots differs": `rm -rf app/build/kspCaches`.
