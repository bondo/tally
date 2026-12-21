# Handoff: M2-49.5.6 (branch m2/totp-code-hosts-49-5-6)

Delete this file in the PR's final commit.

## Goal
Host the code screen (`SecondFactorRoute`, merged in #1163) in change password, Delete account and the start's finish of a deletion (docs/tasks.toml M2-49.5.6). Set the row to done in the finishing PR.

## Done (uncommitted in the first container; patch lost if reclaimed: redo from this file)
- Failing-first tests, written against a stub `SecondFactorHost`:
  - `secondfactor/SecondFactorHostTest`: no code needed shows content; needed shows the code screen and spends the flag once; back returns; done/expired call the host once; wrong code stays.
  - `account/AccountSecondFactorHostsTest`: change password and Delete account, each: code screen replaces the screen, accepted code finishes, back returns, expired shows its message.
  - `start/StartResumeRoutingTest`: 4 new cases (code screen instead of prompt, accepted finishes, expired message, back); `atTheCodeStep()` now waits for the code screen (the host spends the flag, not the test).
- Plumbing: `AccountScreens` gets a last ctor param `SecondFactorViewModel` (MainActivity passes `secondFactorModel`, AccountScreensTest updated); `typealias SecondFactorSlot = @Composable (needed: Boolean, content: @Composable () -> Unit) -> Unit`; `TallyApp` (both overloads) and `TallyAppNoOps` (both) get `finishSecondFactor: SecondFactorSlot = { _, content -> content() }`; `idleDeleteAccountViewModel(..., reauthAnswer)`.

## Next (in order)
1. Implement `SecondFactorHost(viewModel, needed, onShown, onDone, onExpired, content)`: `codeStep` rememberSaveable; `SideEffect(needed) { if (needed) { codeStep = true; onShown() } }`; if codeStep show `SecondFactorRoute(viewModel, onBack = { codeStep = false }, onDone = { codeStep = false; onDone() }, onStartAgain = { codeStep = false; onExpired() })` else `content()`.
2. `AccountScreens.ChangePassword`: wrap `ChangePasswordRoute` in the host (needed = form.secondFactorNeeded, shown/done/expired = changePassword's).
3. `AccountScreens.Account`: wrap `AccountRoute` the same with deleteAccount's flag and functions.
4. `TallyApp`: `if (FinishDeletion) finishSecondFactor(state.ui.secondFactorNeeded) { DeleteAccountDialogs(...) }`; MainActivity passes a slot calling `SecondFactorHost(secondFactorModel, needed, start::secondFactorShown, start::secondFactorDone, start::secondFactorExpired, content)`.
5. `SecondFactorScreenScreenshotTest` (wireframe 31: empty, field error, error line; pairwise set); record goldens LAST per the task message (open the draft PR first; never add labels; if the push guard refuses, post WORKER-RESULT blocked).
6. `scripts/verify.sh --fast` (UI task; record run times in the PR body), docs/tasks.toml status = "done", delete this file, post WORKER-RESULT on the PR.

## Facts that save time
- Container had Maven Central 429 for Gradle: the pre-commit hook (spotless/detekt) could not run, so nothing Kotlin was committed.
- Commands: `git fetch origin m2/totp-code-hosts-49-5-6 && git checkout ...; scripts/install-hooks.sh; scripts/verify.sh --fast`.

## Waiting on the owner
- none
