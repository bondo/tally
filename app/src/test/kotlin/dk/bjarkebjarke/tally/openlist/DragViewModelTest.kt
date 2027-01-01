package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderMove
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
import kotlinx.coroutines.CompletableDeferred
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
        read: Boolean = true,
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
        if (read) orders.seed("l1", OpenOrder.ByHand(HandOrder(ITEMS.map { it.id }, emptyMap())))
    }

    private fun TestScope.open(port: ItemOrders = orders): OpenListViewModel {
        val model =
            OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails(), OpenListWork(orders = port)) {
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

    /** The order as the phone shows it once the last move is applied. */
    private fun shows() =
        orders.seed(
            "l1",
            OpenOrder.ByHand(
                HandOrder(
                    ITEMS.map { it.id },
                    orders.moved
                        .last()
                        .second.places,
                ),
            ),
        )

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
            // Queued is not yet shown: the row stays where it was dropped until the new order is read
            model.heldNames() shouldBe listOf("Bread", "Cheese", "Apple", "Dates")
            shows()
            model.dragging.value.shouldBeNull()
            model.moved.value shouldBe Moved("Apple", "Apple", 3, 4, 1)
        }

    @Test
    fun `a row dropped where it was writes nothing, also when the list changed meanwhile`() =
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
            // Said as it landed, not as it was at the lift
            model.moved.value shouldBe Moved("Dates", "Dates", 1, 4, 1)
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
    fun `a row that a filter comes to hide during the drag is still where the drop lands by`() =
        runTest {
            for ((to, order) in listOf(1 to "Apple Dates Bread Cheese", 0 to "Dates Apple Bread Cheese")) {
                seed()
                val model = open()
                model.setFilter(ItemFilter.MISSING)
                model.lift("Dates")
                model.dragTo(to)
                seed(ITEMS.map { if (it.id == "Apple") it.copy(have = true) else it })
                model.drop()
                written().joinToString(" ") shouldBe order
                model.moved.value shouldBe Moved("Dates", "Dates", 1, 2, 1)
                orders.moved.clear()
            }
        }

    @Test
    fun `a row on its way is left alone, and is let go of after a while without the new order`() =
        runTest {
            seed()
            val answer = CompletableDeferred<OrderMove>()
            var sent = 0
            val model =
                open(
                    object : ItemOrders by orders {
                        override suspend fun move(
                            listId: String,
                            move: HandMove,
                        ) = answer.also { sent++ }.await()
                    },
                )
            model.lift("Apple")
            model.dragTo(9)
            model.dragTo(1)
            model.drop()
            model.dragTo(3)
            model.cancelDrag()
            model.lift("Dates") shouldBe false // a dropped row is still on its way
            model.drop()
            sent shouldBe 1
            model.heldNames() shouldBe listOf("Bread", "Apple", "Cheese", "Dates")
            answer.complete(OrderMove.Queued)
            // The items change, and the dropped one goes, while the order is not read anew: still held, nothing said
            seed(ITEMS + item("Eggs", 5), read = false)
            seed(ITEMS.drop(1), read = false)
            model.dragging.value.shouldNotBeNull()
            model.notice.value.shouldBeNull()
            testScheduler.advanceUntilIdle()
            model.dragging.value.shouldBeNull()
        }

    @Test
    fun `a move that is not written lets go at once and says nothing`() =
        runTest {
            seed()
            orders.moveAnswer = OrderMove.Failed
            val model = open()
            model.lift("Apple")
            model.dragTo(1)
            model.drop()
            model.dragging.value.shouldBeNull()
            model.moved.value.shouldBeNull()
        }

    @Test
    fun `a held row that a filter comes to hide stays held, and a list no longer in My order ends the drag`() =
        runTest {
            seed()
            val model = open()
            model.setFilter(ItemFilter.MISSING)
            model.lift("Apple")
            seed(ITEMS.map { if (it.id == "Apple") it.copy(have = true) else it })
            model.dragging.value.shouldNotBeNull()
            seed(sort = ItemOrder.KIND)
            model.dragging.value.shouldBeNull()
            model.notice.value.shouldBeNull()
        }

    @Test
    fun `the removal of a held row is never told of on the home, nor is an older one again`() =
        runTest {
            seed()
            val model = open()
            items.denials.tryEmit(ItemDenial("l1", "Old", DeniedWrite.ItemRemoved))
            model.dismissNotice()
            model.lift("Apple")
            seed(ITEMS.drop(1))
            model.notice.value shouldBe OpenListNotice.ItemRemoved
            model.close()
            model.homeNotice.value.shouldBeNull()
        }

    @Test
    fun `the removal of a held row leaves a loss message, which still goes to the home`() =
        runTest {
            seed()
            val model = open()
            items.denials.tryEmit(ItemDenial("l1", "Old", DeniedWrite.ListFull))
            val loss = model.notice.value.shouldNotBeNull()
            model.lift("Apple")
            seed(ITEMS.drop(1))
            model.dragging.value.shouldBeNull()
            model.notice.value shouldBe loss
            model.close()
            model.homeNotice.value.shouldNotBeNull()
        }

    @Test
    fun `only a row that can be moved is lifted`() =
        runTest {
            seed(sort = ItemOrder.KIND)
            val model = open()
            model.lift("Apple") shouldBe false
            model.dragging.value.shouldBeNull()
            seed()
            model.lift("Gone") shouldBe false
            model.dragging.value.shouldBeNull()
            model.lift("Apple") shouldBe true
            model.dragging.value.shouldNotBeNull()
        }
}
