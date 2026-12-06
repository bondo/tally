package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeleteAccountCheck
import dk.bjarkebjarke.tally.domain.account.DeleteAccountResult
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
 * time, and each result ends on the step it happened on: a wrong password marks its field, the other answers leave an
 * [DeleteAccountUiState.error] on the dialog (or, from [start], with none), and a closed picker leaves none. A run
 * that ended in anything but Deleted can be started again; it goes on from where it stopped. Once the account is
 * deleted the form is emptied: Firebase has signed out and the root shows sign-in (AUTH-04). A phone with no Google
 * account is [DeleteAccountError.Failed], with no message of its own (M1-32.1 R0-04): the account signed in with
 * Google on this phone. The password is never kept in a saved state.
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

        /** "Delete account" on Account: the check, then the dialog it names, or its error. */
        fun start() {
            if (!begin(DeleteAccountStep.None)) return
            viewModelScope.launch {
                val check = deleteAccount.check()
                state.update { it.checked(check) }
            }
        }

        /** The dialog was dismissed ("Cancel", "OK", back): nothing is run and the form is emptied; a run goes on. */
        fun cancel() = state.update { if (it.busy) it else DeleteAccountUiState() }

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

        fun togglePasswordVisible() = state.update { it.copy(passwordVisible = !it.passwordVisible) }

        /** "Delete account" at the password prompt. */
        fun submitPassword() {
            val current = state.value
            if (current.busy || current.step != DeleteAccountStep.Password) return
            run(RecentSignIn.Password(current.password))
        }

        /** Whoever showed [DeleteAccountUiState.error] has said so: it is spent. */
        fun errorShown() = state.update { it.copy(error = null) }

        private fun run(signIn: RecentSignIn) {
            val submitted = state.value
            if (!begin(submitted.step)) return
            viewModelScope.launch {
                val result = deleteAccount(signIn).result
                state.update { it.finished(result, submitted) }
            }
        }

        /** Marks the state busy on [step], with no error shown; false when a check or a run is already going on. */
        private fun begin(step: DeleteAccountStep): Boolean {
            var started = false
            state.update {
                started = !it.busy
                if (it.busy) {
                    it
                } else {
                    it.copy(busy = true, step = step, passwordWrong = false, error = null)
                }
            }
            return started
        }
    }

private fun DeleteAccountUiState.checked(check: DeleteAccountCheck): DeleteAccountUiState =
    when (check) {
        DeleteAccountCheck.Confirm -> DeleteAccountUiState(step = DeleteAccountStep.Confirm)
        DeleteAccountCheck.TransferFirst -> DeleteAccountUiState(step = DeleteAccountStep.TransferFirst)
        DeleteAccountCheck.NeedsConnection -> DeleteAccountUiState(error = DeleteAccountError.NeedsConnection)
        DeleteAccountCheck.Failed -> DeleteAccountUiState(error = DeleteAccountError.Failed)
    }

private fun DeleteAccountUiState.finished(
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

        else -> {
            copy(
                busy = false,
                passwordWrong = result == DeleteAccountResult.WrongPassword && password == submitted.password,
                error = result.error(),
            )
        }
    }

/** The error a result leaves on the dialog; a wrong password, a closed picker and the two ends are none. */
private fun DeleteAccountResult.error(): DeleteAccountError? =
    when (this) {
        DeleteAccountResult.Deleted,
        DeleteAccountResult.TransferFirst,
        DeleteAccountResult.WrongPassword,
        DeleteAccountResult.Cancelled,
        -> null

        DeleteAccountResult.WrongAccount -> DeleteAccountError.WrongAccount

        DeleteAccountResult.SignInAgain -> DeleteAccountError.SignInAgain

        DeleteAccountResult.TooManyAttempts -> DeleteAccountError.TooManyAttempts

        DeleteAccountResult.NeedsConnection -> DeleteAccountError.NeedsConnection

        DeleteAccountResult.Failed -> DeleteAccountError.Failed
    }

/** Which dialog shows: none, transfer first (wireframe 38), the confirm (wireframe 19) or the password prompt. */
enum class DeleteAccountStep { None, TransferFirst, Confirm, Password }

/** What a run that ended without its end shows; a wrong password is [DeleteAccountUiState.passwordWrong]. */
enum class DeleteAccountError { WrongAccount, SignInAgain, TooManyAttempts, NeedsConnection, Failed }

data class DeleteAccountUiState(
    val step: DeleteAccountStep = DeleteAccountStep.None,
    /** The check or the deletion runs: every button waits. */
    val busy: Boolean = false,
    val password: String = "",
    val passwordVisible: Boolean = false,
    /** The password was refused (or is empty): its field error. */
    val passwordWrong: Boolean = false,
    val error: DeleteAccountError? = null,
)
