package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-214

/** M2-214: how [snapshots] ends, with a registration of the test's own: no emulator is asked. */
@RunWith(AndroidJUnit4::class)
class SnapshotsEndTest {
    private val events = mutableListOf<String>()

    /** What following [register] shows, and the [FirebaseFirestoreException] it ends with. */
    private fun end(register: (EventListener<String>) -> ListenerRegistration?): FirebaseFirestoreException {
        val ends = mutableListOf<Throwable>()
        runBlocking {
            snapshots(seen = { events += "seen $it" }, gone = { events += "gone" }, register = register)
                .catch { ends += it }
                .toList()
                .forEach { events += it }
        }
        return ends.single() as FirebaseFirestoreException
    }

    @Test(timeout = 10_000)
    fun theListenersErrorEndsItAfterTheLastSnapshotWithTheListenerRemovedOnce() {
        val denied = FirebaseFirestoreException("denied", Code.PERMISSION_DENIED)
        val end =
            end {
                it.onEvent("a", null)
                it.onEvent(null, denied)
                it.onEvent(null, denied)
                ListenerRegistration { events += "removed" }
            }
        assertEquals(Code.PERMISSION_DENIED, end.code)
        assertFalse(notListening(end))
        assertEquals(listOf("seen a", "removed", "gone", "a"), events)
    }

    @Test(timeout = 10_000)
    fun aTerminatedInstanceOrNobodySignedInEndsItAsNotListening() {
        for (register in listOf<() -> ListenerRegistration?>({ error("terminated") }, { null })) {
            events.clear()
            val end = end { register() }
            assertEquals(Code.ABORTED, end.code)
            assertTrue(notListening(end))
            assertEquals(listOf("gone"), events)
        }
    }
}
