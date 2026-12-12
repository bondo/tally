package dk.bjarkebjarke.tally.secondfactor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.session.SecondFactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The code screen's state (AUTH-09.3, AUTH-04.4, wireframe 31) over [SecondFactor.submit]: a wrong code is a field
 * error, too many attempts the try-again-later message. M2-49.3.3.
 */
@HiltViewModel
class SecondFactorViewModel
    @Inject
    constructor(
        private val secondFactor: SecondFactor,
    ) : ViewModel() {
        private val state = MutableStateFlow(SecondFactorUiState())
        val uiState: StateFlow<SecondFactorUiState> = state.asStateFlow()

        fun codeChanged(code: String) = state.update { it.copy(code = code) }

        fun verify() {
            viewModelScope.launch { secondFactor.submit(state.value.code) }
        }

        fun doneShown() = Unit

        fun expiredShown() = Unit
    }

data class SecondFactorUiState(
    val code: String = "",
    /** The check runs: "Verify" waits. */
    val busy: Boolean = false,
    /** The code was refused, or is not six digits: its field error. */
    val codeWrong: Boolean = false,
    val error: SecondFactorError? = null,
    /** The code was accepted: whoever follows (sign-in, change password, delete account) goes on. */
    val done: Boolean = false,
    /** Nothing waits for a code any more: the user starts again from where they came. */
    val expired: Boolean = false,
)

/** The one error under the form that the code field does not own. */
enum class SecondFactorError { TooManyAttempts, NeedsConnection, Failed }
