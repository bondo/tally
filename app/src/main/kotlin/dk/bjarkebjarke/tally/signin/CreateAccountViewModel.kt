package dk.bjarkebjarke.tally.signin

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.Validation
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.SessionState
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
 * [PasswordAccount.createAccount] with the name saved through [ProfileRepository] as its saveName step, so only a
 * signed-in account saves one (R1-02). The typed password of an account the email has signs in to it (AUTH-05.8), and
 * the form then stays busy, or asks for the code step ([CreateAccountUiState.secondFactorNeeded]).
 * Editing a field clears its error. [CreateAccountUiState.checkYourEmail] is set for a new account and for an email
 * that has one alike (AUTH-10), with the form emptied, because the view model outlives this entry; the "check your
 * email" screen (M1-17) reads it and calls [checkYourEmailShown]. The typed name
 * and email survive process death in [savedState]; the password never does (R1-02). A signed-in session leaves the form
 * until the app leaves sign-in ([screenLeft]) or the session ends, and [opened] drops all of it but the email (ADR
 * 0005).
 */
@HiltViewModel
class CreateAccountViewModel
    @Inject
    constructor(
        private val account: PasswordAccount,
        private val profiles: ProfileRepository,
        session: SessionState,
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

        /** A signed-in form's name and email are not saved: they must not come back after a sign-out. */
        private var signedIn = false

        init {
            viewModelScope.launch {
                session.signedIn().collect { now ->
                    val ended = signedIn && !now
                    signedIn = now
                    if (now) removeSaved()
                    if (ended) screenLeft()
                }
            }
        }

        /** Bumped by [screenLeft]: a sign-up that answers after it belongs to an earlier screen (#1031). */
        private var screen = 0

        /**
         * The screen was opened (ADR 0005): the form it was left with goes, but for the typed email. A sign-up that
         * still runs keeps its state.
         */
        fun opened() {
            if (!state.value.busy) emptyForm(keptEmail = state.value.email)
        }

        fun nameChanged(name: String) {
            if (!signedIn) savedState[NAME_KEY] = name
            state.update { it.copy(name = name, nameError = null, error = null) }
        }

        fun emailChanged(email: String) {
            if (!signedIn) savedState[EMAIL_KEY] = email
            state.update { it.copy(email = email, emailInvalid = false, error = null) }
        }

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
            val startedOn = screen
            viewModelScope.launch {
                val result =
                    account.createAccount(current.email, current.password) { onlyIfNone ->
                        val name = Validation.normalizedName(current.name)
                        if (onlyIfNone) profiles.saveNameIfNone(name) else profiles.saveName(name)
                    }
                // Signed out while it ran: Sign out already emptied the form and freed the button, and this answer
                // belongs to the signed-out user, so it changes nothing (#1031).
                if (startedOn != screen) return@launch
                state.update { it.finished(result, current.email) }
                if (result == SignUpResult.CheckYourEmail) removeSaved()
            }
        }

        /** The code step has been shown for [CreateAccountUiState.secondFactorNeeded]; it is spent once. */
        fun secondFactorShown() = state.update { it.copy(secondFactorNeeded = false) }

        /**
         * The "check your email" screen is over: the flag is spent. Also called when Sign out leaves it, and then the
         * form is emptied and the button freed, whatever sign-up still runs.
         */
        fun checkYourEmailShown() = screenLeft()

        /** The app left sign-in, or the session ended: the form goes, and a sign-up still running is for no screen. */
        fun screenLeft() {
            screen++
            removeSaved()
            state.update { CreateAccountUiState() }
        }

        private fun removeSaved() {
            savedState.remove<String>(NAME_KEY)
            savedState.remove<String>(EMAIL_KEY)
        }

        private fun emptyForm(keptEmail: String) {
            savedState.remove<String>(NAME_KEY)
            if (keptEmail.isEmpty()) savedState.remove<String>(EMAIL_KEY)
            state.update {
                CreateAccountUiState(
                    email = keptEmail,
                    busy = it.busy,
                    checkYourEmail = it.checkYourEmail,
                    checkedEmail = it.checkedEmail,
                    secondFactorNeeded = it.secondFactorNeeded,
                )
            }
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

        // Busy until the app has left sign-in (M2-367); no flag, or "check your email" would show after a sign-out.
        SignUpResult.SignedIn -> this

        SignUpResult.SecondFactorNeeded -> CreateAccountUiState(name = name, email = email, secondFactorNeeded = true)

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
    /** Firebase is working, or the sign-in worked and the screen is not left yet: "Create account" waits. */
    val busy: Boolean = false,
    val nameError: NameError? = null,
    val emailInvalid: Boolean = false,
    val passwordTooShort: Boolean = false,
    val error: CreateAccountError? = null,
    /** Created, or the email already had an account (AUTH-10): the "check your email" screen follows (M1-17). */
    val checkYourEmail: Boolean = false,
    /** The address the "check your email" screen names; memory only, as the flag (R3-01). */
    val checkedEmail: String = "",
    /** The email's account has two-step verification and the password was right: the code step follows (AUTH-05.8). */
    val secondFactorNeeded: Boolean = false,
)

/** The one error under the form that no field owns. */
enum class CreateAccountError { TooManyAttempts, NeedsConnection, Failed }
