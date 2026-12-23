package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.FakeServerCopy
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant

// trace: M2-213.1 SYNC-02.3 SYNC-02.5 SYNC-02.6

private val BEFORE = Instant.EPOCH
private val NOW = BEFORE.plusSeconds(1)
private val LIST = Held(false, NOW)

/** One phone over its processes: [store] stays, [start] begins the next process, with a record of its own. */
@OptIn(ExperimentalCoroutinesApi::class)
private class Phone(
    private val scope: TestScope,
) {
    val store = FakeQueuedChangeStore()
    val server = FakeServerCopy()
    var told = 0
    private var runs = 0
    lateinit var record: QueuedRecord
    lateinit var lost: LostAfterRestart

    init {
        start()
    }

    fun start() {
        record = QueuedRecord(store, scope.backgroundScope, "run${runs++}")
        lost = LostAfterRestart(record, server)
        lost.found.onEach { told++ }.launchIn(scope.backgroundScope)
    }

    fun queued(
        change: ItemChange,
        was: Instant? = null,
    ) = record.queued("l", change.itemId, Wanted.by(change, was)).also { scope.runCurrent() }

    /** The home's check, once: how often the message was told until now. */
    suspend fun check(): Int {
        lost.run()
        scope.runCurrent()
        return told
    }
}

