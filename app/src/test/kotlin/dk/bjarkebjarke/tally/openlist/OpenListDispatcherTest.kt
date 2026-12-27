package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemFilter
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.Items
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.LostAfterRestart
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.QueuedChange
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.domain.list.Wanted
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.testing.FakeArchivedLists
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItemOrders
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import dk.bjarkebjarke.tally.testing.FakePinnedLists
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.FakeServerCopy
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext

// trace: M2-129

/** A background dispatcher that runs nothing until [run]. */
private class Held : CoroutineDispatcher() {
    private val waiting = ArrayDeque<Runnable>()

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        waiting.addLast(block)
    }

    fun run() {
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
    }
}

/** [items], noting the dispatcher each snapshot of an open list is turned into items on. */
private class NotedItems(
    private val items: Items,
) : Items by items {
    val readOn = mutableSetOf<ContinuationInterceptor?>()

    override fun open(listId: String): Flow<OpenList> =
        items.open(listId).onEach { readOn += currentCoroutineContext()[ContinuationInterceptor] }
}

/** [orders], noting the dispatcher each of a list's orders is read on. */
private class NotedOrders(
    private val orders: ItemOrders,
) : ItemOrders by orders {
    val readOn = mutableSetOf<ContinuationInterceptor?>()

    override fun open(listId: String): Flow<OpenOrder> =
        orders.open(listId).onEach { readOn += currentCoroutineContext()[ContinuationInterceptor] }
}

