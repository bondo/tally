package dk.bjarkebjarke.tally.start

import dk.bjarkebjarke.tally.account.DeleteAccountError
import dk.bjarkebjarke.tally.account.DeleteAccountStep
import dk.bjarkebjarke.tally.account.DeleteAccountUiState
import dk.bjarkebjarke.tally.account.failed
import dk.bjarkebjarke.tally.account.finished
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeleteAccountResult
import dk.bjarkebjarke.tally.domain.account.DeleteAccountRun
import dk.bjarkebjarke.tally.domain.account.RecentSignIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Where the start's finish of an unfinished account deletion (M1-32.8) is. */
sealed interface ResumeState {
    /** The resume has not answered yet: the gates wait. */
    data object Checking : ResumeState

    /** Nothing more to finish; [transferFirst] shows wireframe 38 first (the user is an owner with other members). */
    data class Done(
        val transferFirst: Boolean = false,
    ) : ResumeState

    /** The deletion needs the user (the recent sign-in) or a retry: the gates wait, [ui] is the dialog. */
    data class Blocked(
        val ui: DeleteAccountUiState,
    ) : ResumeState
}

/**
 * The start's finish of an account deletion the marker says is unfinished (M1-32.8, AUTH-04), before the start gates:
 * [DeleteAccount.resume] once per start. It asks for the recent sign-in when Firebase wants one (the password prompt,
 * or the confirm that opens the Google picker), offline or failed it shows the error with the message that the
 * deletion finishes at the next start and a retry. None of it can be cancelled: going on to the gates would let the
 * name gate (AUTH-12) make a new users doc that the next start deletes again. Transfer first goes on to the gates and
 * shows wireframe 38 ([ResumeState.Done.transferFirst]).
 */
class ResumeDeletion
    @Inject
    constructor(
        private val deleteAccount: DeleteAccount,
        private val profiles: AccountProfiles,
    ) {
        private val state = MutableStateFlow<ResumeState>(ResumeState.Checking)
        val current: StateFlow<ResumeState> = state.asStateFlow()
        private var scope: CoroutineScope? = null

        /** A code follows (a run said so), none accepted or expired since: secondFactorDone() acts only then. */
        @Volatile
        private var awaitingCode = false

        /** Runs the resume once, in [scope] (the start view model's). */
        fun begin(scope: CoroutineScope) {
            this.scope = scope
            scope.launch {
                awaitingCode =
                    state.applied(profiles, deleteAccount.resume(), DeleteAccountUiState(required = true))
            }
        }

        /** The error dialog's button: try again. Nothing else can be dismissed. */
        fun dismissed() {
            val ui = (state.value as? ResumeState.Blocked)?.ui ?: return
            if (ui.busy || ui.step != DeleteAccountStep.None || ui.error == null) return
            val blocked = ui.copy(busy = true)
            state.value = ResumeState.Blocked(blocked)
            scope?.launch { awaitingCode = state.applied(profiles, deleteAccount.resume(), blocked) }
        }

        /** "Delete account" at the confirm of a Google account: the picker. */
        fun confirm() {
            val ui = (state.value as? ResumeState.Blocked)?.ui ?: return
            if (!ui.busy && ui.step == DeleteAccountStep.Confirm) run(RecentSignIn.Google, ui)
        }

        fun passwordChanged(password: String) = state.change { it.copy(password = password, passwordWrong = false) }

        /** "Delete account" at the password prompt. */
        fun submitPassword() {
            val ui = (state.value as? ResumeState.Blocked)?.ui ?: return
            if (!ui.busy && ui.step == DeleteAccountStep.Password) run(RecentSignIn.Password(ui.password), ui)
        }

        fun togglePasswordShown() = state.change { it.copy(passwordShown = !it.passwordShown) }

        /** The code step has been shown for [DeleteAccountUiState.secondFactorNeeded]; it is spent once. */
        fun secondFactorShown() = state.change { it.copy(secondFactorNeeded = false) }

        /**
         * The code was accepted (AUTH-04.4, AUTH-09.3): the finish goes on as after a recent sign-in that needed no
         * code, with the marker. Only once per code step and not while a run goes on.
         */
        fun secondFactorDone() {
            val submitted = (state.value as? ResumeState.Blocked)?.ui ?: return
            if (!awaitingCode || submitted.busy) return
            awaitingCode = false
            state.value = ResumeState.Blocked(submitted.copy(busy = true, passwordWrong = false, error = null))
            scope?.launch { awaitingCode = state.applied(profiles, deleteAccount.afterCode(), submitted) }
        }

        /**
         * Nothing waits for a code any more (AUTH-09.3): its message shows and the prompt stays. It writes nothing,
         * so it needs no code step: after a restart the code screen can come back with none.
         */
        fun secondFactorExpired() {
            if ((state.value as? ResumeState.Blocked)?.ui?.busy != false) return
            awaitingCode = false
            state.change { it.failed(DeleteAccountError.SecondFactorExpired) }
        }

        /** Wireframe 38 was seen (OK or Go to household). */
        fun transferFirstSeen() {
            if (state.value == ResumeState.Done(transferFirst = true)) state.value = ResumeState.Done()
        }

        private fun run(
            signIn: RecentSignIn,
            submitted: DeleteAccountUiState,
        ) {
            awaitingCode = false
            state.value = ResumeState.Blocked(submitted.copy(busy = true, passwordWrong = false, error = null))
            scope?.launch { awaitingCode = state.applied(profiles, deleteAccount(signIn), submitted) }
        }
    }

private fun MutableStateFlow<ResumeState>.change(edit: (DeleteAccountUiState) -> DeleteAccountUiState) {
    val ui = (value as? ResumeState.Blocked)?.ui ?: return
    value = ResumeState.Blocked(edit(ui))
}

/** The state after [run] (null: no marker); [submitted] is the dialog it was asked from. True when a code follows. */
private fun MutableStateFlow<ResumeState>.applied(
    profiles: AccountProfiles,
    run: DeleteAccountRun?,
    submitted: DeleteAccountUiState,
): Boolean {
    val ui = (value as? ResumeState.Blocked)?.ui ?: submitted
    value =
        when {
            run == null || run.result == DeleteAccountResult.Deleted -> ResumeState.Done()
            run.result == DeleteAccountResult.TransferFirst -> ResumeState.Done(transferFirst = true)
            run.result == DeleteAccountResult.SignInAgain -> ResumeState.Blocked(signInAgain(profiles, submitted))
            else -> ResumeState.Blocked(ui.finished(run, submitted))
        }
    return run?.result == DeleteAccountResult.SecondFactorNeeded
}

/** Firebase wants a recent sign-in: the password prompt, or the confirm for the picker (a Google account). */
private fun signInAgain(
    profiles: AccountProfiles,
    submitted: DeleteAccountUiState,
): DeleteAccountUiState {
    val step = if (profiles.current().hasPassword) DeleteAccountStep.Password else DeleteAccountStep.Confirm
    return submitted.copy(busy = false, step = step, error = null, passwordWrong = false)
}
