package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-128.4.2.2.2 SYNC-02.6
// trace: M2-128.4.2
// trace: M2-128.4.2.2
// trace: M2-128.4.2.2.4

/**
 * M2-128.4.2.2.2 on the emulators, with the steps of [NewListOpenEmulatorTest]: a tick, a removal and its Undo while
 * the server refuses a new list and it is sent again, so that neither the list nor its item Milk is in the phone's
 * copy: what is kept of the list, state by state, and what the server has in the end.
 */
@RunWith(AndroidJUnit4::class)
class NewListTickRemoveEmulatorTest {
    private val open = NewListOpenEmulatorTest()
    private val new get() = open.new
    private val db get() = new.on.session.firestore()

    @Before
    fun setUp() = open.setUp()

    @After
    fun tearDown() = open.tearDown()

    // trace: M2-128.4.2.2.2 ITEM-04.1
    @Test
    fun aTickWhileTheListIsRefusedIsKeptAtOnceAndOnTheServerInTheEnd() =
        open.openWhileRefused { id, _, answer ->
            val seen =
                open.keptOf(id) {
                    assertEquals(ItemTick.Queued, new.items.setHave(id, open.milk.id, true))
                    assertEquals(TICKED, kept(id))
                    assertEquals(ItemTick.Queued, new.items.setHave(id, open.milk.id, true)) // so already
                    answer.setResult(Unit)
                    open.sent(id, listOf("Milk"), have = 1)
                }
            assertEquals(setOf(UNTICKED, TICKED), seen)
        }

    // trace: M2-128.4.2.2.2 SYNC-01.3 ITEM-04.1
    @Test // the copy has the list again, and not Milk, which waits for the list's answer
    fun anUntickWhileTheListIsSentAgainAndThePhoneIsOfflineIsOnTheServerInTheEnd() =
        open.openWhileRefused { id, _, answer ->
            open.saved(id, open.milk, "Oat milk", true)
            val seen =
                open.keptOf(id) {
                    db.disableNetwork().await()
                    answer.setResult(Unit)
                    open.until { new.on.session.cachedList(id) != null }
                    assertEquals(null, open.copied(id))
                    assertEquals(ItemTick.Queued, new.items.setHave(id, open.milk.id, false))
                    assertEquals(listOf("Oat milk" to false), kept(id))
                    db.enableNetwork().await()
                    open.sent(id, listOf("Oat milk"), have = 0)
                }
            assertEquals(setOf(OAT, listOf("Oat milk" to false)), seen)
        }

    // trace: M2-128.4.2.2.2 SYNC-01.3 ITEM-04.1
    // trace: M2-128.4.2.2.6
    @Test // the list was found; Milk is queued again, and in the copy without its tick, which is held
    fun anUntickThatTakesAHeldTickBackWhileTheItemIsQueuedAgainLeavesItUnticked() =
        open.openWhileRefused(listens = true, landed = true) { id, _, answer ->
            assertEquals(ItemTick.Queued, new.items.setHave(id, open.milk.id, true))
            val read = TaskCompletionSource<Unit>().also { new.checks = it.task }
            answer.setResult(Unit)
            open.until { new.readBacks == 1 }
            db.disableNetwork().await() // a read-back is a transaction, which still reaches the emulator
            read.setResult(Unit)
            open.until { open.copied(id)?.have == false }
            assertEquals(TICKED, kept(id))
            assertEquals(ItemTick.Queued, new.items.setHave(id, open.milk.id, false))
            assertEquals(UNTICKED, kept(id))
            assertEquals(
                0,
                new.on.session
                    .cachedList(id)
                    ?.haveCount,
            ) // on the home: none, not -1 of the copy, where the tick was never counted
            db.enableNetwork().await()
            open.sent(id, listOf("Milk"), have = 0)
        }

    // trace: M2-128.4.2.2.2 ITEM-03.1
    @Test
    fun anItemRemovedWhileTheListIsRefusedIsNotSent() =
        open.openWhileRefused { id, _, answer ->
            new.add(id, "Eggs")
            val seen =
                open.keptOf(id) {
                    removed(id)
                    assertEquals(EGGS, kept(id))
                    assertEquals(ItemDelete.Removed, new.items.delete(id, open.milk.id))
                    assertEquals(ItemTick.Removed, new.items.setHave(id, open.milk.id, true))
                    answer.setResult(Unit)
                    open.sent(id, listOf("Eggs"), have = 0)
                }
            assertEquals(setOf((UNTICKED + EGGS).toSet(), EGGS.toSet()), seen.map { it.toSet() }.toSet())
        }

    // trace: M2-128.4.2.2.2 ITEM-03.1 SYNC-01.3
    @Test
    fun aRemovalOfAnItemFoundOnTheServerButNotYetInTheCopyTakesItAwayThere() =
        removedOnceFound { id, _ ->
            db.enableNetwork().await()
            open.sent(id, emptyList(), have = 0)
        }

    // trace: M2-128.4.2.2.2 ITEM-03.1 SYNC-01.3
    @Test // what is kept has this phone's estimate of when Milk was added, which a fast clock would make too late
    fun theUndoOfThatRemovalCreatesTheItemWithTheTimeOfTheServer() =
        removedOnceFound { id, deleted ->
            assertEquals(ItemUndo.Queued, new.items.undo(id, deleted))
            assertEquals(UNTICKED, kept(id))
            db.enableNetwork().await()
            open.sent(id, listOf("Milk"), have = 0)
            val stored = new.on.read("lists/$id/items/${deleted.id}")
            assertEquals(stored.getTimestamp("updatedAt"), stored.getTimestamp("createdAt"))
        }

