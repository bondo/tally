package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.CrashReports
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.SignOutResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The Account screen's state (wireframe 18): who is signed in, and "Sign out" (AUTH-03)
 * with its question (wireframes 39 and 45). A finished sign-out needs no state here: the start gates leave the screen.
 */
@HiltViewModel
class AccountViewModel
    @Inject
    constructor(
        private val profiles: AccountProfiles,
        private val crashReports: CrashReports,
        private val signOutSteps: SignOut,
    ) : ViewModel() {
        private val state =
            MutableStateFlow(AccountUiState(profiles.current(), sendCrashReports = crashReports.isSending()))
        val uiState: StateFlow<AccountUiState> = state.asStateFlow()

        /** The screen opened: the account that is signed in now (a view model outlives a sign-out in its activity). */
        fun opened() =
            state.update {
                it.copy(profile = profiles.current(), sendCrashReports = crashReports.isSending())
            }

        /** The "Send crash reports" switch (privacy Q3): the choice is stored and Crashlytics follows it. */
        fun setCrashReports(on: Boolean) {
            crashReports.setSending(on)
            state.update { it.copy(sendCrashReports = on) }
        }

        fun signOut(): Unit = begin { signOutSteps() }

        /** "Sign out anyway": whatever was not sent yet is lost. */
        fun signOutAnyway(): Unit = begin { signOutSteps.discardingUnsentChanges() }

        fun cancelSignOut() = state.update { it.copy(question = null) }

        /** The screen has shown the failure message: it does not show it again. */
        fun failureShown() = state.update { it.copy(failed = false) }

        /** The password was changed (M1-22.3): back on Account, "Password changed" says so. */
        fun passwordChanged() = state.update { it.copy(passwordChanged = true) }

        /** The screen has shown "Password changed": it does not show it again. */
        fun passwordChangedShown() = state.update { it.copy(passwordChanged = false) }

        /** The factor was turned on or off (M2-49.5.3): Account tells it once. */
        fun twoStepChanged(on: Boolean) =
            state.update { it.copy(twoStepMessage = if (on) TwoStepMessage.On else TwoStepMessage.Off) }

        /** The screen has shown the two-step message: it does not show it again. */
        fun twoStepMessageShown() = state.update { it.copy(twoStepMessage = null) }

        private fun begin(step: suspend () -> SignOutResult) {
            if (state.value.signingOut) return
            state.update { it.copy(signingOut = true, question = null, failed = false) }
            viewModelScope.launch {
                val result = step()
                state.update {
                    when (result) {
                        SignOutResult.SignedOut -> {
                            it.copy(signingOut = false)
                        }

                        SignOutResult.Failed -> {
                            // M2-132: the failed clear turned "Send crash reports" off already.
                            it.copy(signingOut = false, failed = true, sendCrashReports = crashReports.isSending())
                        }

                        is SignOutResult.ConfirmUnsentChanges -> {
                            it.copy(
                                signingOut = false,
                                question =
                                    if (result.unsentChangesSeen) {
                                        SignOutQuestion.NotSentYet
                                    } else {
                                        SignOutQuestion.MayNotBeSent
                                    },
                            )
                        }
                    }
                }
            }
        }
    }

data class AccountUiState(
    val profile: AccountProfile,
    /** Sign-out is running: "Sign out" waits. */
    val signingOut: Boolean = false,
    val question: SignOutQuestion? = null,
    /** The copy on the phone could not be deleted, so the user is still signed in. */
    val failed: Boolean = false,
    /** "Send crash reports" (M1-122): off until the user turns it on. */
    val sendCrashReports: Boolean = false,
    /** Back from a changed password (M1-22.3): the "Password changed" message, until shown. */
    val passwordChanged: Boolean = false,
    /** Back from turning two-step verification on or off (M2-49.5.3): its message, until shown. */
    val twoStepMessage: TwoStepMessage? = null,
)

/** What Account tells after the factor changed. */
enum class TwoStepMessage { On, Off }

/** Which text the "Sign out?" question uses: wireframe 39 when an unsent change is known, else wireframe 45. */
enum class SignOutQuestion { NotSentYet, MayNotBeSent }
