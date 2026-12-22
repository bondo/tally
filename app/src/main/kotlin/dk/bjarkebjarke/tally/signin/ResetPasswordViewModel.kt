package dk.bjarkebjarke.tally.signin

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordResetResult
import dk.bjarkebjarke.tally.domain.session.SessionState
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
 * The typed email survives process death in [savedState] until a link is sent (#866).
 */
@HiltViewModel
class ResetPasswordViewModel
    @Inject
    constructor(
        private val account: PasswordAccount,
        session: SessionState,
        private val savedState: SavedStateHandle,
    ) : ViewModel() {
        private val state = MutableStateFlow(ResetPasswordUiState(email = savedState[EMAIL_KEY] ?: ""))
        val uiState: StateFlow<ResetPasswordUiState> = state.asStateFlow()

        init {
            // Signed in: nobody is resetting a password any more, so the address goes (#866).
            viewModelScope.launch {
                session.signedIn().collect { signedIn ->
                    if (signedIn) {
                        savedState.remove<String>(EMAIL_KEY)
                        state.update { ResetPasswordUiState() }
                    }
                }
            }
        }

        fun emailChanged(email: String) {
            savedState[EMAIL_KEY] = email
            state.update { it.copy(email = email, sent = false, error = null) }
        }

        fun sendLink() {
            val current = state.value
            if (current.busy) return
            state.update { it.copy(busy = true, sent = false, error = null) }
            viewModelScope.launch {
                val result = account.resetPassword(current.email)
                val sent = result == PasswordResetResult.SentIfAccountExists
                // A sent link finishes the form: the address is not kept past it.
                if (sent && state.value.email == current.email) savedState.remove<String>(EMAIL_KEY)
                // The answer belongs to the address that was sent; an email edited meanwhile shows neither.
                state.update {
                    if (it.email == current.email) {
                        it.copy(
                            busy = false,
                            sent = sent,
                            error = result.error(),
                        )
                    } else {
                        it.copy(busy = false)
                    }
                }
            }
        }

        private companion object {
            const val EMAIL_KEY = "email"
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
