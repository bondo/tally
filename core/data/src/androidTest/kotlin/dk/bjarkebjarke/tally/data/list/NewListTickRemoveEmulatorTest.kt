package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArraySet

// trace: M2-128.4.2.2.2 SYNC-01.2 SYNC-02.6
// trace: M2-128.4.2.2
// trace: M2-128.4.2.2.4

/**
 * M2-128.4.2.2.2 on the emulators, with the steps of [NewListOpenEmulatorTest]: what the screen of a new list shows
 * from the server's refusal till all of it was sent again, state by state, and a tick, a removal and an Undo made
 * meanwhile, while neither the list nor its items are in the phone's copy.
 */
@RunWith(AndroidJUnit4::class)
class NewListTickRemoveEmulatorTest {
    private val open = NewListOpenEmulatorTest()
    private val screen = OpenListAccessEmulatorTest()
    private val new get() = open.new
    private val db get() = new.on.session.firestore()
    private val kept get() = new.on.session.keptLists.kept.value
    private val milk get() = open.milk

    @Before
    fun setUp() = open.setUp()

    @After
    fun tearDown() = open.tearDown()

    @Test
    fun noItemLeavesTheScreenFromTheRefusalTillTheListLanded() =
        new.offline {
            val id = new.create()
            coroutineScope {
                with(screen) {
                    opened(id, new.items) { shown ->
                        shown.until("the list") { it is OpenList.Open }
                        tickedAndRenamed(id, new.add(id, "Milk"), shown)
                        assertEquals(ListRename.Renamed, new.lists.rename(id, "Films"))
                        shown.until("the list's name") { (it as? OpenList.Open)?.list?.name == "Films" }
                        val seen =
                            statesOf(shown) {
                                new.online()
                                open.sent(id, listOf("Oat milk"), have = 1)
                            }
                        // [sent] has another phone rename the list, so that the server tells of it once more
                        assertEquals(setOf(State("Films", OAT)), seen - State("Renamed", OAT))
                    }
                }
            }
        }

    private suspend fun tickedAndRenamed(
        id: String,
        itemId: String,
        shown: MutableStateFlow<OpenList>,
    ) = with(screen) {
        shown.untilItems("Milk")
        val opened = (shown.value as OpenList.Open).items.single { it.id == itemId }
        open.saved(id, opened, "Oat milk", true)
        shown.until("Oat milk ticked") { it.items() == OAT }
    }

    // trace: M2-128.4.2.2.2 SYNC-01.3 ITEM-04.1
    @Test // the copy has the list, which is on the server, and not its item, which is still to be sent
    fun noItemLeavesTheScreenWhenThePhoneIsOfflineOnceTheListLandedAndAnUntickThenIsSent() =
        open.openWhileRefused { id, shown, answer ->
            open.saved(id, milk, "Oat milk", true)
            shows(shown, OAT)
            val seen =
                statesOf(shown) {
                    answer.setResult(Unit)
                    open.until { EmulatorAdminReads.exists("lists/$id") }
                    db.disableNetwork().await()
                    open.until { new.on.session.cachedList(id) != null }
                    assertEquals(OAT, shown.value.items())
                    assertEquals(ItemTick.Queued, new.items.setHave(id, milk.id, false))
                    shows(shown, listOf("Oat milk" to false))
                    db.enableNetwork().await()
                    open.sent(id, listOf("Oat milk"), have = 0)
                }
            assertEquals(listOf(OAT, listOf("Oat milk" to false)), seen.map { it.items }.distinct())
        }

    // trace: M2-128.4.2.2.2 ITEM-04.1
    @Test
    fun aTickWhileTheListIsRefusedShowsAtOnceAndIsOnTheServerInTheEnd() =
        open.openWhileRefused { id, shown, answer ->
            val seen =
                statesOf(shown) {
                    assertEquals(ItemTick.Queued, new.items.setHave(id, milk.id, true))
                    shows(shown, TICKED)
                    assertEquals(ItemTick.Queued, new.items.setHave(id, milk.id, true)) // so already
                    answer.setResult(Unit)
                    open.sent(id, listOf("Milk"), have = 1)
                }
            assertEquals(listOf(listOf("Milk" to false), TICKED), seen.map { it.items }.distinct())
        }

