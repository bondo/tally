package dk.bjarkebjarke.tally.home

import androidx.lifecycle.SavedStateHandle
import dk.bjarkebjarke.tally.connectivity.DeviceBannerUpdates
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.household.RefusalCheckedLists
import dk.bjarkebjarke.tally.testing.FakeArchivedLists
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeListSortStore
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakePinnedLists
import dk.bjarkebjarke.tally.testing.FakeSessionState
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-269.1.2 LIST-01.9 LIST-01.10 LIST-01.11 LIST-01.12 LIST-01.13 LIST-01.14 LIST-01.15

@OptIn(ExperimentalCoroutinesApi::class)
class ListsPartialNoticeTest {
    private val lists = FakeLists("sam", "h1")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val connectivity = FakeConnectivity()
    private val notices = FakeHouseholdNotices()
    private val main = UnconfinedTestDispatcher()
    private val seen = mutableListOf<ListsUiState>()
    private var gate: CompletableDeferred<Unit>? = null // while set, a new read waits for it
    private val slow =
        object : Lists by lists {
            override fun overview() =
                flow {
                    gate?.await()
                    emitAll(lists.overview())
                }
        }

    private fun notices() = seen.mapNotNull { (it as? ListsUiState.Loaded)?.partialNotice }

    @Before
    fun mainDispatcher() = Dispatchers.setMain(main)

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun seed(
        id: String,
        by: String = "sam",
        shared: String? = null,
    ) = lists.seed(TallyList(id, ListKind.PLAIN, "n$id", by, shared, Instant.EPOCH, Instant.EPOCH, 0, 0))

    private fun TestScope.model(source: Lists = slow): Pair<ListsViewModel, () -> ListsUiState.Loaded> {
        val model =
            ListsViewModel(
                source,
                ListViewSources(FakeLastOpenedStore(), FakeListSortStore(), FakePinnedLists(), FakeArchivedLists()),
                ListsAccount(me, FakeEmailVerification()),
                FakeHouseholdDetails(),
                DeviceBannerUpdates(connectivity) { lists.unsent.updates },
                PartialNoticeSources(notices, connectivity),
            )
        model.shown(true)
        backgroundScope.launch { model.uiState.collect { seen += it } }
        return model to {
            runCurrent()
            model.uiState.value as ListsUiState.Loaded
        }
    }

    private fun halfRead() {
        seed("a")
        lists.householdUnreadable = true
    }

    @Test
    fun oneFailedReadShowsTheNoticeUntilALaterReadAnswersWithoutATap() =
        runTest(main) {
            halfRead()
            val (model, state) = model()
            state().partialNotice.shouldNotBeNull().retrying shouldBe false
            state().rows.map { it.id } shouldBe listOf("a")
            lists.householdUnreadable = false
            model.shown(false)
            advanceTimeBy(6_000)
            model.deletedHere("a") // half read with nothing left is the full error (LIST-01.13)
            state().run { failed to partialNotice } shouldBe (true to null)
            model.shown(true)
            state().run { failed to partialNotice } shouldBe (false to null)
        }

    @Test
    fun noNoticeWithoutAFailedReadOrWithoutAnyList() =
        runTest(main) {
            seed("a")
            lists.fromPhone = true
            connectivity.online = false // offline, from the phone's copy: nothing has failed
            val (model, state) = model()
            state().partialNotice shouldBe null
            lists.ownUnreadable = true
            lists.householdUnreadable = true
            model.retry()
            state().failed shouldBe true
            state().partialNotice shouldBe null
            val answer = CompletableDeferred<Unit>().also { gate = it }
            lists.ownUnreadable = false
            model.retry()
            seed("b") // only this read sees it: the notice it brings up is new, read out once
            answer.complete(Unit)
            val told = state().partialNotice.shouldNotBeNull().told
            advanceTimeBy(1_000)
            state().partialNotice?.told shouldBe told
        }

