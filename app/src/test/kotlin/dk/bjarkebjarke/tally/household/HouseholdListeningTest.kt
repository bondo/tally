package dk.bjarkebjarke.tally.household

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M2-343 HH-04.1

/** M2-343: the user doc and the household are listened to only while a screen shows them, and 5 seconds after. */
@OptIn(ExperimentalCoroutinesApi::class)
class HouseholdListeningTest {
    private val membership = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val details = FakeHouseholdDetails()
    private val joins = JoinProgress()
    private val session = FakeSessionState(true)
    private val dispatcher = UnconfinedTestDispatcher()
    private val screen = CoroutineScope(dispatcher)
    private val viewModel by lazy {
        HouseholdViewModel(
            membership,
            FakeHouseholds(membership),
            details,
            FakeConnectivity(),
            AppSignals(joins, UpdateRechecks()),
            PhoneState(SavedStateHandle(), session),
        )
    }
    private val state get() = viewModel.uiState.value

    @Before
    fun mainDispatcher() = Dispatchers.setMain(dispatcher)

    @After
    fun resetDispatcher() {
        screen.cancel()
        Dispatchers.resetMain()
    }

    private fun show(): Job = screen.launch { viewModel.uiState.collect {} }

    private fun after(ms: Long) {
        dispatcher.scheduler.advanceTimeBy(ms)
        dispatcher.scheduler.runCurrent()
    }

    private fun listeners() =
        listOf(membership.listeners, details.household.subscriptionCount.value, details.members.subscriptionCount.value)

    @Test
    fun nothingIsListenedToOrReadWhileNoScreenShowsIt() {
        viewModel
        after(60_000)
        listeners() shouldBe listOf(0, 0, 0)
        details.openedFor shouldBe emptyList()
    }

    @Test
    fun itIsListenedToWhileShownAndForFiveSecondsAfter() {
        val shown = show()
        listeners() shouldBe listOf(1, 1, 1)
        shown.cancel()
        after(4_999)
        listeners() shouldBe listOf(1, 1, 1)
        after(2)
        listeners() shouldBe listOf(0, 0, 0)
    }

    @Test
    fun shownAgainItListensAgainAndKeepsWhatTheUserWasDoing() {
        val shown = show()
        viewModel.ask(ManageConfirm.Leave)
        shown.cancel()
        after(5_001)
        show()
        listeners() shouldBe listOf(1, 1, 1)
        (state.confirm to state.householdId) shouldBe (ManageConfirm.Leave to "h1")
    }

    @Test
    fun shownAgainItShowsTheMembersAndTheOwnerAsTheyAreNow() {
        details.members.value = listOf(HouseholdMember("sam", "Sam"))
        val shown = show()
        shown.cancel()
        after(5_001)
        val members = listOf(HouseholdMember("sam", "Sam J."), HouseholdMember("anna", "Anna"))
        details.members.value = members
        details.household.value = HouseholdState.Live("Vestergade 12", "anna")
        show()
        state.members shouldBe members
        state.household shouldBe HouseholdState.Live("Vestergade 12", "anna")
    }

    @Test
    fun aNewVisitAfterTheListenersStoppedReadsTheInvitesOnce() {
        val shown = show()
        viewModel.visits.opened()
        shown.cancel()
        viewModel.visits.closed()
        after(5_001)
        viewModel.visits.opened()
        show()
        details.openedFor shouldBe listOf("h1", "h1")
    }

    @Test
    fun aNewVisitWhileTheListenersStillRunReadsTheInvitesAgain() {
        val shown = show()
        viewModel.visits.opened()
        shown.cancel()
        viewModel.visits.closed()
        after(1_000)
        viewModel.visits.opened()
        show()
        details.openedFor shouldBe listOf("h1", "h1")
    }

    @Test
    fun aJoinDoneWhileNoScreenShowsItStartsNoListener() {
        membership.user = CurrentUser("sam", null)
        val shown = show()
        joins.started()
        membership.user = CurrentUser("sam", "h1") // the join's early write, seen before the screen is left
        shown.cancel()
        after(5_001)
        joins.done()
        listeners() shouldBe listOf(0, 0, 0)
        show()
        listeners() shouldBe listOf(1, 1, 1)
    }

    @Test
    fun aSignOutWhileNoScreenShowsItForgetsTheTypedNameAndTheHousehold() {
        membership.user = CurrentUser("sam", null)
        val shown = show()
        viewModel.nameChanged("Vestergade 12")
        shown.cancel()
        after(5_001)
        session.signedIn = false
        (state.loaded to state.householdId) shouldBe (false to null)
        state.newName shouldBe ""
    }
}
