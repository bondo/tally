package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeleteAccountCheck
import dk.bjarkebjarke.tally.domain.account.DeleteAccountResult
import dk.bjarkebjarke.tally.domain.account.DeleteAccountRun
import dk.bjarkebjarke.tally.domain.session.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The Delete account dialogs' state (AUTH-04). [start] runs [DeleteAccount.check]: transfer first (wireframe 38) or the
 * confirm (wireframe 19). [confirm] asks for the recent sign-in by the account's method ([AccountProfile.hasPassword]):
 * the password prompt, or the Google picker at once; [submitPassword] and the picker run [DeleteAccount], one run at a
 * time. A wrong password marks its field, transfer first shows wireframe 38 and Deleted empties the form (Firebase has
 * signed out and the root shows sign-in). Each other result has its own error on the step it happened on (a closed
 * picker has none), with [DeleteAccountUiState.finishesAtNextStart] when the deletion marker is kept; a run that ended
 * can be started again. [togglePasswordShown] shows or hides the password. The password is never kept in a saved state.
 * A deletion that takes days shows wireframe 52 (AUTH-04.5).
 */
@HiltViewModel
class DeleteAccountViewModel
    @Inject
    constructor(
        private val deleteAccount: DeleteAccount,
        profiles: AccountProfiles,
        session: SessionState,
    ) : ViewModel() {
        private val state = MutableStateFlow(DeleteAccountUiState())
        val uiState: StateFlow<DeleteAccountUiState> = state.asStateFlow()

        /** How often nobody was signed in: an answer asked for before the last time is dropped. */
        private var signOuts = 0

        /** How often Account was left: a check asked for before the last time opens no dialog (ADR 0005). */
        private var closes = 0

        private val steps =
            DeleteAccountSteps(
                deleteAccount,
                profiles,
                object : DeleteAccountDialogHost {
                    override val dialog get() = state.value

                    override val signOuts get() = this@DeleteAccountViewModel.signOuts

                    override fun edit(change: (DeleteAccountUiState) -> DeleteAccountUiState) = state.update(change)

                    override fun ended(
                        run: DeleteAccountRun?,
                        submitted: DeleteAccountUiState,
                    ) {
                        // Null is the start's resume with nothing to finish, which Account never asks for.
                        val answer = checkNotNull(run)
                        state.update { it.finished(answer, submitted) }
                    }
                },
            ) { viewModelScope }

        init {
            // Nobody signed in, by the session: the dialog and the typed password go. A run goes on.
            viewModelScope.launch { session.signedIn().collect { if (!it) drop() } }
        }

        private fun drop() {
            signOuts++
            steps.forgetCode()
            state.value = DeleteAccountUiState()
        }

        /** "Delete account" on Account: the check, then the dialog it names, or its error. */
        fun start() {
            if (!state.begin()) return
            val asked = signOuts
            val visit = closes
            viewModelScope.launch {
                val check = deleteAccount.check()
                if (asked == signOuts && visit == closes) state.update { it.checked(check) }
            }
        }

        /**
         * Account was left, not by a configuration change (#863): a check, still running or answered, is forgotten.
         * The password prompt, a code step, a run that goes on and the dialog of a deletion that takes days stay.
         */
        fun closed() {
            val ui = state.value
            val running = ui.busy && ui.step == DeleteAccountStep.Confirm
            if (ui.step in STAY || steps.awaitingCode || running) return
            closes++
            state.value = DeleteAccountUiState()
        }

        /** The dialog was dismissed ("Cancel", "OK", back): nothing is run and the form is emptied; a run goes on. */
        fun cancel() {
            state.update { if (it.busy) it else DeleteAccountUiState() }
            if (!state.value.busy) steps.forgetCode()
        }

        /** "Delete account" in the confirm: the password prompt, or the Google picker. */
        fun confirm() = steps.confirm()

        fun passwordChanged(password: String) = steps.passwordChanged(password)

        /** "Delete account" at the password prompt. */
        fun submitPassword() = steps.submitPassword()

        /** Show or hide the password's text. */
        fun togglePasswordShown() = steps.togglePasswordShown()

        /**
         * The code was accepted (AUTH-04.4, AUTH-09.3): the deletion runs from its first write on, with the marker, as
         * after a recent sign-in that needed no code. Its end is shown as any run's, on the prompt that is still there.
         */
        fun secondFactorDone() = steps.secondFactorDone()

        /** Nothing waits for a code any more, also after a restart (AUTH-09.3): its message shows; nothing written. */
        fun secondFactorExpired() = steps.secondFactorExpired()

        /** The code step has been shown for [DeleteAccountUiState.secondFactorNeeded]; it is spent once. */
        fun secondFactorShown() = steps.secondFactorShown()
    }

/** The dialogs that leaving Account does not close. */
private val STAY = setOf(DeleteAccountStep.Password, DeleteAccountStep.NextDay)

