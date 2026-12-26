package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.io.IOException

// trace: M2-322
// trace: M2-371 SYNC-02.6

private const val HOUR_MS = 3_600_000L

/**
 * The read-back of a refused change, made again when the connection dropped during it. Firestore's own exceptions need
 * Android, so a [SecurityException] stands for a denial here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadAgainTest {
    private val offline = failed(IOException())
    private var follows = true
    private var reads = 0

    private fun failed(why: Exception): Task<String> = Tasks.forException(why)

    private fun answered(read: Task<String>) = read.isSuccessful || read.exception is SecurityException

    private suspend fun again(
        reached: suspend () -> Boolean = { true },
        read: (Int) -> Task<String>,
    ) = readAgain(offline, { follows }, ::answered, reached) { read(++reads) }

    @Test
    fun `the first answer ends it, a denial too, each read after a pause`() =
        runTest {
            for (answer in listOf(Tasks.forResult("server"), failed(SecurityException()))) {
                reads = 0
                val start = currentTime
                assertSame(answer, again { listOf(offline, Tasks.forCanceled(), answer)[it - 1] })
                assertEquals(3 to 3 * READ_AGAIN_MS, reads to currentTime - start)
            }
        }

    @Test
    fun `after the last try its failure is the answer`() =
        runTest {
            val last = failed(IOException())
            assertSame(last, again { if (it == READ_TRIES - 1) last else offline })
            assertEquals(READ_TRIES - 1, reads) // the first was made before
        }

    @Test
    fun `nothing is read while the server is out of reach, and a read under way is waited for, however long`() =
        runTest {
            val back = CompletableDeferred<Boolean>()
            val answer = TaskCompletionSource<String>()
            val read = async { again({ back.await() }) { answer.task } }
            advanceTimeBy(HOUR_MS)
            assertEquals(0, reads)
            back.complete(true)
            advanceTimeBy(HOUR_MS)
            assertEquals(1 to false, reads to read.isCompleted)
            answer.setResult("server")
            assertEquals("server", read.await()?.result)
        }

    @Test
    fun `nothing is read once another user signed in or the instance was terminated`() =
        runTest {
            assertNull(again({ false }) { Tasks.forResult("server") })
            val signedOutWhileWaiting = suspend { true.also { follows = false } }
            assertNull(again(signedOutWhileWaiting) { Tasks.forResult("server") })
            follows = true // and a terminated instance never answers
            val read = async { again({ awaitCancellation() }) { Tasks.forResult("server") } }
            advanceTimeBy(HOUR_MS)
            follows = false
            advanceTimeBy(HOUR_MS)
            assertNull(read.getCompleted())
            assertEquals(0, reads)
        }

    @Test // M2-371
    fun `an answer that came after a sign-out is none, be it of the first read or a later one`() =
        runTest {
            val answer = Tasks.forResult("server")
            assertNull(again { answer.also { follows = false } })
            assertEquals(1, reads)
            assertNull(readAgain(answer, { follows }, ::answered, { true }) { error("read again") })
        }
}
