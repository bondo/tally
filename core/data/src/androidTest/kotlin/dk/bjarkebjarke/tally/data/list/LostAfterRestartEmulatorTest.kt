package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.firebase.firestore.FirebaseFirestore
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
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.ServerView
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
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
 * queue still on the phone, which the next process sends, and with what the record held then the check tells of a
 * refused change. One denied while the app lives leaves the record once what follows the denial is done.
 */
@RunWith(AndroidJUnit4::class)
class LostAfterRestartEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val kept = FakeQueuedChangeStore()
    private val reads = Channel<Unit>(Channel.UNLIMITED) // the read-backs that began
    private var answered = Int.MAX_VALUE // how many of those get an answer before the process ends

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
            EmulatorRest.commitAsAdmin(
                update("lists/$listId/items/${milk.id}", "have" to JSONObject().put("booleanValue", true)),
                update("lists/$listId", "haveCount" to int(1)),
            )
        }

    @Test
    fun anAddToAListDeletedMeanwhileIsToldOf() =
        restarted(lost = true) { listId, _ ->
            items.add(listId, ItemFields("Eggs")) as ItemAdd.Added
            deletedElsewhere(listId)
        }

    private fun deletedElsewhere(listId: String) =
        EmulatorRest.commitAsAdmin(update("lists/$listId", "deleting" to JSONObject().put("booleanValue", true)))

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

    @Test // the add is not sent again, and the tick it held is dropped with it
    fun aTickedAddToAListDeletedMeanwhileLeavesTheRecordEmptyWhileTheAppLives() =
        restarted(lost = false) { listId, milk ->
            addTicked(listId, "Eggs")
            deletedElsewhere(listId)
            online({})
            forgotten()
            val read = FirestoreServerCopy(session, on.auth).read(listId, setOf(milk.id))
            assertEquals(emptyMap<Any, Any>(), read) // as a list that is gone
        }

    @Test // R2-04 of #1404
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
    fun anAddWhoseDenialWasNotReadBackWhenTheAppEndedIsToldOf() = endedAtRead(1)

    @Test // the add's resend landed, and the held tick waits for the check of the list to be queued again
    fun aTickHeldForItsAddWhenTheAppEndedIsToldOf() = endedAtRead(2)

    /** A ticked add is denied, and the app ends while read-back [number] after it has no answer. */
    private fun endedAtRead(number: Int) {
        answered = number - 1
        restarted(lost = true) { listId, _ ->
            addTicked(listId, "Eggs")
            online(FirebaseEmulator::loadWritesDeniedRules, after = FirebaseEmulator::restoreProjectRules)
            withTimeout(WAIT_MS) { repeat(number) { reads.receive() } }
        }
    }

    /** One process of the app on Ann's phone, on what [store] and Firestore's own files hold. */
    private inner class Process(
        store: FakeQueuedChangeStore,
    ) {
        val record = QueuedRecord(store, on.appScope)
        val session = FirestoreSession(queued = record) { FirebaseEmulator.firestore(on.auth.app) }
        val db get() = session.firestore()
        val lists = FirestoreLists(session, on.auth, FirestoreCurrentMembership(session, on.auth))
        private val former = FirestoreFormerMembers(session, on.auth)
        private val seams = CommitSeams(::readBack, checkSeconds = NEVER_S)
        val items = FirestoreItems(session, on.auth, { Year.now().value }, former, seams)
        private val sent = TaskCompletionSource<Unit>()

        /** Waits till [online] sent the queue; past the [answered] first ones, none is answered. */
        private fun readBack(
            db: FirebaseFirestore,
            listId: String,
            itemId: String,
        ): Task<ServerView> {
            reads.trySend(Unit)
            if (answered-- <= 0) return TaskCompletionSource<ServerView>().task
            return sent.task.continueWithTask { session.serverView(db, listId, itemId) }
        }

        suspend fun addTicked(
            listId: String,
            name: String,
        ) {
            val add = items.add(listId, ItemFields(name)) as ItemAdd.Added
            assertEquals(ItemTick.Queued, items.setHave(listId, add.id, true))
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

        /** Every change was answered, and what follows a denial is done. */
        suspend fun forgotten() =
            withTimeout(WAIT_MS) {
                while (record.left() + kept.changes != emptyList<QueuedChange>()) delay(POLL_MS)
            }
    }

    /** [changes] made offline on Ann's list with the item Milk, then a restart online: whether they are told [lost]. */
    private fun restarted(
        lost: Boolean,
        rules: () -> Unit = {},
        changes: suspend Process.(listId: String, milk: ListItem) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val fixture = on.session.firestore()
        fixture.terminate().await() // it holds the files
        val first = Process(kept)
        val listId = (first.lists.create(ListKind.PLAIN, "Food") as ListCreation.Created).id
        val add = first.items.add(listId, ItemFields("Milk")) as ItemAdd.Added
        first.db.waitForPendingWrites().await()
        first.forgotten()
        val doc = first.session.items(listId).document(add.id)
        val milk = checkNotNull(item(doc.get(Source.SERVER).await()))
        val list = first.session.list(listId)
        list.get(Source.SERVER).await() // both in the phone's copy
        first.db.disableNetwork().await()
        try {
            first.changes(listId, milk)
            first.record.left() // the steps before it are done
            val left = FakeQueuedChangeStore().also { it.changes = kept.changes }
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

    private companion object {
        const val QUIET_MS = 1_000L
        const val WAIT_MS = 10_000L
        const val POLL_MS = 50L
        const val NEVER_S = 600L // no check of the list is given up
        val LONG = "M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1) // a name only the stricter rules deny
    }
}
