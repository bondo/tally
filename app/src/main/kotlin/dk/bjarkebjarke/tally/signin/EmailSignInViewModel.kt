package dk.bjarkebjarke.tally.signin

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordSignInResult
import dk.bjarkebjarke.tally.domain.session.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The email sign-in screen's state (AUTH-07): [signIn] runs [PasswordAccount.signIn] and leaves the one error the user
 * must hear about. A signed-in session needs no state here: the start gates leave sign-in (AUTH-02) or show the verify
 * screen (AUTH-06). Editing a field clears the error, so the user can try again after "too many attempts" and the
 * server decides whether they may. The typed email survives process death in the saved state;
 * the password never does (#866).
 */
@HiltViewModel
class EmailSignInViewModel
    @Inject
    constructor(
        private val account: PasswordAccount,
        session: SessionState,
        savedState: SavedStateHandle,
    ) : ViewModel() {
        private val state = MutableStateFlow(EmailSignInUiState(email = savedState[EMAIL_KEY] ?: ""))
        val uiState: StateFlow<EmailSignInUiState> = state.asStateFlow()

        /** [codeStepEnded] came while the code step covered the screen: the next [opened] keeps its message. */
        private var codeStepEndedUnseen = false

        init {
            viewModelScope.launch {
                state.collect {
                    if (it.email.isEmpty()) savedState.remove<String>(EMAIL_KEY) else savedState[EMAIL_KEY] = it.email
                }
            }
            // Signed in by any route: the form is done with, so a later sign-out finds it empty.
            viewModelScope.launch {
                session.signedIn().collect { signedIn ->
                    if (signedIn) {
                        state.update { it.copy(email = "", password = "", passwordVisible = false, error = null) }
                    }
                }
            }
        }

        /**
         * The screen was opened (ADR 0005): the password and the error it was left with go; the typed email stays. A
         * sign-in that still runs keeps its state.
         */
        fun opened() {
            val kept = EmailSignInError.CodeStepEnded.takeIf { codeStepEndedUnseen }
            codeStepEndedUnseen = false
            state.update { if (it.busy) it else it.copy(password = "", passwordVisible = false, error = kept) }
        }

        /** Nothing waited for the code any more, so the user is back on this form (AUTH-09.3). */
        fun codeStepEnded() {
            codeStepEndedUnseen = true
            state.update { it.copy(error = EmailSignInError.CodeStepEnded) }
        }

        fun emailChanged(email: String) = state.update { it.copy(email = email, error = null) }

        fun passwordChanged(password: String) = state.update { it.copy(password = password, error = null) }

        /** The code step has been shown for [EmailSignInUiState.secondFactorNeeded]; it is spent once. */
        fun secondFactorShown() = state.update { it.copy(secondFactorNeeded = false) }

        fun togglePasswordVisible() = state.update { it.copy(passwordVisible = !it.passwordVisible) }

        fun signIn() {
            val current = state.value
            if (current.busy) return
            state.update { it.copy(busy = true, error = null) }
            viewModelScope.launch {
                val result = account.signIn(current.email, current.password)
                val error =
                    when (result) {
                        PasswordSignInResult.SignedIn, PasswordSignInResult.SecondFactorNeeded -> null
                        PasswordSignInResult.WrongEmailOrPassword -> EmailSignInError.WrongEmailOrPassword
                        PasswordSignInResult.TooManyAttempts -> EmailSignInError.TooManyAttempts
                        PasswordSignInResult.NeedsConnection -> EmailSignInError.NeedsConnection
                        PasswordSignInResult.Failed -> EmailSignInError.Failed
                    }
                // A signed-in form is emptied: the view model outlives the sign-in entry. The code step follows for an
                // account with two-step verification (AUTH-09); Firebase holds the password's sign-in meanwhile, only
                // in memory, so the email stays for a form that may have to be filled in again.
                when {
                    error != null -> {
                        state.update { it.copy(busy = false, error = error) }
                    }

                    result == PasswordSignInResult.SecondFactorNeeded -> {
                        state.update { EmailSignInUiState(email = it.email, secondFactorNeeded = true) }
                    }

                    else -> {
                        state.value = EmailSignInUiState()
                    }
                }
            }
        }

        private companion object {
            const val EMAIL_KEY = "email"
        }
    }

data class EmailSignInUiState(
    val email: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    /** Firebase is working: "Sign in" waits. */
    val busy: Boolean = false,
    val error: EmailSignInError? = null,
    /** The password was right and two-step verification is on: the code step follows (AUTH-09, wireframe 31). */
    val secondFactorNeeded: Boolean = false,
)

/** The one error under the form (wireframes 24, 25); [WrongEmailOrPassword] never says which part was wrong. */
enum class EmailSignInError { WrongEmailOrPassword, TooManyAttempts, NeedsConnection, Failed, CodeStepEnded }
