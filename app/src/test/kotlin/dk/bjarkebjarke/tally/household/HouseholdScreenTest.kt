package dk.bjarkebjarke.tally.household

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** M1-19 (HH-01, HH-02, HH-04, wireframes 14 and 15): the household screen in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class HouseholdScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var created = 0
    private var invited = 0
    private val names = mutableListOf<String>()
    private val revoked = mutableListOf<String>()
    private val shared = mutableListOf<String>()

    private fun show(state: HouseholdUiState) =
        compose.setContent {
            TallyTheme(false) {
                HouseholdScreen(
                    state,
                    HouseholdActions({}, { names += it }, { created++ }, { invited++ }, { revoked += it }, {
                        shared +=
                            it
                    }),
                )
            }
        }

    private val live =
        HouseholdUiState(
            loaded = true,
            myUid = "sam",
            householdId = "h1",
            household = HouseholdState.Live("Vestergade 12", "sam"),
            members = listOf(HouseholdMember("sam", "Sam Jensen"), HouseholdMember("anna", "Anna Jensen")),
            invites = listOf(InviteRow("c1", 6)),
        )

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
    @Config(qualifiers = "en")
    fun englishMembersShowNamesOwnerYouAndNeverAnEmail() {
        show(live)
        compose.onNodeWithText("Vestergade 12").assertExists()
        compose.onNodeWithText("2 members").assertExists()
        compose.onNodeWithText("Sam Jensen (you)").assertExists()
        compose.onNodeWithText("Household owner").assertExists()
        compose.onNodeWithText("Anna Jensen").assertExists()
        compose.onNodeWithText("Member").assertExists()
        compose.onNodeWithText("Expires in 6 days").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishMembers() {
        show(live)
        compose.onNodeWithText("2 medlemmer").assertExists()
        compose.onNodeWithText("Sam Jensen (dig)").assertExists()
        compose.onNodeWithText("Husstandens ejer").assertExists()
        compose.onNodeWithText("Medlem").assertExists()
        compose.onNodeWithText("Udløber om 6 dage").assertExists()
        compose.onNodeWithText("Tilbagekald").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun oneDayAndOneMemberUseTheSingular() {
        show(live.copy(members = live.members.take(1), invites = listOf(InviteRow("c1", 1))))
        compose.onNodeWithText("1 member").assertExists()
        compose.onNodeWithText("Expires in 1 day").assertExists()
    }

    @Test
    fun inviteAndRevokeCallTheirCallbacks() {
        show(live)
        compose.onNodeWithTag(INVITE_BUTTON_TAG).performScrollTo().performClick()
        invited shouldBe 1
        compose.onNodeWithText("Revoke").performScrollTo().performClick()
        revoked shouldBe listOf("c1")
    }

    @Test
    fun aNewInviteCodeIsHandedToTheShareSheetOnce() {
        show(live.copy(shareCode = "c9"))
        compose.waitForIdle()
        shared shouldBe listOf("c9")
    }

    @Test
    fun aGoneHouseholdShowsTheMessageAndNoMembers() {
        show(live.copy(household = HouseholdState.Gone))
        compose.onNodeWithText("This household is no longer available").assertExists()
        compose.onNodeWithText("Sam Jensen (you)").assertDoesNotExist()
    }

    @Test
    fun aMessageShowsUnderTheContent() {
        show(live.copy(message = HouseholdMessage.NeedsConnection))
        compose.onNodeWithText("This needs a connection").assertExists()
    }
}
