package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-128.4.2.2.7 ITEM-03.1

/**
 * M2-128.4.2.2.7 on the emulators, with the steps of [NewListOpenEmulatorTest]: the Undo of a removal, both refused
 * with their new list, finds its item on the server, there without the tick or name it had when it was removed.
 */
@RunWith(AndroidJUnit4::class)
class UndoRestoredEmulatorTest {
    private val open = NewListOpenEmulatorTest()
    private val new get() = open.new
    private val db get() = new.on.session.firestore()

    @Before
    fun setUp() = open.setUp()

    @After
    fun tearDown() = open.tearDown()

    // trace: M2-128.4.2.2.7 SYNC-01.3 ITEM-03.1
    // trace: M2-389
    // The phone's copy has Milk ticked and with its new name, but only by the older Save. The server refuses that, and
    // nobody is told, as Milk was removed after it: the Undo sent both once more.
    @Test
    fun anUndoKeepsATickAndANameThatTheCopyHasOnlyByAnOlderSaveTheServerRefuses() =
        savedBefore { id, shown, undone ->
            open.milkRead(id)
            assertEquals("Oat milk" to true, open.copied(id)?.run { name to have })
            val restored = TaskCompletionSource<Unit>()
            new.check = { restored.task } // what a refused change waits for, so none is sent again under these rules
            undone.setResult(Unit)
            open.until { ticks(id) == 2 } // both are queued
            denying {
                db.enableNetwork().await()
                db.waitForPendingWrites().await()
            }
            restored.setResult(Unit)
            open.sent(id, listOf("Oat milk"), have = 1)
            val back = listOf("Oat milk" to true)
            withTimeout(WAIT_MS) {
                shown.first { list -> (list as? OpenList.Open)?.items?.map { it.name to it.have } == back }
            }
        }

    // S1-02 of #1880: the older Save is refused first, so the copy has Milk without either as the Undo is settled.
    @Test
    fun whatIsKeptHasTheTickAndTheNameAllAlong() =
        savedBefore { id, _, undone ->
            denying {
                db.enableNetwork().await()
                new.settled()
            }
            open.until { open.copied(id)?.run { name to have } == "Milk" to false }
            val seen =
                open.keptOf(id) {
                    undone.setResult(Unit)
                    open.sent(id, listOf("Oat milk"), have = 1)
                }
            assertEquals(setOf(listOf("Oat milk" to true)), seen)
        }

    // trace: M2-128.4.2.2.7 SYNC-02.2
    @Test
    fun anUndoLeavesATickThatOnlyAnotherMemberMade() = found(ticks = 0, tick = false, ::tickedElsewhere)

    @Test // the server may refuse the older one
    fun anUndoSendsATickThatTheServerHasWhileAnOlderOneIsOnItsWay() = found(ticks = 2, there = ::tickedElsewhere)

    // trace: M2-128.4.2.2.7 LIST-01.8
    @Test
    fun anUndoSendsNothingToAListThatANewerAppWrote() =
        found(ticks = 1, there = { id ->
            EmulatorRest.commitAsAdmin(update("lists/$id", "schemaVersion" to int(ListSchema.KNOWN_VERSION + 1)))
        }) {}

    // trace: M2-128.4.2.2.7 SYNC-02.7
    @Test // S1-01 of #1880: else the next start tells of nothing when the app ends before the message shows
    fun whatThereIsNoRoomToSendStaysInTheRecordTillItsMessageWasShown() {
        val store = FakeQueuedChangeStore()
        new.on.session = new.on.sessions.session(new.on.auth.app, QueuedRecord(store, new.on.appScope))
        found(ticks = 1, there = { new.on.sessions.freeSpace = { 0 } }) { id ->
            new.settled()
            assertEquals(listOf(ItemDenial.noRoom(id, open.milk.id)), new.told)
            assertEquals(listOf(open.milk.id to true), store.changes.map { it.itemId to it.refused })
            new.told.single().onShown()
            open.until { store.changes.isEmpty() }
        }
    }

    @Test // R1-01 of #1880
    fun anUndoLeavesANameGivenSinceTheRemovalWasRefused() =
        undoneAfter("Oat milk") { id, _ ->
            open.saved(id, open.milk, "Oat milk", false)
            db.waitForPendingWrites().await()
        }

    @Test // R2-01 and S2-02 of #1880
    fun anUndoLeavesThatNameAlsoWhenItsItemIsRemovedAndBroughtBackOnceMore() =
        undoneAfter("Oat milk", again = true) { id, _ ->
            open.saved(id, open.milk, "Oat milk", false)
            db.waitForPendingWrites().await()
        }

    // trace: M2-128.4.2.2.7 SYNC-02.2
    // S2-01 of #1880: Eggs had landed, but its add is not checked yet; this phone's tick has landed since.
    @Test
    fun anUndoLeavesWhatAnotherMemberChangedBeforeTheRemoval() =
        open.openWhileRefused(listens = true, landed = true) { id, _, answer ->
            lateinit var eggs: String
            denying {
                eggs = new.add(id, "Eggs")
                db.waitForPendingWrites().await()
            }
            val path = "lists/$id/items/$eggs"
            val by = str(checkNotNull(new.on.auth.uid))
            val at = JSONObject().put("timestampValue", "2026-01-01T00:00:00Z")
            val made = arrayOf("name" to str("Eggs"), "have" to have(false), "createdBy" to by, "createdAt" to at)
            val landed = update(path, *made, "updatedBy" to by, "updatedAt" to at)
            EmulatorRest.commitAsAdmin(landed, update("lists/$id", "itemCount" to int(1)))
            val added = TaskCompletionSource<Unit>()
            new.check = { if (it == 2) added.task else Tasks.forResult(Unit) }
            answer.setResult(Unit)
            val there = suspend { with(new.on.session) { cachedItem(id, eggs) } }
            open.until { new.readBacks == 2 && there() != null }
            assertEquals(ItemTick.Queued, new.items.setHave(id, eggs, true))
            db.waitForPendingWrites().await()
            val theirs = update(path, "name" to str("Brown eggs"), "have" to have(false))
            EmulatorRest.commitAsAdmin(theirs, update("lists/$id", "haveCount" to int(0)))
            open.until { there()?.name == "Brown eggs" }
            val deleted = new.items.delete(id, eggs) as ItemDelete.Deleted
            db.waitForPendingWrites().await()
            assertEquals(ItemUndo.Queued, new.items.undo(id, deleted.item))
            added.setResult(Unit)
            open.sent(id, listOf("Milk", "Brown eggs"), have = 0)
        }

