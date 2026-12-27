package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ItemSorter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-344 ITEM-05.1

private val LIST = TallyList("l1", ListKind.PLAIN, "Indkøb", "sam", null, Instant.EPOCH, Instant.EPOCH, 2, 0)

private val ITEMS =
    listOf("Milk", "Bread").map {
        ListItem(it, it, false, null, null, "sam", Instant.ofEpochSecond(1), Instant.EPOCH, "sam")
    }

/** M2-344 (R-03): the open list counts its sorts and name keys over the reports of one open. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenListSortsTest {
    private var sorts = 0
    private var keys = 0
    private val items = FakeItems("sam")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }

    @Before
    fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun reset() = Dispatchers.resetMain()

    @Test
    fun aReportOfTheListAloneSortsNothingAndATickMakesNoKey() =
        runTest {
            val work = OpenListWork()
            work.sorter = { ItemSorter(onSort = { sorts++ }, onKey = { keys++ }) }
            val model = OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails(), work) { 0L }
            items.seed(LIST, ITEMS)
            model.open("l1")
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect {} }
            (sorts to keys) shouldBe (1 to 2)

            items.seed(LIST.copy(name = "Mad"), ITEMS)
            (model.uiState.value as OpenListUiState.Loaded).name shouldBe "Mad"
            (sorts to keys) shouldBe (1 to 2)

            items.seed(LIST.copy(name = "Mad"), listOf(ITEMS[0].copy(have = true), ITEMS[1]))
            (sorts to keys) shouldBe (2 to 2)
        }
}
