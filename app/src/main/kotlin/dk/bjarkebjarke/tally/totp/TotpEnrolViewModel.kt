package dk.bjarkebjarke.tally.totp

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.session.SessionState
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
 * Turning two-step verification on (AUTH-09.1, AUTH-09.2, wireframes 29 and 30). It starts on the warning, which asks
 * Firebase nothing; [continueFromWarning] asks for the key and moves to the setup step, [turnOn] sends the code and
 * the factor is on only when Firebase accepts it. A Google account is not [TotpEnrolUiState.offered] (AUTH-09.5) and
 * no call goes out. A code that is not six digits, or a wrong one, is a field error; the other answers are one error
 * of [TotpEnrolError], among them the refusal of an enrollment (owner decision 7626168106 on #808) and a missing
 * recent sign-in, which the screen answers with the sign-in step. This view model's own state (key, URI and code) is
 * cleared on [closed], when the factor is on and when nobody is signed in any more (an answer or the session says
 * so; the session also drops an answer still to come); none of it is kept in a saved state. A second key for the
 * same account is a setup that started over ([TotpEnrolUiState.startedOver]), also
 * after Android closed the app in between (M2-168). The singleton adapter keeps the last key until the next start or a
 * successful finish (a `cancelEnrollment()` on the port is a follow-up).
 */
@HiltViewModel
class TotpEnrolViewModel
    @Inject
    constructor(
        private val factor: TotpMultiFactor,
        private val keyNote: TotpKeyNote,
        session: SessionState,
        private val profiles: AccountProfiles,
    ) : ViewModel() {
        private val state = MutableStateFlow(fresh())
        val uiState: StateFlow<TotpEnrolUiState> = state.asStateFlow()

        /** How often nobody was signed in: an answer asked for before the last time is dropped. */
        private var signOuts = 0

        init {
            // Nobody signed in, by the session: nothing here is told to the next account.
            viewModelScope.launch {
                session.signedIn().collect { signedIn ->
                    if (!signedIn) {
                        signOuts++
                        state.value = fresh()
                    }
                }
            }
        }

        private fun fresh(): TotpEnrolUiState = TotpEnrolUiState(offered = profiles.current().hasPassword)

        /** Account's entry was touched: reads the account again (AUTH-09.5), as a sign-in may have come since. */
        fun opened() = closed()

        /** "Continue" on the warning: asks Firebase for the key. */
        fun continueFromWarning() {
            if (!state.value.offered || state.value.busy) return
            state.update { it.copy(busy = true, error = null) }
            val asked = signOuts
            val email = profiles.current().email
            viewModelScope.launch {
                val start = factor.startEnrollment()
                val setup = start.setup
                val startedOver =
                    start.answer == TotpAnswer.Done && setup != null && keyNote.keyGivenTo(email)
                if (asked != signOuts) return@launch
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
            val asked = signOuts
            val email = profiles.current().email
            viewModelScope.launch {
                val answer = factor.finishEnrollment(code)
                // Only this account's note: another may have signed in and got a key since.
                if (answer == TotpAnswer.Done && keyNote.account == email) keyNote.finished()
                if (asked != signOuts) return@launch
                state.update { it.finished(answer, submitted, fresh()) }
            }
        }

        /**
         * The screen was left: the key and the code are forgotten, unless a call still runs. A factor turned on while
         * the screen was closing is still to be told ([TotpEnrolUiState.done]).
         */
        fun closed() = state.update { if (it.busy || it.done) it else fresh() }

        /** Whoever followed [TotpEnrolUiState.done] has said so: the flag is spent. */
        fun doneShown() = state.update { it.copy(done = false) }

        /** Whoever followed [TotpEnrolUiState.closed] has said so: the flag is spent. */
        fun closedShown() = state.update { it.copy(closed = false) }

        /** The user was sent back to start again, for [TotpEnrolUiState.expired]: the flag is spent. */
        fun expiredShown() = state.update { it.copy(expired = false) }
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