/** M2-213 (D-03): a change still unanswered when the process ended is compared with the server at the next start. */
@OptIn(ExperimentalCoroutinesApi::class)
class LostAfterRestartTest :
    FunSpec({
        val create = ItemChange.Create("i", have = true)
        val tick = ItemChange.SetHave("i", have = true)
        val edit = ItemChange.Edit("i")
        val delete = ItemChange.Delete("i")

        fun phoneTest(
            name: String,
            block: suspend TestScope.(Phone) -> Unit,
        ) = test(name) { runTest { block(Phone(this)) } }

        // The decision table: a change, what the server holds of its item once the queue was sent, whether it is lost.
        listOf(
            Triple(create, Held(true, NOW), false),
            Triple(create, Held(false, NOW), false), // unticked by another member since
            Triple(create, null, true), // a full list, or an Undo whose adder has left
            Triple(tick, Held(true, NOW), false),
            Triple(tick, Held(true, BEFORE), false), // ticked by another member before: nothing is lost
            Triple(tick, Held(false, NOW), true),
            Triple(tick, null, true), // removed by another member
            Triple(edit, Held(false, NOW), false),
            Triple(edit, Held(false, BEFORE), true), // not written since the edit
            Triple(edit, null, true),
            Triple(delete, null, false),
            Triple(delete, Held(true, NOW), true), // another member ticked it meanwhile
        ).forEach { (change, held, lost) ->
            phoneTest("$change with $held on the server is ${if (lost) "told of once" else "not told of"}") { phone ->
                phone.queued(change, was = BEFORE)
                phone.start()
                phone.server.lists["l"] = mapOf(null to LIST) + if (held == null) emptyMap() else mapOf("i" to held)
                phone.check() shouldBe if (lost) 1 else 0
                phone.store.changes.size shouldBe if (lost) 1 else 0 // kept until the message was shown
                phone.lost.told()
                runCurrent()
                phone.store.changes shouldBe emptyList()
                phone.server.reads shouldBe 1
            }
        }

        phoneTest(
            "on lists that can no longer be read a tick, a delete and a new list are lost, in one message",
        ) { phone ->
            phone.queued(tick)
            phone.record.queued("b", "i", Wanted.by(delete))
            phone.record.queued("new", null, Wanted())
            runCurrent()
            phone.start()
            phone.check() shouldBe 1
            phone.store.changes.size shouldBe 3
        }

        phoneTest("a new list and a rename that landed are not told of; a rename not written is") { phone ->
            phone.record.queued("new", null, Wanted())
            phone.record.queued("l", null, Wanted(was = BEFORE))
            runCurrent()
            val left = phone.store.changes
            phone.server.lists += mapOf("new" to mapOf(null to LIST), "l" to mapOf(null to LIST))
            phone.start()
            phone.check() shouldBe 0
            phone.store.changes = left
            phone.server.lists["l"] = mapOf(null to Held(false, BEFORE))
            phone.check() shouldBe 1
        }

        phoneTest(
            "a change answered while the process lived, or of a list the user deleted since, is not looked at",
        ) { phone ->
            phone.record.answered(phone.queued(tick))
            phone.queued(edit)
            phone.record.deleted("l")
            runCurrent()
            phone.start()
            phone.check() shouldBe 0
            phone.server.reads shouldBe 0
        }

        phoneTest("this process's own changes are left to the denials") { phone ->
            phone.queued(tick)
            phone.check() shouldBe 0
            phone.store.changes.size shouldBe 1
        }

        phoneTest("offline nothing is told and the changes stay for the next start") { phone ->
            phone.queued(tick)
            phone.start()
            phone.server.offline = true
            phone.check() shouldBe 0
            phone.server.offline = false
            phone.start()
            phone.check() shouldBe 1
        }

        test("a read the server did not answer is tried again, a few times, then stays for the next start") {
            listOf(2 to 1, Int.MAX_VALUE to 0).forEach { (failing, told) ->
                runTest {
                    val phone = Phone(this)
                    phone.queued(tick)
                    phone.start()
                    phone.server.onRead = { phone.server.offline = phone.server.reads <= failing }
                    phone.check() shouldBe told
                    phone.store.changes.size shouldBe 1
                }
            }
        }

        phoneTest("a message not shown before the process ended is told of again at the next start") { phone ->
            phone.queued(tick)
            repeat(2) {
                phone.start()
                phone.check() shouldBe it + 1
            }
            phone.lost.told()
            phone.start()
            phone.check() shouldBe 2
        }

        phoneTest("an item the user changes again while the check reads is left to that change's own answer") { phone ->
            phone.queued(tick)
            phone.start()
            phone.server.onRead = { phone.queued(ItemChange.SetHave("i", have = false)) }
            phone.check() shouldBe 0
            phone.store.changes.map { it.wanted } shouldBe listOf(Wanted(have = false))
        }

        phoneTest("a clear forgets every change, also one noted just before it, and tells when it could not") { phone ->
            phone.record.queued("l", "i", Wanted.by(tick))
            phone.record.clear() shouldBe true
            phone.store.changes shouldBe emptyList()
            phone.store.writeFails = true
            phone.record.clear() shouldBe false
        }

        test("property: over any restarts, what lands is silent, and what the server refused is told of") {
            val changes = Arb.element(tick, tick.copy(have = false), edit, delete)
            checkAll(Arb.list(changes, 1..6), Arb.boolean()) { wishes, restarts ->
                runTest {
                    val phone = Phone(this)
                    val before = Held(false, BEFORE)
                    var held: Held? = before
                    wishes.asSequence().takeWhile { held != null }.forEach { change ->
                        phone.queued(change, held?.updatedAt?.takeIf { it == BEFORE }) // else not the server's time
                        held = change.on(held)
                        if (restarts) phone.start()
                    }
                    val left = phone.store.changes
                    phone.start()
                    phone.server.lists["l"] = mapOf(null to LIST) + (held?.let { mapOf("i" to it) }.orEmpty())
                    phone.check() shouldBe 0
                    phone.store.changes = left
                    phone.server.lists["l"] = mapOf(null to LIST, "i" to before)
                    // unticked again: nothing is lost, but for an edit made on the server's own copy
                    phone.check() shouldBe if (held?.have == false && wishes.first() != edit) 0 else 1
                }
            }
        }
    })

/** The item once this change of [held] landed. */
private fun ItemChange.on(held: Held?): Held? =
    when (this) {
        is ItemChange.Create -> Held(have, NOW)
        is ItemChange.SetHave -> Held(have, NOW)
        is ItemChange.Edit -> held?.copy(updatedAt = NOW)
        is ItemChange.Delete -> null
    }
