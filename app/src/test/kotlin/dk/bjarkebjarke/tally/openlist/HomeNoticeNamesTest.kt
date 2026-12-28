package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.RefusedStep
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
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-266 SYNC-02.3
// trace: M3-26 ITEM-06.3

private fun list(
    id: String,
    name: String,
) = TallyList(id, ListKind.PLAIN, name, "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0)

private fun item(
    id: String,
    name: String,
) = ListItem(id, name, false, null, null, "sam", Instant.ofEpochSecond(1), Instant.EPOCH, "sam")

/** M2-266 (#1341): what the home says of a removed item or a full list names them, as last seen on this phone. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeNoticeNamesTest {
    private val items = FakeItems("sam")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val model by lazy { OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails()) { 5_000L } }

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun TestScope.collecting() {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect {} }
    }

    /** The list [id] was opened here, showed [listItems], and was left. */
    private fun visit(
        id: String,
        name: String,
        vararg listItems: ListItem,
    ) {
        items.seed(list(id, name), listItems.toList())
        model.open(id)
        model.close()
    }

    private fun denied(
        kind: DeniedWrite,
        listId: String,
        itemId: String?,
        step: RefusedStep? = null,
    ) {
        items.denials.tryEmit(ItemDenial(listId, itemId, kind, step)) shouldBe true
    }

    /** All the home says, in order, each shown to its end. */
    private fun told(): List<OpenListNotice> =
        generateSequence {
            model.homeNotice.value
                ?.also { it.onOver() }
                ?.notice
        }.toList()

    @Test
    fun aRemovedItemAndAFullListAreNamed() =
        runTest {
            collecting()
            visit("l1", "Groceries", item("1", "Milk"))
            denied(DeniedWrite.ItemRemoved, "l1", "1")
            denied(DeniedWrite.ListFull, "l1", "2")
            told() shouldBe
                listOf(
                    OpenListNotice.ItemRemovedFrom("Milk", "Groceries"),
                    OpenListNotice.ItemsNotAddedTo(1, "Groceries"),
                )
        }

    @Test
    fun theNameIsKeptWhenTheListNoLongerHoldsTheItemAndIsTheLatestSeen() =
        runTest {
            collecting()
            items.seed(list("l1", "Groceries"), listOf(item("1", "Milk")))
            model.open("l1")
            items.seed(list("l1", "Shopping"), listOf(item("1", "Oat milk")))
            items.seed(list("l1", "Shopping")) // removed by another member
            model.close()
            denied(DeniedWrite.ItemRemoved, "l1", "1")
            told() shouldBe listOf(OpenListNotice.ItemRemovedFrom("Oat milk", "Shopping"))
        }

    @Test
    fun aNameNotKnownHereGivesTheMessageWithoutNames() =
        runTest {
            collecting()
            visit("l1", "Groceries", item("1", "Milk"))
            denied(DeniedWrite.ItemRemoved, "l1", "9") // never seen
            denied(DeniedWrite.ItemRemoved, "l1", null)
            denied(DeniedWrite.ItemRemoved, "l2", "1") // the id of an item of another list
            denied(DeniedWrite.ListFull, "l2", "1")
            told() shouldBe listOf(OpenListNotice.ItemRemoved, OpenListNotice.ItemsNotAdded(1))
        }

    @Test
    fun eachNameIsToldAndTheSameOneOnlyOnce() =
        runTest {
            collecting()
            visit("l1", "Groceries", item("1", "Milk"), item("2", "Eggs"))
            visit("l2", "Hardware", item("1", "Nails"))
            denied(DeniedWrite.ItemRemoved, "l1", "1")
            denied(DeniedWrite.ItemRemoved, "l1", "2")
            denied(DeniedWrite.ItemRemoved, "l1", "1")
            denied(DeniedWrite.ListFull, "l1", "3")
            denied(DeniedWrite.ListFull, "l2", "3")
            denied(DeniedWrite.ListFull, "l1", "4")
            told() shouldBe
                listOf(
                    OpenListNotice.ItemRemovedFrom("Milk", "Groceries"),
                    OpenListNotice.ItemRemovedFrom("Eggs", "Groceries"),
                    OpenListNotice.ItemsNotAddedTo(2, "Groceries"),
                    OpenListNotice.ItemsNotAddedTo(1, "Hardware"),
                )
        }

    @Test
    fun theOpenListKeepsItsMessageAndTheHomeNamesWhatWasNotOverWhenItWasLeft() =
        runTest {
            collecting()
            items.seed(list("l1", "Groceries"), listOf(item("1", "Milk"), item("2", "Eggs")))
            model.open("l1")
            denied(DeniedWrite.ItemRemoved, "l1", "1")
            denied(DeniedWrite.ItemRemoved, "l1", "2")
            model.notice.value shouldBe OpenListNotice.ItemRemoved
            model.homeNotice.value shouldBe null
            model.close()
            told() shouldBe
                listOf(
                    OpenListNotice.ItemRemovedFrom("Milk", "Groceries"),
                    OpenListNotice.ItemRemovedFrom("Eggs", "Groceries"),
                )
        }

    @Test
    fun aMessageOverOnTheOpenListIsNotSaidAgainOnTheHome() =
        runTest {
            collecting()
            items.seed(list("l1", "Groceries"), listOf(item("1", "Milk"), item("2", "Eggs")))
            model.open("l1")
            denied(DeniedWrite.ItemRemoved, "l1", "1")
            model.dismissNotice()
            denied(DeniedWrite.ItemRemoved, "l1", "2")
            model.close()
            told() shouldBe listOf(OpenListNotice.ItemRemovedFrom("Eggs", "Groceries"))
        }

    @Test
    fun aMessageReplacedByAnotherKindIsNotSaidOnTheHome() =
        runTest {
            collecting()
            items.seed(list("l1", "Groceries"), listOf(item("1", "Milk")))
            model.open("l1")
            denied(DeniedWrite.ItemRemoved, "l1", "1")
            denied(DeniedWrite.ListFull, "l1", "2")
            model.close()
            told() shouldBe listOf(OpenListNotice.ItemsNotAddedTo(1, "Groceries"))
        }

    @Test
    fun whatTheOpenListHeldIsNotSaidAfterAnotherListWasOpened() =
        runTest {
            collecting()
            items.seed(list("l1", "Groceries"), listOf(item("1", "Milk")))
            items.seed(list("l2", "Hardware"))
            model.open("l1")
            denied(DeniedWrite.ItemRemoved, "l1", "1")
            model.open("l2")
            model.close()
            told() shouldBe emptyList()
        }

    @Test
    fun anUndoThatFindsTheListFullIsToldByNameOnTheHome() =
        runTest {
            collecting()
            items.seed(list("l1", "Groceries"), listOf(item("1", "Milk")))
            model.open("l1")
            model.remove("1")
            items.seed(list("l1", "Groceries").copy(itemCount = CountedWrites.MAX_ITEMS))
            model.undo()
            model.notice.value shouldBe OpenListNotice.ListFull
            model.close()
            told() shouldBe listOf(OpenListNotice.NamedListFull("Groceries"))
        }

    @Test
    fun anUndoOrRedoRefusedAsSomeoneElseChangedTheItemIsToldOnTheOpenListAndElseOnTheHome() =
        runTest {
            val (undo, redo) = RefusedStep("Milk", redo = false) to RefusedStep("Milk", redo = true)
            collecting()
            visit("l2", "Hardware")
            items.seed(list("l1", "Groceries"), listOf(item("1", "Milk")))
            model.open("l1")
            denied(DeniedWrite.Stale, "l1", "1") // a removal of my own, which is sent again
            model.notice.value shouldBe null
            denied(DeniedWrite.Stale, "l1", "1", undo)
            model.notice.value shouldBe OpenListNotice.NotStepped(undo)
            model.dismissNotice()
            model.notice.value shouldBe null
            denied(DeniedWrite.Stale, "l1", "1", redo)
            model.close() // before it was over
            denied(DeniedWrite.Stale, "l2", "7", undo)
            denied(DeniedWrite.Stale, "l2", "7")
            denied(DeniedWrite.Rejected, "l2", "8")
            told() shouldBe
                listOf(
                    OpenListNotice.NotStepped(redo),
                    OpenListNotice.ChangesDropped(1), // ahead, as of the other messages with a name
                    OpenListNotice.NotStepped(undo),
                )
        }

    /** On the open list, with each in turn the message till it is over. */
    private fun toldHere(): List<OpenListNotice> =
        generateSequence { model.notice.value?.also { model.dismissNotice(it) } }.toList()

    @Test // two Undos made offline are refused one right after the other
    fun aRefusedUndoWaitsForTheMessageBeforeItAndIsNotCutOffByAnother() =
        runTest {
            val (milk, eggs) = listOf("Milk", "Eggs").map { RefusedStep(it, redo = false) }
            collecting()
            items.seed(list("l1", "Groceries"), listOf(item("1", "Milk"), item("2", "Eggs")))
            items.seed(list("l2", "Hardware"))
            model.open("l1")
            val refuse = {
                listOf("1" to milk, "2" to eggs, "2" to eggs).forEach { (id, step) ->
                    denied(DeniedWrite.Stale, "l1", id, step)
                }
                denied(DeniedWrite.Rejected, "l1", "3")
                denied(DeniedWrite.Rejected, "l1", "4") // counted, as ever
            }
            refuse()
            val all = listOf(OpenListNotice.ChangesDropped(2)) + listOf(milk, eggs).map(OpenListNotice::NotStepped)
            toldHere() shouldBe all
            refuse()
            model.close()
            told().toSet() shouldBe all.toSet()
            model.open("l1")
            refuse()
            model.open("l2") // cut off, as any message is
            denied(DeniedWrite.Rejected, "l2", "1")
            toldHere() shouldBe listOf(OpenListNotice.ChangesDropped(1))
        }

    @Test
    fun aLostListAndDroppedChangesGoAheadOfTheNamedMessagesNotShowingYet() =
        runTest {
            collecting()
            visit("l1", "Groceries", item("1", "Milk"), item("2", "Eggs"), item("3", "Rice"))
            listOf("1", "2", "3").forEach { denied(DeniedWrite.ItemRemoved, "l1", it) }
            denied(DeniedWrite.AccessLost, "l2", "1")
            denied(DeniedWrite.Rejected, "l1", "1")
            denied(DeniedWrite.Rejected, "l1", "2")
            told() shouldBe
                listOf(
                    OpenListNotice.ItemRemovedFrom("Milk", "Groceries"), // it may be showing: it is not cut off
                    OpenListNotice.ListGone,
                    OpenListNotice.ChangesDropped(2),
                    OpenListNotice.ItemRemovedFrom("Eggs", "Groceries"),
                    OpenListNotice.ItemRemovedFrom("Rice", "Groceries"),
                )
        }

    @Test
    fun aNamedFullListAlsoLetsALostListGoAheadAndMessagesWithoutNamesKeepTheirTurn() =
        runTest {
            collecting()
            visit("l1", "Groceries")
            visit("l2", "Hardware")
            denied(DeniedWrite.ItemRemoved, "l3", "1") // no name known
            denied(DeniedWrite.ListFull, "l1", "1")
            denied(DeniedWrite.ListFull, "l2", "1")
            denied(DeniedWrite.AccessLost, "l3", "1")
            told() shouldBe
                listOf(
                    OpenListNotice.ItemRemoved,
                    OpenListNotice.ListGone,
                    OpenListNotice.ItemsNotAddedTo(1, "Groceries"),
                    OpenListNotice.ItemsNotAddedTo(1, "Hardware"),
                )
        }
}
