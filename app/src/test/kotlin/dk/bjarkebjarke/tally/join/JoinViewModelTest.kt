package dk.bjarkebjarke.tally.join

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.InviteLookup
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.household.JoinProgress
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeSessionState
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

private const val CODE = "Kq3ZtW9xLm2RbV7nPc4D_Zx8Qw1Er5Ty3Ui7Op9As2D"

// trace: M1-20.2 HH-03.4 HH-03.5 HH-03.6 HH-03.7 SYNC-03.1
// trace: M2-180.5

/** M1-20.2 (HH-03): what the join screen's view model shows and does, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class JoinViewModelTest {
    private val membership = FakeCurrentMembership()
    private val households = FakeHouseholds(membership)
    private val connectivity = FakeConnectivity()
    private val progress = JoinProgress()
    private val session = FakeSessionState(signedIn = true)
    private val viewModel by lazy { JoinViewModel(membership, households, connectivity, progress, session) }
    private val state get() = viewModel.uiState.value
    private val open = JoinUiState.Open("Vestergade 12")

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    @Test
    fun showsTheInvitesOwnHouseholdName() {
        viewModel.open(CODE)
        state shouldBe open
        households.looked shouldBe listOf(CODE)
    }

    @Test
    fun anExpiredUsedOrRevokedInviteIsTheMessageAndJoinsNothing() {
        households.lookup = InviteLookup.Unusable
        viewModel.open(CODE)
        state shouldBe JoinUiState.Unusable
        viewModel.confirm()
        households.joined shouldBe emptyList()
    }

    @Test
    fun aUserAlreadyInAHouseholdIsToldToLeaveFirstWithoutReadingTheInvite() {
        membership.user = CurrentUser("sam", "h9")
        viewModel.open(CODE)
        state shouldBe JoinUiState.AlreadyInHousehold
        households.looked shouldBe emptyList()
    }

    @Test
    fun noSignedInUserIsAFailureThatReadsNothing() {
        membership.user = null
        viewModel.open(CODE)
        state shouldBe JoinUiState.Failed
        households.looked shouldBe emptyList()
    }

    @Test
    fun offlineTheReadNeedsAConnectionAndRetryReadsAgainOnceOnline() {
        connectivity.online = false
        viewModel.open(CODE)
        state shouldBe JoinUiState.NeedsConnection
        households.looked shouldBe emptyList()
        connectivity.online = true
        viewModel.retry()
        state shouldBe open
    }

    @Test
    fun aFailedReadCanBeRetried() {
        households.lookup = InviteLookup.Failed
        viewModel.open(CODE)
        state shouldBe JoinUiState.Failed
        households.lookup = InviteLookup.Open("Vestergade 12")
        viewModel.retry()
        state shouldBe open
    }

    @Test
    fun openingTheSameCodeAgainDoesNotReadItAgainButANewCodeDoes() {
        viewModel.open(CODE)
        viewModel.open(CODE)
        households.looked shouldBe listOf(CODE)
        viewModel.open("other")
        households.looked shouldBe listOf(CODE, "other")
    }

    @Test
    fun confirmingJoinsWithTheCodeAndEndsTheScreen() {
        viewModel.open(CODE)
        viewModel.confirm()
        households.joined shouldBe listOf(CODE)
        state shouldBe JoinUiState.Joined
    }

    @Test
    fun theJoinIsOpenForTheHouseholdScreenUntilItReturns() {
        val gate = CompletableDeferred<Unit>()
        households.gate = gate
        viewModel.open(CODE)
        viewModel.confirm()
        progress.joining.value shouldBe true
        gate.complete(Unit)
        progress.joining.value shouldBe false
        households.joined shouldBe listOf(CODE)
    }

    @Test
    fun aFailedJoinClosesTheProgressToo() {
        val gate = CompletableDeferred<Unit>()
        households.gate = gate
        households.joinResult = Membership.Failed
        viewModel.open(CODE)
        viewModel.confirm()
        progress.joining.value shouldBe true
        gate.complete(Unit)
        progress.joining.value shouldBe false
        households.joined shouldBe listOf(CODE)
    }

    @Test
    fun closingTheScreenWhileJoiningKeepsTheProgressOpenUntilTheCommitLands() {
        val gate = CompletableDeferred<Unit>()
        households.gate = gate
        viewModel.open(CODE)
        viewModel.confirm()
        viewModel.close() // "Not now" or Back: the commit keeps running
        progress.joining.value shouldBe true
        gate.complete(Unit)
        progress.joining.value shouldBe false
        state shouldBe JoinUiState.Loading // the late answer is not shown on a closed screen
    }

    @Test
    fun anOfflineJoinLeavesTheProgressClosed() {
        viewModel.open(CODE)
        connectivity.online = false
        viewModel.confirm()
        progress.joining.value shouldBe false
    }

    @Test
    fun aSecondTapWhileJoiningJoinsOnce() {
        val gate = CompletableDeferred<Unit>()
        households.gate = gate
        viewModel.open(CODE)
        viewModel.confirm()
        (state as JoinUiState.Open).joining shouldBe true
        viewModel.confirm()
        gate.complete(Unit)
        households.joined shouldBe listOf(CODE)
    }

    @Test
    fun offlineConfirmJoinsNothingAndSaysJoiningNeedsAConnection() {
        viewModel.open(CODE)
        connectivity.online = false
        viewModel.confirm()
        households.joined shouldBe emptyList()
        state shouldBe open.copy(message = JoinMessage.NeedsConnection)
    }

    @Test
    fun aRefusedOrFailedJoinShowsItsMessageAndKeepsTheScreenForANewTry() {
        viewModel.open(CODE)
        households.joinResult = Membership.Failed
        viewModel.confirm()
        state shouldBe open.copy(message = JoinMessage.Failed)
        households.joinResult = Membership.InviteUnusable
        viewModel.confirm()
        state shouldBe JoinUiState.Unusable
    }

    // trace: M2-372.1.2.1
    @Test
    fun aJoinOnAFullPhoneSaysSoAndJoinsOnceThereIsRoom() {
        viewModel.open(CODE)
        households.joinResult = Membership.NoRoom
        viewModel.confirm()
        state shouldBe open.copy(message = JoinMessage.OutOfStorage)
        progress.joining.value shouldBe false
        households.joinResult = Membership.Member("h1")
        viewModel.confirm()
        state shouldBe JoinUiState.Joined
    }

    @Test
    fun aJoinRefusedForOneHouseholdPerUserShowsLeaveFirst() {
        viewModel.open(CODE)
        households.joinResult = Membership.AlreadyInHousehold
        viewModel.confirm()
        state shouldBe JoinUiState.AlreadyInHousehold
    }

    @Test
    fun openingTheSameCodeAfterTheScreenClosedReadsTheInviteAgain() {
        membership.user = CurrentUser("sam", "h9")
        viewModel.open(CODE)
        state shouldBe JoinUiState.AlreadyInHousehold
        viewModel.close()
        membership.user = CurrentUser("sam", null)
        viewModel.open(CODE)
        state shouldBe open
    }

    // trace: M2-316
    @Test
    fun theLinkOfTheHouseholdTheUserIsInSaysSoUntilTheHouseholdIsCleared() {
        membership.user = CurrentUser("sam", CODE.substringBefore('_'))
        viewModel.open(CODE)
        state shouldBe JoinUiState.OwnHousehold
        households.looked shouldBe emptyList()
        viewModel.confirm()
        households.joined shouldBe emptyList()
        membership.user = CurrentUser("sam", null) // removed: the notice's OK clears the household under the screen
        state shouldBe open
    }

    // trace: M2-117 HH-03.6
    @Test
    fun theHouseholdClearedWhileToldToLeaveFirstReadsTheInvite() {
        membership.user = CurrentUser("sam", "h9")
        viewModel.open(CODE)
        membership.user = null // no answer is not "in no household"
        state shouldBe JoinUiState.AlreadyInHousehold
        households.looked shouldBe emptyList()
        membership.user = CurrentUser("sam", null)
        state shouldBe open
        households.looked shouldBe listOf(CODE)
    }

    @Test
    fun aHouseholdClearedAfterTheScreenClosedReadsNothing() {
        membership.user = CurrentUser("sam", "h9")
        viewModel.open(CODE)
        viewModel.close()
        membership.user = CurrentUser("sam", null)
        state shouldBe JoinUiState.Loading
        households.looked shouldBe emptyList()
    }

    @Test
    fun aLateJoinResultDoesNotOverwriteANewerOpen() {
        val gate = CompletableDeferred<Unit>()
        households.gate = gate
        households.joinResult = Membership.Failed
        viewModel.open(CODE)
        viewModel.confirm()
        households.lookup = InviteLookup.Open("Other")
        viewModel.open("other")
        gate.complete(Unit)
        state shouldBe JoinUiState.Open("Other")
    }

    @Test
    fun aSignOutDropsWhatWasReadAndTheSameCodeIsReadAgain() {
        viewModel.open(CODE)
        state shouldBe open
        session.signedIn = false
        state shouldBe JoinUiState.Loading
        session.signedIn = true
        households.lookup = InviteLookup.Open("Nygade 1")
        viewModel.open(CODE)
        state shouldBe JoinUiState.Open("Nygade 1")
        households.looked shouldBe listOf(CODE, CODE)
    }

    @Test
    fun aReadThatAnswersAfterASignOutShowsNothing() {
        val gate = CompletableDeferred<Unit>()
        households.gate = gate
        viewModel.open(CODE)
        session.signedIn = false
        gate.complete(Unit)
        state shouldBe JoinUiState.Loading
    }
}
