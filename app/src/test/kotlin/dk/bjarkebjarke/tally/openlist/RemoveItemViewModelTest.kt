package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-33 ITEM-03.1 SYNC-02.3 SYNC-02.4 SYNC-02.5

private fun list() = TallyList("l1", ListKind.PLAIN, "Indkøb", "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

private fun item(
    id: String,
    name: String,
) = ListItem(id, name, false, null, null, "sam", Instant.ofEpochSecond(1), Instant.EPOCH, "sam")

/** M2-33: Remove with Undo and the SYNC-02 messages, as the open list's view model holds them. */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoveItemViewModelTest {
    private val items = FakeItems("sam")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val model by lazy { OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails()) { 5_000L } }

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private suspend fun names() = (items.open("l1").first() as OpenList.Open).items.map { it.name }

    private fun kotlinx.coroutines.test.TestScope.collecting() {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.notice.collect {} }
    }

    @Test
    fun removeDeletesAtOnceAndOffersUndoWithTheItem() =
        runTest {
            items.seed(list(), listOf(item("1", "Milk"), item("2", "Eggs")))
            collecting()
            model.open("l1")
            model.remove("1")
            names() shouldBe listOf("Eggs")
            model.notice.value shouldBe OpenListNotice.Removed(item("1", "Milk"))
        }

    @Test
    fun undoPutsTheItemBackAsItWasAndClearsTheNotice() =
        runTest {
            items.seed(list(), listOf(item("1", "Milk")))
            collecting()
            model.open("l1")
            model.remove("1")
            model.undo()
            names() shouldBe listOf("Milk")
            model.notice.value shouldBe null
        }

    @Test
    fun theUndoStaysUntilDismissedOrTheListIsLeft() =
        runTest {
            items.seed(list(), listOf(item("1", "Milk")))
            collecting()
            model.open("l1")
            model.remove("1")
            model.notice.value shouldBe OpenListNotice.Removed(item("1", "Milk"))
            model.dismissNotice()
            model.notice.value shouldBe null
            model.remove("1") // already gone: nothing new to undo
            model.notice.value shouldBe null
        }

    @Test
    fun leavingTheListDropsTheUndo() =
        runTest {
            items.seed(list(), listOf(item("1", "Milk")))
            collecting()
            model.open("l1")
            model.remove("1")
            model.close()
            model.notice.value shouldBe null
        }

    @Test
    fun anItemRemovedByAnotherMemberIsToldOnce() =
        runTest {
            items.seed(list(), listOf(item("1", "Milk")))
            collecting()
            model.open("l1")
            items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.ItemRemoved))
            model.notice.value shouldBe OpenListNotice.ItemRemoved
        }

    @Test
    fun aFullListIsToldAndADenialOfAnotherListIsNot() =
        runTest {
            items.seed(list(), listOf(item("1", "Milk")))
            collecting()
            model.open("l1")
            items.denials.tryEmit(ItemDenial("other", "1", DeniedWrite.ListFull))
            model.notice.value shouldBe null
            items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.ListFull))
            model.notice.value shouldBe OpenListNotice.ItemsNotAdded(1)
        }

    @Test
    fun aBenignDenialShowsNothing() =
        runTest {
            items.seed(list(), listOf(item("1", "Milk")))
            collecting()
            model.open("l1")
            items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.Benign))
            model.notice.value shouldBe null
        }

    @Test
    fun aListThatIsGoneLeavesAMessageThatOutlivesTheScreen() =
        runTest {
            collecting()
            model.open("l1") // not seeded: no longer readable
            model.notice.value shouldBe OpenListNotice.ListGone
            model.homeNotice.value?.notice shouldBe OpenListNotice.ListGone
            model.close()
            model.notice.value shouldBe OpenListNotice.ListGone
            model.dismissNotice()
            model.notice.value shouldBe null
        }

    @Test
    fun anAccessLostDenialLeavesTheListWhileTheListenerStaysOpen() =
        runTest {
            items.seed(list(), listOf(item("1", "Milk")))
            collecting()
            model.open("l1")
            items.denials.tryEmit(ItemDenial("l1", "1", DeniedWrite.AccessLost))
            model.uiState.value shouldBe OpenListUiState.Gone
            model.notice.value shouldBe OpenListNotice.ListGone
            model.homeNotice.value?.notice shouldBe OpenListNotice.ListGone
        }

    @Test
    fun aDenialDoesNotTakeAPendingUndoAway() =
        runTest {
            items.seed(list(), listOf(item("1", "Milk"), item("2", "Eggs")))
            collecting()
            model.open("l1")
            model.remove("1")
            items.denials.tryEmit(ItemDenial("l1", "2", DeniedWrite.ItemRemoved))
            model.notice.value shouldBe OpenListNotice.ItemRemoved
            model.dismissNotice() // the short message is over
            model.notice.value shouldBe OpenListNotice.Removed(item("1", "Milk"))
            model.undo()
            names() shouldBe listOf("Eggs", "Milk")
        }
}
