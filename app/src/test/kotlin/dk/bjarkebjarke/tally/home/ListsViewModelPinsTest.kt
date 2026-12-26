package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.connectivity.DeviceBannerUpdates
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
import dk.bjarkebjarke.tally.domain.list.Lists
import dk.bjarkebjarke.tally.domain.list.PinnedLists
import dk.bjarkebjarke.tally.domain.list.TallyList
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
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.onStart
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

// trace: M2-197.1.3 LIST-05.1 LIST-05.2 LIST-05.6 LIST-07.1

private const val PAST_GRACE_MS = 5_001L

private fun own(
    id: String,
    updated: Long,
) = TallyList(id, ListKind.PLAIN, "n$id", "sam", null, Instant.EPOCH, Instant.ofEpochSecond(updated), 30, 12)

/** M2-197.1.3 (LIST-05): pinned lists on the Lists screen's view model, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListsViewModelPinsTest {
    private val lists = FakeLists("sam", "h1")
    private val pins = FakePinnedLists()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel(
        source: Lists = lists,
        pinned: PinnedLists = pins,
    ) = ListsViewModel(
        source,
        ListViewSources(FakeLastOpenedStore(), FakeListSortStore(), pinned, FakeArchivedLists()),
        ListsAccount(FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }, FakeEmailVerification()),
        FakeHouseholdDetails(),
        DeviceBannerUpdates(FakeConnectivity()) { lists.unsent.updates },
        PartialNoticeSources(FakeHouseholdNotices(), FakeConnectivity()),
    ).also { it.shown(true) }

    private fun TestScope.states(model: ListsViewModel): List<ListsUiState> {
        val seen = mutableListOf<ListsUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect { seen += it } }
        return seen
    }

    private fun List<ListsUiState>.pinnedRows() = (last() as ListsUiState.Loaded).rows.map { it.id to it.pinned }

    private fun seedToPin() {
        lists.seed(own("a", 1))
        lists.seed(own("b", 2))
        lists.seed(own("c", 3))
    }

    @Test
    fun aPinnedListIsFirstInBothOrdersAndUnpinningPutsItBack() =
        runTest {
            seedToPin()
            val model = viewModel()
            val seen = states(model)
            seen.pinnedRows() shouldBe listOf("c" to false, "b" to false, "a" to false)
            pins.pin("a")
            seen.pinnedRows() shouldBe listOf("a" to true, "c" to false, "b" to false)
            model.sortBy(ListSort.NAME)
            seen.pinnedRows() shouldBe listOf("a" to true, "b" to false, "c" to false)
            pins.pin("c")
            seen.pinnedRows() shouldBe listOf("a" to true, "c" to true, "b" to false)
            pins.unpin("a")
            pins.unpin("c")
            seen.pinnedRows() shouldBe listOf("a" to false, "b" to false, "c" to false)
        }

    @Test
    fun underATypeFilterThePinnedListsOfThatTypeComeFirst() =
        runTest {
            lists.seed(own("a", 1))
            lists.seed(own("b", 2))
            lists.seed(own("c", 3).copy(kind = ListKind.COLLECTION))
            pins.ids = setOf("a", "c")
            val model = viewModel()
            val seen = states(model)
            model.showType(ListTypeFilter.PLAIN)
            seen.pinnedRows() shouldBe listOf("a" to true, "b" to false)
        }

    // trace: M4-05 LIST-05.6
    // "gone" also stands for a pinned list of a type this app does not know, which the overview leaves out (M4.md K12)
    @Test
    fun pinsMadeElsewhereShowAtTheStartAndUnknownIdsShowNothing() =
        runTest {
            lists.seed(own("a", 1))
            lists.seed(own("b", 2))
            pins.ids = setOf("a", "gone")
            states(viewModel()).pinnedRows() shouldBe listOf("a" to true, "b" to false)
        }

    // N11
    @Test
    fun aPinDoesNotReadTheListsAgain() =
        runTest {
            seedToPin()
            var reads = 0
            val counted =
                object : Lists by lists {
                    override fun overview() = lists.overview().onStart { reads++ }
                }
            val seen = states(viewModel(counted))
            pins.pin("a")
            seen.pinnedRows().first() shouldBe ("a" to true)
            reads shouldBe 1
        }

    // trace: M2-197.1.3 LIST-05.1
    @Test
    fun coveredAPinStillMovesTheKeptRowsAndDoesNotListen() =
        runTest {
            seedToPin()
            val model = viewModel()
            val seen = states(model)
            model.shown(false)
            advanceTimeBy(PAST_GRACE_MS)
            pins.pin("a")
            seen.pinnedRows().first() shouldBe ("a" to true)
            (seen.last() as ListsUiState.Loaded).stale shouldBe true
            lists.listening shouldBe 0
        }

    @Test
    fun noRowsShowUntilThePinsAreKnown() =
        runTest {
            seedToPin()
            val known = MutableSharedFlow<Set<String>>(replay = 1)
            val late =
                object : PinnedLists by pins {
                    override fun pinned() = known
                }
            val seen = states(viewModel(pinned = late))
            seen.last() shouldBe ListsUiState.Loading
            known.emit(setOf("a"))
            seen.pinnedRows().first() shouldBe ("a" to true)
        }
}