    // trace: M2-128.4.2.2.2 ITEM-03.1
    @Test
    fun aRemovalWhileTheListIsRefusedShowsAtOnceAndTheItemIsNotSent() =
        open.openWhileRefused { id, shown, answer ->
            new.add(id, "Eggs")
            shows(shown, listOf("Milk" to false, "Eggs" to false))
            val seen =
                statesOf(shown) {
                    removed(id)
                    shows(shown, listOf("Eggs" to false))
                    assertEquals(1, kept[id]?.list?.itemCount)
                    assertEquals(ItemDelete.Removed, new.items.delete(id, milk.id))
                    assertEquals(ItemTick.Removed, new.items.setHave(id, milk.id, true))
                    answer.setResult(Unit)
                    open.sent(id, listOf("Eggs"), have = 0)
                }
            val states = seen.map { it.items.toSet() }.distinct()
            assertEquals(listOf(setOf("Milk" to false, "Eggs" to false), setOf("Eggs" to false)), states)
        }

    // trace: M2-128.4.2.2.2 ITEM-03.1
    @Test // the tick and the new name are held, so neither is in what Milk is sent again with first
    fun aRemovalAndItsUndoWhileTheListIsRefusedBringTheItemBackWithItsHeldTickAndName() =
        open.openWhileRefused { id, shown, answer ->
            open.saved(id, milk, "Oat milk", true)
            shows(shown, OAT)
            val deleted = removed(id)
            assertEquals("Oat milk" to true, deleted.name to deleted.have)
            shows(shown, emptyList())
            val seen =
                statesOf(shown) {
                    assertEquals(ItemUndo.Queued, new.items.undo(id, deleted))
                    shows(shown, OAT)
                    assertEquals(ItemUndo.Queued, new.items.undo(id, deleted)) // a second tap does nothing
                    answer.setResult(Unit)
                    open.sent(id, listOf("Oat milk"), have = 1)
                }
            assertEquals(listOf(emptyList(), OAT), seen.map { it.items }.distinct())
        }

    // trace: M2-128.4.2.2.2 ITEM-03.1 ITEM-04.1 SYNC-01.3
    // trace: M2-389
    // The copy has Milk ticked, but only by the older tick, which the server then refuses, unseen, as Milk was removed
    // after it: the Undo sends the tick once more.
    @Test
    fun anUndoKeepsATickThatTheCopyHasOnlyByAnOlderOneTheServerRefuses() =
        open.withAnOlderTickOnItsWay(untick = false) { id, shown, undone ->
            shows(shown, TICKED)
            open.milkRead(id)
            assertEquals(true, open.copied(id)?.have)
            val restored = TaskCompletionSource<Unit>()
            val seen =
                statesOf(shown) {
                    new.check = { restored.task } // what the refused ticks wait for, so none is sent under these rules
                    undone.setResult(Unit)
                    open.until {
                        new.on.session
                            .cachedList(id)
                            ?.haveCount == 2
                    } // both ticks are queued
                    FirebaseEmulator.loadWritesDeniedRules()
                    try {
                        db.enableNetwork().await()
                        db.waitForPendingWrites().await()
                    } finally {
                        FirebaseEmulator.restoreProjectRules()
                    }
                    restored.setResult(Unit)
                    open.sent(id, listOf("Milk"), have = 1)
                }
            assertEquals(listOf(TICKED), seen.map { it.items }.distinct())
        }

