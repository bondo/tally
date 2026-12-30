package dk.bjarkebjarke.tally.account

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import dk.bjarkebjarke.tally.NoOpDeleteActions
import dk.bjarkebjarke.tally.NoOpExportActions
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.account.AccountProfile
import dk.bjarkebjarke.tally.noOpAccountActions
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M1-39.4 (AUTH-12, wireframe 43): Account's "Your name" row and its edit dialog in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class YourNameScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun show(
        name: YourNameUiState,
        profile: AccountProfile = AccountProfile("Sam G. Jensen", "sam@example.com"),
    ) = compose.setContent {
        TallyTheme(false) {
            AccountScreen(
                AccountUiState(profile),
                noOpAccountActions(),
                name,
                YourNameActions(
                    onEdit = { calls += "edit" },
                    onName = { calls += "name:$it" },
                    onSave = { calls += "save" },
                    onCancel = { calls += "cancel" },
                ),
                deleteActions = NoOpDeleteActions,
                exportActions = NoOpExportActions,
            )
        }
    }

    private fun editing(edit: NameEdit) = show(YourNameUiState("Sam Jensen", edit))

    /** The name field, also while it is read-only (no SetText action then). */
    private fun field() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))

    @Test
    @Config(qualifiers = "en")
    fun theRowShowsTheSavedNameAndOpensTheDialog() {
        show(YourNameUiState("Sam Jensen"))
        compose.onNodeWithText("Your name").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        compose.onNodeWithText("Your name").assertTextEquals("Your name", "Sam Jensen")
        compose.onNodeWithText("Your name").performClick()
        calls shouldBe listOf("edit")
    }

    @Test
    @Config(qualifiers = "en")
    fun theHeaderShowsTheSavedNameAndTheSignInsNameUntilItIsRead() {
        show(YourNameUiState("Sammy"), AccountProfile("Sam G. Jensen", "sam@example.com"))
        compose.onNodeWithText("Sam G. Jensen").assertDoesNotExist()
        compose.onAllNodesWithText("Sammy").fetchSemanticsNodes().size shouldBe 2 // header and row
    }

    @Test
    @Config(qualifiers = "en")
    fun withNoSavedNameReadYetTheHeaderKeepsTheSignInsName() {
        show(YourNameUiState())
        compose.onNodeWithText("Sam G. Jensen").assertExists()
        compose.onNodeWithText("Your name").assertIsNotEnabled() // nothing to edit until the name is read
    }

    @Test
    @Config(qualifiers = "da")
    fun theRowInDanish() {
        show(YourNameUiState("Sam Jensen"))
        compose.onNodeWithText("Dit navn").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun wireframe43PrefilledWithCancelAndSave() {
        editing(NameEdit("Sam Jensen"))
        compose.onNodeWithText("Edit your name").assertExists()
        field().assertTextEquals("Your name", "Sam Jensen")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Save").assertIsEnabled().performClick()
        calls shouldBe listOf("cancel", "save")
    }

    @Test
    @Config(qualifiers = "da")
    fun wireframe43InDanish() {
        editing(NameEdit("Sam Jensen"))
        compose.onNodeWithText("Rediger dit navn").assertExists()
        field().assertTextEquals("Dit navn", "Sam Jensen")
        compose.onNodeWithText("Annuller").assertExists()
        compose.onNodeWithText("Gem").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun typingAndTheKeyboardsDoneAreReported() {
        editing(NameEdit("Sam Jensen"))
        field().performTextReplacement("Sammy")
        field().performImeAction()
        calls shouldBe listOf("name:Sammy", "save")
    }

    @Test
    @Config(qualifiers = "en")
    fun theFieldErrorsAreCreateAccountsRules() {
        editing(NameEdit("", error = NameError.Empty))
        compose.onNodeWithText("Enter your name").assertExists()
        compose.onNodeWithText("Use at most 50 characters").assertDoesNotExist()
        field().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
    }

    @Test
    @Config(qualifiers = "da")
    fun aTooLongNameInDanish() {
        editing(NameEdit("x".repeat(51), error = NameError.TooLong))
        compose.onNodeWithText("Brug højst 50 tegn").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun noConnectionSaysSoInTheDialog() {
        editing(NameEdit("Sammy", message = NameEditMessage.NeedsConnection))
        compose
            .onNodeWithText("This needs a connection")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        field().assertTextEquals("Your name", "Sammy")
        field().assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
    }

    @Test
    @Config(qualifiers = "en")
    fun aFailedRenameSaysSoInTheDialog() {
        editing(NameEdit("Sammy", message = NameEditMessage.Failed))
        compose.onNodeWithText("Could not save your name. Try again.").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun theMessagesInDanish() {
        editing(NameEdit("Sammy", message = NameEditMessage.NeedsConnection))
        compose.onNodeWithText("Det kræver internetforbindelse").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun aFailedRenameInDanish() {
        editing(NameEdit("Sammy", message = NameEditMessage.Failed))
        compose.onNodeWithText("Kunne ikke gemme dit navn. Prøv igen.").assertExists()
    }

    // trace: M2-372.1.2.1
    @Test
    @Config(qualifiers = "en")
    fun aRenameOnAFullPhoneSaysSoInTheDialog() {
        editing(NameEdit("Sammy", message = NameEditMessage.OutOfStorage))
        compose.onNodeWithText("Your phone is out of storage. The change was not saved.").assertExists()
        field().assertTextEquals("Your name", "Sammy")
    }

    // trace: M2-372.1.2.1
    @Test
    @Config(qualifiers = "da")
    fun aRenameOnAFullPhoneInDanish() {
        editing(NameEdit("Sammy", message = NameEditMessage.OutOfStorage))
        compose.onNodeWithText("Din telefon har ikke mere lagerplads. Ændringen blev ikke gemt.").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun saveWaitsWhileTheRenameRuns() {
        editing(NameEdit("Sammy", saving = true))
        compose.onNodeWithText("Save").assertIsNotEnabled()
        field().assert(SemanticsMatcher.expectValue(SemanticsProperties.IsEditable, false)) // typing would be ignored
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    // trace: M2-314
    @Test
    @Config(qualifiers = "en")
    fun theFieldsErrorForTalkBackIsTheReason() {
        editing(NameEdit("", error = NameError.Empty))
        compose
            .onNode(
                hasSetTextAction(),
            ).assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Enter your name"))
    }
}
