package dk.bjarkebjarke.tally.signin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.SessionEnds
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.SignOutResult
import dk.bjarkebjarke.tally.domain.session.VerificationResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

/**
 * The check your email screen's state (AUTH-06, AUTH-10): "Continue" runs [PasswordAccount.checkVerified] (the start
 * gate leaves the screen once the email is verified), "Send again" runs [PasswordAccount.sendVerificationAgain], and
 * "Sign out" signs out, whatever is unsent: an account that is not verified can write nothing but its own record. Each
 * answer is one [VerifyEmailMessage], the same whether or not the email has an account.
 */
@HiltViewModel
class VerifyEmailViewModel
    @Inject
    constructor(
        private val account: PasswordAccount,
        private val signOutSteps: SignOut,
        private val profiles: AccountProfiles,
        private val ends: SessionEnds,
    ) : ViewModel() {
        private val state =
            MutableStateFlow(
                VerifyEmailUiState(email = profiles.current().email, unsentTo = account.unsentEmail.value),
            )
        val uiState: StateFlow<VerifyEmailUiState> = state.asStateFlow()

        init {
            viewModelScope.launch {
                account.unsentEmail.collect { unsent -> state.update { it.copy(unsentTo = unsent) } }
            }
        }

        /** The screen opened: the account signed in now (a view model outlives a sign-out in its activity). */
        fun opened() = state.update { it.copy(email = profiles.current().email, message = null) }

        fun checkVerified() =
            answer {
                when (account.checkVerified()) {
                    VerificationResult.Verified -> null
                    VerificationResult.NotVerifiedYet -> VerifyEmailMessage.NotVerifiedYet
                    VerificationResult.TryAgainLater -> VerifyEmailMessage.TryAgainLater
                    VerificationResult.NeedsConnection -> VerifyEmailMessage.NeedsConnection
                    else -> VerifyEmailMessage.Failed
                }
            }

        fun sendAgain() =
            answer {
                when (account.sendVerificationAgain()) {
                    VerificationResult.Sent -> VerifyEmailMessage.SentAgain
                    VerificationResult.TryAgainLater -> VerifyEmailMessage.TryAgainLater
                    VerificationResult.NeedsConnection -> VerifyEmailMessage.NeedsConnection
                    else -> VerifyEmailMessage.Failed
                }
            }

        fun signOut() =
            answer {
                // As if someone is signed in, also when nobody is (AUTH-10): the sign-out then takes the note away.
                ends.opened()
                val result =
                    when (val first = signOutSteps()) {
                        is SignOutResult.ConfirmUnsentChanges -> signOutSteps.discardingUnsentChanges()
                        else -> first
                    }
                if (result == SignOutResult.Failed) VerifyEmailMessage.Failed else null
            }

        /** The screen has shown the message: it does not show it again. */
        fun messageShown() = state.update { it.copy(message = null) }

        private fun answer(step: suspend () -> VerifyEmailMessage?) {
            if (state.value.busy) return
            state.update { it.copy(busy = true, message = null) }
            viewModelScope.launch {
                val message = step()
                state.update { it.copy(busy = false, message = message) }
            }
        }
    }

data class VerifyEmailUiState(
    /** The address the link went to; null when the session has none. */
    val email: String? = null,
    /** Firebase is working: the buttons wait. */
    val busy: Boolean = false,
    val message: VerifyEmailMessage? = null,
    /** The address whose sign-up email could not be sent ([PasswordAccount.unsentEmail]). */
    val unsentTo: String? = null,
) {
    /** The screen says that the email could not be sent, not that a link was sent (AUTH-06.9). */
    val emailUnsent: Boolean get() = unsentTo != null && email?.lowercase(Locale.ROOT) == unsentTo
}

/** What the snackbar says (wireframe 27). */
enum class VerifyEmailMessage { NotVerifiedYet, TryAgainLater, SentAgain, NeedsConnection, Failed }
