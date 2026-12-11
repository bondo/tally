package dk.bjarkebjarke.tally.signin

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M1-136 AUTH-05.1 AUTH-12.1

/** M1-136 (AUTH-05, AUTH-10, OQ-26, wireframe 26): the create-account screen in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class CreateAccountScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var back = 0
    private var toggled = 0
    private var created = 0
    private val names = mutableListOf<String>()
    private val emails = mutableListOf<String>()
    private val passwords = mutableListOf<String>()

    private fun show(state: CreateAccountUiState = CreateAccountUiState()) =
        compose.setContent {
            TallyTheme(false) {
                CreateAccountScreen(
                    state,
                    { back++ },
                    CreateAccountEdits(
                        { names += it },
                        { emails += it },
                        { passwords += it },
                        { toggled++ },
                        { created++ },
                    ),
                )
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun english() {
        show()
        compose.onNodeWithText("Your name").assertExists()
        compose.onNodeWithText("Your household sees this name. Your email is never shown.").assertExists()
        compose.onNodeWithText("Email").assertExists()
        compose.onNodeWithText("Password").assertExists()
        compose.onNodeWithContentDescription("Show password").assertHasClickAction()
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).assertHasClickAction()
    }

    @Test
    @Config(qualifiers = "da")
    fun danish() {
        show()
        compose.onNodeWithText("Dit navn").assertExists()
        compose.onNodeWithText("Din husstand ser dette navn. Din e-mail vises aldrig.").assertExists()
        compose.onNodeWithText("E-mail").assertExists()
        compose.onNodeWithText("Adgangskode").assertExists()
        compose.onNodeWithContentDescription("Vis adgangskode").assertHasClickAction()
    }

    @Test
    fun theFieldsAndButtonsCallTheirCallbacks() {
        show()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("n")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("e")
        compose.onAllNodes(hasSetTextAction())[2].performTextInput("p")
        compose.onNodeWithContentDescription("Show password").performClick()
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        listOf(names.first(), emails.first(), passwords.first()) shouldBe listOf("n", "e", "p")
        listOf(toggled, created, back) shouldBe listOf(1, 1, 1)
    }

    @Test
    @Config(qualifiers = "en")
    fun theFieldErrorsShowUnderTheirFieldsInEnglish() {
        show(
            CreateAccountUiState(
                nameError = NameError.Empty,
                emailInvalid = true,
                passwordTooShort = true,
            ),
        )
        compose.onNodeWithText("Enter your name").assertExists()
        compose.onNodeWithText("Enter a valid email address").assertExists()
        compose.onNodeWithText("Use at least 12 characters").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun theFieldErrorsShowUnderTheirFieldsInDanish() {
        show(CreateAccountUiState(nameError = NameError.TooLong, emailInvalid = true, passwordTooShort = true))
        compose.onNodeWithText("Brug højst 50 tegn").assertExists()
        compose.onNodeWithText("Skriv en gyldig e-mail").assertExists()
        compose.onNodeWithText("Brug mindst 12 tegn").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun theOneErrorShowsItsText() {
        show(CreateAccountUiState(error = CreateAccountError.NeedsConnection))
        compose.onNodeWithText("This needs a connection").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun theOtherErrorsShowTheirText() {
        show(CreateAccountUiState(error = CreateAccountError.TooManyAttempts))
        compose.onNodeWithText("Too many attempts, try again later").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun aFailureSaysTryAgain() {
        show(CreateAccountUiState(error = CreateAccountError.Failed))
        compose.onNodeWithText("Could not create the account. Try again.").assertExists()
    }

    @Test
    fun noErrorShowsWhenThereIsNone() {
        show()
        compose.onNodeWithText("Enter your name").assertDoesNotExist()
        compose.onNodeWithText("Use at least 12 characters").assertDoesNotExist()
        compose.onNodeWithText("This needs a connection").assertDoesNotExist()
    }

    @Test
    fun theButtonWaitsWhileBusy() {
        show(CreateAccountUiState(busy = true))
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).assertIsNotEnabled()
    }

    @Test
    fun theButtonIsEnabledOtherwise() {
        show()
        compose.onNodeWithTag(CREATE_ACCOUNT_BUTTON_TAG).assertIsEnabled()
    }

    // R1-02: TalkBack announces the form error (no connection, too many attempts, failed).
    @Test
    @Config(qualifiers = "en")
    fun theFormErrorIsAPoliteLiveRegion() {
        show(CreateAccountUiState(error = CreateAccountError.NeedsConnection))
        compose
            .onNodeWithText("This needs a connection")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    }

    private fun SemanticsNodeInteraction.errorText(): String? =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error)

    // M1-197: TalkBack says the field's error semantics, so it carries the visible message, not "Invalid input".
    @Test
    @Config(qualifiers = "en")
    fun eachFieldsErrorSemanticsCarriesItsVisibleMessage() {
        show(CreateAccountUiState(nameError = NameError.Empty, emailInvalid = true, passwordTooShort = true))
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].errorText() shouldBe "Enter your name"
        fields[1].errorText() shouldBe "Enter a valid email address"
        fields[2].errorText() shouldBe "Use at least 12 characters"
    }

    @Test
    @Config(qualifiers = "da")
    fun theErrorSemanticsIsInDanishToo() {
        show(CreateAccountUiState(nameError = NameError.TooLong))
        compose.onAllNodes(hasSetTextAction())[0].errorText() shouldBe "Brug højst 50 tegn"
    }

    @Test
    @Config(qualifiers = "en")
    fun aFieldWithoutAnErrorHasNoErrorSemantics() {
        show(CreateAccountUiState(emailInvalid = true))
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].errorText() shouldBe null
        fields[2].errorText() shouldBe null
    }
}
