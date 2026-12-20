# Handoff: M2-49.5 TOTP screens (branch m2/totp-screens-49-5, PR #1150 = M2-49.5.1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Screens of wireframes 29, 30 and 31, routes, Account entry, QR code with ZXing core, strings en and da (docs/tasks.toml M2-49.5, split into M2-49.5.1 to M2-49.5.4; docs/milestones/M2.md AUTH-09.x).

## Done
- M2-49.5.1, PR #1150 (draft, pushed, 297 counted lines, status done in tasks.toml): `com.google.zxing:core` 3.5.3 with verification metadata, `QrMatrix`, `QrCodeImage`, `Sizes.qrCode`, `QrColors`, tests (decode round trip, pixel test in both themes). Waiting for its first review round.
- M2-49.5 was 609 counted lines at the first push, so it was split into .1 to .4 (rows in tasks.toml).

## Next (in order)
1. M2-49.5.2, new branch off `m2/totp-screens-49-5` (stacked on #1150): enrol route and screen, strings, nav route, Account entry, `ScreenCoverage` entry with an `androidTest` that opens the screen (ScreenCoverageTest fails a screen root without one, "expected 25 but was 26"), goldens in one local commit (re-record: `scripts/verify.sh` screenshots step or the `recordRoborazziDebug` task; push needs the `golden-update` label from the orchestrator). Report status partial naming the held goldens.
2. M2-49.5.3 turn-off and the sign-in-again answer; M2-49.5.4 wireframe 31 and its hosts.

## Decisions made
- Split along the QR boundary because the enrol screen cannot land alone (see Next 1); the row notes say to hold back only the Account entry if .2 is above 500 (the ScreenCoverage entry and an androidTest that opens the screen directly stay).
- A local sketch of .2 (two commits: 5376c79 route tests over the real `TotpEnrolViewModel` and `FakeTotpMultiFactor`, 93645ea screens) existed only in the container on `m2/totp-enrol-screens-49-5-2` and could not be pushed (pre-push runs ScreenCoverageTest). Treat it as lost; the design is below.

## Open findings
- Round 1 (R1-01 to R1-04) fixed in the fix round; see the PR

## Commands to resume
```
git fetch origin m2/totp-screens-49-5 && git checkout m2/totp-screens-49-5
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- Enrol sketch: `TotpEnrolRoute(viewModel, onBack, onDone, onStartAgain)` collects `uiState`; plain `SideEffect {}` blocks (not keyed) call `onDone`/`onBack`/`onStartAgain` and then `doneShown()`/`closedShown()`/`expiredShown()`; `DisposableEffect` calls `viewModel.closed()`; renders nothing and calls `onBack` when `!offered`. Screen: step Warning is an `AlertDialog` (icon `ic_lock`, title, text, Cancel and Continue, error line inside) over a Scaffold titled Account; step Setup is a Scaffold titled Two-step verification with note, `QrCodeImage(state.uri, ...)`, "Key" and the monospace key, code field (`KeyboardType.NumberPassword`, field error `totp_code_wrong`), error line, "Turn on". Strings used: totp_warning_title/text, totp_cancel, totp_continue, totp_title, totp_setup_note, totp_qr_description, totp_key_label, totp_code_label, totp_code_wrong, totp_turn_on, totp_recent_login_required, totp_enrollment_refused, totp_failed (wording from wireframes 29 and 30; reuse `needs_connection` and `email_signin_too_many`).
- Compose tests: after a click whose effect comes from view-model state, call `compose.waitForIdle()` (the callbacks run a frame later); the Turn on button is below the fold, so `performScrollTo()` first; set `Dispatchers.setMain(UnconfinedTestDispatcher())`. `SideEffect` with more than three keys takes the vararg overload and did not re-run.
- Repo rules that bit: a local named `warning` trips the suppression guard; detekt wants a default on every composable `modifier` parameter, present-tense callback names (`onStartAgain`, not `onExpired`), no unused stub parameters; `UiNoRawValuesTest` allows raw dp and colours only in `Theme.kt` (add a token to `design/tokens.json` and `Sizes`); the pre-commit hook compiles tests, so a failing-test commit needs a compiling stub; spotless max line 120.
- Maven Central answers 429 now and then through the proxy: retry with growing pauses; Gradle caches what it got. The pre-push hook runs the full unit suite (about 10 minutes): run it as a background command.
- `scripts/verify.sh --fast` took 22m24s real, 12m23s user on a cold container.

## Waiting on the owner
- none
