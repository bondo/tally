package dk.bjarkebjarke.tally

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.text.input.ImeAction
import dk.bjarkebjarke.tally.account.ChangePasswordEdits
import dk.bjarkebjarke.tally.account.ChangePasswordScreen
import dk.bjarkebjarke.tally.account.ChangePasswordUiState
import dk.bjarkebjarke.tally.household.HouseholdScreen
import dk.bjarkebjarke.tally.household.HouseholdUiState
import dk.bjarkebjarke.tally.secondfactor.SecondFactorScreen
import dk.bjarkebjarke.tally.secondfactor.SecondFactorUiState
import dk.bjarkebjarke.tally.signin.CreateAccountEdits
import dk.bjarkebjarke.tally.signin.CreateAccountScreen
import dk.bjarkebjarke.tally.signin.CreateAccountUiState
import dk.bjarkebjarke.tally.signin.EmailSignInActions
import dk.bjarkebjarke.tally.signin.EmailSignInEdits
import dk.bjarkebjarke.tally.signin.EmailSignInError
import dk.bjarkebjarke.tally.signin.EmailSignInScreen
import dk.bjarkebjarke.tally.signin.EmailSignInUiState
import dk.bjarkebjarke.tally.signin.ResetPasswordEdits
import dk.bjarkebjarke.tally.signin.ResetPasswordScreen
import dk.bjarkebjarke.tally.signin.ResetPasswordUiState
import dk.bjarkebjarke.tally.totp.TotpEnrolEdits
import dk.bjarkebjarke.tally.totp.TotpEnrolScreen
import dk.bjarkebjarke.tally.totp.TotpEnrolStep
import dk.bjarkebjarke.tally.totp.TotpEnrolUiState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// trace: M2-118

/**
 * M2-118 (review U-06): the keyboard's Done key does what the main button does, once, and nothing while the form is
 * busy. Each form's submit turns it busy, as its view model does, so the second Done meets a busy form. The Done that
 * sends also hides the keyboard, so it does not cover the answer.
 */
@RunWith(RobolectricTestRunner::class)
class FormsDoneKeyTest {
    @get:Rule
    val compose = createComposeRule()

    private var busy by mutableStateOf(false)
    private var sent = 0

    private var hidden = 0

    private val keyboard =
        object : SoftwareKeyboardController {
            override fun show() = Unit

            override fun hide() {
                hidden++
            }
        }

    private val submit = {
        sent++
        busy = true
    }

    private fun show(form: @Composable () -> Unit) =
        compose.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                TallyTheme(false) { form() }
            }
        }

    private fun pressDone() {
        compose.onNode(hasImeAction(ImeAction.Done)).performImeAction()
        compose.waitForIdle()
    }

    private fun assertDoneSendsOnce(form: @Composable () -> Unit) {
        show(form)
        pressDone()
        sent shouldBe 1
        hidden shouldBe 1
        pressDone()
        sent shouldBe 1
    }

    @Test
    fun signIn() = assertDoneSendsOnce { SignIn(EmailSignInUiState(busy = busy)) }

    @Test
    fun signInDoesNothingAfterTooManyAttempts() {
        show { SignIn(EmailSignInUiState(error = EmailSignInError.TooManyAttempts)) }
        pressDone()
        sent shouldBe 0
        hidden shouldBe 1
    }

    @Test
    fun createAccount() =
        assertDoneSendsOnce {
            CreateAccountScreen(CreateAccountUiState(busy = busy), {}, CreateAccountEdits({}, {}, {}, {}, submit))
        }

    @Test
    fun resetPassword() =
        assertDoneSendsOnce {
            ResetPasswordScreen(ResetPasswordUiState(busy = busy), {}, ResetPasswordEdits({}, submit))
        }

    @Test
    fun changePassword() =
        assertDoneSendsOnce {
            ChangePasswordScreen(ChangePasswordUiState(busy = busy), {}, ChangePasswordEdits({}, {}, {}, {}, submit))
        }

    @Test
    fun createHousehold() =
        assertDoneSendsOnce {
            HouseholdScreen(
                HouseholdUiState(loaded = true, busy = busy),
                noOpHouseholdActions().copy(onCreate = submit),
            )
        }

    @Test
    fun secondFactor() = assertDoneSendsOnce { SecondFactorScreen(SecondFactorUiState(busy = busy), {}, {}, submit) }

    @Test
    fun turnOnTwoStep() =
        assertDoneSendsOnce {
            TotpEnrolScreen(
                TotpEnrolUiState(step = TotpEnrolStep.Setup, uri = "otpauth://totp/a?secret=JBSWY3DP", busy = busy),
                {},
                TotpEnrolEdits({}, {}, {}, submit),
            )
        }

    @Composable
    private fun SignIn(state: EmailSignInUiState) =
        EmailSignInScreen(state, EmailSignInActions({}), EmailSignInEdits({}, {}, {}, submit))
}
