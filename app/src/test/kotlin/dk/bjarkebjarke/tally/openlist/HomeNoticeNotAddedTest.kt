package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.openlist.OpenListNotice.ItemsNotAdded
import dk.bjarkebjarke.tally.openlist.OpenListNotice.ItemsNotAddedTo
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
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-386 SYNC-02.9

private fun list(
    id: String,
    name: String,
) = TallyList(id, ListKind.PLAIN, name, "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

private fun item(id: String) =
    ListItem(id, "Milk", false, null, null, "sam", Instant.ofEpochSecond(1), Instant.EPOCH, "sam")

/** M2-386 (LT-04): the items the server refused as a list was full are counted, each once. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeNoticeNotAddedTest {
    private val items = FakeItems("sam")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val model by lazy { OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails()) { 5_000L } }
    private val forgotten = mutableListOf<String>()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun TestScope.open(
        id: String,
        name: String,
        vararg rows: ListItem,
    ) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect {} }
        items.seed(list(id, name), rows.toList())
        model.open(id)
    }

    private fun TestScope.visit(
        id: String,
        name: String,
    ) {
        open(id, name)
        model.close()
    }

    /** The server refused a change of [itemIds] of [listId] as the list is full. */
    private fun full(
        listId: String,
        vararg itemIds: String,
    ) = itemIds.forEach { id ->
        model // the app's is there from its start: the denials are hot
        items.denials.tryEmit(ItemDenial(listId, id, DeniedWrite.ListFull) { forgotten += "$listId/$id" }) shouldBe true
    }

    /** All the home says, in order, each shown to its end. */
    private fun told(): List<OpenListNotice> =
        generateSequence {
            model.homeNotice.value
                ?.also { it.onOver() }
                ?.notice
        }.toList()

    @Test
    fun theOpenListCountsTheItemsWhileTheMessageShows() =
        runTest {
            open("l1", "Groceries")
            full("l1", "1")
            model.notice.value shouldBe ItemsNotAdded(1)
            full("l1", "2", "3", "4", "5", "6")
            model.notice.value shouldBe ItemsNotAdded(6)
            model.dismissNotice()
            model.notice.value shouldBe null
            forgotten.size shouldBe 6
            full("l1", "7")
            model.notice.value shouldBe ItemsNotAdded(1) // the one before is over
        }

    @Test
    fun aCountCutOffByAnotherMessageIsNotLost() =
        runTest {
            open("l1", "Groceries")
            full("l1", "1", "2", "3")
            items.denials.tryEmit(ItemDenial("l1", "9", DeniedWrite.ItemRemoved)) shouldBe true
            model.notice.value shouldBe OpenListNotice.ItemRemoved
            full("l1", "4")
            model.notice.value shouldBe ItemsNotAdded(4)
            model.dismissNotice()
            forgotten shouldBe listOf("l1/1", "l1/2", "l1/3", "l1/4")
        }

    @Test
    fun aCountCutOffIsNotCarriedToTheNextOpen() =
        runTest {
            open("l1", "Groceries")
            full("l1", "1", "2")
            items.denials.tryEmit(ItemDenial("l1", "9", DeniedWrite.ItemRemoved)) shouldBe true
            model.close()
            model.open("l1")
            full("l1", "3")
            model.notice.value shouldBe ItemsNotAdded(1)
        }

    @Test
    fun anAddAndATickOfTheSameItemCountOnce() =
        runTest {
            open("l1", "Groceries")
            full("l1", "1", "1", "2", "1")
            model.notice.value shouldBe ItemsNotAdded(2)
            model.close()
            told() shouldBe listOf(ItemsNotAddedTo(2, "Groceries"))
            forgotten.size shouldBe 4
        }

    @Test
    fun theHomeSaysTheSameNumberWhenTheListIsLeftBeforeTheMessageIsOver() =
        runTest {
            open("l1", "Groceries")
            full("l1", "1", "2", "3", "4", "5", "6")
            model.close()
            full("l1", "7", "7")
            told() shouldBe listOf(ItemsNotAddedTo(7, "Groceries"))
            forgotten.size shouldBe 8
        }

    @Test
    fun twoListsAreCountedApartAlsoWhenTheirNamesAreTheSame() =
        runTest {
            visit("l1", "Groceries")
            visit("l2", "Hardware")
            visit("l3", "Groceries")
            full("l1", "1")
            full("l2", "1", "2")
            full("l3", "1")
            full("l1", "2")
            told() shouldBe
                listOf(
                    ItemsNotAddedTo(2, "Groceries"),
                    ItemsNotAddedTo(2, "Hardware"),
                    ItemsNotAddedTo(1, "Groceries"),
                )
            full("l1", "3")
            told() shouldBe listOf(ItemsNotAddedTo(1, "Groceries")) // counts from one once shown
        }

    @Test
    fun listsWhoseNameIsNotKnownShareOneCount() =
        runTest {
            full("l8", "1", "1")
            full("l9", "1")
            told() shouldBe listOf(ItemsNotAdded(2))
            forgotten.size shouldBe 3
        }

    @Test
    fun anUndoMadeOfflineThatTheServerRefusesIsOneItemNotAdded() =
        runTest {
            open("l1", "Groceries", item("1"))
            model.remove("1")
            model.undo() // the phone does not know that the list is full
            model.notice.value shouldBe null
            full("l1", "1")
            model.notice.value shouldBe ItemsNotAdded(1)
        }

    @Test
    fun theCountOfTheNextUserDoesNotGoOnFromTheLastOnes() =
        runTest {
            full("l9", "1", "2")
            me.user = null
            model.homeNotice.value shouldBe null
            me.user = CurrentUser("kim", "h2")
            full("l9", "3")
            told() shouldBe listOf(ItemsNotAdded(1))
        }
}
