package dk.bjarkebjarke.tally.signin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordResetResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The reset password screen's state (AUTH-08, AUTH-10): [sendLink] runs [PasswordAccount.resetPassword] and leaves
 * either the same "if an account exists" message, whether or not the email has an account, or one error. Editing the
 * email clears both, so the user can ask again.
 */
@HiltViewModel
class ResetPasswordViewModel
    @Inject
    constructor(
        private val account: PasswordAccount,
    ) : ViewModel() {
        private val state = MutableStateFlow(ResetPasswordUiState())
        val uiState: StateFlow<ResetPasswordUiState> = state.asStateFlow()

        fun emailChanged(email: String) = state.update { it.copy(email = email, sent = false, error = null) }

        fun sendLink() {
            val current = state.value
            if (current.busy) return
            state.update { it.copy(busy = true, sent = false, error = null) }
            viewModelScope.launch {
                val result = account.resetPassword(current.email)
                // The answer belongs to the address that was sent; an email edited meanwhile shows neither.
                state.update {
                    if (it.email == current.email) {
                        it.copy(
                            busy = false,
                            sent = result == PasswordResetResult.SentIfAccountExists,
                            error = result.error(),
                        )
                    } else {
                        it.copy(busy = false)
                    }
                }
            }
        }
    }

private fun PasswordResetResult.error(): ResetPasswordError? =
    when (this) {
        PasswordResetResult.SentIfAccountExists -> null
        PasswordResetResult.InvalidEmail -> ResetPasswordError.InvalidEmail
        PasswordResetResult.TooManyAttempts -> ResetPasswordError.TooManyAttempts
        PasswordResetResult.NeedsConnection -> ResetPasswordError.NeedsConnection
        PasswordResetResult.Failed -> ResetPasswordError.Failed
    }

data class ResetPasswordUiState(
    val email: String = "",
    /** Firebase is working: "Send link" waits. */
    val busy: Boolean = false,
    /** "If an account exists for this email, we sent an email with a link." */
    val sent: Boolean = false,
    val error: ResetPasswordError? = null,
)

enum class ResetPasswordError { InvalidEmail, TooManyAttempts, NeedsConnection, Failed }
