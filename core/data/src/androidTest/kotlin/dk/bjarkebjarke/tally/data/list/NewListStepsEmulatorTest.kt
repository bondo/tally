package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import dk.bjarkebjarke.tally.domain.list.OrderMove
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-321.1 ITEM-06.3

/**
 * M2-321.1 on the emulators, with the steps of [NewListItemsEmulatorTest]: a tap on Undo in an open new list that the
 * server refused, whose items' changes are held behind it, waits till the list is there, lost or deleted, no longer.
 */
@RunWith(AndroidJUnit4::class)
class NewListStepsEmulatorTest {
    private val new = NewListItemsEmulatorTest()

    @Before
    fun setUp() = new.setUp()

    @After
    fun tearDown() = new.tearDown()

    @Test
    fun anUndoOnARefusedNewListIsOfTheTickThatIsSentAgainAfterIt() =
        undoneWhileRefused(ItemStep.ChangedSince("Milk"), { _, check -> check.setResult(Unit) }) { id ->
            new.assertThere(id, listOf("Milk"), have = 1)
        }

    @Test
    fun anUndoOnARefusedNewListEndsWhenTheListIsLost() =
        undoneWhileRefused(ItemStep.Failed, { _, check -> check.setException(NewListItemsEmulatorTest.OFFLINE) })

    @Test
    fun anUndoOnARefusedNewListEndsWhenTheListIsDeletedHere() =
        undoneWhileRefused(ItemStep.Failed, { id, _ -> new.refusing.deleted(id) })

    @Test // R1-02 of #1693: there is nothing left to remove, so the removal is not sent again
    fun anUndoOnceARefusedNewListLandedDoesNotWaitForARemovalThatIsNotNeeded() =
        undoneOnceLanded(ItemStep.Nothing, { id, milk -> new.items.delete(id, milk) }) { id ->
            new.assertThere(id, emptyList(), have = 0)
        }

    @Test // S1-01 of #1693: nor for that of Eggs, made after the tick
    fun anUndoOnceARefusedNewListLandedIsOfTheTickBeforeARemovalThatIsNotNeeded() =
        undoneOnceLanded(ItemStep.ChangedSince("Milk"), { id, milk ->
            tick(id, milk)
            new.items.delete(id, new.add(id, "Eggs"))
        }) { id -> new.assertThere(id, listOf("Milk"), have = 1) }

    // trace: M3-25.5 ITEM-08.15
    @Test // R1-03 of #1919: the list is sent again without its order (M2.md K11), so there is no place to put back
    fun anUndoOnceARefusedNewListLandedPassesOverAMoveInItsLostOrder() =
        undoneOnceLanded(ItemStep.MovedSince("Milk"), { id, milk ->
            val orders = FirestoreItemOrders(new.on.session, new.on.auth)
            assertEquals(OrderChoice.Queued, orders.choose(id, ItemOrder.HAND))
            val item = checkNotNull(new.on.session.cachedItem(id, milk))
            val move = HandMove(item, mapOf(milk to "V"), emptySet(), null)
            repeat(2) { assertEquals(OrderMove.Queued, orders.move(id, move)) }
            assertEquals(ItemStep.Done(HistoryChange.Move("V", null), "Milk"), new.items.steps.undo(id))
        }) { id ->
            assertEquals(ItemStep.Nothing, new.items.steps.undo(id))
            assertEquals(ItemStep.MovedSince("Milk"), new.items.steps.redo(id)) // its step ended at no place
        }

    // trace: M2-128.4.2.2.5
    @Test // made once Milk left the phone's copy, so it is held without being sent
    fun anUndoOnARefusedNewListWaitsForASaveMadeMeanwhile() =
        whileRefused({ _, _ -> }) { id, answer ->
            val milk =
                checkNotNull(new.on.session.keptLists.kept.value[id])
                    .items
                    .single()
            assertEquals(ItemSave.Saved, new.items.save(id, milk, ItemFields("Oat milk"), false))
            undoneOnceEnded(id, ItemStep.ChangedSince("Oat milk")) { answer.setResult(Unit) }
            new.assertThere(id, listOf("Oat milk"), have = 0)
        }

    /** I tick Milk, held behind its new list; an Undo waits till [then] ends that, and answers [step]. */
    private fun undoneWhileRefused(
        step: ItemStep,
        then: (String, TaskCompletionSource<Unit>) -> Unit,
        end: suspend (String) -> Unit = {},
    ) = whileRefused(::tick) { id, answer ->
        undoneOnceEnded(id, step) { then(id, answer) }
        end(id)
    }

    /** An Undo on the list [id] waits till [then], and answers [step]. */
    private suspend fun undoneOnceEnded(
        id: String,
        step: ItemStep,
        then: () -> Unit,
    ) {
        coroutineScope {
            val tapped = async(start = CoroutineStart.UNDISPATCHED) { new.items.steps.undo(id) }
            assertNull(withTimeoutOrNull(TAP_MS) { tapped.await() })
            then()
            assertEquals(step, withTimeout(WAIT_MS) { tapped.await() })
        }
        new.settled()
    }

    /** [mine] is held behind its new list, which then lands; an Undo after that answers [step], and does not wait. */
    private fun undoneOnceLanded(
        step: ItemStep,
        mine: suspend (id: String, milk: String) -> Unit,
        end: suspend (String) -> Unit,
    ) = whileRefused(mine) { id, answer ->
        answer.setResult(Unit)
        new.settled()
        assertEquals(step, withTimeout(WAIT_MS) { new.items.steps.undo(id) })
        end(id)
    }

    private suspend fun tick(
        id: String,
        milk: String,
    ) = assertEquals(ItemTick.Queued, new.items.setHave(id, milk, true))

    /** [mine] is done to Milk in its open new list, and refused with that; [block] runs while it is held. */
    private fun whileRefused(
        mine: suspend (id: String, milk: String) -> Unit,
        block: suspend (String, TaskCompletionSource<Unit>) -> Unit,
    ) = new.refusedTillReadBack { id, answer ->
        coroutineScope {
            val shown = MutableStateFlow<OpenList>(OpenList.Loading)
            val opened =
                launch(start = CoroutineStart.LAZY) { new.items.open(id).collect { shown.value = it } }
            new.refused(id, listens = false) {
                opened.start()
                val open = withTimeout(WAIT_MS) { shown.first { it is OpenList.Open && it.items.isNotEmpty() } }
                mine(id, (open as OpenList.Open).items.single().id)
            }
            new.settled() // all denials reached the phone's code
            block(id, answer)
            opened.cancel()
        }
    }

    private companion object {
        const val WAIT_MS = 10_000L // a tap that waits for what never comes takes 20 s here
        const val TAP_MS = 1_000L // a tap that does not wait is answered before
    }
}
