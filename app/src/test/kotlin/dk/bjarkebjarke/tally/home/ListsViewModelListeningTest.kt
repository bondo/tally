package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.connectivity.DeviceBannerUpdates
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeEmailVerification
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeListSortStore
import dk.bjarkebjarke.tally.testing.FakeLists
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M3-24.6 LIST-01.1

private const val PAST_GRACE_MS = 5_001L

private fun list(
    id: String,
    by: String,
    shared: String? = null,
    updated: Long = 0,
) = TallyList(id, ListKind.PLAIN, "n$id", by, shared, Instant.EPOCH, Instant.ofEpochSecond(updated), 30, 12)

/** M3-24.6: the overview and the member names are listened to only while the Lists screen shows. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListsViewModelListeningTest {
    private val lists = FakeLists("sam", "h1")
    private val opened = FakeLastOpenedStore()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val details = FakeHouseholdDetails()
    private val seen = mutableListOf<ListsUiState>()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private val model by lazy {
        val banners = DeviceBannerUpdates(FakeConnectivity()) { lists.unsent.updates }
        val account = ListsAccount(me, FakeEmailVerification())
        ListsViewModel(lists, opened, account, details, banners, FakeListSortStore())
    }

    private fun TestScope.collect(): Job =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect { seen += it } }

    private fun latest() = seen.last() as ListsUiState.Loaded

    private fun ids() = latest().rows.map { it.id }

    private fun TestScope.cover() {
        model.shown(false)
        advanceTimeBy(PAST_GRACE_MS)
    }

    private fun seedTwo() {
        lists.seed(list("a", "sam", updated = 2))
        lists.seed(list("b", "anna", "h1", updated = 1))
        details.members.value = listOf(HouseholdMember("sam", "Sam"), HouseholdMember("anna", "Anna"))
    }

    @Test
    fun coveredThereIsNoOverviewNorMemberListenerAndShownAgainThereIsOneOfEach() =
        runTest {
            seedTwo()
            model.shown(true)
            collect()
            lists.listening shouldBe 1
            details.members.subscriptionCount.value shouldBe 1
            cover()
            lists.listening shouldBe 0
            details.members.subscriptionCount.value shouldBe 0
            model.shown(true)
            lists.listening shouldBe 1
            details.members.subscriptionCount.value shouldBe 1
        }

    @Test
    fun aQuickReturnKeepsTheListener() =
        runTest {
            model.shown(true)
            collect()
            model.shown(false)
            advanceTimeBy(PAST_GRACE_MS - 2)
            lists.listening shouldBe 1
            model.shown(true)
            advanceTimeBy(PAST_GRACE_MS)
            lists.listening shouldBe 1
        }

    @Test
    fun aScreenLeavingAfterTheNextOneShowedKeepsTheListener() =
        runTest {
            model.shown(true) // the home behind a notice
            collect()
            model.shown(true) // the home itself
            cover()
            lists.listening shouldBe 1
        }

    @Test
    fun neverShownAsWithAListRestoredOpenItReadsOnceAndListensNoMore() =
        runTest {
            seedTwo()
            collect()
            lists.listening shouldBe 0
            ids() shouldBe listOf("a", "b") // Back shows rows, and the start knows what is unsent
            latest().stale shouldBe true
            lists.rename("a", "Weekend")
            latest().rows.first().name shouldBe "na"
        }

    @Test
    fun aListRenamedMeanwhileIsRightOnReturnWithNoLoadingAndNoNamelessRow() =
        runTest {
            seedTwo()
            model.shown(true)
            collect()
            cover()
            seen.clear()
            lists.rename("a", "Weekend")
            model.shown(true)
            latest().rows.map { it.name } shouldBe listOf("Weekend", "nb")
            latest().stale shouldBe false
            seen shouldNotContain ListsUiState.Loading
            seen.forEach { state ->
                (state as ListsUiState.Loaded).rows.single { it.id == "b" }.sharing shouldBe Sharing.Shared("Anna")
            }
        }

    @Test
    fun coveredTheRowsStillMoveForTheListJustOpenedAndAreMarkedAsOfAnEarlierRead() =
        runTest {
            seedTwo()
            model.shown(true)
            collect()
            ids() shouldBe listOf("a", "b")
            cover()
            opened.save("b", 9_000)
            ids() shouldBe listOf("b", "a")
            latest().stale shouldBe true
        }

    @Test
    fun aReturnAfterTheScreenWasNotCollectedKeepsTheRowsAndDoesNotListen() =
        runTest {
            seedTwo()
            model.shown(true)
            val first = collect()
            cover()
            first.cancel()
            advanceTimeBy(PAST_GRACE_MS)
            seen.clear()
            collect()
            lists.listening shouldBe 0
            seen shouldNotContain ListsUiState.Loading
            ids() shouldBe listOf("a", "b")
        }

    @Test
    fun coveredAHouseholdChangeKeepsOnlyTheOwnRowsAndNoLoading() =
        runTest {
            seedTwo()
            model.shown(true)
            collect()
            cover()
            seen.clear()
            me.user = CurrentUser("sam", null) // left the household
            ids() shouldBe listOf("a")
            seen shouldNotContain ListsUiState.Loading
            lists.listening shouldBe 0
        }

    @Test
    fun coveredSignedOutAndAnotherUserSeeNoneOfTheOldRows() =
        runTest {
            seedTwo()
            model.shown(true)
            collect()
            cover()
            me.user = null
            seen.last() shouldBe ListsUiState.Loading
            seen.clear()
            lists.unreadable = true // whatever shows now was not read for them
            me.user = CurrentUser("eve", null)
            latest().rows shouldBe emptyList()
        }
}
