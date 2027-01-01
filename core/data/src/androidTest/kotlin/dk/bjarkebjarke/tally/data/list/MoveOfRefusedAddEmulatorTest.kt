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
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OrderMove
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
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

// trace: M3-25.5 ITEM-08.15

/**
 * Undo and Redo of a move whose item I added just before, while the server refused that add: the item is not in the
 * phone's copy till the add is sent again, and the tap waits for that (M3-25.5), on the emulators (`ui` job).
 */
@RunWith(AndroidJUnit4::class)
class MoveOfRefusedAddEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val orders by lazy { FirestoreItemOrders(on.session, on.auth) }

    /** The read of the server after the denial begins, and waits for [check]. */
    private val checking = CompletableDeferred<Unit>()
    private val check = TaskCompletionSource<Unit>()
    private var checkSeconds = 20L // longer than any test waits
    private val items by lazy {
        val readBack: ReadBack = { store, list, item ->
            checking.complete(Unit)
            check.task.onSuccessTask { _ -> on.session.serverView(store, list, item) }
        }
        val former = FirestoreFormerMembers(on.session, on.auth)
        FirestoreItems(on.session, on.auth, { 2026 }, former, CommitSeams(readBack, checkSeconds = checkSeconds))
    }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun anUndoOfTheMoveWaitsTillTheRefusedAddIsSentAgain() = whileChecked(redo = false)

    @Test
    fun aRedoOfTheMoveWaitsTillTheRefusedAddIsSentAgain() = whileChecked(redo = true)

    @Test // the server has the move before the add: its place taken out would come back in the phone's copy (M2.md K16)
    fun offlineTheMoveStaysAStepTillTheAddSentAgainIsThere() {
        checkSeconds = 1
        refused(redo = false) { listId, item ->
            val db = on.session.firestore()
            db.disableNetwork().await()
            check.setResult(Unit)
            withTimeout(WAIT_MS) { items.open(listId).first { it is OpenList.Open && it.items.size == 2 } }
            assertEquals(ItemStep.Failed, items.steps.undo(listId))

            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            val back = items.steps.undo(listId)
            val own = checkNotNull(((back as ItemStep.Done).change as HistoryChange.Move).after)
            db.disableNetwork().await()
            val open = items.open(listId).first { it is OpenList.Open } as OpenList.Open
            val milk = open.items.single { it.name == "Milk" }
            assertEquals(OrderMove.Queued, orders.move(listId, HandMove(milk, mapOf(milk.id to "U"), emptySet(), "G")))
            assertEquals(ItemStep.Done(HistoryChange.Move("U", "G"), "Milk"), items.steps.undo(listId))
            assertEquals(ItemStep.Done(HistoryChange.Move("V", own), LONG), back)
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            assertEquals(mapOf(milk.id to "G", item.id to own), on.read(orderPath(listId))["placed"])
        }
    }

    /** I tap while the refused add is checked. */
    private fun whileChecked(redo: Boolean) =
        refused(redo) { listId, item ->
            val tap = if (redo) items.steps::redo else items.steps::undo
            val tapped = async(start = CoroutineStart.UNDISPATCHED) { tap(listId) }
            assertNull(withTimeoutOrNull(TAP_MS) { tapped.await() })
            check.setResult(Unit)
            val done = withTimeout(WAIT_MS) { tapped.await() } as ItemStep.Done
            on.session
                .firestore()
                .waitForPendingWrites()
                .await()

            val place = (on.read(orderPath(listId))["placed"] as Map<*, *>)[item.id] as String
            val change = if (redo) HistoryChange.Move(null, "V") else HistoryChange.Move("V", place)
            assertEquals(ItemStep.Done(change, LONG), done)
            assertEquals(if (redo) "V" else "W", place.take(1)) // its own place is by its time (K2)
            on.assertCountsEqualARecount(listId, 2, 0)
        }

    /** Offline I add [LONG] and move it, and for a [redo] take that back; the add is refused, and then [tapped]. */
    private fun refused(
        redo: Boolean,
        tapped: suspend CoroutineScope.(String, ListItem) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val db = on.session.firestore()
        val listId = (lists.create(ListKind.PLAIN, "Food") as ListCreation.Created).id
        items.open(listId).first { it is OpenList.Open }
        items.add(listId, ItemFields("Milk"))
        db.waitForPendingWrites().await()
        startOrder(db, listId)
        db.disableNetwork().await()
        items.add(listId, ItemFields(LONG))
        val open = items.open(listId).first { it is OpenList.Open && it.items.size == 2 } as OpenList.Open
        val item = open.items.single { it.name == LONG }
        val move = HandMove(item, mapOf(item.id to "V"), emptySet(), before = null)
        assertEquals(OrderMove.Queued, orders.move(listId, move))
        if (redo) assertEquals(ItemStep.Done(HistoryChange.Move("V", null), LONG), items.steps.undo(listId))

        FirebaseEmulator.loadShortItemNameRules()
        db.enableNetwork().await()
        withTimeout(WAIT_MS) { checking.await() }
        db.waitForPendingWrites().await()
        FirebaseEmulator.restoreProjectRules()
        tapped(listId, item)
    }

    private companion object {
        const val LONG = "Oat milk, the one for coffee" // a name only the stricter rules refuse
        const val WAIT_MS = 10_000L
        const val TAP_MS = 500L
    }
}
