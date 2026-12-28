package dk.bjarkebjarke.tally.home

import dk.bjarkebjarke.tally.connectivity.DeviceBannerUpdates
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ArchivedLists
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSort
import dk.bjarkebjarke.tally.domain.list.ListTypeFilter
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

// trace: M2-199.1.3 LIST-01.1 LIST-06.2 LIST-06.3 LIST-06.4
// trace: M2-394 LIST-06.2 LIST-06.4 LIST-07.2 LIST-07.4

private const val PAST_GRACE_MS = 5_001L

private fun own(
    id: String,
    updated: Long,
) = TallyList(id, ListKind.PLAIN, "n$id", "sam", null, Instant.EPOCH, Instant.ofEpochSecond(updated), 30, 12)

/** M2-199.1.3 (LIST-06): archived lists on the Lists screen's view model, with fakes. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListsViewModelArchiveTest {
    private val lists = FakeLists("sam", "h1")
    private val pins = FakePinnedLists()
    private val archive = FakeArchivedLists(pins = pins)

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel(archived: ArchivedLists = archive) =
        ListsViewModel(
            lists,
            ListViewSources(FakeLastOpenedStore(), FakeListSortStore(), pins, archived),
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

    private fun List<ListsUiState>.loaded() = last() as ListsUiState.Loaded

    private fun List<ListsUiState>.current() = loaded().rows.map { it.id }

    private fun List<ListsUiState>.away() = loaded().archived.map { it.id }

    private fun seedToArchive() {
        lists.seed(own("a", 1))
        lists.seed(own("b", 2))
        lists.seed(own("c", 3))
    }

    @Test
    fun anArchivedListLeavesTheRowsAndBringBackPutsItBackUnpinned() =
        runTest {
            seedToArchive()
            pins.ids = setOf("a")
            val seen = states(viewModel())
            seen.current() shouldBe listOf("a", "c", "b")
            seen.away() shouldBe emptyList()
            archive.archive("a")
            seen.current() shouldBe listOf("c", "b")
            seen.away() shouldBe listOf("a")
            archive.unarchive("a")
            seen.current() shouldBe listOf("c", "b", "a")
            seen.loaded().rows.none { it.pinned } shouldBe true
            seen.away() shouldBe emptyList()
        }

    // another phone's pin on an archived list goes with the bring back
    @Test
    fun bringBackTakesOffAPinSetWhileTheListWasArchived() =
        runTest {
            seedToArchive()
            val seen = states(viewModel())
            archive.archive("a")
            pins.pin("a")
            seen.away() shouldBe listOf("a")
            archive.unarchive("a")
            seen.current() shouldBe listOf("c", "b", "a")
            seen.loaded().rows.none { it.pinned } shouldBe true
        }

    @Test
    fun aChangeByAnotherMemberLeavesItArchived() =
        runTest {
            seedToArchive()
            archive.ids = setOf("a")
            val seen = states(viewModel())
            lists.rename("a", "renamed")
            seen.current() shouldBe listOf("c", "b")
            seen.loaded().archived.map { it.name } shouldBe listOf("renamed")
        }

    @Test
    fun coveredAnArchiveStillMovesTheKeptRowsAndDoesNotListen() =
        runTest {
            seedToArchive()
            val model = viewModel()
            val seen = states(model)
            model.shown(false)
            advanceTimeBy(PAST_GRACE_MS)
            archive.archive("a")
            seen.current() shouldBe listOf("c", "b")
            seen.away() shouldBe listOf("a")
            seen.loaded().stale shouldBe true
            lists.listening shouldBe 0
        }

    // trace: M2-199.1.3 LIST-01.13
    @Test
    fun halfReadWithOnlyArchivedListsIsUnreadAndNotEmpty() =
        runTest {
            seedToArchive()
            archive.ids = setOf("a", "b", "c")
            lists.householdUnreadable = true
            val seen = states(viewModel())
            seen.loaded().failed shouldBe true
            seen.loaded().partialNotice shouldBe null
            seen.current() shouldBe emptyList()
            seen.away() shouldBe listOf("c", "b", "a")
        }

    @Test
    fun readInFullWithOnlyArchivedListsIsNotUnread() =
        runTest {
            seedToArchive()
            archive.ids = setOf("a", "b", "c")
            val seen = states(viewModel())
            seen.loaded().failed shouldBe false
            seen.loaded().partialNotice shouldBe null
        }

    @Test
    fun halfReadWithAListNotArchivedKeepsTheNotice() =
        runTest {
            seedToArchive()
            archive.ids = setOf("a")
            lists.householdUnreadable = true
            val seen = states(viewModel())
            seen.loaded().failed shouldBe false
            (seen.loaded().partialNotice != null) shouldBe true
            seen.current() shouldBe listOf("c", "b")
        }

    @Test
    fun theArchivedRowsAreInTheChosenOrderAndOfTheShownType() =
        runTest {
            seedToArchive()
            lists.seed(own("d", 4).copy(kind = ListKind.COLLECTION))
            archive.ids = setOf("a", "c", "d", "gone")
            val model = viewModel()
            val seen = states(model)
            seen.away() shouldBe listOf("d", "c", "a")
            model.sortBy(ListSort.NAME)
            seen.away() shouldBe listOf("a", "c", "d")
            model.showType(ListTypeFilter.PLAIN)
            seen.away() shouldBe listOf("a", "c")
            seen.current() shouldBe listOf("b")
            model.showType(ListTypeFilter.COLLECTION)
            seen.away() shouldBe listOf("d")
            model.showType(ListTypeFilter.ALL)
            seen.away() shouldBe listOf("a", "c", "d")
        }

    /** LIST-06.4: the Archived screen closes on this, also when lists of the other type are left in the archive. */
    @Test
    fun bringingBackTheLastOneOfTheShownTypeLeavesNoArchivedRows() =
        runTest {
            seedToArchive()
            lists.seed(own("d", 4).copy(kind = ListKind.COLLECTION))
            archive.ids = setOf("a", "d")
            val model = viewModel()
            val seen = states(model)
            model.showType(ListTypeFilter.COLLECTION)
            seen.away() shouldBe listOf("d")
            archive.unarchive("d")
            seen.away() shouldBe emptyList()
            seen.loaded().allHidden shouldBe false
        }

    /** LIST-07.4: with lists only in the archive and none of the chosen type, never the first-use text. */
    @Test
    fun onlyArchivedListsOfTheOtherTypeAreAllHidden() =
        runTest {
            seedToArchive()
            archive.ids = setOf("a", "b", "c")
            val model = viewModel()
            val seen = states(model)
            seen.loaded().allHidden shouldBe false
            model.showType(ListTypeFilter.COLLECTION)
            seen.loaded().allHidden shouldBe true
            seen.away() shouldBe emptyList()
            model.showType(ListTypeFilter.PLAIN)
            seen.loaded().allHidden shouldBe false
            seen.away() shouldBe listOf("c", "b", "a")
        }

    // trace: M2-394 LIST-01.13

    /** So the chip says that a filter hides what was read; the screen still shows the error. */
    @Test
    fun halfReadWithOnlyArchivedListsOfTheOtherTypeIsUnreadAndHidden() =
        runTest {
            seedToArchive()
            archive.ids = setOf("a", "b", "c")
            lists.householdUnreadable = true
            val model = viewModel()
            val seen = states(model)
            model.showType(ListTypeFilter.COLLECTION)
            seen.loaded().failed shouldBe true
            seen.loaded().allHidden shouldBe true
        }

    @Test
    fun archivedWinsOverPinned() =
        runTest {
            seedToArchive()
            pins.ids = setOf("a")
            archive.ids = setOf("a")
            val seen = states(viewModel())
            seen.current() shouldBe listOf("c", "b")
            seen.away() shouldBe listOf("a")
            seen.loaded().archived.none { it.pinned } shouldBe true
        }

    @Test
    fun archivedListsCountAsHiddenOnlyWithNoneOutsideTheArchive() =
        runTest {
            lists.seed(own("a", 1))
            lists.seed(own("b", 2).copy(kind = ListKind.COLLECTION))
            val model = viewModel()
            val seen = states(model)
            model.showType(ListTypeFilter.COLLECTION)
            archive.archive("b")
            seen.loaded().allHidden shouldBe true
            archive.archive("a")
            seen.loaded().allHidden shouldBe false
            seen.current() shouldBe emptyList()
        }

    @Test
    fun noRowsShowUntilTheArchiveIsKnown() =
        runTest {
            seedToArchive()
            val known = MutableSharedFlow<Set<String>>(replay = 1)
            val late =
                object : ArchivedLists by archive {
                    override fun archived() = known
                }
            val seen = states(viewModel(late))
            seen.last() shouldBe ListsUiState.Loading
            known.emit(setOf("a"))
            seen.current() shouldBe listOf("c", "b")
        }
}
