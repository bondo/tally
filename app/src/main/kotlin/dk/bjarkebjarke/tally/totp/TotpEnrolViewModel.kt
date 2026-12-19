package dk.bjarkebjarke.tally.totp

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.session.TotpMultiFactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

/** Wireframes 29 and 30 (AUTH-09.1, AUTH-09.2); the behaviour follows in the next commit. */
@HiltViewModel
class TotpEnrolViewModel
    @Inject
    constructor(
        private val factor: TotpMultiFactor,
        private val profiles: AccountProfiles,
    ) : ViewModel() {
        private val state = MutableStateFlow(TotpEnrolUiState())
        val uiState: StateFlow<TotpEnrolUiState> = state.asStateFlow()

        init {
            check(factor !== profiles)
        }

        fun continueFromWarning() = Unit

        fun cancelled() = Unit

        fun closedShown() = Unit

        fun codeChanged(code: String) = state.update { it.copy(code = code) }

        fun turnOn() = Unit

        fun doneShown() = Unit

        fun expiredShown() = Unit

        fun closed() = Unit
    }

enum class TotpEnrolStep { Warning, Setup }

enum class TotpEnrolError { TooManyAttempts, NeedsConnection, RecentLoginRequired, EnrollmentRefused, Failed }

data class TotpEnrolUiState(
    val offered: Boolean = true,
    val step: TotpEnrolStep = TotpEnrolStep.Warning,
    val uri: String = "",
    val key: String = "",
    val code: String = "",
    val busy: Boolean = false,
    val codeWrong: Boolean = false,
    val error: TotpEnrolError? = null,
    val done: Boolean = false,
    val closed: Boolean = false,
    val expired: Boolean = false,
)
