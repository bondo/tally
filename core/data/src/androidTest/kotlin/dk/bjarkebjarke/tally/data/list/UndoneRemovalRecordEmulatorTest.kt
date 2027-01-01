package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.LostAfterRestart
import dk.bjarkebjarke.tally.domain.list.QueuedChange
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.ServerView
import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-364 SYNC-02.7
// trace: M2-409 SYNC-02.7

/**
 * What the phone's record holds once Undo took back a removal whose refusal is still being checked, and what the next
 * start tells of it: the Undo takes the place of that removal at once, and of nothing else.
 * [LostAfterRestartEmulatorTest] has the restart itself.
 */
@RunWith(AndroidJUnit4::class)
class UndoneRemovalRecordEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val kept = FakeQueuedChangeStore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test // someone ticked the item, so it was not removed
    fun aRemovalTakenBackWhileItIsCheckedIsNotToldOf() = undone(listOf(BACK), told = null, ::ticked)

    @Test // the message of the edit, refused before the removal, was not shown yet
    fun aRefusedEditOfTheItemIsStillToldOf() = undone(listOf(EDIT, BACK), told = EDIT, ::ticked)

    @Test // it had landed: without the Undo, which was not sent, the item is lost
    fun aRemovalThatLandedIsToldOfAsItsUndoWasNotSent() = undone(listOf(BACK), told = BACK, ::removed)

    /**
     * Ann removes Milk, which is refused after [theirs], and taps Undo as the server is not read yet: her phone's
     * record then holds [left], with [EDIT] a refused edit she made first, and the next start tells of [told] alone, or
     * of nothing (null).
     */
    private fun undone(
        left: List<Entry>,
        told: Entry?,
        theirs: (listId: String, itemId: String) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val record = QueuedRecord(kept, on.appScope)
        val session = on.sessions.session(on.auth.app, record)
        var answers = if (EDIT in left) 2 else 0 // the edit's, sent twice
        val checked = Channel<Unit>(Channel.UNLIMITED) // the read-backs without an answer
        val seams =
            CommitSeams({ db, listId, itemId ->
                if (answers-- > 0) {
                    session.serverView(db, listId, itemId)
                } else {
                    checked.trySend(Unit)
                    TaskCompletionSource<ServerView>().task
                }
            })
        val items = FirestoreItems(session, on.auth, { 0 }, FirestoreFormerMembers(session, on.auth), seams)
        val lists = FirestoreLists(session, on.auth, FirestoreCurrentMembership(session, on.auth))
        val listId = (lists.create(ListKind.PLAIN, "Food") as ListCreation.Created).id
        val add = items.add(listId, ItemFields("Milk")) as ItemAdd.Added
        session.firestore().waitForPendingWrites().await()
        val milk =
            checkNotNull(
                item(
                    session
                        .items(listId)
                        .document(add.id)
                        .get(Source.SERVER)
                        .await(),
                ),
            )
        try {
            if (EDIT in left) items.refusedEdit(session, listId, milk)
            // offline, so her removal is made before her phone can hear of theirs, and is sent after it (#1925)
            session.firestore().disableNetwork().await()
            val deleted = (items.delete(listId, milk.id) as ItemDelete.Deleted).item
            theirs(listId, milk.id)
            session.firestore().enableNetwork().await()
            withTimeout(WAIT_MS) { checked.receive() }
            assertEquals(left - BACK + REMOVAL, entries(record))
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            assertEquals(left, entries(record))
            val next = QueuedRecord(FakeQueuedChangeStore().also { it.changes = kept.changes }, on.appScope)
            val start = LostAfterRestart(next, FirestoreServerCopy(session, on.auth), FakeConnectivity())
            start.run()
            assertEquals(told?.let { }, withTimeoutOrNull(QUIET_MS) { start.found.first() })
            assertEquals(listOfNotNull(told), next.left().map(::entry)) // kept until the message was shown
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    /** An edit of [milk] that stricter rules refuse, told of by a message that is not shown. */
    private suspend fun FirestoreItems.refusedEdit(
        session: FirestoreSession,
        listId: String,
        milk: ListItem,
    ) {
        val told = on.appScope.async(start = CoroutineStart.UNDISPATCHED) { session.told.first() }
        FirebaseEmulator.loadShortItemNameRules()
        assertEquals(ItemSave.Saved, save(listId, milk, ItemFields(LONG), false))
        assertEquals(DeniedWrite.Rejected, withTimeout(WAIT_MS) { told.await() }.kind)
    }

    /** The entries in the store, the oldest first, once the steps before are done. */
    private suspend fun entries(record: QueuedRecord): List<Entry> {
        record.left()
        return kept.changes.map(::entry)
    }

    private fun entry(change: QueuedChange) = Entry(change.wanted.there, change.refused)

    /** An entry of the record: whether it wants the item to be [there], and whether it was [refused]. */
    private data class Entry(
        val there: Boolean,
        val refused: Boolean,
    )

    private companion object {
        const val QUIET_MS = 1_000L
        const val WAIT_MS = 10_000L
        val EDIT = Entry(there = true, refused = true)
        val REMOVAL = Entry(there = false, refused = false)
        val BACK = Entry(there = true, refused = false)
        val LONG = "M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1) // a name only the stricter rules deny
    }
}

private fun ticked(
    listId: String,
    itemId: String,
) = EmulatorRest.commitAsAdmin(
    update("lists/$listId/items/$itemId", "have" to JSONObject().put("booleanValue", true)),
    update("lists/$listId", "haveCount" to int(1)),
)

private fun removed(
    listId: String,
    itemId: String,
) = EmulatorRest.commitAsAdmin(
    JSONObject().put("delete", EmulatorRest.document("lists/$listId/items/$itemId")),
    update("lists/$listId", "itemCount" to int(0)),
)
