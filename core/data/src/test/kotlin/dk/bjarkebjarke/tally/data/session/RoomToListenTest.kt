package dk.bjarkebjarke.tally.data.session

import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.ListenerRegistration
import dk.bjarkebjarke.tally.data.list.Followed
import dk.bjarkebjarke.tally.data.list.UnsentSince
import dk.bjarkebjarke.tally.data.list.followed
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
        val what =
            Followed<String>({ error("no snapshot") }, { error("no read") }) { _, _ ->
                ListenerRegistration { removed++ }
            }
        val screen = scope.backgroundScope.launch { session.followed("list", what, UnsentSince("1")).collect {} }
        scope.runCurrent()
        screen.cancel()
        scope.runCurrent()
        space = 0
        scope.advanceTimeBy(100 * ROOM_MS)
        removed shouldBe 0
        space = FreeSpace.LEAST
        scope.advanceTimeBy(ROOM_MS + 1)
        removed shouldBe 1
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
