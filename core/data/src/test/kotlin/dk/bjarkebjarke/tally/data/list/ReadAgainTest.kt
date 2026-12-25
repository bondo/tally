package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.io.IOException

// trace: M2-322 SYNC-02.6

/**
 * The read-back of a refused change, made again when the connection dropped during it. Firestore's own exceptions need
 * Android, so a [SecurityException] stands for a denial here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadAgainTest {
    private val offline = failed(IOException())
    private var follows = true
    private var reachable = true
    private var reads = 0

    private fun failed(why: Exception): Task<String> = Tasks.forException(why)

    private fun answered(read: Task<String>) = read.isSuccessful || read.exception is SecurityException

    private suspend fun again(
        reached: suspend () -> Boolean = { reachable },
        read: (Int) -> Task<String>,
    ) = readAgain(offline, { follows }, ::answered, reached) { read(++reads) }

    @Test
    fun `the first answer ends it, a denial too, each read after a pause`() =
        runTest {
            for (answer in listOf(Tasks.forResult("server"), failed(SecurityException()))) {
                reads = 0
                val start = currentTime
                assertSame(answer, again { if (it < 3) offline else answer })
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
    fun `nothing is read while the server is out of reach, for however long`() =
        runTest {
            val back = CompletableDeferred<Boolean>()
            val read = async { again({ back.await() }) { Tasks.forResult("server") } }
            advanceTimeBy(HOUR_MS)
            assertEquals(0, reads)
            back.complete(true)
            assertEquals("server", read.await()?.result)
        }

    @Test
    fun `a read under way is waited for`() =
        runTest {
            val answer = TaskCompletionSource<String>()
            val read = async { again { answer.task } }
            advanceTimeBy(HOUR_MS)
            assertEquals(1, reads)
            assertFalse(read.isCompleted)
            answer.setResult("server")
            assertEquals("server", read.await()?.result)
        }

    @Test
    fun `a cancelled read is no answer`() =
        runTest {
            assertEquals("server", again { if (it == 1) Tasks.forCanceled() else Tasks.forResult("server") }?.result)
            assertEquals(2, reads)
        }

    @Test
    fun `nothing is read once another user signed in or the instance was terminated`() =
        runTest {
            reachable = false
            assertNull(again { Tasks.forResult("server") })
            reachable = true
            assertNull(signedOutWhileWaiting())
            follows = false
            assertNull(again { Tasks.forResult("server") })
            assertEquals(0, reads)
        }

    private suspend fun TestScope.signedOutWhileWaiting(): Task<String>? {
        val back = CompletableDeferred<Boolean>()
        val read = async { again({ back.await() }) { Tasks.forResult("server") } }
        advanceTimeBy(HOUR_MS)
        runCurrent()
        follows = false
        back.complete(true)
        return read.await().also { follows = true }
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
    }
}
