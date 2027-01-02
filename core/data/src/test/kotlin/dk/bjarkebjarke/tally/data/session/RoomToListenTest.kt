package dk.bjarkebjarke.tally.data.session

import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.ListenerRegistration
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.jupiter.api.Test

// trace: M2-372.3
// trace: M2-372.3.1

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
    }

    @Test
    fun theCopyIsReadOnceOnAFullPhoneAndTheListenerStartsOnceThereIsRoom() {
        space = 0
        shown() shouldBe listOf("copy")
        space = FreeSpace.LEAST
        scope.advanceTimeBy(ROOM_MS + 1)
        told shouldBe listOf("copy", "live", "live")
    }

    @Test
    fun theCopyIsNotReadWhenThereIsRoom() {
        shown() shouldBe listOf("live", "live")
    }

    @Test
    fun aListenerLeftUnansweredStaysOnAFullPhoneAfterItsMinuteToo() {
        val listener =
            session.unanswered.register<String>("list", { true }, { _, _ -> }) { ListenerRegistration { removed++ } }
        listener.remove()
        space = 0
        scope.advanceTimeBy(100 * ROOM_MS)
        removed shouldBe 0
        space = FreeSpace.LEAST
        scope.advanceTimeBy(ROOM_MS + 1)
        removed shouldBe 1
    }

    @Test
    fun aFailedReadOfTheCopyIsNotWaitedWith() {
        space = 0
        following(flow { throw FirebaseFirestoreException("unknown", Code.UNAVAILABLE) })
        scope.runCurrent()
        told shouldBe listOf("live")
    }

    @Test
    fun aCopyThatSaysNothingIsWaitedWithUntilThereIsRoom() {
        space = FreeSpace.LEAST - 1
        following(flow { awaitCancellation() })
        scope.advanceTimeBy(100 * ROOM_MS)
        told shouldBe emptyList()
        space = FreeSpace.LEAST
        scope.advanceTimeBy(ROOM_MS + 1)
        told shouldBe listOf("live")
    }

    private fun following(copy: Flow<String>) {
        val followed = session.followedWithRoom(copy, flowOf("live"))
        scope.backgroundScope.launch { followed.collect { told += it } }
    }

    private val told = mutableListOf<String>()

    private fun shown(): List<String> {
        val snapshots = { register: (EventListener<String>) -> ListenerRegistration? ->
            flow { repeat(2) { emit(if (register { _, _ -> } == null) "copy" else "live") } }
        }
        val shown = session.listening({ null }, snapshots) { ListenerRegistration {} }
        scope.backgroundScope.launch { shown.collect { told += it } }
        scope.advanceTimeBy(100 * ROOM_MS)
        return told.toList()
    }
}
