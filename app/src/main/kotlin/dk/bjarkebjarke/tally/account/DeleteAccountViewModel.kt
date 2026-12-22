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
import dk.bjarkebjarke.tally.domain.account.RecentSignIn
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
 */
@HiltViewModel
class DeleteAccountViewModel
    @Inject
    constructor(
        private val deleteAccount: DeleteAccount,
        private val profiles: AccountProfiles,
    ) : ViewModel() {
        private val state = MutableStateFlow(DeleteAccountUiState())
        val uiState: StateFlow<DeleteAccountUiState> = state.asStateFlow()

        /** A code follows (a run said so), none accepted or expired since: secondFactorDone() acts only then. */
        @Volatile
        private var awaitingCode = false

        /** "Delete account" on Account: the check, then the dialog it names, or its error. */
        fun start() {
            if (!state.begin(DeleteAccountStep.None)) return
            viewModelScope.launch {
                val check = deleteAccount.check()
                state.update { it.checked(check) }
            }
        }

        /** The dialog was dismissed ("Cancel", "OK", back): nothing is run and the form is emptied; a run goes on. */
        fun cancel() {
            state.update { if (it.busy) it else DeleteAccountUiState() }
            if (!state.value.busy) awaitingCode = false
        }

        /** "Delete account" in the confirm: the password prompt, or the Google picker. */
        fun confirm() {
            if (state.value.busy || state.value.step != DeleteAccountStep.Confirm) return
            if (profiles.current().hasPassword) {
                state.update { it.copy(step = DeleteAccountStep.Password, error = null) }
            } else {
                run(RecentSignIn.Google)
            }
        }

        fun passwordChanged(password: String) =
            state.update { it.copy(password = password, passwordWrong = false, error = null) }

        /** "Delete account" at the password prompt. */
        fun submitPassword() {
            val current = state.value
            if (current.busy || current.step != DeleteAccountStep.Password) return
            run(RecentSignIn.Password(current.password))
        }

        /** Show or hide the password's text. */
        fun togglePasswordShown() = state.update { it.copy(passwordShown = !it.passwordShown) }

        /**
         * The code was accepted (AUTH-04.4, AUTH-09.3): the deletion runs from its first write on, with the marker, as
         * after a recent sign-in that needed no code. Its end is shown as any run's, on the prompt that is still there.
         */
        fun secondFactorDone() {
            val submitted = state.value
            if (!awaitingCode || submitted.busy || !state.begin(submitted.step)) return
            awaitingCode = false
            viewModelScope.launch {
                val run = deleteAccount.afterCode()
                state.update { it.finished(run, submitted) }
            }
        }

        /** Nothing waits for a code any more, also after a restart (AUTH-09.3): its message shows; nothing written. */
        fun secondFactorExpired() {
            if (state.value.busy) return
            awaitingCode = false
            state.update { it.failed(DeleteAccountError.SecondFactorExpired) }
        }

        /** The code step has been shown for [DeleteAccountUiState.secondFactorNeeded]; it is spent once. */
        fun secondFactorShown() = state.update { it.copy(secondFactorNeeded = false) }

        /** Whoever showed [DeleteAccountUiState.error] has said so: it is spent. */
        fun errorShown() = state.update { it.copy(error = null) }

        private fun run(signIn: RecentSignIn) {
            val submitted = state.value
            if (!state.begin(submitted.step)) return
            awaitingCode = false
            viewModelScope.launch {
                val run = deleteAccount(signIn)
                awaitingCode = run.result == DeleteAccountResult.SecondFactorNeeded
                state.update { it.finished(run, submitted) }
            }
        }
    }

/** Marks the state busy on [step], with no error shown; false when a check or a run is already going on. */
private fun MutableStateFlow<DeleteAccountUiState>.begin(step: DeleteAccountStep): Boolean {
    var started = false
    update {
        started = !it.busy
        if (it.busy) {
            it
        } else {
            it.copy(busy = true, step = step, passwordWrong = false, error = null)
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
    val ended = ended(run.result, submitted)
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

        // The password was right: the code step follows, and the prompt stays for the run that goes on after it.
        DeleteAccountResult.SecondFactorNeeded -> {
            copy(busy = false, secondFactorNeeded = true)
        }

        else -> {
            copy(busy = false, error = DeleteAccountError.Failed)
        }
    }

/** Which dialog shows: none, transfer first (wireframe 38), the confirm (wireframe 19) or the password prompt. */
enum class DeleteAccountStep { None, TransferFirst, Confirm, Password }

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
    /** The password was right and two-step verification is on: the code step follows (AUTH-04.4, wireframe 31). */
    val secondFactorNeeded: Boolean = false,
    /** An error has shown at the password prompt: its note stays away while the user tries again (#787). */
    val hasFailed: Boolean = false,
)
