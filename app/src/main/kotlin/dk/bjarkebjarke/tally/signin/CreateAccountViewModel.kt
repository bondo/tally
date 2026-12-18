package dk.bjarkebjarke.tally.signin

import androidx.lifecycle.SavedStateHandle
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
import java.util.Locale
import javax.inject.Inject

/**
 * The create-account screen's state (AUTH-05): [createAccount] checks the name, then runs
 * [PasswordAccount.createAccount] with the name saved through [ProfileRepository] as its saveName step, so only a new
 * account saves one (R1-02).
 * Editing a field clears its error. [CreateAccountUiState.checkYourEmail] is set for a new account and for an email
 * that has one alike (AUTH-10), with the form emptied, as the sign-in view model does, because the view model
 * outlives this entry; the "check your email" screen (M1-17) reads it and calls [checkYourEmailShown]. The typed name
 * and email survive process death in [savedState]; the password never does (R1-02).
 */
@HiltViewModel
class CreateAccountViewModel
    @Inject
    constructor(
        private val account: PasswordAccount,
        private val profiles: ProfileRepository,
        private val savedState: SavedStateHandle,
    ) : ViewModel() {
        private val state =
            MutableStateFlow(
                CreateAccountUiState(
                    name = savedState[NAME_KEY] ?: "",
                    email = savedState[EMAIL_KEY] ?: "",
                ),
            )
        val uiState: StateFlow<CreateAccountUiState> = state.asStateFlow()

        /** Bumped by [checkYourEmailShown]: a sign-up that answers after it belongs to an earlier screen (#1031). */
        private var screen = 0

        /** The [screen] of the sign-up that is running. */
        private var busyOn = 0

        fun nameChanged(name: String) {
            savedState[NAME_KEY] = name
            state.update { it.copy(name = name, nameError = null) }
        }

        fun emailChanged(email: String) {
            savedState[EMAIL_KEY] = email
            state.update { it.copy(email = email, emailInvalid = false, error = null) }
        }

        fun passwordChanged(password: String) =
            state.update { it.copy(password = password, passwordTooShort = false, error = null) }

        fun togglePasswordVisible() = state.update { it.copy(passwordVisible = !it.passwordVisible) }

        fun createAccount() {
            val current = state.value
            // A sign-up left behind by Sign out does not block the next one (#1031, R1-01).
            if (current.busy && busyOn == screen) return
            val nameError = Validation.name(current.name)
            if (nameError != null) {
                state.update { it.copy(nameError = nameError, error = null) }
                return
            }
            state.update { it.copy(busy = true, error = null) }
            val startedOn = screen
            busyOn = startedOn
            viewModelScope.launch {
                val result =
                    account.createAccount(current.email, current.password) {
                        profiles.saveName(Validation.normalizedName(current.name))
                    }
                if (startedOn != screen) {
                    // Signed out while it ran: its flag would show Check your email over the sign-in flow (#1031).
                    // A later sign-up owns the state; otherwise only the busy mark and the flag go; the fields stay.
                    if (busyOn == startedOn) {
                        state.update { it.copy(busy = false, checkYourEmail = false, checkedEmail = "") }
                    }
                    return@launch
                }
                state.update { it.finished(result, current.email) }
                if (result == SignUpResult.CheckYourEmail) {
                    savedState.remove<String>(NAME_KEY)
                    savedState.remove<String>(EMAIL_KEY)
                }
            }
        }

        /** The "check your email" screen is over: the flag is spent (it is also called when Sign out leaves it). */
        fun checkYourEmailShown() {
            screen++
            state.update { it.copy(checkYourEmail = false, checkedEmail = "") }
        }

        private companion object {
            const val NAME_KEY = "name"
            const val EMAIL_KEY = "email"
        }
    }

private fun CreateAccountUiState.finished(
    result: SignUpResult,
    submittedEmail: String,
): CreateAccountUiState {
    val done = copy(busy = false)
    return when (result) {
        SignUpResult.CheckYourEmail -> checkYourEmailState(submittedEmail)
        SignUpResult.InvalidEmail -> done.copy(emailInvalid = true)
        SignUpResult.PasswordTooShort -> done.copy(passwordTooShort = true)
        SignUpResult.TooManyAttempts -> done.copy(error = CreateAccountError.TooManyAttempts)
        SignUpResult.NeedsConnection -> done.copy(error = CreateAccountError.NeedsConnection)
        SignUpResult.Failed -> done.copy(error = CreateAccountError.Failed)
    }
}

/** The state for "check your email": the form emptied, the address as Firebase keeps it, in memory (R3-01). */
private fun checkYourEmailState(email: String) =
    CreateAccountUiState(checkYourEmail = true, checkedEmail = Validation.normalizedEmail(email).lowercase(Locale.ROOT))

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
    /** The address the "check your email" screen names; memory only, as the flag (R3-01). */
    val checkedEmail: String = "",
)

/** The one error under the form that no field owns. */
enum class CreateAccountError { TooManyAttempts, NeedsConnection, Failed }
