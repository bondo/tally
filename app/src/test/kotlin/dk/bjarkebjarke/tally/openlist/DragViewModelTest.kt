package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItemOrders
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-270.10 ITEM-08.4 ITEM-08.10

private fun item(
    name: String,
    at: Long,
    have: Boolean = false,
) = ListItem(name, name, have, null, null, "sam", Instant.ofEpochSecond(at), Instant.ofEpochSecond(at), "sam")

private val ITEMS = listOf(item("Apple", 1), item("Bread", 2, have = true), item("Cheese", 3), item("Dates", 4))

/** M2-270.10: a row held by its handle, in the open list's model. */
@OptIn(ExperimentalCoroutinesApi::class)
class DragViewModelTest {
    private val items = FakeItems("sam")
    private val orders = FakeItemOrders()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun seed(
        rows: List<ListItem> = ITEMS,
        sort: ItemOrder = ItemOrder.HAND,
    ) {
        val list =
            TallyList(
                "l1",
                ListKind.PLAIN,
                "Shop",
                "sam",
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                rows.size,
                rows.count { it.have },
                sort = sort,
            )
        items.seed(list, rows)
        orders.seed("l1", OpenOrder.ByHand(HandOrder(ITEMS.map { it.id }, emptyMap())))
    }

    private fun TestScope.open(): OpenListViewModel {
        val model =
            OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails(), OpenListWork(orders = orders)) {
                1L
            }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect {} }
        model.open("l1")
        return model
    }

    private fun OpenListViewModel.heldNames() =
        dragging.value
            ?.shown
            ?.rows
            ?.map { it.name }

    /** The names My order would show once the last move is applied to all of [rows]. */
    private fun written(rows: List<ListItem> = ITEMS): List<String> =
        HandOrder(
            ITEMS.map { it.id },
            orders.moved
                .single()
                .second.places,
        ).sort(rows).map { it.name }

    @Test
    fun `the others make room while a row is held, and one move is written at the drop`() =
        runTest {
            seed()
            val model = open()
            model.lift("Apple")
            model.dragTo(1)
            model.dragTo(2)
            model.heldNames() shouldBe listOf("Bread", "Cheese", "Apple", "Dates")
            orders.moved.shouldBeEmpty()
            model.drop()
            written() shouldContainExactly listOf("Bread", "Cheese", "Apple", "Dates")
            model.dragging.value.shouldBeNull()
            model.moved.value shouldBe Moved("Apple", "Apple", 3, 4, 1)
        }

    @Test
    fun `a row dropped where it was writes nothing, also when others moved meanwhile`() =
        runTest {
            seed()
            val model = open()
            model.lift("Bread")
            model.dragTo(3)
            model.dragTo(1)
            seed(ITEMS + item("Eggs", 5))
            model.drop()
            orders.moved.shouldBeEmpty()
            model.dragging.value.shouldBeNull()
        }

    @Test
    fun `the changes of others wait until the drop, and the move is made on the newest list`() =
        runTest {
            seed()
            val model = open()
            model.lift("Dates")
            model.dragTo(1)
            val renamed = ITEMS.map { if (it.id == "Cheese") it.copy(name = "Brie") else it }
            seed(renamed.filterNot { it.id == "Apple" } + item("Eggs", 5))
            model.heldNames() shouldBe listOf("Apple", "Dates", "Bread", "Cheese")
            model.drop()
            // Dropped below Apple, which is gone: it lands above the row that was below it
            written(renamed.drop(1) + item("Eggs", 5)) shouldContainExactly listOf("Dates", "Bread", "Brie", "Eggs")
        }

    @Test
    fun `a drag ends without a write and says so when someone else removes the item`() =
        runTest {
            seed()
            val model = open()
            model.lift("Apple")
            model.dragTo(2)
            seed(ITEMS.drop(1))
            model.dragging.value.shouldBeNull()
            model.notice.value shouldBe OpenListNotice.ItemRemoved
            model.drop()
            orders.moved.shouldBeEmpty()
        }

    @Test
    fun `a drag given up writes nothing, and it ends with the list`() =
        runTest {
            seed()
            val model = open()
            model.lift("Apple")
            model.dragTo(2)
            model.cancelDrag()
            model.dragging.value.shouldBeNull()
            model.lift("Apple")
            model.close()
            model.dragging.value.shouldBeNull()
            model.open("l1")
            model.lift("Apple")
            model.open("l1")
            model.dragging.value.shouldBeNull()
            orders.moved.shouldBeEmpty()
        }

    @Test
    fun `with a filter on the row lands next to the rows shown`() =
        runTest {
            seed()
            val model = open()
            model.setFilter(ItemFilter.MISSING)
            model.lift("Dates")
            model.dragTo(1)
            model.heldNames() shouldBe listOf("Apple", "Dates", "Cheese")
            model.drop()
            written() shouldContainExactly listOf("Apple", "Dates", "Bread", "Cheese")
            model.moved.value shouldBe Moved("Dates", "Dates", 2, 3, 1)
        }

    @Test
    fun `only a row that can be moved is lifted`() =
        runTest {
            seed(sort = ItemOrder.KIND)
            val model = open()
            model.lift("Apple")
            model.dragging.value.shouldBeNull()
            seed()
            model.lift("Gone")
            model.dragging.value.shouldBeNull()
            model.lift("Apple")
            model.dragging.value.shouldNotBeNull()
        }
}
