package dk.bjarkebjarke.tally.totp

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import dk.bjarkebjarke.tally.domain.session.TotpMultiFactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The account a key was last given to, until its setup finishes. Never the key or the link: the saved state outlives
 * the process, and only says that a new key replaces one the user may have added to an authenticator app.
 */
private const val KEY_GIVEN_TO = "totpKeyGivenTo"

/**
 * Turning two-step verification on (AUTH-09.1, AUTH-09.2, wireframes 29 and 30). It starts on the warning, which asks
 * Firebase nothing; [continueFromWarning] asks for the key and moves to the setup step, [turnOn] sends the code and
 * the factor is on only when Firebase accepts it. A Google account is not [TotpEnrolUiState.offered] (AUTH-09.5) and
 * no call goes out. A code that is not six digits, or a wrong one, is a field error; the other answers are one error
 * of [TotpEnrolError], among them the refusal of an enrollment (owner decision 7626168106 on #808) and a missing
 * recent sign-in, which the screen answers with the sign-in step. This view model's own state (key, URI and code) is
 * cleared on [closed], when the factor is on and when nobody is signed in any more; none of it is kept in a saved
 * state. A second key for the same account is a setup that started over ([TotpEnrolUiState.startedOver]), also
 * after Android closed the app in between (M2-168). The singleton adapter keeps the last key until the next start or a
 * successful finish (a `cancelEnrollment()` on the port is a follow-up).
 */
@HiltViewModel
class TotpEnrolViewModel
    @Inject
    constructor(
        private val factor: TotpMultiFactor,
        private val savedState: SavedStateHandle,
        private val profiles: AccountProfiles,
    ) : ViewModel() {
        private val state = MutableStateFlow(fresh())
        val uiState: StateFlow<TotpEnrolUiState> = state.asStateFlow()

        private fun fresh(): TotpEnrolUiState = TotpEnrolUiState(offered = profiles.current().hasPassword)

        /** Account's entry was touched: reads the account again (AUTH-09.5), as a sign-in may have come since. */
        fun opened() = closed()

        /** "Continue" on the warning: asks Firebase for the key. */
        fun continueFromWarning() {
            if (!state.value.offered || state.value.busy) return
            state.update { it.copy(busy = true, error = null) }
            viewModelScope.launch {
                val start = factor.startEnrollment()
                val setup = start.setup
                val startedOver =
                    start.answer == TotpAnswer.Done && setup != null && savedState.keyGivenTo(profiles.current().email)
                state.update {
                    when {
                        start.answer == TotpAnswer.NotSignedIn -> {
                            fresh().copy(expired = true)
                        }

                        start.answer == TotpAnswer.Done && setup != null -> {
                            it.copy(
                                busy = false,
                                step = TotpEnrolStep.Setup,
                                uri = setup.otpauthUri(),
                                key = setup.secret.grouped(),
                                startedOver = startedOver,
                            )
                        }

                        else -> {
                            it.copy(busy = false, error = start.answer.error())
                        }
                    }
                }
            }
        }

        /** "Open authenticator app" was tried (M2-168): without an app the screen points to "Copy key". */
        fun appOpened(found: Boolean) = state.update { it.copy(noApp = !found) }

        /** "Cancel" on the warning: nothing was asked, the screen goes back to Account. */
        fun cancelled() = state.update { it.copy(closed = true) }

        fun codeChanged(code: String) = state.update { it.copy(code = code, codeWrong = false, error = null) }

        /** "Turn on" on the setup step: the factor is on only after Firebase accepts the code. */
        fun turnOn() {
            val submitted = state.value
            if (!submitted.offered || submitted.busy || submitted.step != TotpEnrolStep.Setup) return
            val code = TotpCode.parse(submitted.code)
            if (code == null) {
                state.update { it.copy(codeWrong = true, error = null) }
                return
            }
            state.update { it.copy(busy = true, codeWrong = false, error = null) }
            viewModelScope.launch {
                val answer = factor.finishEnrollment(code)
                if (answer == TotpAnswer.Done) savedState.remove<String>(KEY_GIVEN_TO)
                state.update { it.finished(answer, submitted, fresh()) }
            }
        }

        /** The screen was left: the key and the code are forgotten, unless a call still runs. */
        fun closed() = state.update { if (it.busy) it else fresh() }

        /** Whoever followed [TotpEnrolUiState.done] has said so: the flag is spent. */
        fun doneShown() = state.update { it.copy(done = false) }

        /** Whoever followed [TotpEnrolUiState.closed] has said so: the flag is spent. */
        fun closedShown() = state.update { it.copy(closed = false) }

        /** The user was sent back to start again, for [TotpEnrolUiState.expired]: the flag is spent. */
        fun expiredShown() = state.update { it.copy(expired = false) }
    }

/** Notes that [account] has a key now; true when it already had one from an unfinished setup. */
private fun SavedStateHandle.keyGivenTo(account: String?): Boolean {
    val before = get<String>(KEY_GIVEN_TO)
    set(KEY_GIVEN_TO, account)
    return before != null && before == account
}

private fun TotpEnrolUiState.finished(
    answer: TotpAnswer,
    submitted: TotpEnrolUiState,
    fresh: TotpEnrolUiState,
): TotpEnrolUiState =
    when (answer) {
        TotpAnswer.Done -> fresh.copy(done = true)
        TotpAnswer.NotSignedIn -> fresh.copy(expired = true)
        TotpAnswer.WrongCode -> copy(busy = false, codeWrong = code == submitted.code)
        else -> copy(busy = false, error = answer.error())
    }

/** The error under the form; a wrong code is a field error and a done answer is none. */
private fun TotpAnswer.error(): TotpEnrolError? =
    when (this) {
        TotpAnswer.Done, TotpAnswer.WrongCode, TotpAnswer.NotSignedIn -> null
        TotpAnswer.TooManyAttempts -> TotpEnrolError.TooManyAttempts
        TotpAnswer.NoConnection -> TotpEnrolError.NeedsConnection
        TotpAnswer.RecentLoginRequired -> TotpEnrolError.RecentLoginRequired
        TotpAnswer.EnrollmentRefused -> TotpEnrolError.EnrollmentRefused
        TotpAnswer.Failed -> TotpEnrolError.Failed
    }

enum class TotpEnrolStep { Warning, Setup }

/** The one error that no field owns. */
enum class TotpEnrolError { TooManyAttempts, NeedsConnection, RecentLoginRequired, EnrollmentRefused, Failed }

data class TotpEnrolUiState(
    /** False for a Google account (AUTH-09.5): the screen is not reachable and nothing is asked. */
    val offered: Boolean = true,
    val step: TotpEnrolStep = TotpEnrolStep.Warning,
    /** The `otpauth://` URI of the QR code (wireframe 30); empty until the key is known. */
    val uri: String = "",
    /** The key in groups of four, for typing it into the app. */
    val key: String = "",
    /** This key replaces one of an unfinished setup: an entry added for that one no longer works (M2-168). */
    val startedOver: Boolean = false,
    /** "Open authenticator app" found no app (M2-168). */
    val noApp: Boolean = false,
    val code: String = "",
    /** Firebase is working: the button waits. */
    val busy: Boolean = false,
    /** The code was refused, or is not six digits: its field error. */
    val codeWrong: Boolean = false,
    val error: TotpEnrolError? = null,
    /** The factor is on: Account follows with a message. */
    val done: Boolean = false,
    /** The warning was cancelled: the screen goes back. */
    val closed: Boolean = false,
    /** Nobody is signed in any more: the user starts again from the start. */
    val expired: Boolean = false,
)
