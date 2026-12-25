package dk.bjarkebjarke.tally.data.list

import dk.bjarkebjarke.tally.domain.list.ListDenial
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// trace: M2-176

/** Whether a denied listener of an open list may listen again: for each of the two on its own (#1264). */
class UnsentSinceTest {
    private val unsent = UnsentSince("l")

    @Test
    fun `nothing unsent, before or after the mark, is no reason to listen again`() {
        val first = unsent.mark()
        assertFalse(unsent.since(first))
        unsent.seen(false)
        assertFalse(unsent.since(first))
    }

    @Test
    fun `an unsent write stays a reason after it was sent, until the next mark`() {
        val first = unsent.mark()
        unsent.seen(true)
        unsent.seen(false)
        assertTrue(unsent.since(first))
        assertFalse(unsent.since(unsent.mark())) // one retry, then a denial is final
    }

    @Test
    fun `a write unsent at the mark counts, also when the snapshot that told of it came before`() {
        unsent.seen(true)
        val second = unsent.mark()
        unsent.seen(false)
        assertTrue(unsent.since(second))
    }

    @Test
    fun `one listener's new mark does not take away the other's reason`() {
        val items = unsent.mark()
        unsent.seen(true)
        unsent.seen(false)
        val list = unsent.mark() // the list doc's listener listens again before the items' denial comes
        assertFalse(unsent.since(list))
        assertTrue(unsent.since(items))
    }

    // trace: M2-128.4.2
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a denied create is waited for, its list shown meanwhile, and only one given back may be read`() =
        runTest(UnconfinedTestDispatcher()) {
            for ((answer, there) in listOf(null to true, ListDenial.Lost to false, ListDenial.Dropped to false)) {
                val creates = MutableStateFlow(mapOf("l" to ListDenial.Held))
                val copy =
                    flow {
                        emit("copy")
                        awaitCancellation()
                    }
                val seen = mutableListOf<Any>()
                val waiting = launch { flow { emit(emitTillCreated("l", creates, copy)) }.toList(seen) }
                assertEquals(listOf<Any>("copy"), seen)
                creates.value = listOfNotNull(answer).associateBy { "l" }
                waiting.join()
                assertEquals(listOf("copy", there), seen)
                assertEquals(listOf<Any>(false), flow { emit(emitTillCreated("m", creates, copy)) }.toList())
            }
        }
}
