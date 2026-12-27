package dk.bjarkebjarke.tally.household

import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.InviteResult
import dk.bjarkebjarke.tally.domain.household.OpenInvite
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

// trace: M1-19.2 HH-01.1 HH-02.1
// trace: M2-376 HH-02.5

/** M1-19.2 and M1-19.4 (R1-01): the route wires each control to the caller or the view model, and the share sheet. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class HouseholdRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val households = FakeHouseholds()
    private val details = FakeHouseholdDetails()
    private val membership = FakeCurrentMembership()
    private var back = 0
    private lateinit var model: HouseholdViewModel

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun show() =
        compose.setContent {
            model =
                HouseholdViewModel(
                    membership,
                    households,
                    details,
                    FakeConnectivity(),
                    AppSignals(JoinProgress(), UpdateRechecks()),
                    PhoneState(SavedStateHandle(), FakeSessionState(true)),
                )
            TallyTheme(false) { HouseholdRoute(model, onBack = { back++ }) }
        }

    @Test
    fun theNameAndCreateGoToTheViewModelAndNothingGoesBack() {
        show()
        compose.onNodeWithText("Household name").performTextInput("Vestergade 12")
        compose.onNodeWithTag(CREATE_HOUSEHOLD_BUTTON_TAG).performClick()
        households.created shouldBe listOf("Vestergade 12")
        back shouldBe 0
    }

    @Test
    fun backGoesToTheCallerAndCreatesNothing() {
        show()
        compose.onNodeWithContentDescription("Back").performClick()
        back shouldBe 1
        households.created shouldBe emptyList()
    }

    private fun inHousehold() {
        membership.user = CurrentUser("sam", "h1")
        show()
    }

    private fun startedActivity(): Intent? =
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity

    @Test
    fun inviteMakesACodeAndOpensTheChooserWithTheLinkOnce() {
        inHousehold()
        households.inviteResult = InviteResult.Created("c9")
        compose.onNodeWithTag(INVITE_BUTTON_TAG).performScrollTo().performClick()
        households.invitesMade shouldBe listOf("h1")
        compose.waitForIdle()
        val chooser = startedActivity()!!
        chooser.action shouldBe Intent.ACTION_CHOOSER
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        send.action shouldBe Intent.ACTION_SEND
        send.type shouldBe "text/plain"
        send.getStringExtra(Intent.EXTRA_TEXT)!! shouldContain "https://tally.bjarkebjarke.dk/invite/c9"
        compose.waitForIdle()
        startedActivity() shouldBe null
        model.uiState.value.shareCode shouldBe null
    }

    @Test
    fun aFailedInviteOpensNoChooser() {
        inHousehold()
        households.inviteResult = InviteResult.Failed
        compose.onNodeWithTag(INVITE_BUTTON_TAG).performScrollTo().performClick()
        households.invitesMade shouldBe listOf("h1")
        compose.waitForIdle()
        startedActivity() shouldBe null
        compose.onNodeWithText("The invite could not be made. Try again.").assertExists()
        compose.mainClock.advanceTimeBy(30_000)
        compose.waitForIdle()
        model.uiState.value.message shouldBe null
    }

    @Test
    fun aRefusedInvitePointsToTheDateAndTimeOfThePhone() =
        refusedInviteSays(
            "The invite could not be made. Check that your phone's date and time are right, then try again.",
        )

    @Test
    @Config(qualifiers = "da")
    fun aRefusedInvitePointsToTheDateAndTimeOfThePhoneInDanish() =
        refusedInviteSays(
            "Invitationen kunne ikke oprettes. Tjek, at telefonens dato og klokkeslæt er rigtige, og prøv igen.",
        )

    private fun refusedInviteSays(text: String) {
        inHousehold()
        households.inviteResult = InviteResult.Refused
        compose.onNodeWithTag(INVITE_BUTTON_TAG).performScrollTo().performClick()
        compose.waitForIdle()
        startedActivity() shouldBe null
        compose.onNodeWithText(text).assertExists()
    }

    @Test
    fun theSameFailureAgainGetsItsOwnFullSnackbar() {
        inHousehold()
        households.inviteResult = InviteResult.Failed
        repeat(2) {
            compose.onNodeWithTag(INVITE_BUTTON_TAG).performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(8_000)
        }
        compose.onNodeWithText("The invite could not be made. Try again.").assertExists()
    }

    @Test
    fun revokeGoesToTheDetailsWithTheCodeAndNothingIsInvited() {
        details.invites = listOf(OpenInvite("c1", "sam", System.currentTimeMillis() + 6 * 86_400_000L))
        inHousehold()
        compose.onNodeWithText("Revoke").performScrollTo().performClick()
        details.revoked shouldBe listOf("c1")
        households.invitesMade shouldBe emptyList()
    }

    @Test
    fun tryAgainReadsTheInvitesAgainAndNothingIsRevokedOrInvited() {
        details.invites = null
        inHousehold()
        compose.onNodeWithText("The open invites could not be read").assertExists()
        details.invites = listOf(OpenInvite("c1", "sam", System.currentTimeMillis() + 6 * 86_400_000L))
        compose.onNodeWithTag(RETRY_INVITES_BUTTON_TAG).performScrollTo().performClick()
        details.openedFor shouldBe listOf("h1", "h1")
        compose.onNodeWithText("Expires in 6 days").assertExists()
        details.revoked shouldBe emptyList()
        households.invitesMade shouldBe emptyList()
    }

    @Test
    fun inviteLinkIsTheTallyHostWithTheCode() {
        inviteLink("abc") shouldBe "https://tally.bjarkebjarke.dk/invite/abc"
    }
}
