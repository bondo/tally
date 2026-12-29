package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import dk.bjarkebjarke.tally.domain.list.ListChange
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.LostAfterRestart
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.QueuedChange
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.ServerView
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-213.1
// trace: M2-213.2 SYNC-02.5
// trace: M2-213 SYNC-02.7
// trace: M2-243
// trace: M2-213.4.1

/**
 * M2-213 (D-03): Ann changes her list offline and the app ends: its Firestore is terminated with the queue still on the
 * phone. The next process sends it, and the check on what the record held then tells of a refused change.
 */
@RunWith(AndroidJUnit4::class)
class LostAfterRestartEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val kept = FakeQueuedChangeStore()
    private val reads = Channel<Int>(Channel.UNLIMITED) // the items' read-backs that began, numbered from 1
    private val kinds = Channel<DeniedWrite>(Channel.UNLIMITED)
    private var answer: (Int, () -> Task<ServerView>) -> Task<ServerView> = { _, read -> read() }
    private var tickAnswer: Task<Unit>? = null // the first process learns of a tick's answer after it

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun changesThatLandAfterARestartAreNotToldOf() =
        restarted(lost = false) { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields("Oat milk"), true))
            addTicked(listId, "Eggs")
            assertEquals(ListRename.Renamed, lists.rename(listId, "Groceries"))
            lists.create(ListKind.PLAIN, "Films")
        }

    @Test
    fun aDeleteOfAnItemAnotherMemberTickedMeanwhileIsToldOf() =
        restarted(lost = true) { listId, milk ->
            assertEquals(milk.id, (items.delete(listId, milk.id) as ItemDelete.Deleted).item.id)
            tickedElsewhere(listId, milk)
        }

    // trace: M2-379
    // trace: M2-364 ITEM-03.1 SYNC-02.7
    @Test // the app ends before the server was read for the Undo, whose item was not removed as someone ticked it
    fun anUndoOfARefusedDeleteNotCheckedWhenTheAppEndedIsNotToldOf() =
        restarted(lost = false) { listId, milk ->
            answer = { _, _ -> unanswered() }
            val deleted = (items.delete(listId, milk.id) as ItemDelete.Deleted).item
            tickedElsewhere(listId, milk)
            online({})
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
        }

    // It stays, as its read-back is not answered: neither the refused Undo nor what is told of takes it along.
    @Test
    fun aDeleteMadeAgainAfterAnUndoIsToldOf() =
        restarted(lost = true) { listId, milk ->
            answer = { number, read -> if (number == 3) unanswered() else read() }
            items.undo(listId, (items.delete(listId, milk.id) as ItemDelete.Deleted).item)
            items.delete(listId, milk.id) as ItemDelete.Deleted
            items.add(listId, ItemFields("Eggs")) as ItemAdd.Added
            assertEquals(ListRename.Renamed, lists.rename(listId, "Groceries"))
            online(FirebaseEmulator::loadWritesDeniedRules)
            forgotten(milk.id)
        }

    @Test
    fun anAddToAListDeletedMeanwhileIsToldOf() =
        restarted(lost = true) { listId, _ ->
            items.add(listId, ItemFields("Eggs")) as ItemAdd.Added
            deletedElsewhere(listId)
        }

    @Test // S1-05 of #1404: at the second edit or rename the copy has only an estimate of the time before it
    fun editsTheRulesNoLongerTakeAreToldOf() =
        restarted(lost = true, FirebaseEmulator::loadShortItemNameRules) { listId, milk ->
            repeat(2) { assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields("$LONG$it"), false)) }
        }

    // trace: M3-04.4
    @Test // as the edit itself: the record holds the time of the item before the Undo
    fun anUndoOfASentEditTheRulesNoLongerTakeIsToldOf() =
        restarted(lost = true, FirebaseEmulator::loadWritesDeniedRules) { listId, milk ->
            session.histories.begin(checkNotNull(on.auth.uid), listId)
            db.enableNetwork().await()
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields("Oat milk"), false))
            forgotten()
            db.disableNetwork().await()
            assertEquals("Oat milk", (items.steps.undo(listId) as ItemStep.Done).name)
        }

    @Test
    fun renamesTheRulesNoLongerTakeAreToldOf() =
        restarted(lost = true, FirebaseEmulator::loadShortListNameRules) { listId, _ ->
            repeat(2) { assertEquals(ListRename.Renamed, lists.rename(listId, "$LONG$it")) }
        }

    @Test
    fun aChangeOfAListTheUserThenDeletedIsNotToldOf() =
        restarted(lost = false) { listId, _ ->
            items.add(listId, ItemFields("Eggs")) as ItemAdd.Added
            withTimeoutOrNull(QUIET_MS) { lists.delete(listId) } // offline: it waits for the answer to its flag
        }

    @Test // the add is not sent again, and the tick it held is dropped with it
    fun aTickedAddToAListDeletedMeanwhileLeavesTheRecordEmptyWhileTheAppLives() =
        restarted(lost = false) { listId, milk ->
            addTicked(listId, "Eggs")
            deletedElsewhere(listId)
            online({})
            forgotten()
            assertEquals(emptyMap<Any, Any>(), FirestoreServerCopy(session, on.auth).read(listId, setOf(milk.id)))
        }

    // trace: M2-213.4 SYNC-02.6 SYNC-02.7
    @Test // the network came back while no screen was there to show their messages
    fun changesDeniedWhileTheAppLivesAreToldOfAtTheNextStartWhenTheirMessagesWereNotShown() = deniedNotShown()

    // trace: M2-213.4 SYNC-01.5 SYNC-02.7
    @Test
    fun changesDeniedOnAFullPhoneAreToldOfAtTheNextStartWhenTheirMessagesWereNotShown() = deniedNotShown(freeSpace = 0)

    /** An edit and a ticked add are refused; with too little [freeSpace] neither is sent again. */
    private fun deniedNotShown(freeSpace: Long = Long.MAX_VALUE) =
        restarted(lost = true, FirebaseEmulator::loadShortItemNameRules) { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields(LONG), false))
            addTicked(listId, LONG)
            on.sessions.freeSpace = { freeSpace }
            online(FirebaseEmulator::loadShortItemNameRules)
            val told = withTimeout(WAIT_MS) { List(2) { denials.receive() } }
            assertEquals(setOf(freeSpace == 0L), told.map { it.noRoom }.toSet())
            record.left() // the steps before it are done
            assertEquals(told.map { it.itemId }.toSet(), kept.changes.map { it.itemId }.toSet())
            told.first { it.itemId == milk.id }.onShown() // the add's was not, so the next start tells
        }

    // trace: M2-213.4 SYNC-02.6 SYNC-02.7
    @Test
    fun aRenameAndANewListDeniedWhileTheAppLivesAreToldOfAtTheNextStartWhenTheirMessagesWereNotShown() =
        listsDeniedNotShown()

    // trace: M2-372.2 SYNC-01.5 SYNC-02.7
    @Test
    fun aRenameAndANewListDeniedOnAFullPhoneAreToldOfAtTheNextStartWhenTheirMessagesWereNotShown() =
        listsDeniedNotShown(freeSpace = 0)

    /** A rename and a new list are refused; with too little [freeSpace] neither is sent again. */
    private fun listsDeniedNotShown(freeSpace: Long = Long.MAX_VALUE) =
        restarted(lost = true, FirebaseEmulator::loadShortListNameRules) { listId, milk ->
            assertEquals(ListRename.Renamed, lists.rename(listId, LONG))
            val new = (lists.create(ListKind.PLAIN, LONG) as ListCreation.Created).id
            on.sessions.freeSpace = { freeSpace }
            online(FirebaseEmulator::loadShortListNameRules)
            val told = withTimeout(WAIT_MS) { List(2) { denials.receive() } }
            assertEquals(setOf(freeSpace == 0L), told.map { it.noRoom }.toSet())
            on.sessions.freeSpace = { Long.MAX_VALUE }
            assertEquals(ItemTick.Queued, items.setHave(listId, milk.id, true)) // it lands, and writes the list
            withTimeout(WAIT_MS) { while (record.left().size + kept.changes.size != 2) delay(50) }
            assertEquals(setOf(listId, new), kept.changes.map { it.listId }.toSet())
        }

    // trace: M2-213.4 SYNC-02.7
    @Test
    fun aTickAnsweredAfterItsAddWasLostLeavesThatOnTheRecord() = lateTickOfALostAdd(DeniedWrite.ItemRemoved) {}

    // trace: M2-213.4 SYNC-02.7
    @Test // someone put the item back meanwhile, ticked: the tick is not needed
    fun aTickNotNeededAfterItsAddWasLostLeavesThatOnTheRecord() =
        lateTickOfALostAdd(DeniedWrite.Benign) { path ->
            val item = listOf("name" to str("Eggs"), "have" to JSONObject().put("booleanValue", true))
            EmulatorRest.commitAsAdmin(update(path, *item.toTypedArray()))
        }

    // trace: M2-213.4
    @Test // someone ticked the item before the tick was sent again
    fun aTickSentAgainAfterItsAddWasLostAndNotNeededLeavesTheRecordEmpty() =
        resentTickOfALostAdd(DeniedWrite.Benign) { update(it, "have" to JSONObject().put("booleanValue", true)) }

    // trace: M2-213.4
    @Test // or removed it: that is not told of, as the add's loss is
    fun aTickSentAgainAfterItsAddWasLostOnAnItemRemovedSinceLeavesTheRecordEmpty() =
        resentTickOfALostAdd(DeniedWrite.ItemRemoved) { JSONObject().put("delete", EmulatorRest.document(it)) }

    /** The tick is sent again, as the item is back, unticked; that is denied too, of [kind] after [elsewhere]. */
    private fun resentTickOfALostAdd(
        kind: DeniedWrite,
        elsewhere: (String) -> JSONObject,
    ) {
        val changed = TaskCompletionSource<Unit>()
        val resent: suspend Process.(String) -> Unit = { path ->
            withTimeout(WAIT_MS) { repeat(3) { reads.receive() } } // the add's, the tick's and its resend's
            EmulatorRest.commitAsAdmin(elsewhere(path))
            changed.setResult(Unit)
            assertEquals(kind, withTimeout(WAIT_MS) { kinds.receive() })
            record.left() // the steps before it are done
            assertEquals(listOf(true), kept.changes.map { it.refused }) // the add's, whose message was not shown yet
            forgotten()
        }
        lateTickOfALostAdd(DeniedWrite.Rejected, resent) { path ->
            answer = { number, read -> if (number == 3) changed.task.continueWithTask { read() } else read() }
            EmulatorRest.commitAsAdmin(
                update(path.substringBefore("/items"), "schemaVersion" to int(ListSchema.KNOWN_VERSION)),
                update(path, "name" to str("Eggs"), "have" to JSONObject().put("booleanValue", false)),
            )
            FirebaseEmulator.loadWritesDeniedRules()
        }
    }

    /**
     * Ann's ticked add is not sent again, as a newer app wrote the list, and is told of, not shown. Its entry is that
     * of the tick, whose answer, of [kind], comes after it and [meanwhile], which gets the item's path, as does [then].
     */
    private fun lateTickOfALostAdd(
        kind: DeniedWrite,
        then: (suspend Process.(String) -> Unit)? = null,
        meanwhile: (String) -> Unit,
    ) = restarted(lost = then == null, FirebaseEmulator::loadShortItemNameRules) { listId, _ ->
        val answered = TaskCompletionSource<Unit>().also { tickAnswer = it.task }
        val add = addTicked(listId, LONG)
        newerAppWrote(listId)
        online(FirebaseEmulator::loadShortItemNameRules)
        assertEquals(DeniedWrite.Rejected, withTimeout(WAIT_MS) { kinds.receive() })
        meanwhile("lists/$listId/items/$add")
        answered.setResult(Unit)
        assertEquals(kind, withTimeout(WAIT_MS) { kinds.receive() })
        then?.invoke(this, "lists/$listId/items/$add")
    }

    // trace: M2-213.4 SYNC-02.7
    @Test // someone ticked the item since, so the Undo, which would remove it, is not sent again
    fun anUndoOfAnAddDeniedWhileTheAppLivesIsToldOfAtTheNextStartWhenItsMessageWasNotShown() =
        restarted(lost = true) { listId, _ ->
            session.histories.begin(checkNotNull(on.auth.uid), listId)
            db.enableNetwork().await()
            val add = items.add(listId, ItemFields("Eggs")) as ItemAdd.Added
            forgotten()
            val eggs =
                checkNotNull(
                    item(
                        session
                            .items(listId)
                            .document(add.id)
                            .get(Source.SERVER)
                            .await(),
                    ),
                )
            session.list(listId).get(Source.SERVER).await() // both in the phone's copy
            db.disableNetwork().await()
            assertEquals("Eggs", (items.steps.undo(listId) as ItemStep.Done).name)
            tickedElsewhere(listId, eggs)
            online({})
            assertEquals(DeniedWrite.Stale, withTimeout(WAIT_MS) { denials.receive() }.kind)
        }

    // trace: M2-213.4
    @Test // another member ticked it too: it is not needed and nobody is told, so nothing waits for a message
    fun aTickTheServerHasAlreadyLeavesTheRecordEmpty() =
        restarted(lost = false) { listId, milk ->
            assertEquals(ItemTick.Queued, items.setHave(listId, milk.id, true))
            tickedElsewhere(listId, milk)
            online({})
            forgottenUntold(DeniedWrite.Benign)
        }

    // trace: M2-213.4
    @Test // nor is an Undo whose delete was refused
    fun anUndoThatFoundItsItemLeavesTheRecordEmpty() =
        restarted(lost = false) { listId, milk ->
            items.undo(listId, (items.delete(listId, milk.id) as ItemDelete.Deleted).item)
            online(FirebaseEmulator::loadWritesDeniedRules, after = FirebaseEmulator::restoreProjectRules)
            forgottenUntold(DeniedWrite.Superseded, DeniedWrite.Benign)
        }

    /** The changes were denied, of [expected] in any order, as each is read back alone, and left the record untold. */
    private suspend fun Process.forgottenUntold(vararg expected: DeniedWrite) {
        val denied = withTimeout(WAIT_MS) { List(expected.size) { kinds.receive() } }
        assertEquals(expected.sorted(), denied.sorted())
        assertEquals(null, denials.tryReceive().getOrNull())
        forgotten()
    }

    @Test // R2-04 of #1404
    fun changesDeniedWhileTheAppLivesLeaveTheRecordEmpty() =
        restarted(lost = false, FirebaseEmulator::loadShortItemNameRules) { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields(LONG), false))
            addTicked(listId, LONG)
            online(FirebaseEmulator::loadShortItemNameRules)
            forgotten()
        }

    // trace: M2-372 SYNC-01.5
    @Test // nor does the tick that the add held stay, when the phone has no room to send either again
    fun changesDeniedOnAFullPhoneLeaveTheRecordEmpty() =
        restarted(lost = false, FirebaseEmulator::loadShortItemNameRules) { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields(LONG), false))
            addTicked(listId, LONG)
            on.sessions.freeSpace = { 0 }
            online(FirebaseEmulator::loadShortItemNameRules)
            forgotten()
        }

    @Test // #1432: the add sent again waits for the network when the app ends, and is refused at the next start
    fun anAddSentAgainWhenTheAppEndedIsToldOf() =
        restarted(lost = true, FirebaseEmulator::loadShortItemNameRules) { listId, _ ->
            items.add(listId, ItemFields(LONG)) as ItemAdd.Added
            online(FirebaseEmulator::loadShortItemNameRules, after = { db.disableNetwork() })
            withTimeout(WAIT_MS) { kinds.receive() }
        }

    @Test // #1432: and so does a new list sent again
    fun aNewListSentAgainWhenTheAppEndedIsToldOf() =
        restarted(lost = true, FirebaseEmulator::loadShortListNameRules) { _, _ ->
            val stopped = TaskCompletionSource<Unit>()
            val commits =
                listCommits { number ->
                    stopped.task.continueWithTask { session.serverList(db, "new") }.takeIf { number == 1 }
                }
            commits.queue(ListChange(LONG, ListKind.PLAIN))
            online(FirebaseEmulator::loadShortListNameRules, after = {
                db.disableNetwork()
                stopped.setResult(Unit)
            })
            withTimeout(WAIT_MS) { kinds.receive() }
        }

    @Test // #1432: told of, not sent again, as a newer app wrote the list meanwhile
    fun aTickHeldForItsAddOnAListReadOnlySinceLeavesTheRecordEmpty() = heldTillReadOnly(shown = true)

    // trace: M2-213.4 SYNC-02.7
    @Test
    fun aTickHeldForItsAddOnAListReadOnlySinceIsToldOfAtTheNextStartWhenItsMessageWasNotShown() =
        heldTillReadOnly(shown = false)

    /** Ann's add is sent again; the tick that it held is not, and whether its message was [shown]. */
    private fun heldTillReadOnly(shown: Boolean) =
        restarted(lost = !shown) { listId, _ ->
            val written = TaskCompletionSource<Unit>()
            answer = { number, read -> if (number == 2) written.task.continueWithTask { read() } else read() }
            addTicked(listId, "Eggs")
            online(FirebaseEmulator::loadWritesDeniedRules, after = FirebaseEmulator::restoreProjectRules)
            withTimeout(WAIT_MS) { repeat(2) { reads.receive() } } // the check of the list began
            newerAppWrote(listId) // not in [answer]: it runs on the main thread, where Android allows no HTTP call
            written.setResult(Unit)
            if (shown) forgotten() else withTimeout(WAIT_MS) { denials.receive() }
        }

    @Test // #1432: the server holds the tick already, by another member
    fun aTickHeldByAnUndoThatFoundItsItemLeavesTheRecordEmpty() =
        restarted(lost = false) { listId, milk ->
            items.undo(listId, (items.delete(listId, milk.id) as ItemDelete.Deleted).item)
            assertEquals(ItemTick.Queued, items.setHave(listId, milk.id, true))
            tickedElsewhere(listId, milk)
            online({})
            forgotten()
        }

    @Test // #1432: nor does it stay when it is answered only once the Undo found its item, already ticked
    fun aTickAnsweredAfterItsUndoFoundTheItemTickedLeavesTheRecordEmpty() = lateTick(before = ::tickedElsewhere)

    @Test // or not ticked, on a list a newer app wrote since
    fun aTickAnsweredAfterItsUndoFoundTheItemOnAListReadOnlySinceLeavesTheRecordEmpty() =
        lateTick(found = ::newerAppWrote)

    /** Ann's delete, Undo and tick are denied; the tick's answer comes after the Undo found its item. */
    private fun lateTick(
        before: (listId: String, milk: ListItem) -> Unit = { _, _ -> },
        found: (listId: String) -> Unit = {},
    ) = restarted(lost = false) { listId, milk ->
        val answered = TaskCompletionSource<Unit>().also { tickAnswer = it.task }
        items.undo(listId, (items.delete(listId, milk.id) as ItemDelete.Deleted).item)
        assertEquals(ItemTick.Queued, items.setHave(listId, milk.id, true))
        before(listId, milk)
        online(FirebaseEmulator::loadWritesDeniedRules, after = FirebaseEmulator::restoreProjectRules)
        withTimeout(WAIT_MS) { repeat(2) { kinds.receive() } } // the delete's and the Undo's
        found(listId)
        answered.setResult(Unit)
        forgotten()
    }

    @Test // #1432, and S1-02 (b) of #1428: the check waits for the queue, and reads no change still in it
    fun theServersCopyWaitsForTheQueueAndShowsNoUnsentChange() =
        restarted(lost = false) { listId, milk ->
            assertEquals(ItemTick.Queued, items.setHave(listId, milk.id, true))
            val server = FirestoreServerCopy(session, on.auth)
            assertEquals(null, withTimeoutOrNull(QUIET_MS) { server.sent() })
            assertEquals(false, server.read(listId, setOf(milk.id))?.get(milk.id)?.have)
        }

    @Test
    fun aRenameAndARenamedNewListDeniedWhileTheAppLivesLeaveTheRecordEmpty() = listsDenied()

    // trace: M2-372.2 SYNC-01.5
    @Test
    fun aRenameAndARenamedNewListDeniedOnAFullPhoneLeaveTheRecordEmpty() = listsDenied(freeSpace = 0)

    /** Their messages are shown; with too little [freeSpace] neither is sent again. */
    private fun listsDenied(freeSpace: Long = Long.MAX_VALUE) =
        restarted(lost = false, FirebaseEmulator::loadShortListNameRules) { listId, _ ->
            assertEquals(ListRename.Renamed, lists.rename(listId, LONG))
            val new = (lists.create(ListKind.PLAIN, LONG) as ListCreation.Created).id
            assertEquals(ListRename.Renamed, lists.rename(new, "Films$LONG"))
            on.sessions.freeSpace = { freeSpace }
            online(FirebaseEmulator::loadShortListNameRules)
            val told = withTimeout(WAIT_MS) { List(2) { denials.receive() } }
            assertEquals(setOf(freeSpace == 0L), told.map { it.noRoom }.toSet())
            assertEquals(null, withTimeoutOrNull(QUIET_MS) { denials.receive() }) // nothing of the new list's rename
            told.forEach { it.onShown() }
            forgotten()
        }

    @Test
    fun aTickGivenBackOnceItsAddLandedLeavesTheRecordEmpty() = deniedAdd(lost = false)

    @Test
    fun anAddWhoseDenialWasNotReadBackWhenTheAppEndedIsToldOf() = deniedAdd(lost = true, unanswered = 1)

    @Test // the add's resend landed, and the held tick waits for the check of the list to be queued again
    fun aTickHeldForItsAddWhenTheAppEndedIsToldOf() = deniedAdd(lost = true, unanswered = 2)

    // trace: M2-372 SYNC-01.5
    @Test // the add's resend landed, and by the check of the list the phone has no room for the held tick
    fun aTickWithNoRoomToBeGivenBackIsToldOfAndLeavesTheRecordEmpty() = notGivenBack(shown = true)

    // trace: M2-213.4 SYNC-01.5 SYNC-02.7
    @Test
    fun aTickWithNoRoomToBeGivenBackIsToldOfAtTheNextStartWhenItsMessageWasNotShown() = notGivenBack(shown = false)

    // trace: M2-213.4 SYNC-01.5 SYNC-02.7
    @Test // the tick, sent again, does not take the place of the edit made after it
    fun anEditWithNoRoomToBeGivenBackAfterItsTickIsToldOfAtTheNextStartWhenItsMessageWasNotShown() =
        notGivenBack(shown = false, room = 1)

    /** Ann's ticked add lands when sent again, and there is [room] for so many of the changes it held: with 1 two. */
    private fun notGivenBack(
        shown: Boolean,
        room: Int = 0,
    ) = restarted(lost = !shown) { listId, milk ->
        var left = room
        val space = { if (left-- > 0) FreeSpace.LEAST else 0 }
        answer = { number, read -> read().also { if (number == 2) on.sessions.freeSpace = space } }
        coroutineScope {
            val told = async(start = CoroutineStart.UNDISPATCHED) { session.told.first() }
            val eggs = milk.copy(id = addTicked(listId, "Eggs"), name = "Eggs")
            if (room > 0) assertEquals(ItemSave.Saved, items.save(listId, eggs, ItemFields("Six eggs"), true))
            online(FirebaseEmulator::loadWritesDeniedRules, after = FirebaseEmulator::restoreProjectRules)
            assertEquals(listId to true, withTimeout(WAIT_MS) { told.await() }.run { this.listId to noRoom })
        }
        if (shown) forgotten()
    }

    /** A ticked add is denied once, and the app ends at read-back number [unanswered] after it, if any. */
    private fun deniedAdd(
        lost: Boolean,
        unanswered: Int = 0,
    ) = restarted(lost) { listId, _ ->
        answer = { number, read -> if (number == unanswered) TaskCompletionSource<ServerView>().task else read() }
        addTicked(listId, "Eggs")
        online(FirebaseEmulator::loadWritesDeniedRules, after = FirebaseEmulator::restoreProjectRules)
        if (lost) withTimeout(WAIT_MS) { repeat(unanswered) { reads.receive() } } else forgotten()
    }

    // trace: M2-128.4.2.2.6 SYNC-02.7
    // trace: M2-128.4.2.2.5
    @Test // #1786, #1787: the new list and Milk landed, but not the answers, so a Save that ticks Milk is held
    fun aSaveHeldOnARefusedNewListWhenTheAppEndedIsToldOf() =
        restarted(lost = true) { _, _ ->
            db.enableNetwork().await()
            val id = (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
            db.waitForPendingWrites().await()
            db.disableNetwork().await()
            listCommits { unanswered() }.commit(id, NEW, checkNotNull(on.auth.uid)) // as sent again
            tickedWhileRefused(id) { milk ->
                db.disableNetwork().await()
                val fields = arrayOf("name" to str("Milk"), "have" to JSONObject().put("booleanValue", false))
                EmulatorRest.commitAsAdmin(
                    update("lists/$id/items/${milk.id}", *fields),
                    update("lists/$id", "itemCount" to int(1)),
                )
            }
        }

    // trace: M2-128.4.2.2.6 SYNC-02.7
    @Test // the list and Milk land as they are sent again, and Milk's Undo then finds it: a tick held waits for a check
    fun aTickHeldBehindAnUndoThatFoundItsItemWhenTheAppEndedIsToldOf() =
        restarted(lost = true) { _, _ ->
            answer = { number, read -> if (number == 1) read() else unanswered() }
            tickedThenSentAgain { id, milk -> items.undo(id, (items.delete(id, milk.id) as ItemDelete.Deleted).item) }
            withTimeout(WAIT_MS) { kinds.receiveAsFlow().first { it == DeniedWrite.Benign } } // the Undo
        }

    // trace: M2-128.4.2.2.6 SYNC-02.7
    @Test // R2-01 of #1817: the rename took the place of the tick in the record
    fun aTickHeldBehindAFoundUndoWhenARenameLandedInItsCheckIsToldOf() = renamedInTheCheck(lost = true)

    @Test
    fun aTickHeldBehindAFoundUndoWhenARenameWasRefusedInItsCheckIsToldOf() =
        renamedInTheCheck(lost = true, refused = true)

    // trace: M2-128.4.2.2.6 SYNC-02.7
    // trace: M2-213.4
    @Test // that message tells of the name alone
    fun aTickHeldBehindAFoundUndoWhenTheMessageOfARefusedRenameWasShownInItsCheckIsToldOf() =
        renamedInTheCheck(lost = true, refused = true) { _, _, _ -> shown() }

    @Test // that another member ticked Milk is seen at the next start: the name has been told of
    fun aTickMadeElsewhereWhenTheMessageOfARefusedRenameWasShownInItsCheckIsNotToldOf() =
        renamedInTheCheck(lost = false, refused = true) { listId, milk, _ ->
            shown()
            tickedElsewhere(listId, milk)
        }

    @Test
    fun aTickHeldBehindAFoundUndoThatIsNotNeededAfterTheMessageOfARefusedRenameLeavesTheRecordEmpty() =
        renamedInTheCheck(lost = false, refused = true) { listId, milk, check ->
            shown()
            notNeeded(listId, milk, check)
        }

    @Test
    fun aTickHeldBehindAFoundUndoThatIsNotNeededAfterARenameLeavesTheRecordEmpty() =
        renamedInTheCheck(lost = false) { listId, milk, check ->
            notNeeded(listId, milk, check)
            val ticked = milk.copy(name = "Oat milk", have = true)
            assertEquals(ItemSave.Saved, items.save(listId, ticked, ItemFields("Soy milk"), true))
            forgotten() // the check is over, so the new name stays for no tick (R3-01 of #1817)
        }

    @Test // R3-01 of #1817: the entry of another item's rename leaves as it lands
    fun aTickHeldBehindAFoundUndoKeepsNoRenameOfAnotherItemOnTheRecord() =
        renamedInTheCheck(lost = true) { listId, milk, _ ->
            val eggs = milk.copy(id = (items.add(listId, ItemFields("Eggs")) as ItemAdd.Added).id, name = "Eggs")
            assertEquals(ItemSave.Saved, items.save(listId, eggs, ItemFields("Six eggs"), false))
            forgotten(milk.id)
        }

    @Test // its check finds a list that a newer app wrote: it is told of, and the landed rename's entry stays for that
    fun aTickHeldBehindAFoundUndoAndDroppedAfterARenameIsToldOfWhenItsMessageWasNotShown() = dropped(refused = false)

    @Test // nor does the message of a refused rename, shown first, take that along
    fun aTickHeldBehindAFoundUndoAndDroppedAfterARefusedRenameIsToldOfWhenItsMessageWasNotShown() =
        dropped(refused = true)

    private fun dropped(refused: Boolean) =
        renamedInTheCheck(lost = true, refused) { listId, _, check ->
            val renamed = if (refused) withTimeout(WAIT_MS) { denials.receive() } else null
            newerAppWrote(listId)
            check.setResult(Unit)
            assertEquals(DeniedWrite.Rejected, withTimeout(WAIT_MS) { denials.receive() }.kind)
            renamed?.onShown()
        }

    /** Its message is shown to its end. */
    private suspend fun Process.shown() = withTimeout(WAIT_MS) { denials.receive() }.onShown()

    /** The tick's [check] finds that another member ticked Milk. */
    private suspend fun Process.notNeeded(
        listId: String,
        milk: ListItem,
        check: TaskCompletionSource<Unit>,
    ) {
        tickedElsewhere(listId, milk)
        check.setResult(Unit)
        forgotten()
    }

    /** As the test before these; Milk is then renamed, which lands or is [refused] for good, and [then] follows. */
    private fun renamedInTheCheck(
        lost: Boolean,
        refused: Boolean = false,
        then: suspend Process.(String, ListItem, TaskCompletionSource<Unit>) -> Unit = { _, _, _ -> },
    ) = restarted(lost) { _, _ ->
        val check = TaskCompletionSource<Unit>()
        answer = { number, read -> if (number == 2) check.task.continueWithTask { read() } else read() }
        val (id, milk) =
            tickedThenSentAgain { id, new -> items.undo(id, (items.delete(id, new.id) as ItemDelete.Deleted).item) }
        withTimeout(WAIT_MS) { kinds.receiveAsFlow().first { it == DeniedWrite.Benign } }
        if (refused) FirebaseEmulator.loadWritesDeniedRules()
        assertEquals(ItemSave.Saved, items.save(id, milk, ItemFields("Oat milk"), false))
        db.waitForPendingWrites().await()
        if (refused) withTimeout(WAIT_MS) { repeat(2) { kinds.receive() } } // as sent again too
        delay(QUIET_MS) // its answer is followed
        FirebaseEmulator.restoreProjectRules()
        then(id, milk, check)
    }

    // trace: M2-128.4.2.2.6 SYNC-02.7
    @Test // landed, unticked; the tick waits for its check as Milk is renamed and unticked, offline
    fun anUntickNotSentWithARenameWhenTheAppEndedIsNotToldOf() =
        restarted(lost = false) { _, _ ->
            answer = { _, _ -> unanswered() }
            val (id, milk) = tickedThenSentAgain()
            withTimeout(WAIT_MS) { reads.receive() }
            db.disableNetwork().await()
            assertEquals(false, session.cachedItem(id, milk.id)?.have)
            assertEquals(ItemSave.Saved, items.save(id, milk.copy(have = true), ItemFields("Oat milk"), false))
        }

    /** A new list and its Milk, whose id and item these are, as [tickedWhileRefused], and then sent again. */
    private suspend fun Process.tickedThenSentAgain(
        queued: suspend (String, ListItem) -> Unit = { _, _ -> },
    ): Pair<String, ListItem> {
        val id = db.collection("lists").document().id
        val refused = TaskCompletionSource<Unit>()
        val commits = listCommits { refused.task.continueWithTask { session.serverList(db, id) } }
        commits.commit(id, NEW, checkNotNull(on.auth.uid))
        val milk = tickedWhileRefused(id, { queued(id, it) })
        refused.setResult(Unit)
        return id to milk
    }

    /** Milk of the open new list [id], and what [queued] did with it, are refused; a Save ticks it after [then]. */
    private suspend fun Process.tickedWhileRefused(
        id: String,
        queued: suspend (ListItem) -> Unit = {},
        then: suspend (ListItem) -> Unit = {},
    ): ListItem =
        coroutineScope {
            val shown = MutableStateFlow<OpenList>(OpenList.Loading)
            val screen = launch { items.open(id).collect { shown.value = it } }
            val open = shown.filterIsInstance<OpenList.Open>()
            withTimeout(WAIT_MS) { open.first() }
            items.add(id, ItemFields("Milk")) as ItemAdd.Added
            val milk = withTimeout(WAIT_MS) { open.first { it.items.isNotEmpty() } }.items.single()
            queued(milk)
            online(FirebaseEmulator::loadWritesDeniedRules, after = FirebaseEmulator::restoreProjectRules)
            withTimeout(WAIT_MS) { session.keptLists.kept.first { id in it } }
            then(milk)
            assertEquals(ItemSave.Saved, items.save(id, milk, ItemFields("Milk"), true))
            screen.cancel()
            milk
        }

    // trace: M2-322
    @Test // the connection dropped while the server was read, and the app ends as it is read again
    fun aTickedAddReadBackAgainWhenTheAppEndedIsToldOf() =
        restarted(lost = true, FirebaseEmulator::restoreProjectRules) { listId, _ ->
            answer = { number, _ -> if (number == 1) offline() else unanswered() }
            tickAnswer = unanswered() // so both reads are the add's
            addTicked(listId, "Eggs")
            online(FirebaseEmulator::loadWritesDeniedRules)
            withTimeout(WAIT_MS) { repeat(2) { reads.receive() } }
        }

    // trace: M2-322
    @Test // read again, sent again and told of while the app lives
    fun aRenamedNewListWhoseReadBackFailedOnceLeavesTheRecordEmpty() =
        restarted(lost = false) { _, _ ->
            listCommits { if (it == 1) offline() else null }.run { listOf(NEW, RENAME).forEach { queue(it) } }
            online(FirebaseEmulator::loadWritesDeniedRules)
            withTimeout(WAIT_MS) { repeat(3) { kinds.receive() } } // the list's twice, the rename's
            forgotten()
        }

    @Test
    fun aNewListToldOfTakesARenameSinceItWasSentAgainAlong() =
        restarted(lost = false) { _, _ ->
            lateinit var commits: ListCommits
            commits = listCommits { number -> null.also { if (number == 2) commits.queue(RENAME) } }
            commits.queue(NEW)
            online(FirebaseEmulator::loadWritesDeniedRules)
            withTimeout(WAIT_MS) { repeat(3) { kinds.receive() } } // the list's twice, the rename's
            forgotten()
        }

    /** Its read-backs, numbered from 1, are answered with [other], else by the server. */
    private fun Process.listCommits(other: (Int) -> Task<TallyList?>?): ListCommits {
        var number = 0
        return ListCommits(session, on.auth, { kinds.trySend(it) }) { db, id ->
            other(++number) ?: session.serverList(db, id)
        }
    }

    private fun ListCommits.queue(change: ListChange) = commit("new", change, checkNotNull(on.auth.uid))

    /** One process of the app on Ann's phone, on what [store] and Firestore's own files hold. */
    private inner class Process(
        store: FakeQueuedChangeStore,
    ) {
        val record = QueuedRecord(store, on.appScope)
        val session = on.sessions.session(on.auth.app, record)
        val db get() = session.firestore()
        val lists = FirestoreLists(session, on.auth, FirestoreCurrentMembership(session, on.auth))
        private val former = FirestoreFormerMembers(session, on.auth)
        private val gate: CommitGate = { batch -> tickAnswer.takeIf { batch.write == ItemWrite.Update } }
        private val seams = CommitSeams(::readBack, gate, 600L) // no check of the list is given up
        val items = FirestoreItems(session, on.auth, { 0 }, former, seams) { kinds.trySend(it) }
        private val sent = TaskCompletionSource<Unit>()
        val denials = Channel<ItemDenial>(Channel.UNLIMITED)
        private var count = 0

        init {
            on.appScope.launch(start = CoroutineStart.UNDISPATCHED) { session.told.collect(denials::send) }
        }

        /** Waits till [online] sent the queue, unless [answer] says otherwise. */
        private fun readBack(
            db: FirebaseFirestore,
            listId: String,
            itemId: String,
        ): Task<ServerView> {
            reads.trySend(++count)
            return answer(count) { sent.task.continueWithTask { session.serverView(db, listId, itemId) } }
        }

        suspend fun addTicked(
            listId: String,
            name: String,
        ): String {
            val add = items.add(listId, ItemFields(name)) as ItemAdd.Added
            assertEquals(ItemTick.Queued, items.setHave(listId, add.id, true))
            return add.id
        }

        /** The queue sent under [rules], each write answered once; what follows a denial then goes on under [after]. */
        suspend fun online(
            rules: () -> Unit,
            after: () -> Unit = rules,
        ) {
            rules()
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            after()
            sent.setResult(Unit)
        }

        /** Shows the message of each denial to its end, till the record holds only the change of each item in [but]. */
        suspend fun forgotten(vararg but: String) =
            withTimeout(WAIT_MS) {
                while ((record.left() + kept.changes).map { it.itemId } != but.toList()) {
                    denials.tryReceive().getOrNull()?.onShown()
                    delay(50)
                }
            }
    }

    /** [changes] made offline on Ann's list with the item Milk, then a restart online: whether they are told [lost]. */
    private fun restarted(
        lost: Boolean,
        rules: () -> Unit = {},
        changes: suspend Process.(listId: String, milk: ListItem) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        on.session.run { firestore().terminate() }.await() // it holds the files
        val first = Process(kept)
        val listId = (first.lists.create(ListKind.PLAIN, "Food") as ListCreation.Created).id
        first.items.delete(listId, (first.items.add(listId, ItemFields("Gone")) as ItemAdd.Added).id)
        val add = first.items.add(listId, ItemFields("Milk")) as ItemAdd.Added
        first.forgotten() // each was answered
        val milk = checkNotNull(item(first.session.run { items(listId).document(add.id).get(Source.SERVER) }.await()))
        first.session.run { list(listId).get(Source.SERVER) }.await() // both in the phone's copy
        first.db.disableNetwork().await()
        try {
            first.changes(listId, milk)
            first.record.left() // the steps before it are done
            val left = FakeQueuedChangeStore().also { it.changes = kept.changes }
            first.db.terminate().await()
            rules()
            val second = Process(left)
            val atStart =
                LostAfterRestart(second.record, FirestoreServerCopy(second.session, on.auth), FakeConnectivity())
            atStart.run()
            assertEquals(if (lost) Unit else null, withTimeoutOrNull(QUIET_MS) { atStart.found.first() })
            assertEquals(lost, second.record.left().isNotEmpty()) // kept until the message was shown
            second.db.terminate().await()
            assertEquals(null, FirestoreServerCopy(second.session, on.auth).read(listId, emptySet())) // not "gone"
            for (bad in listOf(true, false)) assertEquals(!bad, second.session.also { left.writeFails = bad }.clear())
            assertEquals(emptyList<QueuedChange>(), left.changes) // as at a sign-out
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    private companion object {
        const val QUIET_MS = 1_000L
        const val WAIT_MS = 10_000L
        val NEW = ListChange("Films", ListKind.PLAIN)
        val RENAME = ListChange("Series")
        val LONG = "M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1) // a name only the stricter rules deny
    }
}

private fun tickedElsewhere(
    listId: String,
    item: ListItem,
) = EmulatorRest.commitAsAdmin(
    update("lists/$listId/items/${item.id}", "have" to JSONObject().put("booleanValue", true)),
    update("lists/$listId", "haveCount" to int(1)),
)

private fun deletedElsewhere(listId: String) =
    EmulatorRest.commitAsAdmin(update("lists/$listId", "deleting" to JSONObject().put("booleanValue", true)))

private fun newerAppWrote(listId: String) =
    EmulatorRest.commitAsAdmin(update("lists/$listId", "schemaVersion" to int(99)))

private fun <T> offline(): Task<T> =
    Tasks.forException(FirebaseFirestoreException("offline", FirebaseFirestoreException.Code.UNAVAILABLE))

private fun <T> unanswered(): Task<T> = TaskCompletionSource<T>().task
