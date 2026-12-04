package dk.bjarkebjarke.tally.household

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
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

/** M1-19.2 (HH-01, wireframe 14): the household screen's frame, create form and messages in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class HouseholdScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var created = 0
    private val names = mutableListOf<String>()

    private fun show(state: HouseholdUiState) =
        compose.setContent {
            TallyTheme(false) {
                HouseholdScreen(state, HouseholdActions({}, { names += it }, { created++ }))
            }
        }

    @Test
    @Config(qualifiers = "en")
    fun englishCreateForm() {
        show(HouseholdUiState(loaded = true))
        compose.onNodeWithText("Share lists with your household").assertExists()
        compose.onNodeWithText("Household name").assertExists()
        compose.onNodeWithText("Have an invite link?").assertExists()
        compose.onNodeWithTag(CREATE_HOUSEHOLD_BUTTON_TAG).assertHasClickAction()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishCreateForm() {
        show(HouseholdUiState(loaded = true))
        compose.onNodeWithText("Del lister med din husstand").assertExists()
        compose.onNodeWithText("Husstandens navn").assertExists()
        compose.onNodeWithText("Har du et invitationslink?").assertExists()
    }

    @Test
    fun theFormCallsItsCallbacksAndShowsTheFieldError() {
        show(HouseholdUiState(loaded = true, nameError = NameError.Empty))
        compose.onNodeWithText("Enter a name").assertExists()
        compose.onNodeWithTag(CREATE_HOUSEHOLD_BUTTON_TAG).performClick()
        created shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun aTooLongNameShowsItsError() {
        show(HouseholdUiState(loaded = true, nameError = NameError.TooLong))
        compose.onNodeWithText("Use at most 50 characters").assertExists()
    }

    @Test
    fun typingReportsTheName() {
        show(HouseholdUiState(loaded = true))
        compose.onNodeWithText("Household name").performTextInput("V")
        names shouldBe listOf("V")
    }

    @Test
    fun aBusyCreateWaits() {
        show(HouseholdUiState(loaded = true, busy = true))
        compose.onNodeWithTag(CREATE_HOUSEHOLD_BUTTON_TAG).assertIsNotEnabled()
    }

    @Test
    fun nothingShowsBeforeTheUserDocIsRead() {
        show(HouseholdUiState(loaded = false))
        compose.onNodeWithText("Share lists with your household").assertDoesNotExist()
    }

    @Test
    fun inAHouseholdTheCreateFormIsGone() {
        show(HouseholdUiState(loaded = true, householdId = "h1"))
        compose.onNodeWithText("Share lists with your household").assertDoesNotExist()
        compose.onNodeWithTag(CREATE_HOUSEHOLD_BUTTON_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun englishMessages() {
        val expected =
            mapOf(
                HouseholdMessage.NeedsConnection to "This needs a connection",
                HouseholdMessage.CreateFailed to "The household could not be created. Try again.",
                HouseholdMessage.AlreadyInHousehold to "You are already in a household",
                HouseholdMessage.InviteFailed to "The invite could not be made. Try again.",
                HouseholdMessage.RevokeFailed to "The invite could not be revoked. Try again.",
            )
        expected.keys shouldBe HouseholdMessage.entries.toSet()
        var state by mutableStateOf(HouseholdUiState(loaded = true))
        compose.setContent { TallyTheme(false) { HouseholdScreen(state, HouseholdActions({}, {}, {})) } }
        expected.forEach { (message, text) ->
            state = state.copy(message = message)
            compose.onNodeWithText(text).assertExists()
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun aCreateMessageSitsBetweenTheCreateButtonAndTheJoinSection() {
        show(HouseholdUiState(loaded = true, message = HouseholdMessage.NeedsConnection))
        val button = compose.onNodeWithTag(CREATE_HOUSEHOLD_BUTTON_TAG).getUnclippedBoundsInRoot()
        val message = compose.onNodeWithText("This needs a connection").getUnclippedBoundsInRoot()
        val join = compose.onNodeWithText("Have an invite link?").getUnclippedBoundsInRoot()
        (button.bottom <= message.top) shouldBe true
        (message.bottom <= join.top) shouldBe true
    }

    @Test
    @Config(qualifiers = "da")
    fun danishMessage() {
        show(HouseholdUiState(loaded = true, message = HouseholdMessage.CreateFailed))
        compose.onNodeWithText("Husstanden kunne ikke oprettes. Prøv igen.").assertExists()
    }
}
