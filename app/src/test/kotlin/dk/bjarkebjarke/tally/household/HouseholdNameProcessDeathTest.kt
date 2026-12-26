package dk.bjarkebjarke.tally.household

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.domain.household.CurrentMembership
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeHouseholds
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

// trace: M2-157

/**
 * M2-157 (#1266): the name typed on the create-household form comes back after process death, which a new view model on
 * the same [SavedStateHandle] stands for. Only its own account sees it, and a finished form or a sign-out empties it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HouseholdNameProcessDeathTest {
    private val handle = SavedStateHandle()
    private val membership = FakeCurrentMembership()
    private val households = FakeHouseholds(membership)
    private val joins = JoinProgress()
    private val session = FakeSessionState(true)
    private val observer = CoroutineScope(UnconfinedTestDispatcher())

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() {
        observer.cancel()
        Dispatchers.resetMain()
    }

    private fun model(
        me: CurrentMembership = membership,
        server: FakeHouseholds = households,
    ) = HouseholdViewModel(
        me,
        server,
        FakeHouseholdDetails(),
        FakeConnectivity(),
        AppSignals(joins, UpdateRechecks()),
        PhoneState(handle, session),
    ).also { observer.launch { it.uiState.collect {} } }

    private fun typed(name: String = NAME) = model().apply { nameChanged(name) }

    private val HouseholdViewModel.name get() = uiState.value.newName

    private fun kept() = handle.keys().mapNotNull { handle.get<Any?>(it) }

    @Test
    fun theTypedNameComesBack() {
        typed()
        model().name shouldBe NAME
    }

    @Test
    fun itStillComesBackAfterASecondProcessDeathBeforeTheUserDocWasRead() {
        typed()
        val unread =
            object : CurrentMembership {
                override fun current() = emptyFlow<CurrentUser?>()
            }
        model(unread)
        model().name shouldBe NAME
    }

    @Test
    fun anotherAccountNeverSeesTheKeptName() {
        typed()
        membership.user = CurrentUser("kim", null)
        val restored = model()
        restored.name shouldBe ""
        kept() shouldBe emptyList<Any>()
        membership.user = CurrentUser("sam", null)
        restored.name shouldBe ""
    }

    @Test
    fun noStateShowsTheNameWithAnotherAccount() {
        val viewModel = typed()
        val shown = mutableListOf<Pair<String, String>>()
        viewModel.uiState.onEach { shown += it.myUid to it.newName }.launchIn(observer)
        membership.user = CurrentUser("kim", null)
        shown.filter { it.first == "kim" }.map { it.second }.toSet() shouldBe setOf("")
    }

    @Test
    fun signingOutEmptiesTheKeptName() {
        val viewModel = typed()
        membership.user = null
        viewModel.name shouldBe ""
        kept() shouldBe emptyList<Any>()
        membership.user = CurrentUser("sam", null)
        viewModel.name shouldBe ""
    }

    @Test
    fun aRestoreSignedOutEmptiesTheKeptName() {
        typed()
        membership.user = null
        model().name shouldBe ""
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun anErasedNameKeepsNothing() {
        val viewModel = typed()
        viewModel.nameChanged("")
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun aCreatedHouseholdEmptiesTheKeptName() {
        val viewModel = typed()
        viewModel.create()
        viewModel.name shouldBe ""
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun aCreateEmptiesTheKeptNameBeforeTheUserDocShowsTheHousehold() {
        val viewModel = model(server = FakeHouseholds(null)).apply { nameChanged(NAME) }
        viewModel.create()
        viewModel.uiState.value.householdId shouldBe null
        viewModel.name shouldBe ""
        kept() shouldBe emptyList<Any>()
    }

    @Test
    fun aCreateThatFailsAfterItsEarlyLocalWriteKeepsTheName() {
        households.gate = CompletableDeferred()
        households.createResult = Membership.Failed
        val viewModel = typed()
        viewModel.create()
        membership.user = CurrentUser("sam", "h1")
        membership.user = CurrentUser("sam", null)
        households.gate?.complete(Unit)
        viewModel.name shouldBe NAME
        model().name shouldBe NAME
    }

    @Test
    fun aCreateRefusedBecauseTheUserIsInAHouseholdEmptiesTheKeptName() {
        households.gate = CompletableDeferred()
        households.createResult = Membership.AlreadyInHousehold
        val viewModel = typed()
        viewModel.create()
        membership.user = CurrentUser("sam", "h2")
        households.gate?.complete(Unit)
        kept() shouldBe emptyList<Any>()
        membership.user = CurrentUser("sam", null)
        viewModel.name shouldBe ""
    }

    @Test
    fun aCreateEndingAfterAnotherAccountSignedInKeepsWhatThatOneTyped() {
        households.gate = CompletableDeferred()
        val viewModel = model(server = FakeHouseholds(null).also { it.gate = households.gate })
        viewModel.nameChanged(NAME)
        viewModel.create()
        membership.user = null
        membership.user = CurrentUser("kim", null)
        viewModel.nameChanged("Nygade 3")
        households.gate?.complete(Unit)
        viewModel.name shouldBe "Nygade 3"
        model().name shouldBe "Nygade 3"
    }

    @Test
    fun aHouseholdJoinedByAnotherRouteEmptiesTheKeptName() {
        val viewModel = typed()
        membership.user = CurrentUser("sam", "h2")
        kept() shouldBe emptyList<Any>()
        membership.user = CurrentUser("sam", null)
        viewModel.name shouldBe ""
    }

    @Test
    fun aJoinEmptiesTheKeptNameOnceItIsDone() {
        val viewModel = typed()
        joins.started()
        membership.user = CurrentUser("sam", "h2")
        viewModel.name shouldBe NAME
        joins.done()
        viewModel.name shouldBe ""
        kept() shouldBe emptyList<Any>()
    }

    private companion object {
        const val NAME = "Vestergade 12"
    }
}
