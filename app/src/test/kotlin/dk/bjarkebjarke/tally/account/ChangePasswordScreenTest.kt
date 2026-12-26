package dk.bjarkebjarke.tally.account

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.drawnText
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.NothingToClear
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M1-22.4 AUTH-11.2
// trace: M2-218

/** M1-22.4 and M1-22.5 (AUTH-11, OQ-26, SYNC-03, wireframe 32): the change password screen and its errors, en, da. */
@RunWith(RobolectricTestRunner::class)
class ChangePasswordScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var back = 0
    private var change = 0
    private val toggled = mutableListOf<String>()
    private val typed = mutableListOf<String>()

    private val isPasswordField = SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)

    private fun show(state: ChangePasswordUiState = ChangePasswordUiState()) =
        compose.setContent {
            TallyTheme(false) {
                ChangePasswordScreen(
                    state,
                    { back++ },
                    ChangePasswordEdits(
                        onCurrent = { typed += "current:$it" },
                        onNew = { typed += "new:$it" },
                        onToggleCurrent = { toggled += "current" },
                        onToggleNew = { toggled += "new" },
                        onChange = { change++ },
                    ),
                )
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun english() {
        show()
        compose.onNodeWithTag(CHANGE_PASSWORD_TITLE_TAG).assert(hasText("Change password"))
        compose.onNodeWithText(NOTE_EN).assertExists()
        compose.onNodeWithText("Current password").assertExists()
        compose.onNodeWithText("New password").assertExists()
        compose.onNodeWithText("At least 12 characters").assertExists()
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).assert(hasText("Change password")).assertHasClickAction()
        compose.onNodeWithContentDescription("Back").assertHasClickAction()
        // Each show button names its field, so TalkBack does not hear two identical buttons.
        compose.onNodeWithContentDescription("Show current password").assertHasClickAction()
        compose.onNodeWithContentDescription("Show new password").assertHasClickAction()
        compose.onAllNodesWithContentDescription("Show password").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "da")
    fun danish() {
        show()
        compose.onNodeWithTag(CHANGE_PASSWORD_TITLE_TAG).assert(hasText("Skift adgangskode"))
        compose
            .onNodeWithText(
                "For at beskytte din konto skal du først logge ind igen med din nuværende adgangskode.",
            ).assertExists()
        compose.onNodeWithText("Nuværende adgangskode").assertExists()
        compose.onNodeWithText("Ny adgangskode").assertExists()
        compose.onNodeWithText("Mindst 12 tegn").assertExists()
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).assert(hasText("Skift adgangskode"))
        compose.onNodeWithContentDescription("Tilbage").assertHasClickAction()
        compose.onNodeWithContentDescription("Vis nuværende adgangskode").assertHasClickAction()
        compose.onNodeWithContentDescription("Vis ny adgangskode").assertHasClickAction()
    }

    @Test
    @Config(qualifiers = "en")
    fun bothPasswordsAreHiddenUntilShown() {
        show(ChangePasswordUiState(currentPassword = "old secret", newPassword = "new secret"))
        // The semantics keep the typed text of a masked field too; what is drawn says it is masked.
        val fields = compose.onAllNodes(hasSetTextAction())
        fields.assertCountEquals(2).assertAll(isPasswordField)
        fields[0].drawnText() shouldBe "\u2022".repeat("old secret".length)
        fields[1].drawnText() shouldBe "\u2022".repeat("new secret".length)
    }

    @Test
    @Config(qualifiers = "en")
    fun eachShownPasswordShowsOnlyItself() {
        show(ChangePasswordUiState(currentPassword = "old secret", newPassword = "new secret", newVisible = true))
        compose.onAllNodes(hasSetTextAction())[0].drawnText() shouldBe "\u2022".repeat("old secret".length)
        compose.onAllNodes(hasSetTextAction())[1].drawnText() shouldBe "new secret"
        compose.onNodeWithContentDescription("Show current password").assertExists()
        compose.onNodeWithContentDescription("Hide new password").assertExists()
        compose.onAllNodesWithContentDescription("Hide current password").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Show new password").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "en")
    fun typingTheButtonsAndBackReachTheCallbacks() {
        show()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("old")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("new")
        // The stateless field hands back its unchanged empty value when it loses focus; only typing is checked.
        typed.filter { it != "current:" && it != "new:" } shouldBe listOf("current:old", "new:new")
        compose.onNodeWithContentDescription("Show new password").performClick()
        compose.onNodeWithContentDescription("Show current password").performClick()
        toggled shouldBe listOf("new", "current")
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).performClick()
        change shouldBe 1
        compose.onNodeWithContentDescription("Back").performClick()
        back shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun changeWaitsWhileBusy() {
        show(ChangePasswordUiState(busy = true))
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "en")
    fun changeIsEnabledOtherwise() {
        show(ChangePasswordUiState(currentPassword = "old secret"))
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).assertIsEnabled()
    }

    // M2-218 (wireframe 25, as sign-in): "too many attempts" blocks the button and Done; no other error does.
    @Test
    @Config(qualifiers = "en")
    fun tooManyAttemptsDisablesTheButtonAndDone() {
        show(ChangePasswordUiState(error = ChangePasswordError.TooManyAttempts))
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).assertIsNotEnabled()
        compose.onAllNodes(hasSetTextAction())[1].performImeAction()
        change shouldBe 0
    }

    @Test
    @Config(qualifiers = "en")
    fun doneSubmitsWithoutThatError() {
        show(ChangePasswordUiState(error = ChangePasswordError.Failed))
        compose.onAllNodes(hasSetTextAction())[1].performImeAction()
        change shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun theOtherErrorsLeaveTheButtonEnabled() {
        var error by mutableStateOf(ChangePasswordError.NeedsConnection)
        compose.setContent {
            TallyTheme(false) {
                ChangePasswordScreen(ChangePasswordUiState(error = error), {}, ChangePasswordEdits({}, {}, {}, {}, {}))
            }
        }
        for (other in ChangePasswordError.entries - ChangePasswordError.TooManyAttempts) {
            error = other
            compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).assertIsEnabled()
        }
    }

    /** The button comes back as on sign-in: editing either field clears the error, and the server decides again. */
    @Test
    @Config(qualifiers = "en")
    fun editingEitherFieldGivesTheButtonBack() {
        val authentication = FakePasswordAuthentication()
        authentication.reauthenticateAnswer = PasswordAnswer.TooManyAttempts
        val viewModel =
            ChangePasswordViewModel(PasswordAccount(FakeConnectivity(), authentication, NothingToClear) { 0L })
        compose.setContent {
            TallyTheme(false) { ChangePasswordRoute(viewModel, {}, {}) }
        }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("old password 1")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("a new password 2")
        for (field in 0..1) {
            compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).assertIsEnabled().performClick()
            compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).assertIsNotEnabled()
            compose.onNodeWithText("Too many attempts, try again later").assertExists()
            compose.onAllNodes(hasSetTextAction())[field].performTextInput("x")
            compose.onNodeWithText("Too many attempts, try again later").assertDoesNotExist()
        }
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).assertIsEnabled()
    }

    private val fieldHasError = SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)
    private val hasLiveRegion = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    @Test
    @Config(qualifiers = "en")
    fun aWrongCurrentPasswordMarksOnlyThatField() {
        show(ChangePasswordUiState(currentWrong = true))
        compose.onNodeWithText("Wrong password.").assertExists()
        compose.onAllNodes(hasSetTextAction())[0].assert(fieldHasError)
        compose.onAllNodes(hasSetTextAction())[1].assert(!fieldHasError)
        compose.onNodeWithText("At least 12 characters").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun aShortNewPasswordMarksOnlyThatFieldAndReplacesTheHint() {
        show(ChangePasswordUiState(newTooShort = true))
        compose.onNodeWithText("Use at least 12 characters").assertExists()
        compose.onNodeWithText("At least 12 characters").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction())[0].assert(!fieldHasError)
        compose.onAllNodes(hasSetTextAction())[1].assert(fieldHasError)
    }

    @Test
    @Config(qualifiers = "da")
    fun theFieldErrorsInDanish() {
        show(ChangePasswordUiState(currentWrong = true, newTooShort = true))
        compose.onNodeWithText("Forkert adgangskode.").assertExists()
        compose.onNodeWithText("Brug mindst 12 tegn").assertExists()
        compose.onAllNodes(hasSetTextAction())[0].errorText() shouldBe "Forkert adgangskode."
        compose.onAllNodes(hasSetTextAction())[1].errorText() shouldBe "Brug mindst 12 tegn"
    }

    /**
     * TalkBack and a field error: Material merges the line under a field into the field's own node, and Compose reads a
     * live region only from a node's own semantics, so a live region on that line would never be heard. The field's
     * error semantics carries the message instead (TalkBack hears it, not Material's "Invalid input").
     */
    @Test
    @Config(qualifiers = "en")
    fun aFieldErrorIsTheFieldsOwnErrorAndNoLiveRegion() {
        show(ChangePasswordUiState(currentWrong = true, newTooShort = true))
        compose.onAllNodes(hasSetTextAction())[0].errorText() shouldBe "Wrong password."
        compose.onAllNodes(hasSetTextAction())[1].errorText() shouldBe "Use at least 12 characters"
        compose.onAllNodes(hasLiveRegion).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "en")
    fun aFieldWithoutAnErrorHasNoErrorSemantics() {
        show(ChangePasswordUiState(currentWrong = true))
        compose.onAllNodes(hasSetTextAction())[1].errorText() shouldBe null
    }

    private fun SemanticsNodeInteraction.errorText(): String? =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error)

    /** PR 608 self-review: the note under the title is styled as in wireframe 32 (bodyMedium, onSurfaceVariant). */
    @Test
    @Config(qualifiers = "en")
    fun theNoteIsBodyMediumOnSurfaceVariant() {
        var expected = TextStyle()
        var variant = Color.Unspecified
        compose.setContent {
            TallyTheme(false) {
                expected = MaterialTheme.typography.bodyMedium
                variant = MaterialTheme.colorScheme.onSurfaceVariant
                ChangePasswordScreen(ChangePasswordUiState(), {}, ChangePasswordEdits({}, {}, {}, {}, {}))
            }
        }
        val style = textStyle(NOTE_EN)
        style.fontSize shouldBe expected.fontSize
        style.lineHeight shouldBe expected.lineHeight
        style.color shouldBe variant
    }

    private fun textStyle(text: String): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        compose
            .onNodeWithText(text, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(results) shouldBe true
        return results.single().layoutInput.style
    }

    private fun assertError(
        error: ChangePasswordError,
        line: String,
    ) {
        show(ChangePasswordUiState(error = error))
        compose.onNodeWithText(line).assert(hasLiveRegion)
        compose.onAllNodes(hasLiveRegion).assertCountEquals(1)
        compose.onAllNodes(hasSetTextAction()).assertAll(!fieldHasError)
    }

    @Test
    @Config(qualifiers = "en")
    fun needsConnectionShowsItsLine() = assertError(ChangePasswordError.NeedsConnection, "This needs a connection")

    @Test
    @Config(qualifiers = "da")
    fun needsConnectionInDanish() = assertError(ChangePasswordError.NeedsConnection, "Det kræver internetforbindelse")

    @Test
    @Config(qualifiers = "en")
    fun tooManyAttemptsShowsSignInsCard() {
        show(ChangePasswordUiState(error = ChangePasswordError.TooManyAttempts))
        compose.onAllNodes(hasLiveRegion).assertCountEquals(1)
        // The region is on the card around the text, as on sign-in, not on the text itself.
        compose
            .onNode(hasLiveRegion and hasAnyDescendant(hasText("Too many attempts, try again later")))
            .assertExists()
        compose.onAllNodes(hasSetTextAction()).assertAll(!fieldHasError)
    }

    @Test
    @Config(qualifiers = "da")
    fun tooManyAttemptsInDanish() {
        show(ChangePasswordUiState(error = ChangePasswordError.TooManyAttempts))
        compose.onNodeWithText("For mange forsøg. Prøv igen senere").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun failedShowsItsLine() = assertError(ChangePasswordError.Failed, "Could not change the password. Try again.")

    @Test
    @Config(qualifiers = "en")
    fun expiredCodeShowsItsLine() =
        assertError(
            ChangePasswordError.SecondFactorExpired,
            "Two-step verification was not finished, so your password was not changed. Try again.",
        )

    @Test
    @Config(qualifiers = "da")
    fun expiredCodeInDanish() =
        assertError(
            ChangePasswordError.SecondFactorExpired,
            "Totrinsbekræftelsen blev ikke afsluttet, så din adgangskode blev ikke ændret. Prøv igen.",
        )

    @Test
    @Config(qualifiers = "da")
    fun failedInDanish() = assertError(ChangePasswordError.Failed, "Kunne ikke ændre adgangskoden. Prøv igen.")

    @Test
    @Config(qualifiers = "en")
    fun noLiveRegionInTheInitialState() {
        show()
        compose.onAllNodes(hasLiveRegion).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "en")
    fun theRouteReportsAChangedPasswordOnceAndSpendsTheFlag() {
        val viewModel =
            ChangePasswordViewModel(
                PasswordAccount(FakeConnectivity(), FakePasswordAuthentication(), NothingToClear) { 0L },
            )
        var changed = 0
        compose.setContent {
            TallyTheme(false) { ChangePasswordRoute(viewModel, { back++ }, { changed++ }) }
        }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("old password 1")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("a new password 2")
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).performClick()
        compose.waitForIdle()
        changed shouldBe 1
        viewModel.uiState.value shouldBe ChangePasswordUiState()
        // The flag is spent: typing again recomposes the route without reporting the change a second time.
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("x")
        compose.waitForIdle()
        changed shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun theRouteReportsNothingWhenThePasswordIsNotChanged() {
        val viewModel =
            ChangePasswordViewModel(
                PasswordAccount(FakeConnectivity(online = false), FakePasswordAuthentication(), NothingToClear) { 0L },
            )
        var changed = 0
        compose.setContent {
            TallyTheme(false) { ChangePasswordRoute(viewModel, { back++ }, { changed++ }) }
        }
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("old password 1")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("a new password 2")
        compose.onNodeWithTag(CHANGE_PASSWORD_BUTTON_TAG).performClick()
        compose.waitForIdle()
        viewModel.uiState.value.error shouldBe ChangePasswordError.NeedsConnection
        compose.onNodeWithText("This needs a connection").assert(hasLiveRegion)
        changed shouldBe 0
    }

    private companion object {
        const val NOTE_EN = "To keep your account safe, sign in again with your current password first."
    }
}
