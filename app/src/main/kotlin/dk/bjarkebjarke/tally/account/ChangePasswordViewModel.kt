package dk.bjarkebjarke.tally.account

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

/** Stand-in (test-first): the tests describe the behaviour. */
@HiltViewModel
class ChangePasswordViewModel
    @Inject
    constructor(
        @Suppress("unused") private val account: PasswordAccount, // justified: test-first stand-in only
    ) : ViewModel() {
        private val state = MutableStateFlow(ChangePasswordUiState())
        val uiState: StateFlow<ChangePasswordUiState> = state.asStateFlow()

        fun currentPasswordChanged(password: String) = state.update { it.copy(currentPassword = password) }

        fun newPasswordChanged(password: String) = state.update { it.copy(newPassword = password) }

        fun toggleCurrentVisible() = Unit

        fun toggleNewVisible() = Unit

        fun changePassword() = Unit

        fun changedShown() = Unit
    }

data class ChangePasswordUiState(
    val currentPassword: String = "",
    val newPassword: String = "",
    val currentVisible: Boolean = false,
    val newVisible: Boolean = false,
    val busy: Boolean = false,
    val currentWrong: Boolean = false,
    val newTooShort: Boolean = false,
    val error: ChangePasswordError? = null,
    val changed: Boolean = false,
)

enum class ChangePasswordError { TooManyAttempts, NeedsConnection, Failed }
