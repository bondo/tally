package dk.bjarkebjarke.tally.data.session

import com.google.firebase.firestore.ListenerRegistration
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.jupiter.api.Test

// trace: M2-372.3 SYNC-01.5

/** M2-372.3: with too little space left on the phone no listener is started or stopped until there is room. */
@OptIn(ExperimentalCoroutinesApi::class)
class RoomToListenTest {
    private val scope = TestScope()
    private var space = FreeSpace.LEAST
    private val session = FirestoreSession(scope, freeSpace = { space }) { error("not used") }
    private var removed = 0
    private val left = ListenerRegistration { removed++ }.leftWithRoom(session)

    @Test
    fun aListenerLeftWithRoomIsRemovedAtOnce() {
        left.remove()
        removed shouldBe 1
    }

    @Test
    fun aListenerLeftOnAFullPhoneIsRemovedOnceThereIsRoom() {
        space = FreeSpace.LEAST - 1
        left.remove()
        scope.advanceTimeBy(100 * ROOM_MS)
        removed shouldBe 0
        space = FreeSpace.LEAST
        scope.advanceTimeBy(ROOM_MS + 1)
        removed shouldBe 1
        scope.advanceTimeBy(100 * ROOM_MS)
        removed shouldBe 1
    }

    @Test
    fun theCopyIsShownOnAFullPhoneAndTheListenerStartsOnceThereIsRoom() {
        space = 0
        shown() shouldBe listOf("copy")
        space = FreeSpace.LEAST
        scope.advanceTimeBy(ROOM_MS + 1)
        told shouldBe listOf("copy", "live")
    }

    @Test
    fun theCopyIsNotReadWhenThereIsRoom() {
        shown() shouldBe listOf("live")
    }

    private val told = mutableListOf<String>()

    private fun shown(): List<String> {
        val (once, listener) =
            listOf("copy", "live").map {
                flow {
                    emit(it)
                    awaitCancellation()
                }
            }
        scope.backgroundScope.launch { session.listening(once, listener).collect { told += it } }
        scope.runCurrent()
        scope.advanceTimeBy(100 * ROOM_MS)
        return told.toList()
    }
}