private fun list(id: String) =
    TallyList(id, ListKind.PLAIN, "List $id", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

private fun item(
    id: String,
    name: String,
    have: Boolean = false,
) = ListItem(id, name, have, null, null, "sam", Instant.EPOCH, Instant.EPOCH, "sam")

/** M2-129 (review U-04): the open list's items are read and sorted off the main thread. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenListDispatcherTest {
    private val stored =
        FakeItems("sam").apply {
            seed(list("l1"), listOf(item("1", "Smør", have = true), item("2", "Brød")))
            seed(list("l2"), listOf(item("3", "Æg")))
        }
    private val items = NotedItems(stored)
    private val opened = FakeLastOpenedStore()
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val details = FakeHouseholdDetails()
    private val background = Held()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun viewModel() =
        OpenListViewModel(items, opened, me, details, OpenListWork(background = background)) {
            5_000L
        }

    private fun TestScope.states(model: OpenListViewModel): List<OpenListUiState> {
        val seen = mutableListOf<OpenListUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect { seen += it } }
        return seen
    }

    private fun List<OpenListUiState>.names() = last().shouldBeInstanceOf<OpenListUiState.Loaded>().rows.map { it.name }

    @Test
    fun theItemsAreReadOnTheBackgroundDispatcher() =
        runTest {
            val model = viewModel()
            val seen = states(model)
            model.open("l1")
            seen.last() shouldBe OpenListUiState.Loading
            background.run()
            seen.names() shouldBe listOf("Brød", "Smør")
            items.readOn shouldBe setOf(background)
        }

    // trace: M2-270.8.1
    @Test
    fun theOrderIsReadOnTheBackgroundDispatcher() =
        runTest {
            val orders = NotedOrders(FakeItemOrders())
            val work = OpenListWork(background = background, orders = orders)
            val model = OpenListViewModel(items, opened, me, details, work) { 5_000L }
            states(model)
            model.open("l1")
            background.run()
            orders.readOn shouldBe setOf(background)
        }

    @Test
    fun aChangeThatReadsNothingIsSortedOnTheBackgroundDispatcherToo() =
        runTest {
            val model = viewModel()
            val seen = states(model)
            model.open("l1")
            background.run()
            model.setFilter(ItemFilter.MISSING)
            seen.names() shouldBe listOf("Brød", "Smør") // the sort has not run yet
            background.run()
            seen.names() shouldBe listOf("Brød")
        }

    @Test
    fun changesThatArriveWhileASortWaitsAreSortedAsOne() =
        runTest {
            val model = viewModel()
            val seen = states(model)
            model.open("l1")
            background.run()
            model.setFilter(ItemFilter.MISSING) // its sort now waits
            model.setFilter(ItemFilter.ALL)
            model.setFilter(ItemFilter.MISSING)
            model.setFilter(ItemFilter.ALL)
            val before = seen.size
            background.run()
            // the one in flight, then the newest: not every change between them
            seen.drop(before).map { (it as OpenListUiState.Loaded).filter } shouldBe
                listOf(ItemFilter.MISSING, ItemFilter.ALL)
        }

    @Test
    fun snapshotsThatArriveWhileTheMainThreadIsBusyAreDroppedNotRead() {
        val main = Held().also { Dispatchers.setMain(it) }
        val source = MutableStateFlow(OpenList.Open(list("l1"), listOf(item("1", "v0"))))
        var read = 0
        val burst =
            object : Items by stored {
                override fun open(listId: String) = source.map<OpenList.Open, OpenList> { it.also { read++ } }
            }
        val model = OpenListViewModel(burst, opened, me, details, OpenListWork(background = background)) { 1L }
        val seen = mutableListOf<OpenListUiState>()
        val collecting = CoroutineScope(main).launch { model.uiState.collect { seen += it } }
        val settle = { repeat(ROUNDS) { main.run().also { background.run() } } }
        model.open("l1")
        settle()
        read = 0
        (1..BURST).forEach {
            source.value = OpenList.Open(list("l1"), listOf(item("1", "v$it")))
            background.run()
        }
        read shouldBeLessThanOrEqual 2 // one waits to be taken and one behind it; the rest are never read
        settle()
        seen.names() shouldBe listOf("v$BURST")
        collecting.cancel()
    }

    @Test
    fun aListClosedWhileItsWorkWaitsShowsNothing() =
        runTest {
            val model = viewModel()
            val seen = states(model)
            model.open("l1")
            model.close()
            background.run()
            seen.last() shouldBe OpenListUiState.Loading
        }

    @Test
    fun anotherListOpenedWhileTheWorkWaitsIsTheOnlyOneShown() =
        runTest {
            val model = viewModel()
            val seen = states(model)
            model.open("l1")
            model.open("l2")
            background.run()
            seen.filterIsInstance<OpenListUiState.Loaded>().map { it.name }.toSet() shouldBe setOf("List l2")
        }

    @Test
    fun aListThatIsGoneIsStillSaidSo() =
        runTest {
            stored.seed(list("l1").copy(deleting = true))
            val model = viewModel()
            val seen = states(model)
            model.open("l1")
            background.run()
            seen.last() shouldBe OpenListUiState.Gone
            model.notice.value shouldBe OpenListNotice.ListGone
        }

    @Test
    fun theAppsModelWorksOnTheDefaultDispatcher() =
        runTest {
            // trace: M2-213 SYNC-02.7
            val store = FakeQueuedChangeStore().apply { changes = listOf(QueuedChange("old/1", "l", "i", Wanted())) }
            val record = QueuedRecord(store, backgroundScope)
            val lost = LostAfterRestart(record, FakeServerCopy(), FakeConnectivity()).also { it.run() }
            val pins = FakePinnedLists().apply { ids = setOf("l1") } // shows that the model got these pins
            stored.seed(list("l1").copy(sort = ItemOrder.HAND), listOf(item("1", "Smør"), item("2", "Brød")))
            val orders = FakeItemOrders() // shows that the model got these orders
            orders.seed("l1", OpenOrder.ByHand(HandOrder(listOf("1", "2"), emptyMap())))
            val model =
                OpenListViewModel(
                    items,
                    opened,
                    me,
                    details,
                    OpenListAsks(UpdateRechecks(), pins, FakeArchivedLists(), lost, orders),
                    AppDispatchers(default = background),
                )
            val seen = states(model)
            model.open("l1")
            seen.last() shouldBe OpenListUiState.Loading
            background.run()
            seen.names() shouldBe listOf("Smør", "Brød")
            (seen.last() as OpenListUiState.Loaded).pinned shouldBe true
            model.homeNotice.value?.notice shouldBe OpenListNotice.ChangesLost
            store.changes.size shouldBe 1
            checkNotNull(model.homeNotice.value).onOver()
            runCurrent()
            store.changes shouldBe emptyList()
        }

    private companion object {
        const val BURST = 8
        const val ROUNDS = 10
    }
}
