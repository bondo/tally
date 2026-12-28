# ADR 0005: View models live as long as the activity

Status: accepted (M2-180, issue #863). Line numbers are those of `main` at `825d89f`.

## Context
`app/src/main/kotlin/dk/bjarkebjarke/tally/MainActivity.kt:80-104` creates all 25 view models with `by viewModels()`, so
each lives as long as the activity, not as long as a screen's back-stack entry. The checklist (section 1) says
"ViewModel at screen level only", and no record gave a reason for the deviation (review finding R8-02). A view model that
outlives its screen can show old state when the screen opens again, also to the next account after a sign-out.
M1-218 (old household listeners after a join) was such a defect.

## Decision
The view models stay with the activity. A view model whose state must not outlive its screen resets itself: when the
screen opens (`opened()`, `open(...)`), when it closes (`close()`, `cancel()`, `closed()`), or when the session changes.
A configuration change is not a close (`app/src/main/kotlin/dk/bjarkebjarke/tally/openlist/OpenListRoute.kt:47-56`).
A call that answers after the user has left its screen must not open a dialog or the share sheet at the next opening.
The result of something the user asked for may still be told then (a changed password, a finished export).

## Why
* Several hold state that several screens read or that must outlive a screen:
  * `AccountViewModel` is told of changes made on the screens above Account: a password change, also one answered
    after Back (`app/src/main/kotlin/dk/bjarkebjarke/tally/account/AccountScreens.kt:22-25`, `:169`), and two-step verification turned on or off (`:64`, `:150`).
  * `SecondFactorViewModel` serves the code step of sign-in, Change password, Delete account and the start's finish of a
    deletion (`app/src/main/kotlin/dk/bjarkebjarke/tally/MainActivity.kt:107-119`, `:260-269`, `app/src/main/kotlin/dk/bjarkebjarke/tally/account/AccountScreens.kt:38-41`).
  * The root reads `OpenListViewModel.notice`, so "list gone" shows after the list has closed (`app/src/main/kotlin/dk/bjarkebjarke/tally/MainActivity.kt:186`,
    `:194`), and reads the name, banner and lists (`:185`, `:187`, `:191`).
* 14 of the 25 can show old state (below), and each needs a small reset. Moving all of them is a much larger change.

## What screen scope would cost
* Two new dependencies (the lifecycle view model decorator for Navigation 3 and Hilt's Compose view model function;
  neither is in `gradle/libs.versions.toml`), with regenerated verification metadata (checklist section 11).
* Rewiring `MainActivity` and the slots of `TallyApp`: each view model is created inside its entry, and every model
  shared as above needs a named owner or moves its shared state into an injected holder.
* The sign-in screens are not `NavDisplay` entries yet (M2-163.5), and dialogs have no entry of their own.
* Popping an entry cancels its `viewModelScope`. A write still running (rename, share, a password change) would need the
  application scope, as `app/src/main/kotlin/dk/bjarkebjarke/tally/openlist/DeleteListViewModel.kt:28` already uses, and its answer a place to be shown.
* A test per screen that leaving and entering again gives a fresh state. This is several PRs.

## Consequences
* A new view model states in its PR how its state is reset, or why it need not be.
* A listener started in a view model can live as long as the activity, which keeps the server connection open. A view
  model that listens ties it to its state being collected, and 5 seconds after, as `HouseholdViewModel` and
  `YourNameViewModel` do with `app/src/main/kotlin/dk/bjarkebjarke/tally/ShownState.kt` (M2-343). A reset that must
  happen at a sign-out while its screen is closed then follows `SessionState` (the household), not a stopped listener.
  The name needs none: the root collects it, so it listens again before anyone can sign in.
* Revisit if a second defect like M1-218 comes from a missing reset, or when the sign-in screens become entries.

## The 25 view models
"Yes": it needs a reset and has one. "No": it needs none. "Missing": it can show old state; the row in
`docs/tasks.toml` fixes it. Read from the code, not reproduced on a device.

| View model | Reset needed on opening again | Evidence | Row |
|---|---|---|---|
| `StartViewModel` | Yes: the root is never left, and the start's deletion prompt and its typed password go when nobody is signed in | `app/src/main/kotlin/dk/bjarkebjarke/tally/start/ResumeDeletion.kt` | |
| `SignInViewModel` | Yes: `opened()` drops the no-connection line (M2-218.1.2); the line for a code step that ended stays until the email screen is chosen or Google is tried again (M2-314); the line for a session that ended stays on purpose until someone signs in (M2-374); a snackbar message and the code flag are spent when shown, `busy` ends with the answer, except after a sign-in that worked: then `screenLeft()` ends it, or the session ending (M2-367) | `app/src/main/kotlin/dk/bjarkebjarke/tally/signin/SignInViewModel.kt`, `app/src/main/kotlin/dk/bjarkebjarke/tally/signin/SignInScreen.kt` | |
| `EmailSignInViewModel` | Yes: `opened()` drops the password and the old error, except while a try runs; after a sign-in that worked `screenLeft()` empties the form, when sign-in is left or the session ends (M2-367) | `opened()` at `app/src/main/kotlin/dk/bjarkebjarke/tally/signin/EmailSignInViewModel.kt:75`; `screenLeft()` at `:65`, also run when the session ends (`:55`) | M2-180.2 |
| `SecondFactorViewModel` | Yes: `reset()` at the start of every code step | `app/src/main/kotlin/dk/bjarkebjarke/tally/secondfactor/SecondFactorViewModel.kt:52`; `app/src/main/kotlin/dk/bjarkebjarke/tally/MainActivity.kt:111`, `:261`; `app/src/main/kotlin/dk/bjarkebjarke/tally/account/AccountScreens.kt:163` | |
| `CreateAccountViewModel` | Yes: `opened()` drops all but the email, except while a sign-up runs; `screenLeft()` empties the form when sign-in is left, the session ends (M2-367) or "check your email" is over | `opened()` at `app/src/main/kotlin/dk/bjarkebjarke/tally/signin/CreateAccountViewModel.kt:72`; `screenLeft()` at `:125`, also run when the session ends (`:60`) | M2-180.2 |
| `ResetPasswordViewModel` | Yes: `opened()` drops an old error; the typed email and a sent link's message are kept on purpose. When sign-in is left the form also goes with `screenLeft()`, or the session ending (M2-367.1) | `opened()` at `app/src/main/kotlin/dk/bjarkebjarke/tally/signin/ResetPasswordViewModel.kt:70`; `screenLeft()` at `:65`, also run when the session begins or ends (`:55`) | M2-180.2 |
| `VerifyEmailViewModel` | Yes: `opened()` | `app/src/main/kotlin/dk/bjarkebjarke/tally/signin/VerifyEmailViewModel.kt:38`, `app/src/main/kotlin/dk/bjarkebjarke/tally/signin/VerifyEmailScreen.kt:63` | |
| `NameStepViewModel` | Yes: `opened()` starts another account afresh; the same account keeps its typed name on purpose | `app/src/main/kotlin/dk/bjarkebjarke/tally/start/NameStepViewModel.kt:45-56`, `app/src/main/kotlin/dk/bjarkebjarke/tally/start/NameStepScreen.kt:62` | |
| `HouseholdViewModel` | Missing: the old error message, name error, invite limit and "invites failed" stay, and invites are not read again on opening. An invite that answers after Back opens the share sheet at the next opening (`app/src/main/kotlin/dk/bjarkebjarke/tally/household/HouseholdScreen.kt:101`) | `app/src/main/kotlin/dk/bjarkebjarke/tally/household/HouseholdViewModel.kt:103-118` rebuilds the state only on a membership change; `:199-222` stores the share code | M2-180.1 |
| `JoinViewModel` | Yes: `close()` on every way out and when nobody is signed in; the pending invite stays | `app/src/main/kotlin/dk/bjarkebjarke/tally/join/JoinViewModel.kt`, `app/src/main/kotlin/dk/bjarkebjarke/tally/join/JoinActions.kt` | |
| `AccountViewModel` | Yes: `cancelSignOut()` when Account is left, not on a configuration change, drops the sign-out question, also one still to come; it goes when nobody is signed in (other messages are spent when shown) | `app/src/main/kotlin/dk/bjarkebjarke/tally/account/AccountViewModel.kt`, `app/src/main/kotlin/dk/bjarkebjarke/tally/account/AccountScreens.kt` |  |
| `YourNameViewModel` | Yes: `cancel()` closes the dialog, and it goes when nobody is signed in | `app/src/main/kotlin/dk/bjarkebjarke/tally/account/YourNameViewModel.kt:40-43`, `:82-85` | |
| `ChangePasswordViewModel` | Yes: `closed()` whenever Account is on top, unless a change runs | `app/src/main/kotlin/dk/bjarkebjarke/tally/account/ChangePasswordViewModel.kt:59-62`, `app/src/main/kotlin/dk/bjarkebjarke/tally/account/AccountScreens.kt:55` | |
| `TotpEnrolViewModel` | Yes: `opened()` and `closed()` reset the form, and all of it goes when nobody is signed in. A turn-on that answers after Back is told by Account | `app/src/main/kotlin/dk/bjarkebjarke/tally/totp/TotpEnrolViewModel.kt`, `app/src/main/kotlin/dk/bjarkebjarke/tally/account/AccountScreens.kt` |  |
| `TotpTurnOffViewModel` | Yes: `opened()`; the old on or off value shows until the new one is read, which is accepted | `app/src/main/kotlin/dk/bjarkebjarke/tally/totp/TotpTurnOffViewModel.kt:34-42`; `app/src/main/kotlin/dk/bjarkebjarke/tally/account/AccountScreens.kt:59`, `:87`, `:151` | |
| `DeleteAccountViewModel` | Yes: every way out of an open dialog calls `cancel()`; the dialog and typed password go when nobody is signed in; `closed()` when Account is left forgets a check, also one still to come | `app/src/main/kotlin/dk/bjarkebjarke/tally/account/DeleteAccountViewModel.kt`, `app/src/main/kotlin/dk/bjarkebjarke/tally/account/DeleteAccountActions.kt`, `app/src/main/kotlin/dk/bjarkebjarke/tally/account/AccountScreens.kt` |  |
| `ExportViewModel` | Missing: after Sign out during an export, its file or message waits for the next account, and a waiting file opens the file picker. After a plain Back the same account gets its picker at the next visit, which is kept | `app/src/main/kotlin/dk/bjarkebjarke/tally/account/ExportViewModel.kt:55-75`, `app/src/main/kotlin/dk/bjarkebjarke/tally/account/AccountScreen.kt:103-117` | M2-180.3 |
| `ListsViewModel` | No: it follows the signed-in user; the sort and type choices are device settings | `app/src/main/kotlin/dk/bjarkebjarke/tally/home/ListsViewModel.kt`, `app/src/main/kotlin/dk/bjarkebjarke/tally/list/ListModule.kt` | |
| `CreateListViewModel` | Yes: `cancel()` and a create close the dialog; the draft, its saved copy and the created id go when nobody is signed in | `app/src/main/kotlin/dk/bjarkebjarke/tally/home/CreateListViewModel.kt` | |
| `OpenListViewModel` | Yes: `open(id)` and `close()` | `app/src/main/kotlin/dk/bjarkebjarke/tally/openlist/OpenListViewModel.kt:231-244`, `app/src/main/kotlin/dk/bjarkebjarke/tally/openlist/OpenListRoute.kt:48-56` | |
| `OfflineBannerViewModel` | No: it only mirrors the banner updates | `app/src/main/kotlin/dk/bjarkebjarke/tally/connectivity/OfflineBannerViewModel.kt:23-26` | |
| `ItemSheetViewModel` | Yes: `openAdd`, `openEdit` and `close()` | `app/src/main/kotlin/dk/bjarkebjarke/tally/itemsheet/ItemSheetViewModel.kt:80-105`, `:170`; `app/src/main/kotlin/dk/bjarkebjarke/tally/openlist/OpenListRoute.kt:53` | |
| `RenameListViewModel` | Yes: `closed()` when its list's route leaves, a forced sign-out included, not on a configuration change | `app/src/main/kotlin/dk/bjarkebjarke/tally/openlist/ClosedWithList.kt` | |
| `DeleteListViewModel` | Yes: `closed()` when its list's route leaves, a forced sign-out included, not on a configuration change | `app/src/main/kotlin/dk/bjarkebjarke/tally/openlist/ClosedWithList.kt` | |
| `ShareListViewModel` | Yes: `closed()` when its list's route leaves, not on a configuration change, and all of it goes when nobody is signed in | `app/src/main/kotlin/dk/bjarkebjarke/tally/openlist/ShareListViewModel.kt`, `app/src/main/kotlin/dk/bjarkebjarke/tally/openlist/ClosedWithList.kt` | |

A forced sign-out is one that Firebase does by itself
(`core/domain/src/main/kotlin/dk/bjarkebjarke/tally/domain/session/SignedOutCleanup.kt:12-16`): the screen goes away
without its Back or Cancel. The view models of the create-list, share, join, Delete account and sign-out dialogs
(M2-180.5) and the start's deletion prompt (M2-180.7) watch the session for it, as the export and rename view models
do; `YourNameViewModel` drops its dialog when the saved name goes. A route that closes in `onDispose` (the open list with its item sheet and its rename,
delete and share dialogs, two-step enrolment) still resets (`app/src/main/kotlin/dk/bjarkebjarke/tally/openlist/OpenListRoute.kt:48-56`, `app/src/main/kotlin/dk/bjarkebjarke/tally/totp/TotpEnrolScreen.kt:90`).

## Open pull request that changes this
#1262 (M2-141) empties `EmailSignInViewModel` and `ResetPasswordViewModel` at a sign-in (a sent reset link is kept until
then, on purpose) and cancels the rename draft at a sign-out. The table describes `main` without it.
