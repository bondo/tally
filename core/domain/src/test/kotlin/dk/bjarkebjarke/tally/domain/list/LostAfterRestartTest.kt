package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.FakeServerCopy
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import java.time.Instant

// trace: M2-213.1 SYNC-02.5
// trace: M2-213.2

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
    val network = FakeConnectivity()
    var told = 0
    private var runs = 0
    lateinit var record: QueuedRecord
    lateinit var lost: LostAfterRestart

    fun start() {
        record = QueuedRecord(store, scope.backgroundScope, "run${runs++}")
        lost = LostAfterRestart(record, server, network)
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
        ) = test(name) { runTest { block(Phone(this).apply { start() }) } }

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
                phone.record.queued("l", "j", Wanted()) // another item of the list, which landed
                phone.queued(change, was = BEFORE)
                phone.start()
                phone.server.lists["l"] = mapOf(null to LIST, "j" to LIST) + listOfNotNull(held?.let { "i" to it })
                phone.check() shouldBe if (lost) 1 else 0
                phone.store.changes.size shouldBe if (lost) 1 else 0 // kept until the message was shown
                phone.lost.told()
                runCurrent()
                phone.store.changes shouldBe emptyList()
                phone.server.reads to testScheduler.currentTime shouldBe (1 to 0L)
            }
        }

        phoneTest("on unreadable lists a tick, a delete and a new list are lost, in one message") { phone ->
            phone.record.queued("b", "i", Wanted.by(delete))
            phone.record.queued("new", null, Wanted())
            phone.record.queued("c", "i", Wanted())
            phone.queued(tick)
            phone.start()
            phone.server.unanswered += setOf(1, 3, 6, 7, 8, 9) // "b" answers at the second try, "c" never
            phone.check() shouldBe 1
            phone.server.reads shouldBe 9
            phone.store.changes.size shouldBe 4
            phone.lost.told()
            runCurrent()
            phone.store.changes.map { it.listId } shouldBe listOf("c")
        }

        phoneTest("a new list and a rename that landed are not told of; a rename not written is") { phone ->
            phone.record.queued("new", null, Wanted())
            phone.record.queued("l", null, Wanted(was = Instant.MIN)) // landed since: the next one's time counts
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

        phoneTest("a change answered while the process lived, or of a list deleted since, is forgotten") { phone ->
            phone.record.queued("b", "j", Wanted())
            phone.record.answered(phone.record.queued("b", "i", Wanted.by(tick)))
            phone.queued(edit)
            phone.record.dropped("l")
            phone.record.queued("b", "lost", Wanted())
            phone.record.refused("b", "lost")() // M2-213.2: an add denied, and told of
            runCurrent()
            phone.store.changes.map { it.itemId } shouldBe listOf("j")
        }

        // trace: M2-243
        phoneTest("a change sent again stays noted once what followed its first denial is done") { phone ->
            val first = phone.queued(tick)
            val again = phone.queued(tick)
            phone.record.answered(first)
            runCurrent()
            phone.store.changes.map { it.id } shouldBe listOf(again)
            phone.record.answered(again)
            runCurrent()
            phone.store.changes shouldBe emptyList()
        }

        phoneTest("this process's own changes are left to the denials") { phone ->
            phone.queued(tick)
            phone.check() shouldBe 0
            phone.store.changes.size shouldBe 1
        }

        phoneTest("offline nothing is told and the changes stay for the next start") { phone ->
            phone.queued(tick)
            phone.start()
            phone.server.sent = false
            phone.check() shouldBe 0
            phone.server.sent = true
            phone.start()
            phone.check() shouldBe 1
        }

        listOf(4 to 1, 5 to 0).forEach { (failing, told) ->
            phoneTest("a read not answered $failing times: told $told times, kept for the next start") { phone ->
                phone.queued(tick)
                phone.start()
                phone.server.unanswered += 1..failing
                phone.check() shouldBe told
                phone.server.reads to testScheduler.currentTime shouldBe (5 to 40_000L) // 10 s between the tries
                phone.store.changes.size shouldBe 1
            }
        }

        // trace: M2-213.4.1 SYNC-02.7
        listOf(true, false).forEach { shown ->
            phoneTest("a refused tick is told of at the next start: ${!shown}, its message shown: $shown") { phone ->
                val forget = phone.record.refused(setOf(phone.queued(tick)))
                phone.queued(edit, was = BEFORE) // made after it: without its have, or it reads as lost too
                phone.store.changes.map { it.wanted } shouldBe listOf(Wanted(have = true), Wanted(was = BEFORE))
                if (shown) forget()
                phone.start()
                phone.server.lists["l"] = mapOf(null to LIST, "i" to Held(false, NOW)) // the edit landed
                phone.check() shouldBe if (shown) 0 else 1
                phone.store.changes.map { it.wanted } shouldBe if (shown) emptyList() else listOf(Wanted(have = true))
            }
        }

        // trace: M2-213.4.1 SYNC-02.7
        phoneTest("a refused rename or edit is told of whatever was written or is changed since") { phone ->
            val rename = phone.record.queued("l", null, Wanted(was = BEFORE))
            val forget = phone.record.refused(setOf(rename, phone.queued(edit)))
            phone.start()
            phone.queued(tick) // beside the edit, though another process noted that
            phone.server.lists["l"] = mapOf(null to LIST, "i" to Held(true, NOW)) // as if both had landed
            phone.check() to phone.server.reads shouldBe (1 to 0) // the server is not asked again
            phone.lost.told()
            forget() // the first process's, too late: nothing more goes
            runCurrent()
            phone.store.changes.map { it.wanted } shouldBe listOf(Wanted(have = true))
        }

        // trace: M2-364 SYNC-02.7
        listOf(true, false).forEach { edited ->
            phoneTest("an Undo takes the place of its removal alone, after a refused edit: $edited") { phone ->
                val refused = if (edited) listOf(Wanted(was = BEFORE) to true) else emptyList()
                val shown = if (edited) phone.record.refused(setOf(phone.queued(edit, was = BEFORE))) else null
                val removal = phone.queued(delete)
                phone.store.changes.map { it.wanted to it.refused } shouldBe refused + (Wanted(there = false) to false)
                phone.queued(create)
                phone.record.settled(removal) // its check is answered after the Undo
                runCurrent()
                phone.store.changes.map { it.wanted to it.refused } shouldBe refused + (Wanted() to false)
                phone.start()
                phone.server.lists["l"] = mapOf(null to LIST, "i" to Held(true, NOW)) // it was not removed
                phone.check() shouldBe if (edited) 1 else 0
                phone.store.changes.map { it.wanted to it.refused } shouldBe refused
                shown?.invoke()
                runCurrent()
                phone.store.changes shouldBe emptyList()
            }
        }

        // trace: M2-213.4.1
        phoneTest("only the refused change is marked, and forgotten once its message was shown") { phone ->
            val other = phone.record.queued("l", "j", Wanted())
            val forget = phone.record.refused(setOf(phone.queued(tick)))
            runCurrent()
            phone.store.changes.map { it.refused } shouldBe listOf(false, true)
            forget()
            runCurrent()
            phone.store.changes.map { it.id } shouldBe listOf(other)
        }

        // trace: M2-213.4
        phoneTest("a change not told of is forgotten, but not one that a lost add's message takes along") { phone ->
            val first = phone.queued(tick)
            val forget = phone.record.refused("l", "i")
            phone.record.settled(first)
            phone.record.settled(phone.queued(tick)) // sent again
            runCurrent()
            phone.store.changes.map { it.id } shouldBe listOf(first)
            forget()
            runCurrent()
            phone.store.changes shouldBe emptyList()
        }

        // trace: M2-213.4.1 SYNC-02.7
        phoneTest("a loss found but not shown is told of again without a network") { phone ->
            phone.queued(tick)
            phone.start()
            phone.check() shouldBe 1
            phone.network.online = false
            backgroundScope.launch { phone.lost.run() }
            runCurrent()
            phone.told shouldBe 2
        }

        // trace: M2-128.4.2.2.6 SYNC-02.7
        phoneTest("an untick not sent takes back the item's tick, for a later rename too, and no other") { phone ->
            val untick = Wanted(have = false)
            val refused = phone.record.refused(setOf(phone.queued(tick)))
            phone.queued(edit, was = BEFORE)
            phone.record.unsent("l", "i", untick) // the rename wants no have, and the tick has its own message
            runCurrent()
            phone.store.changes.map { it.wanted } shouldBe listOf(Wanted(have = true), Wanted(was = BEFORE))
            refused()
            listOf("l" to "j", "b" to "i").forEach { (list, item) -> phone.record.queued(list, item, Wanted.by(tick)) }
            val ticked = phone.queued(tick)
            phone.record.unsent("l", "i", untick)
            runCurrent()
            val others = List(2) { Wanted(have = true) }
            phone.store.changes.map { it.wanted } shouldBe others + Wanted(have = false, was = BEFORE)
            phone.store.changes
                .last()
                .id shouldBe ticked
            phone.queued(edit)
            phone.store.changes.map { it.wanted } shouldBe others + Wanted(have = false, was = BEFORE)
        }

        // trace: M2-128.4.2.2.6 SYNC-02.7
        phoneTest("the tick whose place a refused rename took has an entry of its own beside it") { phone ->
            phone.record.queued("l", "j", Wanted.by(tick))
            phone.queued(tick)
            val rename = phone.queued(edit, was = BEFORE)
            val kept = phone.record.haveApart(rename)
            val shown = phone.record.refused(setOf(rename))
            runCurrent()
            phone.store.changes
                .map { it.wanted to it.refused }
                .drop(1) shouldBe
                listOf(Wanted(have = true, was = BEFORE) to true, Wanted(have = true) to false)
            shown()
            runCurrent()
            phone.store.changes
                .map { it.id }
                .drop(1) shouldBe listOf(kept)
            phone.record.settled(kept)
            val alone = phone.queued(edit, was = BEFORE)
            phone.record.haveApart(alone) // it took no tick's place
            phone.record.haveApart(rename) // is on the record no more, as when a later change took its place
            runCurrent()
            phone.store.changes
                .map { it.id }
                .drop(1) shouldBe listOf(alone)
        }

        // trace: M2-213.4.1
        phoneTest("a message of a lost add or list forgets what was queued before, and nothing since") { phone ->
            phone.queued(create)
            phone.record.queued("l", "j", Wanted())
            val item = phone.record.refused("l", "i")
            val again = phone.queued(create) // its Undo, or a Redo
            val other = phone.record.queued("b", "i", Wanted())
            item()
            runCurrent()
            phone.store.changes
                .drop(1)
                .map { it.id } shouldBe listOf(again, other)
            val list = phone.record.refused("l", null)
            val late = phone.record.queued("l", null, Wanted())
            list()
            runCurrent()
            phone.store.changes.map { it.id } shouldBe listOf(other, late)
        }

        // trace: M2-213.4.1 SYNC-02.7
        phoneTest("a check begun offline waits for the network, also when it goes between two tries") { phone ->
            phone.queued(tick)
            phone.start()
            phone.network.online = false
            phone.server.unanswered += 1
            phone.server.onRead = { if (phone.server.reads == 1) phone.network.online = false }
            backgroundScope.launch { phone.lost.run() }
            repeat(2) { reads ->
                advanceTimeBy(600_000)
                phone.server.reads to phone.told shouldBe (reads to 0)
                phone.network.online = true
                runCurrent()
            }
            phone.server.reads to phone.told shouldBe (2 to 1)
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

        phoneTest("an item the user changes again while the check runs is left to that change's own answer") { phone ->
            phone.record.queued("b", "i", Wanted())
            phone.queued(tick)
            phone.start()
            phone.server.unanswered += setOf(1, 3, 4, 5, 6) // "b": the change comes 10 s after "l" was found lost
            phone.server.onRead = { if (phone.server.reads == 3) phone.queued(tick.copy(have = false)) }
            phone.check() shouldBe 0
            phone.store.changes.map { it.wanted } shouldBe listOf(Wanted(), Wanted(have = false))
        }

        phoneTest("a clear forgets every change, also one noted just before it, and tells when it could not") { phone ->
            phone.record.queued("l", "i", Wanted.by(tick))
            phone.record.clear() shouldBe true
            runCurrent()
            phone.store.changes shouldBe emptyList()
            phone.store.writeFails = true
            phone.record.clear() shouldBe false
        }

        // trace: M2-213
        // R4-01 of #1496: a sign-out's clear cannot be cancelled, so one that waits for what no longer runs never ends.
        listOf("no end", "an end after it", "an end before it").forEach { end ->
            test("a check and a clear wait for a change being written and work, with $end of the record's scope") {
                runTest {
                    val store = FakeQueuedChangeStore()
                    store.changes = listOf(QueuedChange("earlier/1", "l", "i", Wanted()))
                    val slow =
                        object : QueuedChangeStore by store {
                            var writing = 5L // the first write is the slow one

                            override suspend fun update(change: (List<QueuedChange>) -> List<QueuedChange>): Boolean {
                                delay(writing.also { writing = 1 })
                                return store.update(change)
                            }
                        }
                    val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
                    val record = QueuedRecord(slow, scope)
                    record.queued("l", "i", Wanted()) // in place of the earlier one
                    runCurrent() // it is being written, and what follows waits for it
                    if (end == "an end before it") scope.cancel()
                    val left = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(9) { record.left() } }
                    val cleared = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(9) { record.clear() } }
                    if (end == "an end after it") scope.cancel()
                    left.await().map { it.id } shouldBe if (end == "no end") emptyList() else listOf("earlier/1")
                    cleared.await() shouldBe true
                    delay(5) // a change that did not go first would be written by now
                    store.changes shouldBe emptyList()
                }
            }
        }

        test("property: over any restarts, what lands is silent, and what the server refused is told of") {
            val changes = Arb.element(tick, tick.copy(have = false), edit, delete)
            checkAll(Arb.list(changes, 1..6), Arb.boolean(), Arb.boolean()) { wishes, restarts, had ->
                runTest {
                    val phone = Phone(this).apply { start() }
                    val before = Held(had, BEFORE)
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
                    // as it was again: nothing is lost, but for an edit made on the server's own copy
                    phone.check() shouldBe if (held?.have == had && wishes.first() != edit) 0 else 1
                }
            }
        }
    })

/** The item once this change of [held] landed. */
private fun ItemChange.on(held: Held?): Held? =
    when (this) {
        is ItemChange.SetHave -> Held(have, NOW)
        is ItemChange.Edit -> held?.copy(updatedAt = NOW)
        else -> null
    }
