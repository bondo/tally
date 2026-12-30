package dk.bjarkebjarke.tally.household

import android.app.Application
import android.text.format.DateFormat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.NoOpManageActions
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.noOpHouseholdActions
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

private const val SNACKBAR_GONE_MS = 30_000L

/** The last minute of today and the first of tomorrow: the message of the second says so. */
private val TOMORROW = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault())
private val LIMIT_END = TOMORROW.minusMinutes(1).toInstant().toEpochMilli()
private val LIMIT_END_TOMORROW = TOMORROW.toInstant().toEpochMilli()

// trace: M1-19.2 HH-01.2 HH-01.3 HH-02.3 HH-04.1 HH-06.3 LANG-01.1

// trace: M1-48.2 AUTH-12.5

// trace: M2-312 HH-02.3

/** M1-19.2 and M1-19.4 (HH-01, HH-02, HH-04, wireframes 14 and 15): the household screen in English and Danish. */
@RunWith(RobolectricTestRunner::class)
class HouseholdScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var created = 0
    private var invited = 0
    private var retried = 0
    private val revoked = mutableListOf<String>()
    private val shared = mutableListOf<String>()
    private val names = mutableListOf<String>()

    private fun show(state: HouseholdUiState) =
        compose.setContent {
            TallyTheme(false) {
                HouseholdScreen(
                    state,
                    HouseholdActions({}, { names += it }, { created++ }, { invited++ }, {
                        revoked +=
                            it
                    }, { shared += it }, { retried++ }, NoOpManageActions, {}),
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
    @Config(qualifiers = "en")
    fun aTooLongNameShowsItsError() {
        show(HouseholdUiState(loaded = true, nameError = NameError.TooLong))
        compose.onNodeWithText("Use at most 50 characters").assertExists()
    }

    /** M2-312 (A-06): TalkBack reads the field's error, not Material's general "Invalid input". */
    @Test
    @Config(qualifiers = "da")
    fun theNameFieldsErrorForTalkBackIsTheShownText() {
        show(HouseholdUiState(loaded = true, nameError = NameError.TooLong))
        compose
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Brug højst 50 tegn"))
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
        show(live)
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
                HouseholdMessage.InviteRefused to
                    "The invite could not be made. Check that your phone's date and time are right, then try again.",
                HouseholdMessage.RevokeFailed to "The invite could not be revoked. Try again.",
                HouseholdMessage.TransferFirst to "Transfer ownership before you leave the household",
                HouseholdMessage.ManageFailed to "That could not be done. Try again.",
                HouseholdMessage.OutOfStorage to "Your phone is out of storage. The change was not saved.",
            )
        (expected.keys + HouseholdMessage.InviteLimitReached) shouldBe HouseholdMessage.entries.toSet()
        var state by mutableStateOf(HouseholdUiState(loaded = true))
        compose.setContent {
            TallyTheme(
                false,
            ) { HouseholdScreen(state, noOpHouseholdActions()) }
        }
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
    @Config(qualifiers = "en")
    fun theEnglishInviteLimitMessageNamesTheTimeTheWindowEnds() {
        show(
            HouseholdUiState(
                loaded = true,
                message = HouseholdMessage.InviteLimitReached,
                inviteLimitResetsAt = LIMIT_END,
            ),
        )
        compose
            .onNodeWithText(
                "The invite limit for this household is reached. You can invite again at ${timeOf(LIMIT_END)}.",
            ).assertExists()
        compose.onNodeWithText("Try again", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "da")
    fun theDanishInviteLimitMessageNamesTheTimeTheWindowEnds() {
        show(
            HouseholdUiState(
                loaded = true,
                message = HouseholdMessage.InviteLimitReached,
                inviteLimitResetsAt = LIMIT_END,
            ),
        )
        compose
            .onNodeWithText(
                "Husstandens grænse for invitationer er nået. Du kan invitere igen kl. ${timeOf(LIMIT_END)}.",
            ).assertExists()
        compose.onNodeWithText("Prøv igen", substring = true).assertDoesNotExist()
    }

    /** M2-312 (A-08): the window runs 24 hours, so its end can be a time of day that has already passed today. */
    @Test
    @Config(qualifiers = "en")
    fun theEnglishInviteLimitMessageSaysTomorrowWhenTheWindowEndsThen() {
        show(limitReached(LIMIT_END_TOMORROW))
        compose
            .onNodeWithText(
                "The invite limit for this household is reached. " +
                    "You can invite again tomorrow at ${timeOf(LIMIT_END_TOMORROW)}.",
            ).assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun theDanishInviteLimitMessageSaysTomorrowWhenTheWindowEndsThen() {
        show(limitReached(LIMIT_END_TOMORROW))
        compose
            .onNodeWithText(
                "Husstandens grænse for invitationer er nået. " +
                    "Du kan invitere igen i morgen kl. ${timeOf(LIMIT_END_TOMORROW)}.",
            ).assertExists()
    }

    private fun limitReached(resetsAt: Long) =
        live.copy(message = HouseholdMessage.InviteLimitReached, inviteLimitResetsAt = resetsAt)

    private fun timeOf(ms: Long): String =
        DateFormat.getTimeFormat(ApplicationProvider.getApplicationContext<Application>()).format(Date(ms))

    @Test
    @Config(qualifiers = "da")
    fun danishMessage() {
        show(HouseholdUiState(loaded = true, message = HouseholdMessage.CreateFailed))
        compose.onNodeWithText("Husstanden kunne ikke oprettes. Prøv igen.").assertExists()
    }

    // trace: M2-372.1.2
    @Test
    @Config(qualifiers = "da")
    fun danishMessageOfAFullPhone() {
        show(live.copy(message = HouseholdMessage.OutOfStorage))
        compose.onNodeWithText("Din telefon har ikke mere lagerplads. Ændringen blev ikke gemt.").assertExists()
    }

    // trace: M2-372.1.2.1
    @Test
    @Config(qualifiers = "da")
    fun danishMessageOfAFullPhoneUnderTheCreateButton() {
        show(HouseholdUiState(loaded = true, message = HouseholdMessage.OutOfStorage))
        compose.onNodeWithText("Din telefon har ikke mere lagerplads. Ændringen blev ikke gemt.").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun englishMembersShowNamesOwnerAndYou() {
        show(live)
        compose.onNodeWithText("Vestergade 12").assertExists()
        compose.onNodeWithText("2 members").assertExists()
        compose.onNodeWithText("Sam Jensen (you)").assertExists()
        compose.onNodeWithText("Household owner").assertExists()
        compose.onNodeWithText("Anna Jensen").assertExists()
        compose.onNodeWithText("Member").assertExists()
        compose.onNodeWithText("Expires in 6 days").assertExists()
    }

    /** M1-48.2 (AUTH-12.5): each member shows by display name; no text on the screen is an email address. */
    @Test
    @Config(qualifiers = "en")
    fun membersShowTheirNamesAndNoEmailAnywhere() {
        show(live)
        compose.onNodeWithText("Sam Jensen (you)").assertExists()
        compose.onNodeWithText("Anna Jensen").assertExists()
        compose.onAllNodesWithText("@", substring = true).assertCountEquals(0)
        compose.onAllNodes(hasText("@", substring = true), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "da")
    fun danishMembersShowTheirNamesAndNoEmailAnywhere() {
        show(live)
        compose.onNodeWithText("Anna Jensen").assertExists()
        compose.onAllNodes(hasText("@", substring = true), useUnmergedTree = true).assertCountEquals(0)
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

    /** M2-312 (A-07): two invites of the same day are told apart by their place, and each button ends its own. */
    @Test
    @Config(qualifiers = "en")
    fun eachRevokeButtonSaysWhichInviteItEnds() {
        show(live.copy(invites = listOf(InviteRow("c1", 6), InviteRow("c2", 6))))
        compose
            .onNodeWithContentDescription("Revoke invite link 2 of 2, expires in 6 days")
            .performScrollTo()
            .performClick()
        compose.onNodeWithContentDescription("Revoke invite link 1 of 2, expires in 6 days").assertExists()
        revoked shouldBe listOf("c2")
    }

    @Test
    @Config(qualifiers = "da")
    fun theDanishRevokeButtonOfTheOnlyInviteHasNoNumber() {
        show(live.copy(invites = listOf(InviteRow("c1", 1))))
        compose.onNodeWithContentDescription("Tilbagekald invitationslink, udløber om 1 dag").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun theDanishRevokeButtonsOfTwoInvitesAreNumbered() {
        show(live.copy(invites = listOf(InviteRow("c1", 3), InviteRow("c2", 1))))
        compose.onNodeWithContentDescription("Tilbagekald invitationslink 1 af 2, udløber om 3 dage").assertExists()
        compose.onNodeWithContentDescription("Tilbagekald invitationslink 2 af 2, udløber om 1 dag").assertExists()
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
    fun aMessageShowsUnderTheMembers() {
        show(live.copy(message = HouseholdMessage.NeedsConnection))
        compose.onNodeWithText("This needs a connection").assertExists()
    }

    /** M2-312 (A-02): with a household of four the end of the page is off screen; the error must still be seen. */
    @Test
    @Config(qualifiers = "en-w360dp-h640dp-xhdpi")
    fun anErrorOfAFullHouseholdIsOnTheScreenWithoutScrolling() {
        val others = listOf(HouseholdMember("mikkel", "Mikkel"), HouseholdMember("bo", "Bo"))
        show(
            live.copy(
                members = live.members + others,
                invites = listOf(InviteRow("c1", 6), InviteRow("c2", 1)),
                message = HouseholdMessage.RevokeFailed,
            ),
        )
        compose.onNodeWithText("The invite could not be revoked. Try again.").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en")
    fun aHouseholdMessageIsReportedShownWhenItsSnackbarIsGoneAndTheCreateFormsStays() {
        var shown = 0
        var state by mutableStateOf(HouseholdUiState(loaded = true, message = HouseholdMessage.CreateFailed))
        compose.setContent {
            TallyTheme(false) { HouseholdScreen(state, noOpHouseholdActions().copy(onMessageShown = { shown++ })) }
        }
        compose.mainClock.advanceTimeBy(SNACKBAR_GONE_MS)
        shown shouldBe 0
        state = live.copy(message = HouseholdMessage.ManageFailed)
        compose.waitForIdle()
        shown shouldBe 0
        compose.mainClock.advanceTimeBy(SNACKBAR_GONE_MS)
        shown shouldBe 1
    }

    @Test
    @Config(qualifiers = "en")
    fun aFailedInviteReadShowsTheErrorAndRetryCallsBack() {
        show(live.copy(invites = emptyList(), invitesFailed = true))
        compose.onNodeWithText("The open invites could not be read").assertExists()
        compose.onNodeWithTag(RETRY_INVITES_BUTTON_TAG).performScrollTo().performClick()
        retried shouldBe 1
    }

    @Test
    @Config(qualifiers = "da")
    fun danishRetry() {
        show(live.copy(invitesFailed = true))
        compose.onNodeWithText("De åbne invitationer kunne ikke læses").assertExists()
        compose.onNodeWithText("Prøv igen").assertExists()
    }

    @Test
    fun noRetryWhenTheInvitesWereRead() {
        show(live)
        compose.onNodeWithTag(RETRY_INVITES_BUTTON_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en")
    fun theOwnerSeesAMenuOnOtherMembersWithMakeOwnerAndRemove() {
        val asked = mutableListOf<ManageConfirm>()
        compose.setContent {
            TallyTheme(false) {
                HouseholdScreen(
                    live,
                    HouseholdActions({}, {}, {}, {}, {}, {}, {}, ManageActions({ asked += it }, {}, {}), {}),
                )
            }
        }
        compose.onNodeWithTag(MEMBER_MENU_TAG_PREFIX + "sam").assertDoesNotExist()
        compose.onNodeWithTag(MEMBER_MENU_TAG_PREFIX + "anna").performClick()
        compose.onNodeWithText("Make household owner").performClick()
        compose.onNodeWithTag(MEMBER_MENU_TAG_PREFIX + "anna").performClick()
        compose.onNodeWithText("Remove from household").performClick()
        asked shouldBe
            listOf(ManageConfirm.MakeOwner("anna", "Anna Jensen"), ManageConfirm.Remove("anna", "Anna Jensen"))
    }

    @Test
    @Config(qualifiers = "en")
    fun aPlainMemberSeesNoMenu() {
        show(live.copy(myUid = "anna", members = live.members + HouseholdMember("mikkel", "Mikkel")))
        for (uid in listOf("sam", "anna", "mikkel")) {
            compose.onNodeWithTag(MEMBER_MENU_TAG_PREFIX + uid).assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun eachConfirmationHasItsWireframeTextAndCancelAndConfirmButtons() {
        val texts =
            mapOf(
                ManageConfirm.Leave to ("Leave household?" to "You will leave Vestergade 12."),
                ManageConfirm.Delete to ("Delete household?" to "Vestergade 12 will be deleted for all members"),
                ManageConfirm.Remove("anna", "Anna") to ("Remove Anna?" to "Anna will lose access"),
                ManageConfirm.MakeOwner("anna", "Anna") to
                    ("Make Anna household owner?" to "Anna will become the household owner"),
            )
        var confirmed = 0
        var cancelled = 0
        var state by mutableStateOf(live)
        compose.setContent {
            TallyTheme(false) {
                HouseholdScreen(
                    state,
                    noOpHouseholdActions().copy(manage = ManageActions({}, { confirmed++ }, { cancelled++ })),
                )
            }
        }
        texts.forEach { (confirm, text) ->
            state = live.copy(confirm = confirm)
            compose.onNodeWithText(text.first).assertExists()
            compose.onNodeWithText(text.second, substring = true).assertExists()
        }
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag(CONFIRM_MANAGE_BUTTON_TAG).performClick()
        (confirmed to cancelled) shouldBe (1 to 1)
    }

    @Test
    @Config(qualifiers = "da")
    fun danishConfirmationAndMessage() {
        show(live.copy(confirm = ManageConfirm.Remove("anna", "Anna"), message = HouseholdMessage.ManageFailed))
        compose.onNodeWithText("Fjern Anna?").assertExists()
        compose.onNodeWithText("Annuller").assertExists()
        compose.onNodeWithText("Det kunne ikke gøres. Prøv igen.").assertExists()
    }

    @Test
    @Config(qualifiers = "en")
    fun theOwnerSeesDeleteAndNoLeave() {
        var asked: ManageConfirm? = null
        compose.setContent {
            TallyTheme(false) {
                HouseholdScreen(
                    live,
                    HouseholdActions({}, {}, {}, {}, {}, {}, {}, ManageActions({ asked = it }, {}, {}), {}),
                )
            }
        }
        compose.onNodeWithTag(LEAVE_HOUSEHOLD_BUTTON_TAG).assertDoesNotExist()
        compose.onNodeWithTag(DELETE_HOUSEHOLD_BUTTON_TAG).performScrollTo().performClick()
        asked shouldBe ManageConfirm.Delete
    }

    @Test
    @Config(qualifiers = "en")
    fun aPlainMemberSeesLeaveAndNoDelete() {
        var asked: ManageConfirm? = null
        compose.setContent {
            TallyTheme(false) {
                HouseholdScreen(
                    live.copy(myUid = "anna"),
                    HouseholdActions({}, {}, {}, {}, {}, {}, {}, ManageActions({ asked = it }, {}, {}), {}),
                )
            }
        }
        compose.onNodeWithTag(DELETE_HOUSEHOLD_BUTTON_TAG).assertDoesNotExist()
        compose.onNodeWithTag(LEAVE_HOUSEHOLD_BUTTON_TAG).performScrollTo().performClick()
        asked shouldBe ManageConfirm.Leave
    }

    @Test
    @Config(qualifiers = "en")
    fun leaveAndDeleteAreDisabledWhileACallRuns() {
        var state by mutableStateOf(live.copy(busy = true))
        compose.setContent {
            TallyTheme(
                false,
            ) { HouseholdScreen(state, noOpHouseholdActions()) }
        }
        compose.onNodeWithTag(DELETE_HOUSEHOLD_BUTTON_TAG).assertIsNotEnabled()
        state = live.copy(busy = true, myUid = "anna")
        compose.onNodeWithTag(LEAVE_HOUSEHOLD_BUTTON_TAG).assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishLeaveAndDeleteDialogsAndTransferFirst() {
        var state by mutableStateOf(live.copy(confirm = ManageConfirm.Leave, message = HouseholdMessage.TransferFirst))
        compose.setContent {
            TallyTheme(
                false,
            ) { HouseholdScreen(state, noOpHouseholdActions()) }
        }
        compose.onNodeWithText("Forlad husstanden?").assertExists()
        compose.onNodeWithText("Overdrag ejerskab, før du forlader husstanden").assertExists()
        state = live.copy(confirm = ManageConfirm.Delete)
        compose.onNodeWithText("Slet husstanden?").assertExists()
    }

    @Test
    @Config(qualifiers = "da")
    fun danishDeleteAndLeaveButtonsReadAsInTheWireframes() {
        var state by mutableStateOf(live)
        compose.setContent {
            TallyTheme(
                false,
            ) { HouseholdScreen(state, noOpHouseholdActions()) }
        }
        compose.onNodeWithTag(DELETE_HOUSEHOLD_BUTTON_TAG).performScrollTo().assertTextEquals("Slet husstand")
        state = live.copy(myUid = "anna")
        compose.onNodeWithTag(LEAVE_HOUSEHOLD_BUTTON_TAG).performScrollTo().assertTextEquals("Forlad husstanden")
    }
}
