# Handoff: M2-49.5.2 TOTP enrol screens (branch m2/totp-enrol-49-5-2)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M2-49.5.2 (docs/tasks.toml): enrol screens of wireframes 29 and 30, route, Account entry, the emulator test `ScreenCoverageTest` needs, strings en and da, goldens held until the PR carries `golden-update`. Inputs: docs/milestones/M2.md AUTH-09.x, `docs/product/wireframes/29-*` and `30-*`, `TotpEnrolViewModel` (merged, #1126).

## Done
- M2-49.5.1 (#1150, merged): `QrMatrix`, `QrCodeImage(text, description, modifier)` (`Sizes.qrCode`, `QrColors`), ZXing core. Nothing hosts it yet.
- This branch holds only this handoff file (the previous one, `m2-totp-screens-49-5.md`, is removed here: its content is carried below). No code written for .2; an earlier local sketch was lost.

## Next (in order)
1. Test first (a compiling stub for the screen, since the pre-commit hook compiles tests and detekt rejects unused stub parameters): `TotpEnrolRouteTest`, integration level, trace tag `M2-49.5.2 AUTH-09.1 AUTH-09.2 AUTH-09.5`, real `TotpEnrolViewModel` over `FakeTotpMultiFactor` (core/testing): warning asks nothing until Continue; Cancel goes back and asks nothing; setup shows QR node and key "JBSW Y3DP EHPK 3PXP"; a correct code calls `onDone` once and the factor is on; a wrong code and a 5-digit code show the field error; a refused enrollment shows its line on the warning; NotSignedIn calls `onStartAgain`; a Google account renders nothing and calls `onBack`.
2. `TotpEnrolRoute(viewModel, onBack, onDone, onStartAgain)` and `TotpEnrolScreen(state, onBack, edits)`; strings en and da; navigation route (see how `ChangePassword` is hosted in `AccountScreens.kt` and TallyApp's navigation); the Account entry that turns it on (password accounts only, AUTH-09.5; `AccountViewModel` and `AccountScreen` show where the Change password row lives); `ScreenCoverage` entry in `app/src/androidTest/kotlin/dk/bjarkebjarke/tally/ScreenCoverage.kt` with an androidTest that opens the screen (cannot be run here: no emulator; read `AccountFlowTest` and `AccountSteps` for the pattern).
3. Screenshot test like `ChangePasswordScreenScreenshotTest` (`captureGolden`); goldens in one local commit, say how to re-record them (`recordRoborazziDebug` task) and report status partial naming the held goldens.
4. If above 500 counted lines (`python3 -I scripts/pr_size.py`), hold back only the Account entry and its navigation test, keep the ScreenCoverage entry and a direct androidTest (setContent) for the screen; add the held-back part as a new tasks.toml row.
5. Set M2-49.5.2 status = "done" in tasks.toml in the PR that finishes it; open a draft PR at the first green push; `scripts/verify.sh --fast`; WORKER-RESULT on the PR.

## Design sketch (wireframes 29 and 30)
- Route: collect `uiState`; plain `SideEffect {}` blocks (not keyed) call `onDone`, `onBack` (also when `!offered`) and `onStartAgain` and then `doneShown()`, `closedShown()`, `expiredShown()`; `DisposableEffect(viewModel) { onDispose { viewModel.closed() } }`; draw nothing when `!offered`.
- Screen: step Warning is an `AlertDialog` (icon `ic_lock`, title, text, Cancel and Continue, error line inside, buttons disabled while `busy`) over a Scaffold titled Account (`account_title`); step Setup is a Scaffold titled Two-step verification with the note, `QrCodeImage(state.uri, ...)`, "Key" label and monospace key, code field (`KeyboardType.NumberPassword`, field error `totp_code_wrong`, `semantics { error(...) }`), the error line (`TotpEnrolError`: TooManyAttempts -> `email_signin_too_many`, NeedsConnection -> `needs_connection`, RecentLoginRequired, EnrollmentRefused, Failed) and "Turn on".
- Strings (keys; wording from the wireframes): totp_warning_title "Turn on two-step verification?" / "Slå totrinsbekræftelse til?", totp_warning_text (wireframe 29, no administrator named, OQ-28), totp_cancel, totp_continue, totp_title "Two-step verification" / "Totrinsbekræftelse", totp_setup_note, totp_qr_description, totp_key_label "Key" / "Nøgle", totp_code_label "Code" / "Kode", totp_code_wrong, totp_turn_on "Turn on" / "Slå til", totp_recent_login_required, totp_enrollment_refused, totp_failed.

## Decisions made
- A missing recent sign-in shows its error line only; answering it with the sign-in step is M2-49.5.3.

## Open findings
- none

## Commands to resume
```
git fetch origin m2/totp-enrol-49-5-2 && git checkout m2/totp-enrol-49-5-2
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- Compose tests: after a click whose effect comes from view-model state call `compose.waitForIdle()` (callbacks run a frame later); `performScrollTo()` before clicking Turn on (below the fold on the default Robolectric screen; not on dialog buttons); `Dispatchers.setMain(UnconfinedTestDispatcher())`. `SideEffect` with more than three keys takes the vararg overload and did not re-run.
- Repo rules that bit: a local named `warning` trips the suppression guard; detekt wants a default on every composable `modifier`, present-tense callback names (`onStartAgain`, not `onExpired`), no unused stub parameters; `UiNoRawValuesTest` allows raw dp and colours only in `Theme.kt` (add a token to `design/tokens.json` and `Sizes`); spotless max line 120; `ScreenCoverageTest` counts every `*Screen`/`*Dialog`/`*Sheet` root.
- Maven Central answers 429 now and then through the proxy: retry with growing pauses. The pre-push hook runs the full unit suite (10 to 15 minutes): run `git push` as a background command. `scripts/verify.sh --fast` took 22 to 31 minutes real.

## Waiting on the owner
- none
