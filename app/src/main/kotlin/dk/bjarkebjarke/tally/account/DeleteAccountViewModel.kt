package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.account.AccountProfiles
import dk.bjarkebjarke.tally.domain.account.DeleteAccount
import dk.bjarkebjarke.tally.domain.account.DeleteAccountCheck
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The Delete account dialogs' state (AUTH-04, wireframes 19 and 38); the behaviour follows in the next commit. */
@HiltViewModel
class DeleteAccountViewModel
    @Inject
    constructor(
        private val deleteAccount: DeleteAccount,
        private val profiles: AccountProfiles,
    ) : ViewModel() {
        private val state = MutableStateFlow(DeleteAccountUiState())
        val uiState: StateFlow<DeleteAccountUiState> = state.asStateFlow()

        fun start() {
            viewModelScope.launch {
                val step =
                    when (deleteAccount.check()) {
                        DeleteAccountCheck.Confirm -> DeleteAccountStep.Confirm
                        DeleteAccountCheck.TransferFirst -> DeleteAccountStep.TransferFirst
                        else -> DeleteAccountStep.None
                    }
                state.update { it.copy(step = step) }
            }
        }

        fun cancel() = state.update { DeleteAccountUiState() }

        fun confirm() =
            state.update { it.copy(step = if (profiles.current().hasPassword) DeleteAccountStep.Password else it.step) }

        fun passwordChanged(password: String) = state.update { it.copy(password = password) }

        fun togglePasswordVisible() = state.update { it.copy(passwordVisible = !it.passwordVisible) }

        // The run and the error handling follow in the next commit.
        fun submitPassword() = Unit

        fun errorShown() = Unit
    }

/** Which dialog shows: none, transfer first (wireframe 38), the confirm (wireframe 19) or the password prompt. */
enum class DeleteAccountStep { None, TransferFirst, Confirm, Password }

/** What a run that ended without its end shows; a wrong password is [DeleteAccountUiState.passwordWrong]. */
enum class DeleteAccountError { WrongAccount, SignInAgain, TooManyAttempts, NeedsConnection, Failed }

data class DeleteAccountUiState(
    val step: DeleteAccountStep = DeleteAccountStep.None,
    /** The check or the deletion runs: every button waits. */
    val busy: Boolean = false,
    val password: String = "",
    val passwordVisible: Boolean = false,
    /** The password was refused (or is empty): its field error. */
    val passwordWrong: Boolean = false,
    val error: DeleteAccountError? = null,
)
