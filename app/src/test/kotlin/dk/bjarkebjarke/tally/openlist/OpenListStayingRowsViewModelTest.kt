package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.Progress
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.shouldBe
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

private fun list(id: String = "l1") =
    TallyList(id, ListKind.PLAIN, "Indkøb", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

private fun item(
    id: String,
    name: String,
    have: Boolean = false,
) = ListItem(id, name, have, null, null, "sam", Instant.EPOCH, Instant.EPOCH, "sam")

// trace: M2-328 ITEM-04.3 ITEM-05.6 ITEM-05.8

/** M2-328 (ITEM-05.8): with Missing or Have on, a ticked row stays until 2 seconds after the last tap. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenListStayingRowsViewModelTest {
    private val items = FakeItems("sam")
    private val opened = FakeLastOpenedStore()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val details = FakeHouseholdDetails()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    /** The open list "l1" under [filter], and its newest state. */
    private fun TestScope.open(
        filter: ItemFilter,
        vararg rows: ListItem,
    ): Pair<OpenListViewModel, () -> OpenListUiState.Loaded> {
        items.seed(list(), rows.toList())
        val model = OpenListViewModel(items, opened, me, details, now = { 5_000L })
        val seen = mutableListOf<OpenListUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect { seen += it } }
        model.open("l1")
        model.setFilter(filter)
        return model to { seen.last() as OpenListUiState.Loaded }
    }

    private fun names(state: OpenListUiState.Loaded) = state.rows.map { it.name }

    private fun TestScope.after(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    private val abc = arrayOf(item("1", "a"), item("2", "b"), item("3", "c"))

    @Test
    fun underMissingATickedRowStaysInItsPlaceForTwoSecondsAndCountsAtOnce() =
        runTest {
            val (model, shown) = open(ItemFilter.MISSING, *abc)
            model.setHave("2", true)
            names(shown()) shouldBe listOf("a", "b", "c")
            shown().rows.map { it.have } shouldBe listOf(false, true, false)
            shown().progress shouldBe Progress(1, 3)
            after(1_999)
            names(shown()) shouldBe listOf("a", "b", "c")
            after(1)
            names(shown()) shouldBe listOf("a", "c")
        }

    @Test
    fun twoTapsAtTheSameTwoPlacesHitTheirRowsAndBothRowsLeaveTogether() =
        runTest {
            val (model, shown) = open(ItemFilter.MISSING, *abc)
            model.setHave(shown().rows[0].id, true)
            after(200)
            model.setHave(shown().rows[1].id, true)
            names(shown()) shouldBe listOf("a", "b", "c")
            shown().rows.map { it.have } shouldBe listOf(true, true, false)
            shown().progress shouldBe Progress(2, 3)
            after(1_999)
            names(shown()) shouldBe listOf("a", "b", "c")
            after(1)
            names(shown()) shouldBe listOf("c")
        }

    @Test
    fun underHaveAnUntickedRowStaysTooAndATapBackKeepsIt() =
        runTest {
            val (model, shown) =
                open(ItemFilter.HAVE, item("1", "a", have = true), item("2", "b", have = true), item("3", "c"))
            model.setHave("1", false)
            model.setHave("2", false)
            names(shown()) shouldBe listOf("a", "b")
            model.setHave("2", true)
            after(2_000)
            names(shown()) shouldBe listOf("b")
        }

    @Test
    fun choosingAnotherFilterEndsTheWaitAndItsTimeDoesNotCutTheNextShort() =
        runTest {
            val (model, shown) = open(ItemFilter.MISSING, *abc)
            model.setHave("1", true)
            after(1_000)
            model.setFilter(ItemFilter.HAVE)
            names(shown()) shouldBe listOf("a")
            model.setFilter(ItemFilter.MISSING)
            names(shown()) shouldBe listOf("b", "c")
            model.setHave("2", true)
            after(1_999)
            names(shown()) shouldBe listOf("b", "c")
            after(1)
            names(shown()) shouldBe listOf("c")
        }

    @Test
    fun leavingTheListEndsTheWait() =
        runTest {
            val (model, shown) = open(ItemFilter.MISSING, *abc)
            model.setHave("1", true)
            model.close()
            model.open("l1")
            names(shown()) shouldBe listOf("b", "c")
            model.setHave("2", true)
            items.seed(list("l2"))
            model.open("l2")
            model.open("l1")
            names(shown()) shouldBe listOf("c")
        }

    @Test
    fun underAFilterStoredFromBeforeATickedRowStaysToo() =
        runTest {
            val (model, shown) = open(ItemFilter.MISSING, *abc)
            model.close()
            model.open("l1") // the filter is now the stored one, not one chosen since the open
            model.setHave("2", true)
            names(shown()) shouldBe listOf("a", "b", "c")
            after(2_000)
            names(shown()) shouldBe listOf("a", "c")
        }

    @Test
    fun aTickThatIsNotMyTapHidesTheRowAtOnce() =
        runTest {
            val (_, shown) = open(ItemFilter.MISSING, *abc)
            items.setHave("l1", "2", true)
            names(shown()) shouldBe listOf("a", "c")
        }
}
