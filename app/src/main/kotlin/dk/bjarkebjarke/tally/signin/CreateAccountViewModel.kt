package dk.bjarkebjarke.tally.signin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.Validation
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.SignUpResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The create-account screen's state (AUTH-05): [createAccount] checks the name, then runs
 * [PasswordAccount.createAccount] with the name saved through [ProfileRepository] as its saveName step, so only a new
 * account saves one (R1-02).
 * Editing a field clears its error. [CreateAccountUiState.checkYourEmail] is set for a new account and for an email
 * that has one alike (AUTH-10); the "check your email" screen (M1-17) reads it.
 */
@HiltViewModel
class CreateAccountViewModel
    @Inject
    constructor(
        private val account: PasswordAccount,
        private val profiles: ProfileRepository,
    ) : ViewModel() {
        private val state = MutableStateFlow(CreateAccountUiState())
        val uiState: StateFlow<CreateAccountUiState> = state.asStateFlow()

        fun nameChanged(name: String) = state.update { it.copy(name = name, nameError = null) }

        fun emailChanged(email: String) = state.update { it.copy(email = email, emailInvalid = false, error = null) }

        fun passwordChanged(password: String) =
            state.update { it.copy(password = password, passwordTooShort = false, error = null) }

        fun togglePasswordVisible() = state.update { it.copy(passwordVisible = !it.passwordVisible) }

        fun createAccount() {
            val current = state.value
            if (current.busy) return
            val nameError = Validation.name(current.name)
            if (nameError != null) {
                state.update { it.copy(nameError = nameError, error = null) }
                return
            }
            state.update { it.copy(busy = true, error = null) }
            viewModelScope.launch {
                val result =
                    account.createAccount(current.email, current.password) {
                        profiles.saveName(Validation.normalizedName(current.name))
                    }
                state.update { it.finished(result) }
            }
        }
    }

private fun CreateAccountUiState.finished(result: SignUpResult): CreateAccountUiState {
    val done = copy(busy = false)
    return when (result) {
        SignUpResult.CheckYourEmail -> done.copy(checkYourEmail = true)
        SignUpResult.InvalidEmail -> done.copy(emailInvalid = true)
        SignUpResult.PasswordTooShort -> done.copy(passwordTooShort = true)
        SignUpResult.TooManyAttempts -> done.copy(error = CreateAccountError.TooManyAttempts)
        SignUpResult.NeedsConnection -> done.copy(error = CreateAccountError.NeedsConnection)
        SignUpResult.Failed -> done.copy(error = CreateAccountError.Failed)
    }
}

data class CreateAccountUiState(
    val name: String = "",
    val email: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    /** Firebase is working: "Create account" waits. */
    val busy: Boolean = false,
    val nameError: NameError? = null,
    val emailInvalid: Boolean = false,
    val passwordTooShort: Boolean = false,
    val error: CreateAccountError? = null,
    /** Created, or the email already had an account (AUTH-10): the "check your email" screen follows (M1-17). */
    val checkYourEmail: Boolean = false,
)

/** The one error under the form that no field owns. */
enum class CreateAccountError { TooManyAttempts, NeedsConnection, Failed }
