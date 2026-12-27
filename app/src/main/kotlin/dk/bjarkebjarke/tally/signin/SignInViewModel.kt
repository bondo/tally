package dk.bjarkebjarke.tally.signin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.session.GoogleSignIn
import dk.bjarkebjarke.tally.domain.session.GoogleSignInResult
import dk.bjarkebjarke.tally.domain.session.SessionEnds
import dk.bjarkebjarke.tally.domain.session.SessionNote
import dk.bjarkebjarke.tally.domain.session.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The sign-in screen's state (AUTH-01): "Continue with Google" runs [GoogleSignIn] and leaves a [SignInMessage] for the
 * outcomes the user must hear about. After a sign-in that worked the button stays off until the start gates have left
 * sign-in (AUTH-02): [screenLeft] frees it, as does a session that ends before that.
 */
@HiltViewModel
class SignInViewModel
    @Inject
    constructor(
        private val googleSignIn: GoogleSignIn,
        session: SessionState,
        ends: SessionEnds,
    ) : ViewModel() {
        private val state = MutableStateFlow(SignInUiState())
        val uiState: StateFlow<SignInUiState> = state.asStateFlow()

        /** How the last session ended, when nobody ended it on this phone, until someone signs in (AUTH-02.2). */
        val sessionEnd: StateFlow<SessionNote?> =
            ends.told().stateIn(viewModelScope, SharingStarted.Eagerly, null)

        /** Bumped by [screenLeft]: a try that answers after it belongs to an earlier screen. */
        private var screen = 0

        init {
            viewModelScope.launch {
                var signedIn = false
                session.signedIn().collect { now ->
                    if (signedIn && !now) screenLeft()
                    signedIn = now
                }
            }
        }

        /** The app left sign-in, or the session ended before it did: the next visit finds the screen as new. */
        fun screenLeft() {
            screen++
            state.value = SignInUiState()
        }

        fun continueWithGoogle() {
            if (state.value.busy) return
            state.value = SignInUiState(busy = true)
            val startedOn = screen
            viewModelScope.launch {
                val result =
                    googleSignIn(onPicked = {
                        if (startedOn == screen) state.update { it.copy(signingIn = true) }
                    })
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
                if (startedOn != screen) return@launch
                state.value =
                    SignInUiState(
                        busy = result == GoogleSignInResult.SignedIn,
                        signingIn = result == GoogleSignInResult.SignedIn,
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

        /** Nothing waited for the code any more, so the user is back on this screen (AUTH-09.3). */
        fun codeStepEnded() = state.update { it.copy(message = SignInMessage.CodeStepEnded) }

        /** The user goes on to the email screen: the code step's message is done with. */
        fun emailChosen() =
            state.update { if (it.message == SignInMessage.CodeStepEnded) it.copy(message = null) else it }

        /** The code step has been shown for [SignInUiState.secondFactorNeeded]; it is spent once. */
        fun secondFactorShown() = state.update { it.copy(secondFactorNeeded = false) }

        /**
         * The screen has shown the message: it does not show it again. A line on the screen ([SignInMessage.isLine]) is
         * no snackbar, so it stays.
         */
        fun messageShown() = state.update { if (it.message?.isLine == true) it else it.copy(message = null) }
    }

data class SignInUiState(
    /** The picker or Firebase is working, or signed in and not left yet: the Google button waits. */
    val busy: Boolean = false,
    /** An account is picked and the sign-in runs, or worked and the screen is not left yet (AUTH-07.6). */
    val signingIn: Boolean = false,
    val message: SignInMessage? = null,
    /** Google was right and two-step verification is on: the code step follows (AUTH-09.3, wireframe 31). */
    val secondFactorNeeded: Boolean = false,
)

/**
 * What the user hears after "Continue with Google"; a closed picker (AUTH-01) has none. [EmailHasPasswordAccount]: the
 * non-Gmail collision (M1.md docs check 3, wireframe 44).
 */
enum class SignInMessage {
    NeedsConnection,
    NoAccount,
    EmailHasPasswordAccount,
    Failed,
    CodeStepEnded,
    ;

    /** Shown as a line above the buttons, not as a snackbar. */
    val isLine get() = this == NeedsConnection || this == CodeStepEnded
}
