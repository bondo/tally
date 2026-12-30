package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.MoveStep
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

// trace: M2-270.9 ITEM-08.5 ITEM-08.10 ITEM-08.11

private fun item(
    name: String,
    at: Long,
    have: Boolean = false,
) = ListItem(name, name, have, null, null, "sam", Instant.ofEpochSecond(at), Instant.ofEpochSecond(at), "sam")

private val ITEMS = listOf(item("Apple", 1), item("Bread", 2, have = true), item("Cheese", 3))
private val START = ITEMS.map { it.id }

/** M2-270.9: a move of the open list's model, of a row by one step of the handle's menu. */
@OptIn(ExperimentalCoroutinesApi::class)
class MoveViewModelTest {
    private val items = FakeItems("sam")
    private val orders = FakeItemOrders()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val placed = mutableMapOf<String, String>()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun seed(
        id: String = "l1",
        sort: ItemOrder = ItemOrder.HAND,
        schema: Long = 1,
        order: OpenOrder = OpenOrder.ByHand(HandOrder(START, emptyMap())),
    ) {
        val list =
            TallyList(
                id,
                ListKind.PLAIN,
                "Shop",
                "sam",
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                ITEMS.size,
                1,
                schemaVersion = schema,
                sort = sort,
            )
        items.seed(list, ITEMS)
        orders.seed(id, order)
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

    private fun OpenListViewModel.loaded() = uiState.value as OpenListUiState.Loaded

    private fun OpenListViewModel.names() = loaded().rows.map { it.name }

    /** What the server's copy shows after [move]. */
    private fun apply(move: HandMove) {
        placed.keys.removeAll(move.takeOut)
        placed.putAll(move.places)
        orders.seed("l1", OpenOrder.ByHand(HandOrder(START, placed.toMap())))
    }

    @Test
    fun `moves are offered only in My order that is read and not read-only`() =
        runTest {
            seed()
            val model = open()
            model.loaded().hand.shouldNotBeNull()
            seed(schema = 99)
            model.loaded().hand.shouldBeNull()
            seed(sort = ItemOrder.KIND)
            model.loaded().hand.shouldBeNull()
            seed(order = OpenOrder.NoDocument)
            model.loaded().hand.shouldBeNull()
        }

    @Test
    fun `each step writes its move and tells where the item landed`() =
        runTest {
            seed()
            val model = open()
            val steps =
                listOf(
                    Triple(MoveStep.UP, listOf("Bread", "Apple", "Cheese"), 1),
                    Triple(MoveStep.DOWN, listOf("Apple", "Bread", "Cheese"), 2),
                    Triple(MoveStep.BOTTOM, listOf("Apple", "Cheese", "Bread"), 3),
                    Triple(MoveStep.TOP, listOf("Bread", "Apple", "Cheese"), 1),
                )
            steps.forEachIndexed { done, (step, names, position) ->
                model.move("Bread", step)
                apply(orders.moved.last().second)
                model.names() shouldContainExactly names
                model.moved.value shouldBe Moved("Bread", "Bread", position, 3, done + 1)
            }
            orders.moved.map { it.first } shouldContainExactly List(steps.size) { "l1" }
        }

    @Test
    fun `with a filter on a move passes the hidden items and counts the rows shown`() =
        runTest {
            seed()
            val model = open()
            model.setFilter(ItemFilter.MISSING)
            model.move("Cheese", MoveStep.UP)
            apply(orders.moved.single().second)
            model.names() shouldContainExactly listOf("Cheese", "Apple")
            model.moved.value shouldBe Moved("Cheese", "Cheese", 1, 2, 1)
            model.setFilter(ItemFilter.ALL)
            model.names() shouldContainExactly listOf("Cheese", "Apple", "Bread")
        }

    @Test
    fun `a move that is not possible writes nothing`() =
        runTest {
            seed()
            val model = open()
            model.move("Apple", MoveStep.UP)
            model.move("Apple", MoveStep.TOP)
            model.move("Cheese", MoveStep.DOWN)
            model.move("Cheese", MoveStep.BOTTOM)
            model.move("Dates", MoveStep.UP)
            seed(sort = ItemOrder.KIND)
            model.move("Bread", MoveStep.UP)
            orders.moved.shouldBeEmpty()
            model.moved.value.shouldBeNull()
        }

    @Test
    fun `a move that is not written is not told`() =
        runTest {
            seed()
            val model = open()
            for (answer in listOf(OrderMove.Failed, OrderMove.ReadOnly)) {
                orders.moveAnswer = answer
                model.move("Bread", MoveStep.UP)
                model.moved.value.shouldBeNull()
            }
            orders.moved.size shouldBe 2
        }

    @Test
    fun `the last move is forgotten when the list is left or opened`() =
        runTest {
            seed()
            val model = open()
            model.move("Bread", MoveStep.UP)
            model.close()
            model.moved.value.shouldBeNull()
            model.open("l1")
            model.move("Bread", MoveStep.UP)
            model.moved.value?.n shouldBe 2 // never the same number twice
            model.open("l1")
            model.moved.value.shouldBeNull()
        }

    // trace: M3-25 ITEM-08.15
    @Test
    fun `Undo takes a move back and Redo makes it again, each with its message`() =
        runTest {
            seed()
            val linked = FakeItemOrders(items)
            linked.seed("l1", OpenOrder.ByHand(HandOrder(START, emptyMap())))
            val model = open(linked)
            model.move("Bread", MoveStep.UP)
            val place =
                linked.moved
                    .single()
                    .second.places["Bread"]
            for ((redo, change, names) in listOf(
                Triple(false, HistoryChange.Move(place, "G001V"), START),
                Triple(true, HistoryChange.Move("G001V", place), listOf("Bread", "Apple", "Cheese")),
            )) {
                model.step(redo)
                model.names() shouldContainExactly names
                val said = model.notice.value as OpenListNotice.Stepped
                (said.step to said.redo) shouldBe (ItemStep.Done(change, "Bread") to redo)
            }
        }

    // trace: M3-25.3 ITEM-08.15
    @Test
    fun `Undo of a move whose place has changed since says so`() =
        runTest {
            seed()
            val linked = FakeItemOrders(items)
            linked.seed("l1", OpenOrder.ByHand(HandOrder(START, emptyMap())))
            val model = open(linked)
            model.move("Apple", MoveStep.BOTTOM)
            linked.seed("l1", OpenOrder.ByHand(HandOrder(START, emptyMap()))) // another phone put it back
            model.step(redo = false)
            (model.notice.value as OpenListNotice.Stepped).step shouldBe ItemStep.MovedSince("Apple")
        }

    @Test
    fun `a move answered after another list was opened is not told there`() = runTest { answeredAfter("l2") }

    @Test
    fun `a move answered after the same list was opened anew is not told there`() = runTest { answeredAfter("l1") }

    /** A move of l1 whose answer comes only after [next] was opened. */
    private fun TestScope.answeredAfter(next: String) {
        seed()
        seed("l2")
        val answer = CompletableDeferred<OrderMove>()
        val slow =
            object : ItemOrders by orders {
                override suspend fun move(
                    listId: String,
                    move: HandMove,
                ) = answer.await()
            }
        val model = open(slow)
        model.move("Bread", MoveStep.UP)
        model.close()
        model.open(next)
        answer.complete(OrderMove.Queued)
        model.moved.value.shouldBeNull()
    }
}
