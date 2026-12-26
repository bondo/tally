package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.OpenList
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
 * server refused, whose items' changes are held behind it, waits till the list is there, lost or deleted.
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

    /** I tick Milk, held behind its new list; an Undo waits till [then] ends that, and answers [step]. */
    private fun undoneWhileRefused(
        step: ItemStep,
        then: (String, TaskCompletionSource<Unit>) -> Unit,
        end: suspend (String) -> Unit = {},
    ) = new.refusedTillReadBack { id, answer ->
        new.checkSeconds = 20 // longer than the test waits
        coroutineScope {
            val shown = MutableStateFlow<OpenList>(OpenList.Loading)
            val opened =
                launch(start = CoroutineStart.LAZY) { new.items.open(id).collect { shown.value = it } }
            new.refused(id, listens = false) {
                opened.start()
                val open = withTimeout(WAIT_MS) { shown.first { it is OpenList.Open && it.items.isNotEmpty() } }
                val milk = (open as OpenList.Open).items.single()
                assertEquals(ItemTick.Queued, new.items.setHave(id, milk.id, true))
            }
            new.settled() // all denials reached the phone's code
            val tapped = async(start = CoroutineStart.UNDISPATCHED) { new.items.steps.undo(id) }
            assertNull(withTimeoutOrNull(TAP_MS) { tapped.await() })
            then(id, answer)
            assertEquals(step, withTimeout(WAIT_MS) { tapped.await() })
            new.settled()
            end(id)
            opened.cancel()
        }
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val TAP_MS = 1_000L // a tap that does not wait is answered before
    }
}
