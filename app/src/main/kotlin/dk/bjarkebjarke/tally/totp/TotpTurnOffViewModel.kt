package dk.bjarkebjarke.tally.totp

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpMultiFactor
import dk.bjarkebjarke.tally.secondfactor.SecondFactorViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Turning two-step verification off (AUTH-09.4, AUTH-09.5): [opened] learns whether the account is offered it (a
 * password account, not a Google one, which asks Firebase nothing) and whether it is on. [turnOff] removes the
 * factor; without a recent sign-in with a code Firebase answers [TotpTurnOffError.RecentLoginRequired] and it stays
 * on, so the screen sends the user through sign-in and its code step first.
 */
@HiltViewModel
class TotpTurnOffViewModel
    @Inject
    constructor(
        private val factor: TotpMultiFactor,
        private val profiles: AccountProfiles,
    ) : ViewModel() {
        private val state = MutableStateFlow(TotpTurnOffUiState())
        val uiState: StateFlow<TotpTurnOffUiState> = state.asStateFlow()

        /** Account is shown: asks whether the factor is on, for a password account only. */
        fun opened() {
            val offered = profiles.current().hasPassword
            state.update { it.copy(offered = offered, on = offered && it.on, error = null) }
            if (!offered) return
            viewModelScope.launch {
                val on = factor.isEnrolled()
                state.update { it.copy(on = on) }
            }
        }

        fun turnOff() {
            val current = state.value
            if (!current.offered || !current.on || current.busy) return
            state.update { it.copy(busy = true, error = null) }
            viewModelScope.launch {
                val answer = factor.unenroll()
                state.update {
                    when (answer) {
                        TotpAnswer.Done -> it.copy(busy = false, on = false, turnedOff = true)
                        TotpAnswer.NotSignedIn -> it.copy(busy = false, expired = true)
                        else -> it.copy(busy = false, error = answer.error())
                    }
                }
            }
        }

        /** Whoever followed [TotpTurnOffUiState.turnedOff] has said so: the flag is spent. */
        fun turnedOffShown() = state.update { it.copy(turnedOff = false) }

        /** The user was sent back to start again, for [TotpTurnOffUiState.expired]: the flag is spent. */
        fun expiredShown() = state.update { it.copy(expired = false) }
    }

/** A refused enrollment or a wrong code cannot come from a turn-off; they show the general failure. */
private fun TotpAnswer.error(): TotpTurnOffError =
    when (this) {
        TotpAnswer.TooManyAttempts -> TotpTurnOffError.TooManyAttempts
        TotpAnswer.NoConnection -> TotpTurnOffError.NeedsConnection
        TotpAnswer.RecentLoginRequired -> TotpTurnOffError.RecentLoginRequired
        else -> TotpTurnOffError.Failed
    }

enum class TotpTurnOffError { TooManyAttempts, NeedsConnection, RecentLoginRequired, Failed }

data class TotpTurnOffUiState(
    /** True for a password account; a Google account is not offered two-step verification (AUTH-09.5). */
    val offered: Boolean = false,
    /** The user has a TOTP factor on. */
    val on: Boolean = false,
    /** Firebase is working: the button waits. */
    val busy: Boolean = false,
    val error: TotpTurnOffError? = null,
    /** The factor is off: Account follows with a message. */
    val turnedOff: Boolean = false,
    /** Nobody is signed in any more: the user starts again from the start. */
    val expired: Boolean = false,
)

/** The view models of two-step verification that the account screens host: turning it on and off, the code screen. */
class TwoStepModels(
    val enrol: TotpEnrolViewModel,
    val turnOff: TotpTurnOffViewModel,
    val code: SecondFactorViewModel,
)
