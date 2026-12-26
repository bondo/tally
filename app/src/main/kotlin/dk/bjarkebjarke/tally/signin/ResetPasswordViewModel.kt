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
 * The typed email and a sent link's message survive process death in the saved state, until a sign-in (#866) or until
 * sign-in is left. A sign-in empties the form, and what is carried in after it is not saved and goes with [screenLeft]
 * or the session.
 */
@HiltViewModel
class ResetPasswordViewModel
    @Inject
    constructor(
        private val account: PasswordAccount,
        session: SessionState,
        savedState: SavedStateHandle,
    ) : ViewModel() {
        private val state =
            MutableStateFlow(
                ResetPasswordUiState(email = savedState[EMAIL_KEY] ?: "", sent = savedState[SENT_KEY] ?: false),
            )
        val uiState: StateFlow<ResetPasswordUiState> = state.asStateFlow()

        /** While signed in nothing is saved: it must not come back after a sign-out. */
        private var signedIn = false

        init {
            // A sent link is kept too: the user leaves to open the mail, and comes back to the same message.
            viewModelScope.launch {
                state.collect {
                    if (it.email.isEmpty() || signedIn) {
                        savedState.remove<String>(EMAIL_KEY)
                    } else {
                        savedState[EMAIL_KEY] = it.email
                    }
                    if (it.sent && !signedIn) savedState[SENT_KEY] = true else savedState.remove<Boolean>(SENT_KEY)
                }
            }
            viewModelScope.launch {
                session.signedIn().collect { now ->
                    val changed = signedIn != now
                    signedIn = now
                    // Both ways: the email is carried here from a form that stays until sign-in is left (M2-367).
                    if (changed) screenLeft()
                }
            }
        }

        /** The app left sign-in, or the session began or ended: the next visit finds an empty form. */
        fun screenLeft() {
            state.value = ResetPasswordUiState()
        }

        /** The screen was opened (ADR 0005): an old error goes; the typed email and a sent link's message stay. */
        fun opened() = state.update { it.copy(error = null) }

        fun emailChanged(email: String) = state.update { it.copy(email = email, sent = false, error = null) }

        /** The email typed on the sign-in screen; an empty one, or the one already here, changes nothing. */
        fun carried(email: String) {
            if (email.isNotBlank() && email != state.value.email) emailChanged(email)
        }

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

        private companion object {
            const val EMAIL_KEY = "email"
            const val SENT_KEY = "sent"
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
