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
 * error and the one under the form. An answer for passwords edited meanwhile shows no error, as it was not for them.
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

        fun currentPasswordChanged(password: String) =
            state.update { it.copy(currentPassword = password, currentWrong = false, error = null) }

        fun newPasswordChanged(password: String) =
            state.update { it.copy(newPassword = password, newTooShort = false, error = null) }

        fun toggleCurrentVisible() = state.update { it.copy(currentVisible = !it.currentVisible) }

        fun toggleNewVisible() = state.update { it.copy(newVisible = !it.newVisible) }

        fun changePassword() {
            val current = state.value
            if (current.busy) return
            state.update { it.copy(busy = true, currentWrong = false, newTooShort = false, error = null) }
            viewModelScope.launch {
                val result = account.changePassword(current.currentPassword, current.newPassword)
                state.update { it.finished(result, current) }
            }
        }

        /** Whoever left the screen on [ChangePasswordUiState.changed] has said so: the flag is spent. */
        fun changedShown() = state.update { it.copy(changed = false) }
    }

private fun ChangePasswordUiState.finished(
    result: ChangePasswordResult,
    submitted: ChangePasswordUiState,
): ChangePasswordUiState {
    val done = copy(busy = false)
    val sameInput = currentPassword == submitted.currentPassword && newPassword == submitted.newPassword
    return when {
        result == ChangePasswordResult.Changed -> {
            ChangePasswordUiState(changed = true)
        }

        !sameInput -> {
            done
        }

        else -> {
            done.copy(
                currentWrong = result == ChangePasswordResult.WrongPassword,
                newTooShort = result == ChangePasswordResult.PasswordTooShort,
                error = result.error(),
            )
        }
    }
}

/** The error under the form; a field error or a change is none. */
private fun ChangePasswordResult.error(): ChangePasswordError? =
    when (this) {
        ChangePasswordResult.Changed, ChangePasswordResult.WrongPassword, ChangePasswordResult.PasswordTooShort -> null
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
)

/** The one error under the form that no field owns. */
enum class ChangePasswordError { TooManyAttempts, NeedsConnection, Failed }
