package dk.bjarkebjarke.tally.totp

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.session.TotpMultiFactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/** Turning two-step verification off (AUTH-09.4, AUTH-09.5); the behaviour follows in the next commit. */
@HiltViewModel
class TotpTurnOffViewModel
    @Inject
    constructor(
        private val factor: TotpMultiFactor,
        private val profiles: AccountProfiles,
    ) : ViewModel() {
        private val state = MutableStateFlow(TotpTurnOffUiState())
        val uiState: StateFlow<TotpTurnOffUiState> = state.asStateFlow()

        init {
            check(factor !== profiles)
        }

        fun opened() = Unit

        fun turnOff() = Unit

        fun turnedOffShown() = Unit

        fun expiredShown() = Unit
    }

enum class TotpTurnOffError { TooManyAttempts, NeedsConnection, RecentLoginRequired, Failed }

data class TotpTurnOffUiState(
    val offered: Boolean = false,
    val on: Boolean = false,
    val busy: Boolean = false,
    val error: TotpTurnOffError? = null,
    val turnedOff: Boolean = false,
    val expired: Boolean = false,
)