    @Test // S1-03 of #1880: the copy had Milk without the tick as it was removed
    fun anUndoLeavesATickThatWasHeldWhenItsItemWasRemoved() =
        undoneAfter("Milk") { id, tick ->
            tick.setResult(Unit)
            open.until { open.copied(id)?.have == true }
        }

    @Test // as another member ticks it too, unheard here, the removal is refused
    fun theUndoButtonLeavesATickThatWasHeldWhenItsItemWasRemoved() =
        open.openWhileRefused(queued = { id, milk ->
            assertEquals(ItemTick.Queued, new.items.setHave(id, milk.id, true))
        }) { id, _, answer ->
            val held = TaskCompletionSource<Unit>()
            new.check = { if (it == 1) held.task else Tasks.forResult(Unit) }
            answer.setResult(Unit)
            open.until { new.readBacks == 1 && open.copied(id) != null }
            db.disableNetwork().await()
            assertEquals(ItemDelete.Deleted::class, new.items.delete(id, open.milk.id)::class)
            assertEquals(ItemStep.Done::class, new.items.steps.undo(id)::class)
            tickedElsewhere(id)
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            held.setResult(Unit)
            open.sent(id, listOf("Milk"), have = 1)
        }

    /**
     * Milk is sent again, and its tick waits for the check that [since] gets; Milk is removed, which is refused, and
     * its Undo tapped after [since], and both [again] before that Undo is checked. In the end it is there, ticked, as
     * [name].
     */
    private fun undoneAfter(
        name: String,
        again: Boolean = false,
        since: suspend (String, TaskCompletionSource<Unit>) -> Unit,
    ) = open.openWhileRefused(queued = { id, milk ->
        assertEquals(ItemTick.Queued, new.items.setHave(id, milk.id, true))
    }) { id, _, answer ->
        // the checks of the tick, of the removal and of its Undo
        val held = List(if (again) 3 else 2) { TaskCompletionSource<Unit>() }
        new.check = { held.getOrNull(it - 1)?.task ?: Tasks.forResult(Unit) }
        answer.setResult(Unit)
        open.until { new.readBacks == 1 && open.copied(id) != null }
        lateinit var deleted: ItemDelete.Deleted
        denying {
            deleted = new.items.delete(id, open.milk.id) as ItemDelete.Deleted
            open.until { new.readBacks == 2 }
        }
        since(id, held.first())
        assertEquals(ItemUndo.Queued, new.items.undo(id, deleted.item))
        if (again) {
            deleted = new.items.delete(id, open.milk.id) as ItemDelete.Deleted
            assertEquals(ItemUndo.Queued, new.items.undo(id, deleted.item))
        }
        delay(QUIET_MS)
        held.forEach { it.trySetResult(Unit) }
        open.sent(id, listOf(name), have = 1)
    }

    private fun have(value: Boolean) = JSONObject().put("booleanValue", value)

    /** Another member ticks Milk, unheard here. */
    private fun tickedElsewhere(id: String) =
        EmulatorRest.commitAsAdmin(
            update("lists/$id/items/${open.milk.id}", "have" to have(true)),
            update("lists/$id", "haveCount" to int(1)),
        )

    /**
     * The Undo finds Milk as [there] left it, offline: with what it then sends the phone's copy of the list counts
     * [ticks], that of the Save before it, if a [tick], among them; [then] with a connection.
     */
    private fun found(
        ticks: Int,
        tick: Boolean = true,
        there: (String) -> Unit,
        then: suspend (String) -> Unit = { open.sent(it, listOf("Oat milk"), have = 1) },
    ) = savedBefore(tick) { id, _, undone ->
        there(id)
        undone.setResult(Unit)
        delay(QUIET_MS)
        assertEquals(ticks, ticks(id))
        db.enableNetwork().await()
        then(id)
    }

    /** Milk was saved as Oat milk, [tick]ed, before its removal, whose Undo is not read back yet. */
    private fun savedBefore(
        tick: Boolean = true,
        block: suspend (String, MutableStateFlow<OpenList>, TaskCompletionSource<Unit>) -> Unit,
    ) = open.withAnOlderTickOnItsWay(untick = false, "Oat milk", { id, milk ->
        open.saved(id, milk, "Oat milk", tick)
    }, block)

    /** The ticks that the phone's copy of the list [id] counts. */
    private suspend fun ticks(id: String) = with(new.on.session) { cachedList(id)?.haveCount }

    private suspend fun denying(block: suspend () -> Unit) {
        FirebaseEmulator.loadWritesDeniedRules()
        try {
            block()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val QUIET_MS = 1_000L // time for a write to be queued, had one been sent
    }
}