    // trace: M2-128.4.2.2.2 SYNC-02.6
    @Test // one message, "2 changes could not be saved": the list and Eggs
    fun anItemRemovedWhileTheListIsRefusedIsNotToldOfWhenThatIsForGood() =
        open.openWhileRefused(listens = true) { id, shown, answer ->
            val eggs = new.add(id, "Eggs")
            removed(id)
            FirebaseEmulator.loadWritesDeniedRules()
            try {
                answer.setResult(Unit)
                new.settled()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            with(screen) { shown.until("never saved") { it == OpenList.NeverSaved } }
            assertEquals(listOf(null, eggs).map { ItemDenial(id, it, DeniedWrite.Rejected) }, new.told)
        }

    // trace: M2-128.4.2.2.2 SYNC-02.6
    @Test
    fun anItemRefusedOnItsOwnLeavesTheScreenAndIsToldOf() =
        open.openWhileRefused { id, shown, answer ->
            val long = "M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1)
            val refused = new.add(id, long)
            shows(shown, listOf("Milk" to false, long to false))
            FirebaseEmulator.loadShortItemNameRules()
            try {
                answer.setResult(Unit)
                new.settled()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            shows(shown, listOf("Milk" to false))
            new.assertToldOfAsNotSaved(id, refused)
            open.sent(id, listOf("Milk"), have = 0)
        }

    // trace: M2-128.4.2.2.2 SYNC-01.2
    @Test // as after 5 s in the background: its listeners tell nothing, as the copy has no list
    fun aRefusedListOpenedAgainShowsItsItemsAtOnceAndTheyCanBeTicked() =
        new.refusedTillReadBack { id, answer ->
            val itemId =
                new.refused(id, listens = false) {
                    coroutineScope { with(screen) { opened(id, new.items) { it.untilItems("Milk") } } }
                }
            new.settled()
            coroutineScope {
                with(screen) {
                    opened(id, new.items) { shown ->
                        shown.untilItems("Milk")
                        assertEquals(ItemTick.Queued, new.items.setHave(id, itemId, true))
                        shows(shown, TICKED)
                        val seen =
                            statesOf(shown) {
                                answer.setResult(Unit)
                                open.sent(id, listOf("Milk"), have = 1)
                            }
                        assertEquals(listOf(TICKED), seen.map { it.items }.distinct())
                    }
                }
            }
        }

    // trace: M2-128.4.2.2.2 LIST-03.1 SYNC-01.3
    // trace: M2-128.4.2.2.3
    @Test // offline before it is sent again under that name
    fun aRenameOfTheListWhileItIsRefusedShowsAtOnceAndTillItLanded() =
        open.openWhileRefused { id, shown, answer ->
            val lists = new.listsOver(new.refusing)
            val seen =
                statesOf(shown) {
                    assertEquals(ListRename.Renamed, lists.rename(id, " Movies "))
                    with(screen) { shown.until("the new name") { it.named("Movies") } }
                    db.disableNetwork().await()
                    answer.setResult(Unit)
                    open.until { new.on.session.cachedList(id) != null }
                    db.enableNetwork().await()
                    new.settled()
                }
            assertEquals(listOf("Films", "Movies"), seen.map { it.list }.distinct())
            assertEquals("Movies", new.on.read("lists/$id").getString("name"))
        }

    /** Milk is removed; what its Undo brings back. */
    private suspend fun removed(id: String): ListItem = (new.items.delete(id, milk.id) as ItemDelete.Deleted).item

    /** The list [shown] shows [items], their names and whether they are ticked, in any order. */
    private suspend fun shows(
        shown: MutableStateFlow<OpenList>,
        items: List<Pair<String, Boolean>>,
    ) = with(screen) { shown.until("$items") { it is OpenList.Open && it.items().toSet() == items.toSet() } }

    private fun OpenList.items() = (this as? OpenList.Open)?.items.orEmpty().map { it.name to it.have }

    private fun OpenList.named(name: String) = (this as? OpenList.Open)?.list?.name == name

    /** A state of the screen: the list's name, null when it shows no list, and its items, by name and tick. */
    private data class State(
        val list: String?,
        val items: List<Pair<String, Boolean>>,
    )

    /** Every state [shown] was in during [block], each once, in the order it first came. */
    private suspend fun statesOf(
        shown: MutableStateFlow<OpenList>,
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined, // every state, as each comes
        block: suspend () -> Unit,
    ): Set<State> =
        coroutineScope {
            val seen = CopyOnWriteArraySet<State>()
            val seeing =
                launch(dispatcher, CoroutineStart.UNDISPATCHED) {
                    shown.collect { seen += State((it as? OpenList.Open)?.list?.name, it.items()) }
                }
            block()
            seeing.cancel()
            seen
        }

    private companion object {
        val TICKED = listOf("Milk" to true)
        val OAT = listOf("Oat milk" to true)
    }
}
