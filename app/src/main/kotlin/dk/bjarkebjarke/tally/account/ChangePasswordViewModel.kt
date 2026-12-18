package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.session.ChangePasswordResult
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The change password screen's state (AUTH-11, wireframe 32): [changePassword] runs [PasswordAccount.changePassword]
 * and leaves a field error on the field it belongs to, or one error under the form. Editing a field clears its own
 * error and the one under the form. A field edited while Firebase answers gets no field error, as the answer was not
 * for its new text; the other field's error and the one under the form still show.
 * Once changed, the form is emptied (the passwords leave memory) and [ChangePasswordUiState.changed] is set until
 * [changedShown]; the passwords are never kept in a saved state.
 */
@HiltViewModel
class ChangePasswordViewModel
    @Inject
    constructor(
        private val account: PasswordAccount,
    ) : ViewModel() {
        private val state = MutableStateFlow(ChangePasswordUiState())
        val uiState: StateFlow<ChangePasswordUiState> = state.asStateFlow()

        /** The change answered that a code follows, none accepted or expired since: the code calls act only then. */
        @Volatile
        private var awaitingCode = false

        fun currentPasswordChanged(password: String) =
            state.update { it.copy(currentPassword = password, currentWrong = false, error = null) }

        fun newPasswordChanged(password: String) =
            state.update { it.copy(newPassword = password, newTooShort = false, error = null) }

        fun toggleCurrentVisible() = state.update { it.copy(currentVisible = !it.currentVisible) }

        fun toggleNewVisible() = state.update { it.copy(newVisible = !it.newVisible) }

        fun changePassword() {
            val current = state.value
            if (current.busy) return
            awaitingCode = false
            state.update { it.copy(busy = true, currentWrong = false, newTooShort = false, error = null) }
            viewModelScope.launch {
                val result = account.changePassword(current.currentPassword, current.newPassword)
                awaitingCode = result == ChangePasswordResult.SecondFactorNeeded
                state.update { it.finished(result, current) }
            }
        }

        /** The screen was left and Account shows (M1-22.3): the form is emptied, unless a change still runs. */
        fun closed() {
            state.update { if (it.busy) it else ChangePasswordUiState() }
            if (!state.value.busy) awaitingCode = false
        }

        /**
         * The code was accepted (AUTH-04.4, AUTH-09.3): the new password the form kept is set, without asking for the
         * current one again. Its answers are shown as [changePassword]'s, on the form that is still there.
         */
        fun secondFactorDone() {
            val current = state.value
            if (!awaitingCode || current.busy) return
            awaitingCode = false
            state.update { it.copy(busy = true, currentWrong = false, newTooShort = false, error = null) }
            viewModelScope.launch {
                val result = account.changePasswordAfterCode(current.newPassword)
                state.update { it.finished(result, current) }
            }
        }

        /** Nothing waits for a code any more (AUTH-09.3): the change ends with its own message; the form stays. */
        fun secondFactorExpired() {
            if (!awaitingCode || state.value.busy) return
            awaitingCode = false
            state.update { it.copy(error = ChangePasswordError.SecondFactorExpired) }
        }

        /** The code step has been shown for [ChangePasswordUiState.secondFactorNeeded]; it is spent once. */
        fun secondFactorShown() = state.update { it.copy(secondFactorNeeded = false) }

        /** Whoever left the screen on [ChangePasswordUiState.changed] has said so: the flag is spent. */
        fun changedShown() = state.update { it.copy(changed = false) }
    }

private fun ChangePasswordUiState.finished(
    result: ChangePasswordResult,
    submitted: ChangePasswordUiState,
): ChangePasswordUiState {
    if (result == ChangePasswordResult.Changed) return ChangePasswordUiState(changed = true)
    return copy(
        busy = false,
        currentWrong = result == ChangePasswordResult.WrongPassword && currentPassword == submitted.currentPassword,
        newTooShort = result == ChangePasswordResult.PasswordTooShort && newPassword == submitted.newPassword,
        error = result.error(),
        secondFactorNeeded = result == ChangePasswordResult.SecondFactorNeeded,
    )
}

/** The error under the form; a field error or a change is none. */
private fun ChangePasswordResult.error(): ChangePasswordError? =
    when (this) {
        ChangePasswordResult.Changed,
        ChangePasswordResult.WrongPassword,
        ChangePasswordResult.PasswordTooShort,
        ChangePasswordResult.SecondFactorNeeded,
        -> null

        ChangePasswordResult.TooManyAttempts -> ChangePasswordError.TooManyAttempts

        ChangePasswordResult.NeedsConnection -> ChangePasswordError.NeedsConnection

        ChangePasswordResult.Failed -> ChangePasswordError.Failed
    }

data class ChangePasswordUiState(
    val currentPassword: String = "",
    val newPassword: String = "",
    val currentVisible: Boolean = false,
    val newVisible: Boolean = false,
    /** Firebase is working: "Change password" waits. */
    val busy: Boolean = false,
    /** The current password was refused (or is empty): its field error. */
    val currentWrong: Boolean = false,
    /** The new password is under 12 characters (OQ-26) or the password policy refused it: its field error. */
    val newTooShort: Boolean = false,
    val error: ChangePasswordError? = null,
    /** The new password is set: Account follows with a "Password changed" message (M1-22.3). */
    val changed: Boolean = false,
    /** The current password was right and two-step verification is on: the code step follows (AUTH-04.4, W31). */
    val secondFactorNeeded: Boolean = false,
)

/** The one error under the form that no field owns. */
enum class ChangePasswordError { TooManyAttempts, NeedsConnection, Failed, SecondFactorExpired }
