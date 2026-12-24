package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.LostAfterRestart
import dk.bjarkebjarke.tally.domain.list.QueuedChange
import dk.bjarkebjarke.tally.domain.list.QueuedChangeStore
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.ServerView
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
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
import java.time.Year

// trace: M2-213.1
// trace: M2-213.2 SYNC-02.3 SYNC-02.5 SYNC-02.6

/**
 * M2-213 (D-03) on the emulators: Ann changes her list offline and the app ends: its Firestore is terminated with the
 * queue still on the phone, and what the record held then is all the next process has. That one sends the queue with
 * nobody following the answers; the check then tells of a refused change once, and of none that landed. A change denied
 * while the app lives leaves the record only once what follows the denial is done.
 */
@RunWith(AndroidJUnit4::class)
class LostAfterRestartEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val kept = MemoryStore()
    private val reads = Channel<Int>(Channel.UNLIMITED) // the first process's read-backs, numbered from 1
    private val firstAnswered = TaskCompletionSource<Unit>() // its queue, once, offline till then
    private var answered = Int.MAX_VALUE // how many of those get an answer before the process ends

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun changesThatLandAfterARestartAreNotToldOf() =
        restarted(lost = false) { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields("Oat milk"), true))
            val add = items.add(listId, ItemFields("Eggs")) as ItemAdd.Added
            assertEquals(ItemTick.Queued, items.setHave(listId, add.id, true))
            assertEquals(ListRename.Renamed, lists.rename(listId, "Groceries"))
            lists.create(ListKind.PLAIN, "Films")
        }

    @Test
    fun aDeleteOfAnItemAnotherMemberTickedMeanwhileIsToldOf() =
        restarted(lost = true) { listId, milk ->
            assertEquals(milk.id, (items.delete(listId, milk.id) as ItemDelete.Deleted).item.id)
            EmulatorRest.commitAsAdmin(
                update("lists/$listId/items/${milk.id}", "have" to JSONObject().put("booleanValue", true)),
                update("lists/$listId", "haveCount" to int(1)),
            )
        }

    @Test
    fun anEditOfAnItemRemovedMeanwhileIsToldOf() =
        restarted(lost = true) { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields("Oat milk"), false))
            EmulatorRest.commitAsAdmin(
                JSONObject().put("delete", EmulatorRest.document("lists/$listId/items/${milk.id}")),
                update("lists/$listId", "itemCount" to int(0)),
            )
        }

    @Test
    fun anAddToAListDeletedMeanwhileIsToldOf() =
        restarted(lost = true) { listId, _ ->
            items.add(listId, ItemFields("Eggs")) as ItemAdd.Added
            EmulatorRest.commitAsAdmin(update("lists/$listId", "deleting" to JSONObject().put("booleanValue", true)))
        }

    // S1-05 of #1404: at the second edit or rename the phone's copy has only an estimate of the time before it.
    @Test
    fun editsTheRulesNoLongerTakeAreToldOf() =
        restarted(lost = true, FirebaseEmulator::loadShortItemNameRules) { listId, milk ->
            repeat(2) { assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields("$LONG$it"), false)) }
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

    // R2-04 of #1404. The tick is held by the denied add, and dropped with it.
    @Test
    fun changesDeniedWhileTheAppLivesLeaveTheRecordEmpty() =
        restarted(lost = false, FirebaseEmulator::loadShortItemNameRules) { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields(LONG), false))
            addTicked(listId, LONG)
            online(FirebaseEmulator::loadShortItemNameRules)
            forgotten()
        }

    @Test
    fun aRenameDeniedWhileTheAppLivesLeavesTheRecordEmpty() =
        restarted(lost = false, FirebaseEmulator::loadShortListNameRules) { listId, _ ->
            assertEquals(ListRename.Renamed, lists.rename(listId, LONG))
            online(FirebaseEmulator::loadShortListNameRules)
            forgotten()
        }

    @Test
    fun anAddWhoseDenialWasNotReadBackWhenTheAppEndedIsToldOf() {
        answered = 0
        restarted(lost = true) { listId, _ ->
            addTicked(listId, "Eggs")
            online(FirebaseEmulator::loadWritesDeniedRules)
            withTimeout(WAIT_MS) { reads.receive() } // it began
        }
    }

    // The add's resend landed, and the held tick waits for the check of the list (read 2) to be queued again.
    @Test
    fun aTickHeldForItsAddWhenTheAppEndedIsToldOf() {
        answered = 1
        restarted(lost = true) { listId, _ ->
            addTicked(listId, "Eggs")
            online(FirebaseEmulator::loadWritesDeniedRules)
            withTimeout(WAIT_MS) { repeat(2) { reads.receive() } }
        }
    }

    /** One process of the app on Ann's phone, on what [store] and Firestore's own files hold. */
    private inner class Process(
        store: MemoryStore,
        seams: CommitSeams = CommitSeams(),
    ) {
        val record = QueuedRecord(store, on.appScope)
        val session = FirestoreSession(queued = record) { FirebaseEmulator.firestore(on.auth.app) }
        val lists = FirestoreLists(session, on.auth, FirestoreCurrentMembership(session, on.auth))
        val items =
            FirestoreItems(
                session,
                on.auth,
                { Year.now().value },
                FirestoreFormerMembers(session, on.auth),
                seams,
            ) {}
        val db get() = session.firestore()

        suspend fun addTicked(
            listId: String,
            name: String,
        ) {
            val add = items.add(listId, ItemFields(name)) as ItemAdd.Added
            assertEquals(ItemTick.Queued, items.setHave(listId, add.id, true))
        }

        /** The queue sent under [rules], each write answered once; the project's rules are back before a read-back. */
        suspend fun online(rules: () -> Unit) {
            rules()
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            if (answered != Int.MAX_VALUE) FirebaseEmulator.restoreProjectRules()
            firstAnswered.trySetResult(Unit)
        }
    }

    /** The first process's: the read-backs wait till the queue was answered, and those after [answered] for ever. */
    private fun seams(session: () -> FirestoreSession): CommitSeams {
        var count = 0
        return CommitSeams(
            readBack = { db, listId, itemId ->
                val number = ++count
                reads.trySend(number)
                if (number > answered) {
                    TaskCompletionSource<ServerView>().task
                } else {
                    firstAnswered.task.continueWithTask { session().serverView(db, listId, itemId) }
                }
            },
            checkSeconds = NEVER_S,
        )
    }

    /** Every change was answered and what followed it is done. */
    private suspend fun forgotten() = withTimeout(WAIT_MS) { while (kept.changes.isNotEmpty()) delay(POLL_MS) }

    /** [changes] made offline on Ann's list with the item Milk, then a restart online: whether they are told [lost]. */
    private fun restarted(
        lost: Boolean,
        rules: () -> Unit = {},
        changes: suspend Process.(listId: String, milk: ListItem) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val fixture = on.session.firestore() // it holds the files
        fixture.terminate().await()
        lateinit var first: Process
        first = Process(kept, seams { first.session })
        val listId = (first.lists.create(ListKind.PLAIN, "Food") as ListCreation.Created).id
        val add = first.items.add(listId, ItemFields("Milk")) as ItemAdd.Added
        first.db.waitForPendingWrites().await()
        forgotten()
        val doc = first.session.items(listId).document(add.id)
        val milk = checkNotNull(item(doc.get(Source.SERVER).await()))
        val list = first.session.list(listId)
        list.get(Source.SERVER).await() // both in the phone's copy
        first.db.disableNetwork().await()
        try {
            first.changes(listId, milk)
            first.record.left() // the steps before it are done
            val left = MemoryStore(kept.changes)
            first.db.terminate().await()
            rules()
            val second = Process(left)
            val atStart = LostAfterRestart(second.record, FirestoreServerCopy(second.session, on.auth))
            atStart.run()
            assertEquals(if (lost) Unit else null, withTimeoutOrNull(QUIET_MS) { atStart.found.first() })
            assertEquals(lost, second.record.left().isNotEmpty()) // kept until the message was shown
            check(second.session.clear())
            assertEquals(emptyList<QueuedChange>(), left.changes) // as at a sign-out
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    private class MemoryStore(
        @Volatile var changes: List<QueuedChange> = emptyList(),
    ) : QueuedChangeStore {
        override suspend fun all() = changes

        override suspend fun update(change: (List<QueuedChange>) -> List<QueuedChange>): Boolean {
            changes = change(changes)
            return true
        }
    }

    private companion object {
        const val QUIET_MS = 1_000L
        const val WAIT_MS = 10_000L
        const val POLL_MS = 50L
        const val NEVER_S = 600L
        val LONG = "M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1) // a name only the stricter rules deny
    }
}
