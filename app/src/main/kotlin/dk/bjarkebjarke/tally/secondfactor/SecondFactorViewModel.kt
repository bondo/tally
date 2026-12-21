package dk.bjarkebjarke.tally.secondfactor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.session.SecondFactor
import dk.bjarkebjarke.tally.domain.session.SecondFactorResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The code screen's state (AUTH-09.3, AUTH-04.4, wireframe 31) over [SecondFactor.submit]: [verify] leaves a field
 * error for a wrong code (anything but six digits too), the try-again-later message for too many attempts, or one
 * other error under the field. Editing the code clears its errors, so the user can try again after "try again later"
 * and the server decides whether they may. A code edited while the check runs gets no field error, as the answer was
 * not for its new text. Once accepted ([SecondFactorUiState.done]) or when nothing waits for a code any more
 * ([SecondFactorUiState.expired]) the code is emptied and the flag is set until [doneShown] or [expiredShown]; the code
 * is never kept in a saved state.
 */
@HiltViewModel
class SecondFactorViewModel
    @Inject
    constructor(
        private val secondFactor: SecondFactor,
    ) : ViewModel() {
        private val state = MutableStateFlow(SecondFactorUiState())
        val uiState: StateFlow<SecondFactorUiState> = state.asStateFlow()
        private var check: Job? = null

        fun codeChanged(code: String) = state.update { it.copy(code = code, codeWrong = false, error = null) }

        fun verify() {
            val submitted = state.value
            if (submitted.busy) return
            state.update { it.copy(busy = true, codeWrong = false, error = null) }
            check =
                viewModelScope.launch {
                    val result = secondFactor.submit(submitted.code)
                    state.update { it.finished(result, submitted) }
                }
        }

        /**
         * A code step starts: what an earlier one left (an answer that came after Back, a check that still runs) is
         * dropped, so it cannot answer this step, also on another host.
         */
        fun reset() {
            check?.cancel()
            check = null
            state.value = SecondFactorUiState()
        }

        /** Whoever followed [SecondFactorUiState.done] has said so: the flag is spent. */
        fun doneShown() = state.update { it.copy(done = false) }

        /** The user was sent back to start again, for [SecondFactorUiState.expired]: the flag is spent. */
        fun expiredShown() = state.update { it.copy(expired = false) }
    }

private fun SecondFactorUiState.finished(
    result: SecondFactorResult,
    submitted: SecondFactorUiState,
): SecondFactorUiState =
    when (result) {
        SecondFactorResult.Done -> SecondFactorUiState(done = true)
        SecondFactorResult.Expired -> SecondFactorUiState(expired = true)
        SecondFactorResult.WrongCode -> copy(busy = false, codeWrong = code == submitted.code)
        SecondFactorResult.TooManyAttempts -> copy(busy = false, error = SecondFactorError.TooManyAttempts)
        SecondFactorResult.NeedsConnection -> copy(busy = false, error = SecondFactorError.NeedsConnection)
        SecondFactorResult.Failed -> copy(busy = false, error = SecondFactorError.Failed)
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

/** The one error under the field that it does not own; a wrong code is [SecondFactorUiState.codeWrong]. */
enum class SecondFactorError { TooManyAttempts, NeedsConnection, Failed }
