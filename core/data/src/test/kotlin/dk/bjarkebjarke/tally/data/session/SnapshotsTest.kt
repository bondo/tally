package dk.bjarkebjarke.tally.data.session

import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.ListenerRegistration
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

// trace: M2-214

/** M2-214: what [snapshots] tells, and when. How it ends is in `SnapshotsEndTest` (a Firestore error needs Android). */
@OptIn(ExperimentalCoroutinesApi::class)
class SnapshotsTest {
    private val events = mutableListOf<String>()
    private lateinit var client: EventListener<String>
    private val followed =
        snapshots(seen = { events += "seen $it" }, gone = { events += "gone" }) {
            client = it
            ListenerRegistration { events += "removed" }
        }

    private fun TestScope.collect(flow: Flow<String>) =
        launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect { events += it } }

    @Test
    fun `each snapshot is seen and emitted, and a cancelled collector's listener is removed before gone`() =
        runTest {
            val job = collect(followed)
            client.onEvent("a", null)
            client.onEvent(null, null) // neither: nothing to say
            client.onEvent("b", null)
            job.cancel()
            runCurrent()
            events shouldBe listOf("seen a", "a", "seen b", "b", "removed", "gone")
        }

    @Test
    fun `a slow collector gets the latest snapshot only, but each one is seen`() =
        runTest {
            val job = launch { followed.collect { events += it } }
            runCurrent()
            listOf("a", "b", "c").forEach { client.onEvent(it, null) }
            runCurrent()
            events shouldBe listOf("seen a", "seen b", "seen c", "a", "c") // it was waiting for a
            job.cancel()
        }

    @Test
    fun `a snapshot after the end is neither seen nor emitted`() =
        runTest {
            val job = collect(followed)
            job.cancel()
            runCurrent()
            events.clear()
            client.onEvent("late", null)
            events.shouldBeEmpty()
        }

    @Test
    fun `any other failure of the registration is not hidden`() =
        runTest {
            val broken = snapshots<String> { throw IllegalArgumentException("a bug") }
            shouldThrow<IllegalArgumentException> { broken.toList() }
        }
}