    @Test
    fun aHouseholdNoticeHidesItUntilTheHouseholdChanges() =
        runTest(main) {
            halfRead()
            val state = model().second
            val first = state().partialNotice.shouldNotBeNull().told
            notices.notice = HouseholdNotice.HouseholdDeleted(null)
            state().partialNotice shouldBe null
            notices.acknowledge(HouseholdNotice.HouseholdDeleted(null))
            state().partialNotice shouldBe null
            lists.householdId = "h2"
            me.user = CurrentUser("sam", "h2")
            state().partialNotice.shouldNotBeNull().told shouldNotBe first
        }

    @Test
    fun theScreenIsHandedWhatTheViewModelHasHadReadOut() =
        runTest(main) {
            val model = model().first
            val create = CreateListViewModel(lists, SavedStateHandle(), FakeSessionState())
            listsActions(create, model).heard shouldBe model.heard
        }

    @Test
    fun aRetryThatFailsKeepsTheButtonOffForOneSecondAndIsReadOutAgain() =
        runTest(main) {
            halfRead()
            val (model, state) = model()
            val first = state().partialNotice.shouldNotBeNull()
            model.retry()
            state().partialNotice shouldBe first.copy(retrying = true)
            advanceTimeBy(999)
            state().partialNotice?.retrying shouldBe true
            advanceTimeBy(1)
            val ended = state().partialNotice.shouldNotBeNull()
            ended.retrying shouldBe false
            ended.told shouldNotBe first.told
        }

    @Test
    fun aRetryThatGetsNoServerAnswerEndsAfterTenSecondsOrOneWithoutANetwork() =
        runTest(main) {
            lists.ownUnreadable = true
            seed("b", by = "anna", shared = "h1")
            val (model, state) = model()
            state()
            lists.ownUnreadable = false
            lists.fromPhone = true // the phone's copy is no answer
            model.retry()
            advanceTimeBy(500)
            model.retry() // a second tap waits its own 10 s
            advanceTimeBy(9_999)
            state().partialNotice?.retrying shouldBe true
            advanceTimeBy(1)
            state().partialNotice?.retrying shouldBe false
            connectivity.online = false
            model.retry()
            advanceTimeBy(1_000)
            state().partialNotice?.retrying shouldBe false
        }

    @Test
    fun theNoticeWaitsForTheMembershipCheckAndStaysDuringALaterOne() =
        runTest(main) {
            halfRead()
            val check = CompletableDeferred<Unit>().also { notices.check = it }
            val (model, state) = model(RefusalCheckedLists(lists, notices, backgroundScope))
            state().partialNotice shouldBe null
            check.complete(Unit)
            val told = state().partialNotice.shouldNotBeNull().told
            notices.check = CompletableDeferred()
            model.retry()
            state().partialNotice?.told shouldBe told
        }

    @Test
    fun aCheckThatEndsInAHouseholdNoticeNeverShowsIt() =
        runTest(main) {
            halfRead()
            val check = CompletableDeferred<Unit>().also { notices.check = it }
            notices.heldQuiet = true // the overview that ends the check arrives before the check's notice
            val state = model(RefusalCheckedLists(lists, notices, backgroundScope)).second
            state()
            notices.notice = HouseholdNotice.Removed(null)
            check.complete(Unit)
            state()
            notices() shouldBe emptyList()
        }

    @Test
    fun aRetryThatSucceedsLateIsNeverReadOutAsAFailure() =
        runTest(main) {
            halfRead()
            val (model, state) = model()
            val told = state().partialNotice.shouldNotBeNull().told
            lists.householdUnreadable = false
            seed("b", by = "anna", shared = "h1")
            val answer = CompletableDeferred<Unit>().also { gate = it }
            model.retry()
            advanceTimeBy(2_000)
            answer.complete(Unit)
            state().partialNotice shouldBe null
            state().rows.map { it.id }.toSet() shouldBe setOf("a", "b")
            notices().map { it.told }.distinct() shouldBe listOf(told)
        }

    @Test
    fun rowsKeptWhileNotShownCarryNoFalseNotice() =
        runTest(main) {
            halfRead()
            val (model, state) = model()
            state()
            model.shown(false)
            advanceTimeBy(6_000)
            me.user = CurrentUser("sam", "h2") // another household's failed read says nothing here
            state().partialNotice shouldBe null
        }
}
