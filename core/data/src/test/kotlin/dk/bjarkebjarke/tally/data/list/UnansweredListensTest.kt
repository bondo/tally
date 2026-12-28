package dk.bjarkebjarke.tally.data.list

import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.ListenerRegistration
import dk.bjarkebjarke.tally.data.session.ROOM_MS
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.jupiter.api.Test

// trace: M2-176.1

/** M2-176.1 (#1264): a listener removed before the server's answer stays with the client until it, or the limit. */
@OptIn(ExperimentalCoroutinesApi::class)
class UnansweredListensTest {
    private val scope = TestScope()
    private var room = true
    private val listens = UnansweredListens(scope, LIMIT_MS) { room }
    private val told = mutableListOf<String?>()
    private var removed = 0
    private lateinit var client: EventListener<String>

    private fun register(query: String = "list") =
        listens.register(query, { it == "cached" }, { value, _ -> told += value }) {
            client = it
            ListenerRegistration { removed++ }
        }

    @Test
    fun aListenerTheServerAnsweredIsRemovedAtOnce() {
        val registration = register()
        listens.on("list") shouldBe true
        client.onEvent("cached", null)
        listens.on("list") shouldBe true
        client.onEvent("served", null)
        listens.on("list") shouldBe false
        registration.remove()
        removed shouldBe 1
        told shouldBe listOf("cached", "served")
    }

    @Test
    fun aListenerRemovedBeforeItsAnswerWaitsForItAndTellsNothing() {
        for (answer in listOf("served", null)) { // null: denied
            removed = 0
            register().remove()
            client.onEvent("cached", null)
            removed shouldBe 0
            listens.on("list") shouldBe true
            listens.on("another") shouldBe false
            client.onEvent(answer, null)
            scope.advanceTimeBy(2 * LIMIT_MS) // the limit does not remove it again
            removed shouldBe 1
            listens.on("list") shouldBe false
        }
        told.shouldBeEmpty()
    }

    @Test
    fun aListenerWhoseConnectionWasLostAfterItsAnswerWaitsAgain() {
        val registration = register()
        client.onEvent("served", null)
        client.onEvent("cached", null)
        listens.on("list") shouldBe true
        registration.remove()
        removed shouldBe 0
        client.onEvent("served", null)
        removed shouldBe 1
    }

    @Test
    fun aDenialMakesTheListsOtherListenerWaitForItsOwn() {
        val another = register("2.items").also { client.onEvent("served", null) }
        val items = register("1.items").also { client.onEvent("served", null) }
        val itemsClient = client
        register("1.list")
        client.onEvent(null, null)
        listOf("1.items", "2.items", "1.list").map(listens::on) shouldBe listOf(true, false, false)
        another.remove()
        removed shouldBe 1
        items.remove()
        itemsClient.onEvent("served", null) // this phone's own write, not an answer to the list
        removed shouldBe 1
        itemsClient.onEvent(null, null)
        removed shouldBe 2
        listens.on("1.items") shouldBe false
    }

    // trace: M2-225
    @Test
    fun aListLostWithItsHouseholdMakesBothItsListenersWaitForTheirDenials() {
        val clients =
            listOf(listKey("1"), itemsKey("1"), listKey("2")).map { query ->
                val registration = register(query)
                client.onEvent("served", null)
                registration to client
            }
        listens.suspect("1")
        clients.forEach { (registration, _) -> registration.remove() }
        removed shouldBe 1 // the other list's
        listOf(listKey("1"), itemsKey("1"), listKey("2")).map(listens::on) shouldBe listOf(true, true, false)
        clients.take(2).forEach { (_, client) -> client.onEvent(null, null) }
        removed shouldBe 3
        listens.on(listKey("1")) shouldBe false
    }

    @Test
    fun aListenerThatIsNeverAnsweredGoesOnceAtTheLimit() {
        val registration = register()
        repeat(2) { registration.remove() }
        scope.advanceTimeBy(LIMIT_MS)
        removed shouldBe 0
        scope.runCurrent()
        removed shouldBe 1
        listens.on("list") shouldBe false
    }

    // trace: M2-372.3 SYNC-01.5
    @Test
    fun aListenerLeftOnAFullPhoneStaysTillThereIsRoom() {
        val answered = register()
        client.onEvent("served", null)
        val waiting = register("another")
        room = false
        answered.remove()
        waiting.remove()
        client.onEvent("served", null) // its answer is no reason to remove it either
        scope.advanceTimeBy(10 * LIMIT_MS)
        removed shouldBe 0
        room = true
        scope.advanceTimeBy(LIMIT_MS + 1)
        removed shouldBe 2
        told shouldBe listOf("served")
    }

    // trace: M2-372.3 SYNC-01.5
    @Test
    fun aListenerStillUnansweredWhenThereIsRoomAgainWaitsForItsAnswer() {
        room = false
        register().remove()
        scope.advanceTimeBy(10 * LIMIT_MS)
        room = true
        scope.advanceTimeBy(ROOM_MS + 1)
        removed shouldBe 0
        client.onEvent("served", null)
        removed shouldBe 1
    }

    // trace: M2-372.3 SYNC-01.5
    @Test
    fun onAFullPhoneOnlyAQueryTheClientStillHasIsListenedTo() {
        register().remove()
        listens.mustWait("another") shouldBe false
        room = false
        listens.mustWait("list") shouldBe false
        listens.mustWait("another") shouldBe true
        client.onEvent(null, null) // denied: the client drops it
        listens.mustWait("list") shouldBe true
    }

    @Test
    fun aTerminatedInstanceLeavesNothingWaiting() {
        shouldThrow<IllegalStateException> {
            listens.register<String>("list", { false }, { _, _ -> }) { error("terminated") }
        }
        listens.on("list") shouldBe false
    }

    private companion object {
        const val LIMIT_MS = 5_000L
    }
}