    /**
     * The list and Milk landed, both answers lost. Milk was found, so nothing holds a change of it, and is removed
     * before the copy has it, for [end], with the phone still offline.
     */
    private fun removedOnceFound(end: suspend (String, ListItem) -> Unit) =
        open.openWhileRefused(listens = true, landed = true) { id, _, answer ->
            milkLandedOffline(id)
            answer.setResult(Unit)
            open.until { new.readBacks == 1 }
            delay(QUIET_MS) // the read-back is answered
            val deleted = removed(id)
            assertEquals(emptyList<Pair<String, Boolean>>(), kept(id))
            assertEquals(
                0,
                new.on.session
                    .cachedList(id)
                    ?.itemCount,
            ) // on the home: none, not -1 of the empty copy
            end(id, deleted)
        }

    /** The phone is offline, and an earlier send of Milk has landed. */
    private suspend fun milkLandedOffline(id: String) {
        db.disableNetwork().await() // a read-back is a transaction, which still reaches the emulator
        EmulatorRest.commitAsAdmin(open.milkOnTheServer(id), update("lists/$id", "itemCount" to int(1)))
    }

    // trace: M2-128.4.2.2.2 ITEM-03.1 SYNC-01.3
    // trace: M2-322
    // Held, so never sent: nobody can have taken it back. The list and Milk landed, both answers lost.
    @Test
    fun aRemovalHeldHereWhoseReadBackLosesTheConnectionIsSentOnceItIsBack() =
        open.openWhileRefused(listens = true, landed = true) { id, _, answer ->
            milkLandedOffline(id)
            val seen =
                open.keptOf(id) {
                    removed(id)
                    new.check = {
                        if (it <= 2) Tasks.forException(NewListItemsEmulatorTest.OFFLINE) else Tasks.forResult(Unit)
                    } // the first ones of the add and the removal
                    answer.setResult(Unit)
                    open.until { new.readBacks == 2 }
                    db.enableNetwork().await()
                    open.sent(id, emptyList(), have = 0)
                }
            assertEquals(setOf(UNTICKED, emptyList()), seen)
        }

    // trace: M2-128.4.2.2.2 ITEM-03.1
    @Test // the tick and the new name are held, so neither is in what Milk is sent again with first
    fun aRemovalAndItsUndoWhileTheListIsRefusedBringTheItemBackWithItsHeldTickAndName() =
        open.openWhileRefused { id, _, answer ->
            open.saved(id, open.milk, "Oat milk", true)
            val seen =
                open.keptOf(id) {
                    val deleted = removed(id)
                    assertEquals("Oat milk" to true, deleted.name to deleted.have)
                    assertEquals(emptyList<Pair<String, Boolean>>(), kept(id))
                    assertEquals(ItemUndo.Queued, new.items.undo(id, deleted))
                    assertEquals(OAT, kept(id))
                    answer.setResult(Unit)
                    open.sent(id, listOf("Oat milk"), have = 1)
                }
            assertEquals(setOf(OAT, emptyList()), seen)
        }

    // trace: M2-128.4.2.2.2 ITEM-03.1 ITEM-04.1
    @Test // the item is there by the first tap, though not in the phone's copy
    fun aSecondTapOnUndoWhileTheListIsRefusedLeavesAnUntickMadeSinceTheFirst() =
        open.openWhileRefused { id, _, answer ->
            assertEquals(ItemTick.Queued, new.items.setHave(id, open.milk.id, true))
            val deleted = removed(id)
            assertEquals(ItemUndo.Queued, new.items.undo(id, deleted))
            assertEquals(ItemTick.Queued, new.items.setHave(id, open.milk.id, false))
            db.waitForPendingWrites().await()
            open.until { open.copied(id) == null } // the Undo was refused with the list
            new.items.steps.close(id) // else its history says that the removal was taken back
            assertEquals(ItemUndo.Queued, new.items.undo(id, deleted))
            assertEquals(UNTICKED, kept(id))
            answer.setResult(Unit)
            open.sent(id, listOf("Milk"), have = 0)
        }

    // trace: M2-128.4.2.2.2 SYNC-02.6
    @Test // one message, "2 changes could not be saved": the list and Eggs
    fun anItemRemovedWhileTheListIsRefusedIsNotToldOfWhenThatIsForGood() =
        open.openWhileRefused(listens = true) { id, _, answer ->
            val eggs = new.add(id, "Eggs")
            removed(id)
            FirebaseEmulator.loadWritesDeniedRules()
            try {
                answer.setResult(Unit)
                new.settled()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            assertEquals(null, kept(id))
            assertEquals(listOf(null, eggs).map { ItemDenial(id, it, DeniedWrite.Rejected) }, new.told)
        }

    /** Milk is removed; what its Undo brings back. */
    private suspend fun removed(id: String): ListItem = (new.items.delete(id, open.milk.id) as ItemDelete.Deleted).item

    /** What is kept of the list [id] now: its items' names, and whether they are ticked; null when nothing is. */
    private fun kept(id: String) =
        new.on.session.keptLists.kept.value[id]
            ?.also { assertEquals(it.items.size, it.list.itemCount) }
            ?.items
            ?.map { it.name to it.have }

    private companion object {
        const val QUIET_MS = 1_000L // as [NewListOpenEmulatorTest]'s
        val UNTICKED = listOf("Milk" to false)
        val TICKED = listOf("Milk" to true)
        val OAT = listOf("Oat milk" to true)
        val EGGS = listOf("Eggs" to false)
    }
}
