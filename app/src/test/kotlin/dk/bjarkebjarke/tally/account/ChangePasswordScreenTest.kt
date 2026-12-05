package dk.bjarkebjarke.tally.account

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.session.PasswordAccount
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M1-22.4 (AUTH-11, OQ-26, wireframe 32): the change password screen in English and Danish. */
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
        // The semantics keep the typed text of a masked field too; the password flag says it is masked.
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(2).assertAll(isPasswordField)
    }

    @Test
    @Config(qualifiers = "en")
    fun eachShownPasswordShowsOnlyItself() {
        show(ChangePasswordUiState(currentPassword = "old secret", newPassword = "new secret", newVisible = true))
        compose.onAllNodes(hasSetTextAction())[0].assert(isPasswordField)
        compose.onAllNodes(hasSetTextAction())[1].assert(!isPasswordField)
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
            ?.invoke(results)
        return results.single().layoutInput.style
    }

    @Test
    @Config(qualifiers = "en")
    fun theRouteReportsAChangedPasswordOnceAndSpendsTheFlag() {
        val viewModel =
            ChangePasswordViewModel(PasswordAccount(FakeConnectivity(), FakePasswordAuthentication()) { 0L })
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
                PasswordAccount(FakeConnectivity(online = false), FakePasswordAuthentication()) { 0L },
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
        changed shouldBe 0
    }

    private companion object {
        const val NOTE_EN = "To keep your account safe, sign in again with your current password first."
    }
}