/** Marks a check as going on, with no error shown; false when a check or a run is already going on. */
private fun MutableStateFlow<DeleteAccountUiState>.begin(): Boolean {
    var started = false
    update {
        started = !it.busy
        if (it.busy) {
            it
        } else {
            it.copy(busy = true, step = DeleteAccountStep.None, passwordWrong = false, error = null)
        }
    }
    return started
}

private fun DeleteAccountUiState.checked(check: DeleteAccountCheck): DeleteAccountUiState =
    when (check) {
        DeleteAccountCheck.Confirm -> DeleteAccountUiState(step = DeleteAccountStep.Confirm)
        DeleteAccountCheck.TransferFirst -> DeleteAccountUiState(step = DeleteAccountStep.TransferFirst)
        DeleteAccountCheck.NeedsConnection -> DeleteAccountUiState(error = DeleteAccountError.NeedsConnection)
        DeleteAccountCheck.Failed -> DeleteAccountUiState(error = DeleteAccountError.Failed)
    }

/** The state after [run] of a run that [submitted] (also the start's finish of a deletion, M1-32.8). */
internal fun DeleteAccountUiState.finished(
    run: DeleteAccountRun,
    submitted: DeleteAccountUiState,
): DeleteAccountUiState {
    val ended = ended(run.result, submitted).copy(deleting = false)
    val error = ended.error
    return if (error != null) ended.failed(error).copy(finishesAtNextStart = run.resumes) else ended
}

/** Shows [error]; at the password prompt that is also remembered ([DeleteAccountUiState.hasFailed]). */
internal fun DeleteAccountUiState.failed(error: DeleteAccountError): DeleteAccountUiState =
    copy(error = error, hasFailed = hasFailed || step == DeleteAccountStep.Password)

private fun DeleteAccountUiState.ended(
    result: DeleteAccountResult,
    submitted: DeleteAccountUiState,
): DeleteAccountUiState =
    when (result) {
        DeleteAccountResult.Deleted -> {
            DeleteAccountUiState()
        }

        DeleteAccountResult.TransferFirst -> {
            DeleteAccountUiState(step = DeleteAccountStep.TransferFirst)
        }

        // Nothing failed: the start on a later day goes on (AUTH-04.5).
        DeleteAccountResult.NextDay -> {
            DeleteAccountUiState(step = DeleteAccountStep.NextDay, required = required)
        }

        DeleteAccountResult.WrongPassword -> {
            copy(busy = false, passwordWrong = password == submitted.password)
        }

        // A closed picker has no message; the dialog stays for a run again.
        DeleteAccountResult.Cancelled -> {
            copy(busy = false)
        }

        DeleteAccountResult.WrongAccount -> {
            copy(busy = false, error = DeleteAccountError.WrongAccount)
        }

        DeleteAccountResult.SignInAgain -> {
            copy(busy = false, error = DeleteAccountError.SignInAgain)
        }

        DeleteAccountResult.TooManyAttempts -> {
            copy(busy = false, error = DeleteAccountError.TooManyAttempts)
        }

        DeleteAccountResult.NeedsConnection -> {
            copy(busy = false, error = DeleteAccountError.NeedsConnection)
        }

        // The sign-in was right: the code step follows, and the dialog stays for the run that goes on after it.
        DeleteAccountResult.SecondFactorNeeded -> {
            copy(busy = false, secondFactorNeeded = true)
        }

        else -> {
            copy(busy = false, error = DeleteAccountError.Failed)
        }
    }

/**
 * Which dialog shows: none, transfer first (wireframe 38), the confirm (wireframe 19), the password prompt, or that the
 * deletion goes on at the next start, on a later day (wireframe 52).
 */
enum class DeleteAccountStep { None, TransferFirst, Confirm, Password, NextDay }

/** What a check or a run that ended without its end shows; a wrong password is [DeleteAccountUiState.passwordWrong]. */
enum class DeleteAccountError {
    NeedsConnection,
    Failed,
    WrongAccount,
    SignInAgain,
    TooManyAttempts,
    SecondFactorExpired,
}

data class DeleteAccountUiState(
    val step: DeleteAccountStep = DeleteAccountStep.None,
    /** The check or the deletion runs: every button waits. */
    val busy: Boolean = false,
    /** The sign-in has passed, so the run is deleting (M2-316). */
    val deleting: Boolean = false,
    val password: String = "",
    /** The password was refused (or is empty): its field error. */
    val passwordWrong: Boolean = false,
    val error: DeleteAccountError? = null,
    /** The failure message adds that the deletion finishes at the next start (the deletion marker is kept). */
    val finishesAtNextStart: Boolean = false,
    /** The password field shows its text (wireframe 32's show/hide). */
    val passwordShown: Boolean = false,
    /** The start's finish of a deletion (M1-32.8): the dialog cannot be cancelled, its button tries again. */
    val required: Boolean = false,
    /** The sign-in was right and two-step verification is on: the code step follows (AUTH-04.4, wireframe 31). */
    val secondFactorNeeded: Boolean = false,
    /** An error has shown at the password prompt: its note stays away while the user tries again (#787). */
    val hasFailed: Boolean = false,
)
