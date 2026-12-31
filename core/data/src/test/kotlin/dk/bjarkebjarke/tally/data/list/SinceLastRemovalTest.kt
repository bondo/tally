package dk.bjarkebjarke.tally.data.list

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// trace: M2-407 ITEM-03.1

/** The reads of the copy that an Undo is planned on, as the removal it takes back may be sent again meanwhile. */
class SinceLastRemovalTest {
    private var removals = 1 // the one that the Undo takes back
    private var reads = 0

    /** The number of the read whose answer is used, when a removal is queued during each of the reads [during]. */
    private suspend fun used(vararg during: Int) =
        sinceLastRemoval({ removals }) {
            reads += 1
            if (reads in during) removals += 1
            reads
        }

    @Test
    fun `one read is enough when no removal is queued during it`() =
        runTest {
            assertEquals(1, used())
            assertEquals(1, reads)
        }

    @Test
    fun `it reads again when a removal is queued during the read, and uses that answer`() =
        runTest {
            assertEquals(2, used(1))
            assertEquals(2, reads)
        }

    @Test
    fun `it reads again as long as another removal is queued`() =
        runTest {
            assertEquals(4, used(1, 2, 3))
            assertEquals(4, reads)
        }
}
