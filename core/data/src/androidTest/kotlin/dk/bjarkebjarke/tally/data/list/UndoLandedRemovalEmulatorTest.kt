package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.LinkedPhone
import dk.bjarkebjarke.tally.data.household.withLinkedPhone
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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

// trace: M2-379 ITEM-03.1

/**
 * The Undo of the snackbar after a removal that landed but was answered as denied, against the Auth and Firestore
 * emulators (`ui` job) with the project's rules (M2-379, comment 8098160752 on #1567): the phone's copy has the item
 * again till its listener hears of the removal, which here it does not till [Phone.catchesUp].
 */
@RunWith(AndroidJUnit4::class)
class UndoLandedRemovalEmulatorTest {
    private val on = HouseholdsEmulatorTest()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun anUndoWhileTheRefusalIsCheckedBringsTheItemBack() =
        landed {
            coroutineScope {
                val undo = async(start = CoroutineStart.UNDISPATCHED) { undo() }
                withTimeoutOrNull(TAP_MS) { undo.await() }
                check.setResult(Unit)
                assertEquals(ItemUndo.Queued, withTimeout(WAIT_MS) { undo.await() })
            }
            isBack()
        }

    @Test
    fun anUndoAfterThatCheckButBeforeTheListenerHearsOfItBringsTheItemBack() =
        landed {
            check.setResult(Unit)
            assertEquals(DeniedWrite.Benign, withTimeout(WAIT_MS) { answered.await() })
            until { it.items.size == 1 } // the listener has not heard of it
            assertEquals(ItemUndo.Queued, undo())
            isBack()
        }

    /** Ann's phone with her list "Films" open, "Dune" in it, whose listener can lag. */
    private inner class Phone(
        private val linked: LinkedPhone,
        val listId: String,
    ) {
        private val checking = CompletableDeferred<Unit>()

        /** The read of the server after the denial waits for this task. */
        val check = TaskCompletionSource<Unit>()
        val answered = CompletableDeferred<DeniedWrite>()
        val db get() = linked.session.firestore()
        private val readBack: ReadBack = { store, list, item ->
            checking.complete(Unit)
            check.task.onSuccessTask { _ -> linked.session.serverView(store, list, item) }
        }
        val items =
            FirestoreItems(
                linked.session,
                linked.auth,
                { 2026 },
                FirestoreFormerMembers(linked.session, linked.auth),
                CommitSeams(readBack),
            ) { answered.complete(it) }
        val shown = MutableStateFlow<OpenList>(OpenList.Loading)
        lateinit var deleted: ListItem

        suspend fun until(test: (OpenList.Open) -> Boolean) =
            withTimeout(WAIT_MS) { shown.first { it is OpenList.Open && test(it) } as OpenList.Open }

        suspend fun undo() = items.undo(listId, deleted)

        /** "Dune" is gone from the server, unheard here; this phone's own delete of it is refused. */
        suspend fun removesDune() {
            val id = until { it.items.size == 1 }.items.single().id
            // all that the listener's stream brings: this phone wrote nothing yet, so its writes get a later stream
            linked.link.loseFromServer("")
            val gone = JSONObject().put("delete", EmulatorRest.document("lists/$listId/items/$id"))
            EmulatorRest.commitAsAdmin(gone, update("lists/$listId", "itemCount" to int(0)))
            deleted = (items.delete(listId, id) as ItemDelete.Deleted).item
            withTimeout(WAIT_MS) { checking.await() }
            until { it.items.size == 1 } // refused: the copy has it again
        }

        /** The listener is told what it missed. */
        suspend fun catchesUp() {
            db.disableNetwork().await()
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
        }

        /** "Dune" is on the server as it was, and on the screen once the listener has caught up. */
        suspend fun isBack() {
            db.waitForPendingWrites().await()
            assertEquals("Dune", on.read("lists/$listId/items/${deleted.id}")["name"])
            on.assertCountsEqualARecount(listId, 1, 0)
            catchesUp()
            until { it.items.singleOrNull()?.id == deleted.id && it.list.itemCount == 1 }
        }
    }

    private fun landed(block: suspend Phone.() -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val lists = FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth))
            val listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
            FirestoreItems(on.session, on.auth).add(listId, ItemFields("Dune", 1984)) as ItemAdd.Added
            on.session
                .firestore()
                .waitForPendingWrites()
                .await()
            on.withLinkedPhone("Ann", framed = true) { linked ->
                val phone = Phone(linked, listId)
                val collector = launch { phone.items.open(phone.listId).collect(phone.shown) }
                try {
                    phone.removesDune()
                    phone.block()
                } finally {
                    collector.cancel()
                }
            }
        }

    private companion object {
        const val WAIT_MS = 10_000L
        const val TAP_MS = 1_000L
    }
}
