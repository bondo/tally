package dk.bjarkebjarke.tally.household

import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.household.Invites
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.OpenInvite
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** M1-19 (HH-01, HH-02, HH-04): what the household screen's view model shows and does, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class HouseholdViewModelTest {
    private val now = 1_000_000_000L
    private val membership = FakeCurrentMembership()
    private val households = FakeHouseholds(membership)
    private val details = FakeHouseholdDetails()
    private val connectivity = FakeConnectivity()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel() = HouseholdViewModel(membership, households, details, connectivity) { now }

    private fun inHousehold() {
        membership.user = CurrentUser("sam", "h1")
    }

    @Test
    fun showsNothingUntilTheUserDocIsReadThenOffersToCreateWhenInNoHousehold() {
        membership.user = null
        viewModel().uiState.value.loaded shouldBe false
        membership.user = CurrentUser("sam", null)
        viewModel().uiState.value.let { it.loaded to it.householdId } shouldBe (true to null)
    }

    @Test
    fun anEmptyBlankOrOverlongNameCreatesNothingAndShowsTheFieldErrorUntilTyping() {
        val viewModel = viewModel()
        for ((name, error) in listOf("   " to NameError.Empty, "x".repeat(51) to NameError.TooLong)) {
            viewModel.nameChanged(name)
            viewModel.create()
            viewModel.uiState.value.nameError shouldBe error
        }
        households.created shouldBe emptyList()
        viewModel.nameChanged("V")
        viewModel.uiState.value.nameError shouldBe null
    }

    @Test
    fun aNameCreatesTheHouseholdTrimmedAndTheScreenFollowsTheUserDoc() {
        val viewModel = viewModel()
        viewModel.nameChanged("  Vestergade 12 ")
        viewModel.create()
        households.created shouldBe listOf("Vestergade 12")
        viewModel.uiState.value.householdId shouldBe "h1"
        viewModel.uiState.value.busy shouldBe false
    }

    @Test
    fun creatingOfflineSaysSoAndCreatesNothing() {
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.nameChanged("Vestergade 12")
        viewModel.create()
        households.created shouldBe emptyList()
        viewModel.uiState.value.message shouldBe HouseholdMessage.NeedsConnection
    }

    @Test
    fun aFailedOrRefusedCreateSaysSoAndKeepsTheName() {
        val viewModel = viewModel()
        viewModel.nameChanged("Vestergade 12")
        for (
        (result, message) in
        listOf(
            Membership.Failed to HouseholdMessage.CreateFailed,
            Membership.AlreadyInHousehold to HouseholdMessage.AlreadyInHousehold,
        )
        ) {
            households.createResult = result
            viewModel.create()
            viewModel.uiState.value.message shouldBe message
            viewModel.uiState.value.newName shouldBe "Vestergade 12"
        }
    }

    @Test
    fun aMemberSeesTheHouseholdNameItsOwnerAndTheMembers() {
        inHousehold()
        details.members.value = listOf(HouseholdMember("sam", "Sam Jensen"), HouseholdMember("anna", "Anna Jensen"))
        val state = viewModel().uiState.value
        state.household shouldBe HouseholdState.Live("Vestergade 12", "sam")
        state.myUid shouldBe "sam"
        state.members shouldBe listOf(HouseholdMember("sam", "Sam Jensen"), HouseholdMember("anna", "Anna Jensen"))
    }

    @Test
    fun openingTheScreenReadsTheInvitesOfTheHouseholdAndShowsTheOpenOnesWithTheirDaysLeft() {
        inHousehold()
        val day = 24 * 60 * 60 * 1000L
        details.invites =
            listOf(
                OpenInvite("c1", "sam", now + 6 * day - 1),
                OpenInvite("c2", "anna", now + 1),
                OpenInvite("c3", "sam", now - 1),
            )
        val viewModel = viewModel()
        details.openedFor shouldBe listOf("h1")
        viewModel.uiState.value.invites shouldBe listOf(InviteRow("c1", 6), InviteRow("c2", 1))
    }

    @Test
    fun aFailedInviteReadShowsNoInvitesAndNoMessage() {
        inHousehold()
        details.invites = null
        val state = viewModel().uiState.value
        state.invites shouldBe emptyList()
        state.message shouldBe null
    }

    @Test
    fun inviteMakesACodeForTheScreenToShareAndListsIt() {
        inHousehold()
        val code = Invites.newCode("h1".padEnd(20, 'x'), java.security.SecureRandom())
        households.inviteResult = code
        val viewModel = viewModel()
        details.invites = listOf(OpenInvite(code, "sam", now + 1000))
        viewModel.invite()
        households.invitesMade shouldBe listOf("h1")
        viewModel.uiState.value.shareCode shouldBe code
        viewModel.uiState.value.invites shouldBe listOf(InviteRow(code, 1))
        viewModel.shared()
        viewModel.uiState.value.shareCode shouldBe null
    }

    @Test
    fun inviteOfflineOrFailedShareNothingAndSaySo() {
        inHousehold()
        val viewModel = viewModel()
        connectivity.online = false
        viewModel.invite()
        viewModel.uiState.value.message shouldBe HouseholdMessage.NeedsConnection
        connectivity.online = true
        households.inviteResult = null
        viewModel.invite()
        viewModel.uiState.value.message shouldBe HouseholdMessage.InviteFailed
        viewModel.uiState.value.shareCode shouldBe null
    }

    @Test
    fun revokeDeletesTheInviteAndDropsItFromTheList() {
        inHousehold()
        details.invites = listOf(OpenInvite("c1", "sam", now + 1000), OpenInvite("c2", "sam", now + 1000))
        val viewModel = viewModel()
        viewModel.revoke("c1")
        details.revoked shouldBe listOf("c1")
        viewModel.uiState.value.invites shouldBe listOf(InviteRow("c2", 1))
    }

    @Test
    fun aRefusedOrOfflineRevokeKeepsTheInviteAndSaysSo() {
        inHousehold()
        details.invites = listOf(OpenInvite("c1", "sam", now + 1000))
        val viewModel = viewModel()
        connectivity.online = false
        viewModel.revoke("c1")
        details.revoked shouldBe emptyList()
        viewModel.uiState.value.message shouldBe HouseholdMessage.NeedsConnection
        connectivity.online = true
        details.revokeResult = false
        viewModel.revoke("c1")
        viewModel.uiState.value.invites shouldBe listOf(InviteRow("c1", 1))
        viewModel.uiState.value.message shouldBe HouseholdMessage.RevokeFailed
    }

    @Test
    fun aGoneHouseholdIsShownAsGoneAndALeftOneFollowsTheUserDoc() {
        inHousehold()
        details.household.value = HouseholdState.Gone
        val viewModel = viewModel()
        viewModel.uiState.value.household shouldBe HouseholdState.Gone
        membership.user = CurrentUser("sam", null)
        viewModel.uiState.value.householdId shouldBe null
        viewModel.uiState.value.household shouldBe null
    }

    @Test
    fun aSuccessfulRevokeClearsTheMessageOfAnEarlierOne() {
        inHousehold()
        details.invites = listOf(OpenInvite("c1", "sam", now + 1000))
        val viewModel = viewModel()
        connectivity.online = false
        viewModel.revoke("c1")
        connectivity.online = true
        viewModel.revoke("c1")
        viewModel.uiState.value.invites shouldBe emptyList()
        viewModel.uiState.value.message shouldBe null
    }

    @Test
    fun anInviteReadThatCouldNotBeMadeIsMarkedFailedAndRetriedOnRequest() {
        inHousehold()
        details.invites = listOf(OpenInvite("c1", "sam", now + 1000))
        connectivity.online = false
        val viewModel = viewModel()
        viewModel.uiState.value.invitesFailed shouldBe true
        viewModel.uiState.value.invites shouldBe emptyList()
        connectivity.online = true
        viewModel.retryInvites()
        viewModel.uiState.value.invitesFailed shouldBe false
        viewModel.uiState.value.invites shouldBe listOf(InviteRow("c1", 1))
    }

    @Test
    fun aSecondCreateOrInviteWhileTheFirstIsPendingDoesNothing() {
        inHousehold()
        val viewModel = viewModel()
        households.gate = CompletableDeferred()
        viewModel.invite()
        viewModel.invite()
        households.invitesMade shouldBe listOf("h1")
        viewModel.uiState.value.busy shouldBe true
        households.gate?.complete(Unit)
        viewModel.uiState.value.busy shouldBe false
        membership.user = CurrentUser("sam", null)
        viewModel.nameChanged("Vestergade 12")
        households.gate = CompletableDeferred()
        viewModel.create()
        viewModel.create()
        households.created shouldBe listOf("Vestergade 12")
        households.gate?.complete(Unit)
    }
}
