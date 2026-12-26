package dk.bjarkebjarke.tally.household

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// trace: M1-48.1 HH-05.2 HH-06.2 HH-06.4

/** M1-48.1 (wireframes 34, 35 and 37): the Leave, Remove and Delete confirmations say what happens to the lists. */
@RunWith(RobolectricTestRunner::class)
class HouseholdConfirmationTextTest {
    @get:Rule
    val compose = createComposeRule()

    private var confirmed = 0
    private var cancelled = 0
    private var state by mutableStateOf(live("sam"))

    private fun live(me: String) =
        HouseholdUiState(
            loaded = true,
            myUid = me,
            householdId = "h1",
            household = HouseholdState.Live("Vestergade 12", "sam"),
            members = listOf(HouseholdMember("sam", "Sam Jensen"), HouseholdMember("anna", "Anna")),
        )

    /** The screen as the view model drives it: asking opens the confirmation, cancelling closes it. */
    private fun show() =
        compose.setContent {
            TallyTheme(false) {
                HouseholdScreen(
                    state,
                    HouseholdActions(
                        {},
                        {},
                        {},
                        {},
                        {},
                        {},
                        {},
                        ManageActions(
                            onAsk = { state = state.copy(confirm = it) },
                            onConfirm = { confirmed++ },
                            onCancel = {
                                cancelled++
                                state = state.copy(confirm = null)
                            },
                        ),
                        {},
                    ),
                )
            }
        }

    private fun assertConfirmation(vararg texts: String) =
        texts.forEach { compose.onNodeWithText(it, substring = true).assertExists() }

    private fun assertCancelLeavesEverything() {
        compose.onNodeWithText(cancelLabel).performClick()
        (confirmed to cancelled) shouldBe (0 to 1)
        state.confirm shouldBe null
    }

    private var cancelLabel = "Cancel"

    @Test
    @Config(qualifiers = "en")
    fun englishRemoveAsksFirstAndSaysTheirListsGoWithThem() {
        show()
        compose.onNodeWithTag(MEMBER_MENU_TAG_PREFIX + "anna").performClick()
        compose.onNodeWithText("Remove from household").performClick()
        confirmed shouldBe 0
        state.confirm shouldBe ManageConfirm.Remove("anna", "Anna")
        assertConfirmation(
            "Remove Anna?",
            "Anna will lose access to the lists others shared. The lists Anna created will go with Anna, " +
                "so the other members will lose the lists Anna shared.",
        )
        compose.onNodeWithText("Remove").assertExists()
        assertCancelLeavesEverything()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishRemoveAsksFirstAndSaysTheirListsGoWithThem() {
        show()
        compose.onNodeWithTag(MEMBER_MENU_TAG_PREFIX + "anna").performClick()
        compose.onNodeWithText("Fjern fra husstanden").performClick()
        confirmed shouldBe 0
        state.confirm shouldBe ManageConfirm.Remove("anna", "Anna")
        assertConfirmation(
            "Fjern Anna?",
            "De lister, Anna har oprettet, følger med Anna, så de andre medlemmer mister de lister, Anna har delt.",
        )
        cancelLabel = "Annuller"
        assertCancelLeavesEverything()
    }

    @Test
    @Config(qualifiers = "en")
    fun englishLeaveSaysMyListsGoWithMeAndOffersCancelAndLeave() {
        state = live("anna")
        show()
        compose.onNodeWithTag(LEAVE_HOUSEHOLD_BUTTON_TAG).performScrollTo().performClick()
        confirmed shouldBe 0
        assertConfirmation(
            "Leave household?",
            "You will leave Vestergade 12. The lists you created will go with you and stay private. " +
                "The other members will lose the lists you shared.",
        )
        compose.onNodeWithText("Leave").assertExists()
        assertCancelLeavesEverything()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishLeaveSaysMyListsGoWithMeAndOffersCancelAndLeave() {
        state = live("anna")
        show()
        compose.onNodeWithTag(LEAVE_HOUSEHOLD_BUTTON_TAG).performScrollTo().performClick()
        confirmed shouldBe 0
        assertConfirmation(
            "Forlad husstanden?",
            "Du forlader Vestergade 12. De lister, du har oprettet, følger med dig og er private. " +
                "De andre medlemmer mister de lister, du har delt.",
        )
        compose.onNodeWithText("Forlad").assertExists()
        cancelLabel = "Annuller"
        assertCancelLeavesEverything()
    }

    @Test
    @Config(qualifiers = "en")
    fun englishDeleteSaysSharedListsGoBackAndItCannotBeRestored() {
        show()
        compose.onNodeWithTag(DELETE_HOUSEHOLD_BUTTON_TAG).performScrollTo().performClick()
        confirmed shouldBe 0
        assertConfirmation(
            "Delete household?",
            "Vestergade 12 will be deleted for all members and cannot be restored. Shared lists will go back " +
                "to the people who created them, private, with all their items.",
        )
        assertCancelLeavesEverything()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishDeleteSaysSharedListsGoBackAndItCannotBeRestored() {
        show()
        compose.onNodeWithTag(DELETE_HOUSEHOLD_BUTTON_TAG).performScrollTo().performClick()
        confirmed shouldBe 0
        assertConfirmation(
            "Slet husstanden?",
            "Vestergade 12 slettes for alle medlemmer og kan ikke gendannes. Delte lister går tilbage til dem, " +
                "der har oprettet dem, som private lister med alle deres ting.",
        )
        cancelLabel = "Annuller"
        assertCancelLeavesEverything()
    }
}
