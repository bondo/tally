package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.connectivity.DeviceBannerUpdates
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.connectivity.WAITING_GRACE_MS
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.household.HouseholdMember
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRow
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.Sharing
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakeListSortStore
import dk.bjarkebjarke.tally.testing.FakeLists
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-29 LIST-01.1 LIST-01.2
// trace: M2-96 LIST-01.7
// trace: M2-152 LIST-01.3
// trace: M2-197 LIST-01.9 LIST-01.10

private fun list(
    id: String,
    by: String,
    shared: String? = null,
    updated: Long = 0,
) = TallyList(id, ListKind.PLAIN, "n$id", by, shared, Instant.EPOCH, Instant.ofEpochSecond(updated), 30, 12)

/** M2-29 (LIST-01): what the Lists view model shows, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListsViewModelTest {
    private val lists = FakeLists("sam", "h1")
    private val opened = FakeLastOpenedStore()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val details = FakeHouseholdDetails()
    private val connectivity = FakeConnectivity()
    private val banners = DeviceBannerUpdates(connectivity) { lists.unsent.updates }
    private val sortStore = FakeListSortStore()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel() = ListsViewModel(lists, opened, me, details, banners, sortStore)

    private fun kotlinx.coroutines.test.TestScope.states(model: ListsViewModel): List<ListsUiState> {
        val seen = mutableListOf<ListsUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect { seen += it } }
        return seen
    }

    @Test
    fun listsThatCouldNotBeReadAreNotAnEmptyScreen() =
        runTest {
            lists.unreadable = true
            states(viewModel()).last() shouldBe ListsUiState.Loaded(emptyList(), failed = true)
        }

    @Test
    fun retryReadsTheListsAgain() =
        runTest {
            lists.seed(list("a", "sam"))
            lists.unreadable = true
            val model = viewModel()
            val seen = states(model)
            lists.unreadable = false
            model.retry()
            val last = seen.last() as ListsUiState.Loaded
            last.failed shouldBe false
            last.rows.map { it.id } shouldBe listOf("a")
        }

    @Test
    fun retryThatIsRefusedAgainStaysFailedAndALaterOneReads() =
        runTest {
            lists.seed(list("a", "sam"))
            lists.unreadable = true
            val model = viewModel()
            val seen = states(model)
            model.retry()
            seen.last() shouldBe ListsUiState.Loaded(emptyList(), failed = true)
            lists.unreadable = false
            model.retry()
            (seen.last() as ListsUiState.Loaded).rows.map { it.id } shouldBe listOf("a")
        }

    @Test
    fun noListsIsALoadedEmptyScreen() =
        runTest {
            states(viewModel()).last() shouldBe ListsUiState.Loaded(emptyList())
        }

    @Test
    fun showsOwnAndSharedListsWithProgressAndTheCreatorsName() =
        runTest {
            lists.seed(list("a", "sam", updated = 1))
            lists.seed(list("b", "anna", "h1", updated = 2))
            details.members.value = listOf(HouseholdMember("sam", "Sam"), HouseholdMember("anna", "Anna"))
            states(viewModel()).last() shouldBe
                ListsUiState.Loaded(
                    listOf(
                        ListRow("b", "nb", Progress(12, 30), Sharing.Shared("Anna")),
                        ListRow("a", "na", Progress(12, 30), Sharing.Private),
                    ),
                )
        }

    @Test
    fun theLastOpenedListIsFirst() =
        runTest {
            lists.seed(list("a", "sam", updated = 1))
            lists.seed(list("b", "sam", updated = 2))
            opened.times = mapOf("a" to 9_000L)
            (states(viewModel()).last() as ListsUiState.Loaded).rows.map { it.id } shouldBe listOf("a", "b")
        }

    @Test
    fun nothingIsShownWhileNobodyIsSignedIn() =
        runTest {
            me.user = null
            states(viewModel()).last() shouldBe ListsUiState.Loading
        }

    @Test
    fun aListOpenedWhileTheScreenIsShownMovesUpAtOnce() =
        runTest {
            lists.seed(list("a", "sam", updated = 1))
            lists.seed(list("b", "sam", updated = 2))
            val seen = states(viewModel())
            (seen.last() as ListsUiState.Loaded).rows.map { it.id } shouldBe listOf("b", "a")
            opened.save("a", 9_000)
            (seen.last() as ListsUiState.Loaded).rows.map { it.id } shouldBe listOf("a", "b")
        }

    @Test
    fun rowsShowWithoutWaitingForTheMembersListener() =
        runTest {
            lists.seed(list("a", "sam", updated = 1))
            details.scriptedMembers.add(emptyFlow())
            states(viewModel()).last() shouldBe
                ListsUiState.Loaded(listOf(ListRow("a", "na", Progress(12, 30), Sharing.Private)))
        }

    @Test
    fun aUserWithoutAHouseholdSeesOwnLists() =
        runTest {
            me.user = CurrentUser("sam", null)
            lists.seed(list("a", "sam", updated = 1))
            states(viewModel()).last() shouldBe
                ListsUiState.Loaded(listOf(ListRow("a", "na", Progress(12, 30), Sharing.Private)))
        }

    @Test
    fun offlineIsOnTheLoadedStateWhileThePhoneIsOffline() =
        runTest {
            val seen = states(viewModel())
            connectivity.online = false
            connectivity.online = true
            seen.filterIsInstance<ListsUiState.Loaded>().map { it.banner }.distinct() shouldBe
                listOf(BannerState.None, BannerState.Offline)
            (seen.last() as ListsUiState.Loaded).banner shouldBe BannerState.None
        }

    // M2-35.1: the bar stays after the network returns while a write is pending, and goes when it is sent.
    @Test
    fun theBarStaysAfterTheNetworkReturnsUntilTheWaitingChangesAreSent() =
        runTest {
            val seen = states(viewModel())
            connectivity.online = false
            lists.create(ListKind.PLAIN, "x") // a write that waits: FakeLists reports it unsent until acknowledged
            advanceTimeBy(WAITING_GRACE_MS + 1)
            connectivity.online = true
            (seen.last() as ListsUiState.Loaded).banner shouldBe BannerState.Waiting
            lists.acknowledge()
            (seen.last() as ListsUiState.Loaded).banner shouldBe BannerState.None
        }

    private fun ids(state: ListsUiState) = (state as ListsUiState.Loaded).rows.map { it.id }

    private fun seedThree() {
        lists.seed(list("a", "sam", updated = 1).copy(name = "Zebra"))
        lists.seed(list("b", "sam", updated = 2).copy(name = "Æble"))
        lists.seed(list("c", "sam", updated = 3).copy(name = "apple"))
    }

    @Test
    fun withNothingStoredTheOrderIsLastOpenedAndTheStateSaysSo() =
        runTest {
            seedThree()
            val state = states(viewModel()).last()
            ids(state) shouldBe listOf("c", "b", "a")
            (state as ListsUiState.Loaded).sort shouldBe ListSort.LAST_OPENED
        }

    @Test
    fun aPinnedListIsFirstInBothOrdersAndUnpinningPutsItBack() =
        runTest {
            seedThree()
            val model = viewModel()
            val seen = states(model)
            ids(seen.last()) shouldBe listOf("c", "b", "a")
            opened.setPinned("a", true)
            ids(seen.last()) shouldBe listOf("a", "c", "b")
            (seen.last() as ListsUiState.Loaded).rows.map { it.pinned } shouldBe listOf(true, false, false)
            model.sortBy(ListSort.NAME)
            ids(seen.last()) shouldBe listOf("a", "c", "b")
            opened.setPinned("b", true)
            ids(seen.last()) shouldBe listOf("a", "b", "c")
            opened.setPinned("a", false)
            opened.setPinned("b", false)
            ids(seen.last()) shouldBe listOf("c", "a", "b")
        }

    @Test
    fun choosingNameSortsByNameAtOnceAndSavesTheChoice() =
        runTest {
            seedThree()
            val model = viewModel()
            val seen = states(model)
            model.sortBy(ListSort.NAME)
            ids(seen.last()) shouldBe listOf("c", "a", "b")
            (seen.last() as ListsUiState.Loaded).sort shouldBe ListSort.NAME
            sortStore.sort shouldBe ListSort.NAME
        }

    @Test
    fun aStoredChoiceOfNameIsUsedByANewViewModelAfterARestart() =
        runTest {
            seedThree()
            sortStore.sort = ListSort.NAME
            ids(states(viewModel()).last()) shouldBe listOf("c", "a", "b")
        }

    @Test
    fun choosingLastOpenedAgainRestoresTheOpenedOrder() =
        runTest {
            seedThree()
            opened.times = mapOf("a" to 9_000L)
            val model = viewModel()
            val seen = states(model)
            model.sortBy(ListSort.NAME)
            model.sortBy(ListSort.LAST_OPENED)
            ids(seen.last()) shouldBe listOf("a", "c", "b")
            sortStore.sort shouldBe ListSort.LAST_OPENED
        }

    @Test
    fun aListOpenedWhileSortedByNameDoesNotMove() =
        runTest {
            seedThree()
            sortStore.sort = ListSort.NAME
            val seen = states(viewModel())
            opened.save("b", 9_000)
            ids(seen.last()) shouldBe listOf("c", "a", "b")
        }

    @Test
    fun aChoiceThatCannotBeSavedStillAppliesForNow() =
        runTest {
            seedThree()
            sortStore.writeFails = true
            val model = viewModel()
            val seen = states(model)
            model.sortBy(ListSort.NAME)
            ids(seen.last()) shouldBe listOf("c", "a", "b")
        }
}
