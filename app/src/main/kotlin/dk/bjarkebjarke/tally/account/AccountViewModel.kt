package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.CrashReports
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.session.SessionState
import dk.bjarkebjarke.tally.domain.session.SignOut
import dk.bjarkebjarke.tally.domain.session.SignOutResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * The Account screen's state (wireframe 18): who is signed in, and "Sign out" (AUTH-03)
 * with its question (wireframes 39 and 45, or that of an unfinished deletion). A finished sign-out needs no state here:
 * the start gates leave the screen.
 */
@HiltViewModel
class AccountViewModel
    @Inject
    constructor(
        private val profiles: AccountProfiles,
        private val crashReports: CrashReports,
        private val signOutSteps: SignOut,
        private val deletion: DeleteAccount,
        session: SessionState,
    ) : ViewModel() {
        private val state =
            MutableStateFlow(AccountUiState(profiles.current()))
        val uiState: StateFlow<AccountUiState> = state.asStateFlow()

        /** How often nobody was signed in: a step's answer from before the last time is dropped. */
        private var signOuts = 0

        /** How often the question was cancelled: one asked for before the last time is not asked (ADR 0005). */
        private var cancels = 0

        init {
            opened()
            // M2-381.2: made while another Account's sign-out still runs (its activity is gone): this one follows it.
            // Before the session is watched, so that nobody signed in frees "Sign out" again.
            signOutSteps.running?.let { run ->
                begin(ran = signOutSteps.runningFor) { onClearing ->
                    onClearing()
                    run.await()
                }
            }
            // Nobody signed in, by the session: the question and messages go, and "Sign out" is free.
            viewModelScope.launch {
                session.signedIn().collect { signedIn ->
                    if (!signedIn) {
                        signOuts++
                        state.update {
                            AccountUiState(it.profile, sendCrashReports = it.sendCrashReports)
                        }
                    }
                }
            }
        }

        /** The screen opened: the account that is signed in now (a view model outlives a sign-out in its activity). */
        fun opened() {
            state.update { it.copy(profile = profiles.current()) }
            viewModelScope.launch {
                val sending = crashReports.isSending()
                state.update { it.copy(sendCrashReports = sending) }
            }
        }

        /** The "Send crash reports" switch (privacy Q3): the choice is stored and Crashlytics follows it. */
        fun setCrashReports(on: Boolean) {
            state.update { it.copy(sendCrashReports = on) }
            viewModelScope.launch { crashReports.setSending(on) }
        }

        /** "Sign out": with an unfinished deletion it asks first, as signing out cancels it (M2-133). */
        fun signOut(): Unit = begin { onClearing -> if (deletion.isUnfinished()) null else signOutSteps(onClearing) }

        /**
         * "Sign out anyway": whatever was not sent yet is lost. In the question of an unfinished deletion it answers
         * the deletion only, so it signs out as "Sign out" does and unsent changes are still asked about (M2-133).
         */
        fun signOutAnyway() {
            val aboutDeletion = state.value.question == SignOutQuestion.DeletionUnfinished
            begin { onClearing ->
                if (aboutDeletion) {
                    signOutSteps(onClearing)
                } else {
                    onClearing()
                    signOutSteps.discardingUnsentChanges()
                }
            }
        }

        /**
         * "Cancel", or the screen was left (not by a configuration change): the question goes, also one still to come
         * (#863).
         */
        fun cancelSignOut() {
            cancels++
            state.update { it.copy(question = null) }
        }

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

        /** Runs [step] once at a time; its null is the question of an unfinished deletion, with nothing run. */
        private fun begin(
            ran: Duration = Duration.ZERO,
            step: suspend (onClearing: () -> Unit) -> SignOutResult?,
        ) {
            if (state.value.signingOut) return
            state.update { it.copy(signingOut = true, question = null, failed = false) }
            val asked = signOuts
            val cancelled = cancels
            viewModelScope.launch {
                // M2-381.1: a connect that hangs can hold the clear for about a minute, so the row says so.
                // Not while it only waits for unsent changes: that wait ends in the question after the same 5 s.
                val clearing = CompletableDeferred<Unit>()
                val slow =
                    launch {
                        delay(TAKING_LONG_AFTER_MS.milliseconds - ran)
                        clearing.await()
                        if (asked == signOuts) state.update { it.copy(takingLong = true) }
                    }
                val result = step { clearing.complete(Unit) }
                slow.cancel()
                val sending = crashReports.isSending()
                if (asked != signOuts) return@launch
                val left = cancelled != cancels
                state.update {
                    val ended = it.copy(signingOut = false, takingLong = false)
                    when (result) {
                        null -> {
                            ended.copy(
                                question = SignOutQuestion.DeletionUnfinished.takeUnless { left },
                            )
                        }

                        SignOutResult.SignedOut -> {
                            ended
                        }

                        SignOutResult.Failed -> {
                            // M2-132: the failed clear turned "Send crash reports" off already.
                            ended.copy(failed = true, sendCrashReports = sending)
                        }

                        is SignOutResult.ConfirmUnsentChanges -> {
                            ended.copy(
                                question = result.question().takeUnless { left },
                            )
                        }
                    }
                }
            }
        }
    }

/** How long a sign-out runs before Account says that it is still going on (M2-O7). */
private const val TAKING_LONG_AFTER_MS = 5_000L

private fun SignOutResult.ConfirmUnsentChanges.question(): SignOutQuestion =
    if (unsentChangesSeen) SignOutQuestion.NotSentYet else SignOutQuestion.MayNotBeSent

data class AccountUiState(
    val profile: AccountProfile,
    /** Sign-out is running: "Sign out" waits. */
    val signingOut: Boolean = false,
    /** The sign-out has run for 5 s (M2-381.1): the row says that it is still going on. */
    val takingLong: Boolean = false,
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

/**
 * Which text the "Sign out?" question uses: an unfinished account deletion's (M2-133), else wireframe 39 when an unsent
 * change is known, else wireframe 45.
 */
enum class SignOutQuestion { NotSentYet, MayNotBeSent, DeletionUnfinished }
