package dk.bjarkebjarke.tally.signin

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.TallyTheme
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M1-142 AUTH-08.1

/** M1-142 (AUTH-08, AUTH-10, wireframe 28): the reset password screen in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class ResetPasswordScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var back = 0
    private var sent = 0
    private val emails = mutableListOf<String>()

    private fun show(state: ResetPasswordUiState = ResetPasswordUiState()) =
        compose.setContent {
            TallyTheme(false) {
                ResetPasswordScreen(state, { back++ }, ResetPasswordEdits({ emails += it }, { sent++ }))
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun english() {
        show()
        compose.onNodeWithText("Reset password").assertExists()
        compose.onNodeWithText("Enter your email. We will send a link to choose a new password.").assertExists()
        compose.onNodeWithText("Email").assertExists()
        compose.onNodeWithText("Send link").assertHasClickAction()
        compose.onNodeWithContentDescription("Back").assertHasClickAction()
    }

    @Test
    @Config(qualifiers = "da")
    fun danish() {
        show()
        compose.onNodeWithText("Nulstil adgangskode").assertExists()
        compose.onNodeWithText("Skriv din e-mail. Vi sender et link, så du kan vælge en ny adgangskode.").assertExists()
        compose.onNodeWithText("E-mail").assertExists()
        compose.onNodeWithText("Send link").assertHasClickAction()
        compose.onNodeWithContentDescription("Tilbage").assertHasClickAction()
    }

    @Test
    @Config(qualifiers = "en")
    fun theSentMessageShowsOnlyOnceSent() {
        show(ResetPasswordUiState(email = "sam@example.com", sent = true))
        compose.onNodeWithText(SENT_EN).assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun noSentMessageBeforeSending() {
        show()
        compose.onNodeWithText(SENT_EN).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun theSentMessageInDanish() {
        show(ResetPasswordUiState(email = "sam@example.com", sent = true))
        compose
            .onNodeWithText("Hvis der findes en konto til denne e-mail, har vi sendt en e-mail med et link.")
            .assertExists()
    }

    private fun assertError(
        error: ResetPasswordError,
        line: String,
    ) {
        show(ResetPasswordUiState(error = error))
        compose.onNodeWithText(line).assertExists()
        compose.onNodeWithText(SENT_EN).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun invalidEmailShowsAFieldError() = assertError(ResetPasswordError.InvalidEmail, "Enter a valid email address.")

    @Test
    @Config(qualifiers = "en")
    fun tooManyAttemptsShowsItsLine() =
        assertError(ResetPasswordError.TooManyAttempts, "Too many attempts, try again later")

    @Test
    @Config(qualifiers = "en")
    fun needsConnectionShowsItsLine() = assertError(ResetPasswordError.NeedsConnection, "This needs a connection")

    @Test
    @Config(qualifiers = "en")
    fun failedShowsItsLine() = assertError(ResetPasswordError.Failed, "Something went wrong. Try again.")

    @Test
    @Config(qualifiers = "da")
    fun invalidEmailInDanish() = assertError(ResetPasswordError.InvalidEmail, "Skriv en gyldig e-mailadresse.")

    @Test
    @Config(qualifiers = "en")
    fun typingAndSendReachTheCallbacks() {
        show()
        compose.onNode(hasSetTextAction()).performTextInput("sam@example.com")
        emails shouldBe listOf("sam@example.com")
        compose.onNodeWithText("Send link").performClick()
        sent shouldBe 1
        compose.onNodeWithContentDescription("Back").performClick()
        back shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun sendWaitsWhileBusy() {
        show(ResetPasswordUiState(busy = true))
        compose.onNodeWithTag(SEND_LINK_BUTTON_TAG).assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "en")
    fun sendIsEnabledOtherwise() {
        show()
        compose.onNodeWithTag(SEND_LINK_BUTTON_TAG).assertIsEnabled()
    }

    // R1-02: only an invalid email marks the field.
    private val fieldHasError = SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)

    @Test
    @Config(qualifiers = "en")
    fun invalidEmailMarksTheField() {
        show(ResetPasswordUiState(error = ResetPasswordError.InvalidEmail))
        compose.onNode(hasSetTextAction()).assert(fieldHasError)
    }

    @Test
    @Config(qualifiers = "en")
    fun otherErrorsLeaveTheFieldUnmarked() {
        show(ResetPasswordUiState(error = ResetPasswordError.NeedsConnection))
        compose.onNode(hasSetTextAction()).assert(!fieldHasError)
    }

    // R1-01: TalkBack announces the outcome of Send link.
    private val hasLiveRegion = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    @Test
    @Config(qualifiers = "en")
    fun theErrorTextIsAPoliteLiveRegion() {
        show(ResetPasswordUiState(error = ResetPasswordError.NeedsConnection))
        compose.onNodeWithText("This needs a connection").assert(hasLiveRegion)
        compose.onAllNodes(hasLiveRegion).assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "en")
    fun theSentCardIsAPoliteLiveRegion() {
        show(ResetPasswordUiState(email = "sam@example.com", sent = true))
        compose.onAllNodes(hasLiveRegion).assertCountEquals(1)
        compose.onNode(hasLiveRegion and hasAnyDescendant(hasText(SENT_EN))).assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun noLiveRegionInTheInitialState() {
        show()
        compose.onAllNodes(hasLiveRegion).assertCountEquals(0)
    }

    private fun SemanticsNodeInteraction.errorText(): String? =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error)

    // M1-197: TalkBack says the field's error semantics, so it carries the visible message, not "Invalid input".
    @Test
    @Config(qualifiers = "en")
    fun theEmailFieldsErrorSemanticsCarriesTheVisibleMessage() {
        show(ResetPasswordUiState(error = ResetPasswordError.InvalidEmail))
        compose.onAllNodes(hasSetTextAction())[0].errorText() shouldBe "Enter a valid email address."
    }

    @Test
    @Config(qualifiers = "da")
    fun theErrorSemanticsIsInDanishToo() {
        show(ResetPasswordUiState(error = ResetPasswordError.InvalidEmail))
        compose.onAllNodes(hasSetTextAction())[0].errorText() shouldBe "Skriv en gyldig e-mailadresse."
    }

    @Test
    @Config(qualifiers = "en")
    fun noErrorLeavesTheFieldWithoutErrorSemantics() {
        show()
        compose.onAllNodes(hasSetTextAction())[0].errorText() shouldBe null
    }

    @Test
    @Config(qualifiers = "en")
    fun aConnectionErrorLeavesTheFieldWithoutErrorSemantics() {
        show(ResetPasswordUiState(error = ResetPasswordError.NeedsConnection))
        compose.onAllNodes(hasSetTextAction())[0].errorText() shouldBe null
    }

    private companion object {
        const val SENT_EN = "If an account exists for this email, we sent an email with a link."
    }
}
