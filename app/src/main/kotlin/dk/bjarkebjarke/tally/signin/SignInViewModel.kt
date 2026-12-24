package dk.bjarkebjarke.tally.signin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.session.GoogleSignIn
import dk.bjarkebjarke.tally.domain.session.GoogleSignInResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The sign-in screen's state (AUTH-01): "Continue with Google" runs [GoogleSignIn] and leaves a [SignInMessage] for the
 * outcomes the user must hear about. A signed-in session needs no state here: the start gates leave sign-in (AUTH-02).
 */
@HiltViewModel
class SignInViewModel
    @Inject
    constructor(
        private val googleSignIn: GoogleSignIn,
    ) : ViewModel() {
        private val state = MutableStateFlow(SignInUiState())
        val uiState: StateFlow<SignInUiState> = state.asStateFlow()

        fun continueWithGoogle() {
            if (state.value.busy) return
            state.value = SignInUiState(busy = true)
            viewModelScope.launch {
                val result = googleSignIn()
                val message =
                    when (result) {
                        GoogleSignInResult.NeedsConnection -> SignInMessage.NeedsConnection

                        GoogleSignInResult.NoAccount -> SignInMessage.NoAccount

                        GoogleSignInResult.EmailHasPasswordAccount -> SignInMessage.EmailHasPasswordAccount

                        GoogleSignInResult.Failed -> SignInMessage.Failed

                        GoogleSignInResult.SignedIn,
                        GoogleSignInResult.Cancelled,
                        GoogleSignInResult.SecondFactorNeeded,
                        -> null
                    }
                state.value =
                    SignInUiState(
                        message = message,
                        secondFactorNeeded = result == GoogleSignInResult.SecondFactorNeeded,
                    )
            }
        }

        /**
         * The screen was opened again (ADR 0005): the no-connection line of the last visit is gone. A message for the
         * snackbar stays until it is shown, and a running try is not touched.
         */
        fun opened() = state.update { if (it.message == SignInMessage.NeedsConnection) it.copy(message = null) else it }

        /** The code step has been shown for [SignInUiState.secondFactorNeeded]; it is spent once. */
        fun secondFactorShown() = state.update { it.copy(secondFactorNeeded = false) }

        /**
         * The screen has shown the message: it does not show it again. [SignInMessage.NeedsConnection] is a line on the
         * screen, not a snackbar, so it stays until the next try.
         */
        fun messageShown() =
            state.update { if (it.message == SignInMessage.NeedsConnection) it else it.copy(message = null) }
    }

data class SignInUiState(
    /** The picker or Firebase is working: the Google button waits. */
    val busy: Boolean = false,
    val message: SignInMessage? = null,
    /** Google was right and two-step verification is on: the code step follows (AUTH-09.3, wireframe 31). */
    val secondFactorNeeded: Boolean = false,
)

/**
 * What the user hears after "Continue with Google"; a closed picker (AUTH-01) has none. [EmailHasPasswordAccount]: the
 * non-Gmail collision (M1.md docs check 3, wireframe 44).
 */
enum class SignInMessage { NeedsConnection, NoAccount, EmailHasPasswordAccount, Failed }
