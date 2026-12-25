package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.connectivity.DeviceBannerUpdates
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeHouseholdNotices
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeListSortStore
import dk.bjarkebjarke.tally.testing.FakeLists
import dk.bjarkebjarke.tally.testing.FakePinnedLists
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

// trace: M2-269.1.1 LIST-01.9 LIST-01.10 LIST-01.11 LIST-01.12 LIST-01.13 LIST-01.14 LIST-01.15

/** M2-269.1.1: when the view model shows the notice that some lists could not be loaded, and how a retry ends. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListsPartialNoticeTest {
    private val lists = FakeLists("sam", "h1")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val connectivity = FakeConnectivity()
    private val notices = FakeHouseholdNotices()
    private val main = UnconfinedTestDispatcher()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(main)

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun seed(
        id: String,
        by: String = "sam",
        shared: String? = null,
    ) = lists.seed(TallyList(id, ListKind.PLAIN, "n$id", by, shared, Instant.EPOCH, Instant.EPOCH, 0, 0))

    private fun TestScope.model(): Pair<ListsViewModel, () -> ListsUiState.Loaded> {
        val model =
            ListsViewModel(
                lists,
                ListViewSources(FakeLastOpenedStore(), FakeListSortStore(), FakePinnedLists()),
                ListsAccount(me, FakeEmailVerification()),
                FakeHouseholdDetails(),
                DeviceBannerUpdates(connectivity) { lists.unsent.updates },
                PartialNoticeSources(notices, connectivity),
            )
        model.shown(true)
        backgroundScope.launch { model.uiState.collect {} }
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
    fun oneFailedReadWithListsFromTheOtherShowsTheNotice() =
        runTest(main) {
            halfRead()
            val state = model().second()
            state.partialNotice.shouldNotBeNull().retrying shouldBe false
            state.rows.map { it.id } shouldBe listOf("a")
        }

    @Test
    fun noFailedReadShowsNoNoticeAlsoOfflineFromThePhonesCopy() =
        runTest(main) {
            seed("a")
            lists.fromPhone = true
            connectivity.online = false
            model().second().partialNotice shouldBe null
        }

    @Test
    fun noListFromEitherReadIsTheFullErrorNotTheNotice() =
        runTest(main) {
            lists.householdUnreadable = true
            val state = model().second()
            state.failed shouldBe true
            state.partialNotice shouldBe null
        }

    @Test
    fun aPendingHouseholdNoticeHidesItAndItStaysAwayAfterOk() =
        runTest(main) {
            notices.notice = HouseholdNotice.Removed(null)
            halfRead()
            val state = model().second
            state().partialNotice shouldBe null
            notices.acknowledge(HouseholdNotice.Removed(null))
            state().partialNotice shouldBe null
        }

    @Test
    fun aNewHouseholdMayShowItAgain() =
        runTest(main) {
            notices.notice = HouseholdNotice.Removed(null)
            halfRead()
            val state = model().second
            state()
            notices.notice = null
            lists.householdId = "h2"
            me.user = CurrentUser("sam", "h2")
            state().partialNotice.shouldNotBeNull()
        }

    @Test
    fun aHouseholdNoticeThatArrivesTakesTheShownNoticeAway() =
        runTest(main) {
            halfRead()
            val state = model().second
            state().partialNotice.shouldNotBeNull()
            notices.notice = HouseholdNotice.HouseholdDeleted(null)
            state().partialNotice shouldBe null
        }

    @Test
    fun aRetryThatReadsBothTakesTheNoticeAway() =
        runTest(main) {
            halfRead()
            val (model, state) = model()
            state()
            lists.householdUnreadable = false
            seed("b", by = "anna", shared = "h1")
            model.retry()
            val after = state()
            after.partialNotice shouldBe null
            after.rows.map { it.id }.toSet() shouldBe setOf("a", "b")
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
    fun aRetryWithNoAnswerEndsAfterTenSeconds() =
        runTest(main) {
            halfRead()
            val (model, state) = model()
            state()
            lists.silent = true
            model.retry()
            advanceTimeBy(9_999)
            state().partialNotice?.retrying shouldBe true
            advanceTimeBy(1)
            state().partialNotice?.retrying shouldBe false
        }

    @Test
    fun aRetryAnsweredByThePhonesCopyOnlyWaitsForTheServer() =
        runTest(main) {
            seed("a")
            lists.ownUnreadable = true
            seed("b", by = "anna", shared = "h1")
            val (model, state) = model()
            state()
            lists.ownUnreadable = false
            lists.fromPhone = true
            model.retry()
            advanceTimeBy(5_000)
            state().partialNotice?.retrying shouldBe true
        }

    @Test
    fun withoutANetworkARetryEndsAfterOneSecond() =
        runTest(main) {
            halfRead()
            val (model, state) = model()
            state()
            connectivity.online = false
            lists.silent = true
            model.retry()
            advanceTimeBy(1_000)
            state().partialNotice?.retrying shouldBe false
        }

    @Test
    fun aLaterAnsweredReadTakesTheNoticeAwayWithoutATap() =
        runTest(main) {
            halfRead()
            val (model, state) = model()
            state()
            lists.householdUnreadable = false
            model.shown(false)
            advanceTimeBy(6_000)
            model.shown(true)
            state().partialNotice shouldBe null
        }
}
