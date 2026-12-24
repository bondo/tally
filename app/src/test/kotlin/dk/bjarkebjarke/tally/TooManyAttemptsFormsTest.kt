package dk.bjarkebjarke.tally

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.text.input.ImeAction
import dk.bjarkebjarke.tally.secondfactor.SECOND_FACTOR_VERIFY_TAG
import dk.bjarkebjarke.tally.secondfactor.SecondFactorError
import dk.bjarkebjarke.tally.secondfactor.SecondFactorScreen
import dk.bjarkebjarke.tally.secondfactor.SecondFactorUiState
import dk.bjarkebjarke.tally.signin.CREATE_ACCOUNT_BUTTON_TAG
import dk.bjarkebjarke.tally.signin.CreateAccountEdits
import dk.bjarkebjarke.tally.signin.CreateAccountError
import dk.bjarkebjarke.tally.signin.CreateAccountScreen
import dk.bjarkebjarke.tally.signin.CreateAccountUiState
import dk.bjarkebjarke.tally.signin.ResetPasswordEdits
import dk.bjarkebjarke.tally.signin.ResetPasswordError
import dk.bjarkebjarke.tally.signin.ResetPasswordScreen
import dk.bjarkebjarke.tally.signin.ResetPasswordUiState
import dk.bjarkebjarke.tally.signin.SEND_LINK_BUTTON_TAG
import dk.bjarkebjarke.tally.totp.TOTP_TURN_ON_TAG
import dk.bjarkebjarke.tally.totp.TotpEnrolEdits
import dk.bjarkebjarke.tally.totp.TotpEnrolError
import dk.bjarkebjarke.tally.totp.TotpEnrolScreen
import dk.bjarkebjarke.tally.totp.TotpEnrolStep
import dk.bjarkebjarke.tally.totp.TotpEnrolUiState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M2-218.1.1

/**
 * Wireframe 25 on the other forms that can get "Too many attempts": the card takes the error line's place, and the main
 * button and the keyboard's Done wait while it shows. Any other error leaves both working.
 */
@RunWith(RobolectricTestRunner::class)
class TooManyAttemptsFormsTest {
    @get:Rule
    val compose = createComposeRule()

    private var sent = 0
    private val submit: () -> Unit = { sent++ }

    private val politeCard =
        SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite) and
            hasAnyDescendant(hasText(TOO_MANY))

    private fun show(form: @Composable () -> Unit) = compose.setContent { TallyTheme(false) { form() } }

    private fun assertBlocked(
        buttonTag: String,
        form: @Composable () -> Unit,
    ) {
        show(form)
        // The card, not the plain line: its live region holds the text.
        compose.onAllNodes(politeCard).assertCountEquals(1)
        compose.onAllNodes(hasText(TOO_MANY)).assertCountEquals(1)
        compose.onNodeWithTag(buttonTag).assertIsNotEnabled()
        compose.onNode(hasImeAction(ImeAction.Done)).performImeAction()
        compose.waitForIdle()
        sent shouldBe 0
    }

    private fun assertOpen(
        buttonTag: String,
        form: @Composable () -> Unit,
    ) {
        show(form)
        compose.onAllNodes(politeCard).assertCountEquals(0)
        compose.onNodeWithTag(buttonTag).assertIsEnabled()
        compose.onNode(hasImeAction(ImeAction.Done)).performImeAction()
        compose.waitForIdle()
        sent shouldBe 1
    }

    @Composable
    private fun CodeStep(error: SecondFactorError) =
        SecondFactorScreen(SecondFactorUiState(code = "482193", error = error), {}, {}, submit)

    @Composable
    private fun CreateAccount(error: CreateAccountError) =
        CreateAccountScreen(CreateAccountUiState(error = error), {}, CreateAccountEdits({}, {}, {}, {}, submit))

    @Composable
    private fun ResetPassword(error: ResetPasswordError) =
        ResetPasswordScreen(ResetPasswordUiState(error = error), {}, ResetPasswordEdits({}, submit))

    @Composable
    private fun TwoStepSetup(error: TotpEnrolError) =
        TotpEnrolScreen(
            TotpEnrolUiState(
                step = TotpEnrolStep.Setup,
                uri = "otpauth://totp/a?secret=JBSWY3DP",
                error = error,
            ),
            {},
            TotpEnrolEdits({}, {}, {}, submit),
        )

    // trace: M2-218.1.1 AUTH-09.3
    @Test
    @Config(qualifiers = "en")
    fun theCodeStepShowsTheCardAndWaits() =
        assertBlocked(SECOND_FACTOR_VERIFY_TAG) { CodeStep(SecondFactorError.TooManyAttempts) }

    @Test
    @Config(qualifiers = "en")
    fun theCodeStepStaysOpenAfterAnotherError() =
        assertOpen(SECOND_FACTOR_VERIFY_TAG) { CodeStep(SecondFactorError.NeedsConnection) }

    @Test
    @Config(qualifiers = "en")
    fun createAccountShowsTheCardAndWaits() =
        assertBlocked(CREATE_ACCOUNT_BUTTON_TAG) { CreateAccount(CreateAccountError.TooManyAttempts) }

    @Test
    @Config(qualifiers = "en")
    fun createAccountStaysOpenAfterAnotherError() =
        assertOpen(CREATE_ACCOUNT_BUTTON_TAG) { CreateAccount(CreateAccountError.NeedsConnection) }

    @Test
    @Config(qualifiers = "en")
    fun resetPasswordShowsTheCardAndWaits() =
        assertBlocked(SEND_LINK_BUTTON_TAG) { ResetPassword(ResetPasswordError.TooManyAttempts) }

    @Test
    @Config(qualifiers = "en")
    fun resetPasswordStaysOpenAfterAnotherError() =
        assertOpen(SEND_LINK_BUTTON_TAG) { ResetPassword(ResetPasswordError.NeedsConnection) }

    @Test
    @Config(qualifiers = "en")
    fun twoStepSetupShowsTheCardAndWaits() =
        assertBlocked(TOTP_TURN_ON_TAG) { TwoStepSetup(TotpEnrolError.TooManyAttempts) }

    @Test
    @Config(qualifiers = "en")
    fun twoStepSetupStaysOpenAfterAnotherError() =
        assertOpen(TOTP_TURN_ON_TAG) { TwoStepSetup(TotpEnrolError.NeedsConnection) }

    @Test
    @Config(qualifiers = "en")
    fun theTwoStepWarningDialogKeepsItsLine() {
        show { TotpEnrolScreen(TotpEnrolUiState(error = TotpEnrolError.TooManyAttempts), {}, NO_EDITS) }
        compose.onNodeWithText(TOO_MANY).assertExists()
        compose.onAllNodes(politeCard).assertCountEquals(0)
        compose.onNodeWithText("Continue").assertIsEnabled()
    }

    private companion object {
        val NO_EDITS = TotpEnrolEdits({}, {}, {}, {})

        const val TOO_MANY = "Too many attempts, try again later"
    }
}
