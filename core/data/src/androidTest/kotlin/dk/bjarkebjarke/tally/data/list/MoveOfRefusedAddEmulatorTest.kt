package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OrderMove
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M3-25.4 ITEM-08.15

/**
 * Undo and Redo of a move whose item I added just before, while the server refused that add: the item is not in the
 * phone's copy till the add is sent again, and the tap waits for that (M3-25.4), on the emulators (`ui` job).
 */
@RunWith(AndroidJUnit4::class)
class MoveOfRefusedAddEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val orders by lazy { FirestoreItemOrders(on.session, on.auth) }

    /** The read of the server after the denial begins, and waits for [check]. */
    private val checking = CompletableDeferred<Unit>()
    private val check = TaskCompletionSource<Unit>()
    private val items by lazy {
        val readBack: ReadBack = { store, list, item ->
            checking.complete(Unit)
            check.task.onSuccessTask { _ -> on.session.serverView(store, list, item) }
        }
        val former = FirestoreFormerMembers(on.session, on.auth)
        FirestoreItems(on.session, on.auth, { 2026 }, former, CommitSeams(readBack))
    }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun anUndoOfTheMoveWaitsTillTheRefusedAddIsSentAgain() = whileChecked(redo = false)

    @Test
    fun aRedoOfTheMoveWaitsTillTheRefusedAddIsSentAgain() = whileChecked(redo = true)

    /** Offline I add [LONG] and move it, and for a [redo] take that back; the add is refused, and I tap. */
    private fun whileChecked(redo: Boolean) =
        on.emulatorTest {
            on.signIn("Ann")
            val db = on.session.firestore()
            val listId = (lists.create(ListKind.PLAIN, "Food") as ListCreation.Created).id
            db.waitForPendingWrites().await()
            startOrder(db, listId)
            db.disableNetwork().await()
            items.open(listId).first { it is OpenList.Open }
            items.add(listId, ItemFields(LONG))
            val open = items.open(listId).first { it is OpenList.Open && it.items.isNotEmpty() } as OpenList.Open
            val item = open.items.single()
            val move = HandMove(item, mapOf(item.id to "V"), emptySet(), before = null)
            assertEquals(OrderMove.Queued, orders.move(listId, move))
            val back = ItemStep.Done(HistoryChange.Move("V", null), LONG)
            if (redo) assertEquals(back, items.steps.undo(listId))

            FirebaseEmulator.loadShortItemNameRules()
            db.enableNetwork().await()
            withTimeout(WAIT_MS) { checking.await() }
            db.waitForPendingWrites().await()
            FirebaseEmulator.restoreProjectRules()

            val tap = if (redo) items.steps::redo else items.steps::undo
            val tapped = async(start = CoroutineStart.UNDISPATCHED) { tap(listId) }
            assertNull(withTimeoutOrNull(TAP_MS) { tapped.await() })
            check.setResult(Unit)
            val done = if (redo) ItemStep.Done(HistoryChange.Move(null, "V"), LONG) else back
            assertEquals(done, withTimeout(WAIT_MS) { tapped.await() })

            db.waitForPendingWrites().await()
            assertEquals(if (redo) mapOf(item.id to "V") else emptyMap(), on.read(orderPath(listId))["placed"])
            on.assertCountsEqualARecount(listId, 1, 0)
        }

    private companion object {
        const val LONG = "Oat milk, the one for coffee" // a name only the stricter rules refuse
        const val WAIT_MS = 10_000L
        const val TAP_MS = 500L
    }
}
