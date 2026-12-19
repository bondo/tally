package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.DeniedWrite.AccessLost
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Benign
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.ItemRemoved
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.ListFull
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Rejected
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Stale
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Superseded
import dk.bjarkebjarke.tally.domain.list.ItemChange.Create
import dk.bjarkebjarke.tally.domain.list.ItemChange.Delete
import dk.bjarkebjarke.tally.domain.list.ItemChange.Edit
import dk.bjarkebjarke.tally.domain.list.ItemChange.SetHave
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

// L8's cap, written out here and not taken from CountedWrites, so the server model is an oracle for it.
// trace: M2-06

private const val CAP = 2000
private const val HOT_ITEMS = 6
private val HOT = (0 until HOT_ITEMS).map { "s$it" }.toSet()
private const val ROUNDS = 2
private const val MAX_STEPS = 10_000
private const val RUNS = 400

internal fun Boolean?.exists() = if (this != null) 1 else 0

internal fun Boolean?.counted() = if (this == true) 1 else 0

/** The test oracle of an item's have after [change] on an item whose have was [before] (null: absent). */
internal fun afterChange(
    change: ItemChange,
    before: Boolean?,
): Boolean? =
    when (change) {
        is SetHave -> change.have
        is Edit -> before
        is Delete -> null
        is Create -> change.have
    }

/** The server: the item docs (id to have), the list's stored counters, and who may read the list. */
private class Server(
    initial: Map<String, Boolean>,
    replicas: Int,
    // False only for the negative case: rules without L2's haveCount check.
    val checksHave: Boolean = true,
) {
    val items = initial.toMutableMap()
    var itemCount = initial.size
    var haveCount = initial.values.count { it }
    val readers = (0 until replicas).toMutableSet()

    /**
     * M2.md L2 as the rules check it: an update of a missing item fails; the list's counters must change by exactly the
     * item's real change, so a list update that counts nothing and an item change without its count are both denied;
     * the count stays at most 2,000 (L8). A set() of an existing item is an update to the rules, so it adds no item.
     */
    fun commit(
        replica: Int,
        batch: ItemBatch,
    ): Boolean {
        val id = batch.change.itemId
        val before = items[id]
        val after = afterChange(batch.change, before)
        val itemDelta = after.exists() - before.exists()
        val haveDelta = after.counted() - before.counted()
        val allowed =
            replica in readers &&
                !(batch.write == ItemWrite.Update && before == null) &&
                batch.itemCountDelta == itemDelta &&
                (!checksHave || batch.haveCountDelta == haveDelta) &&
                itemCount + itemDelta <= CAP
        if (allowed) {
            if (after == null) items.remove(id) else items[id] = after
            // As FieldValue.increment: the batch's deltas, which the checks above keep honest.
            itemCount += batch.itemCountDelta
            haveCount += batch.haveCountDelta
        }
        return allowed
    }

    /** Whether this state explains a denial; only rules this model leaves out (L4, L5) deny a batch as Rejected. */
    fun explains(denial: Pair<DeniedWrite, ItemBatch>): Boolean {
        val (kind, batch) = denial
        val now = items[batch.change.itemId]
        val wanted = afterChange(batch.change, now)
        return when (kind) {
            Benign -> if (batch.write == ItemWrite.Create) now != null else batch.change !is Edit && now == wanted
            ItemRemoved -> now == null && batch.write == ItemWrite.Update
            ListFull -> now == null && batch.write == ItemWrite.Create && itemCount >= CAP
            Stale -> batch.write == ItemWrite.Delete && now == (batch.haveCountDelta == 0)
            Rejected -> false
            AccessLost, Superseded -> true
        }
    }

    fun view(batch: Pair<Int, ItemBatch>): ServerView =
        if (batch.first in
            readers
        ) {
            ServerView.Readable(itemCount, items[batch.second.change.itemId])
        } else {
            ServerView.Unreadable
        }
}

/** One phone: its offline view (the last server snapshot plus its own queued batches) and the queue itself. */
private class Replica(
    val id: Int,
) {
    val view = mutableMapOf<String, Boolean>()
    var itemCount = 0
    var haveCount = 0
    val queue = ArrayDeque<ItemBatch>()
    val deleted = mutableListOf<Pair<String, Boolean>>()
    val touched = mutableSetOf<String>()
    var adds = 0

    fun sync(server: Server) {
        view.clear()
        view.putAll(server.items)
        itemCount = server.itemCount
        haveCount = server.haveCount
    }

    /** Plans [change] on the view; a planned batch is queued and applied to the view at once (latency compensation). */
    fun change(change: ItemChange) {
        val before = view[change.itemId]
        val batch = CountedWrites.batch(change, before) ?: return
        val after = afterChange(change, before)
        if (after == null) view.remove(change.itemId) else view[change.itemId] = after
        if (change is Delete) deleted += change.itemId to before!!
        itemCount += batch.itemCountDelta
        haveCount += batch.haveCountDelta
        touched += change.itemId
        queue.addLast(batch)
    }

    fun randomChange(rnd: Random): ItemChange? {
        val target = view.keys.filter { it in HOT || it.startsWith("r") }.randomOrNull(rnd)
        // An add on a full list is not offered: the add item UI says the list is full (L8).
        return when (rnd.nextInt(6)) {
            0 -> target?.let { SetHave(it, true) }
            1 -> target?.let { SetHave(it, false) }
            2 -> target?.let { Edit(it) }
            3 -> target?.let { Delete(it) }
            4 -> deleted.randomOrNull(rnd)?.let { (item, have) -> Create(item, have) }
            else -> if (CountedWrites.isFull(itemCount)) null else Create("r$id-${adds++}", false)
        }
    }
}

/** One random run: a few phones, [ROUNDS] rounds of offline changes, each drained into the server in a random order. */
private class Simulation(
    seed: Long,
    checksHave: Boolean = true,
) {
    val rnd = Random(seed)
    val server: Server
    val replicas: List<Replica>
    val denials = mutableListOf<Pair<ItemChange, DeniedWrite>>()
    val kinds = mutableSetOf<DeniedWrite>()

    init {
        // A few items, or close to the cap so that concurrent adds and Undos meet it.
        val size = if (rnd.nextInt(3) == 0) rnd.nextInt(CAP - 4, CAP + 1) else rnd.nextInt(0, HOT_ITEMS + 1)
        server =
            Server((0 until size).associate { "s$it" to rnd.nextBoolean() }, replicas = rnd.nextInt(2, 5), checksHave)
        replicas = (0 until server.readers.size).map { Replica(it) }
    }

    fun run() =
        repeat(ROUNDS) { round ->
            val online = replicas.filter { it.id in server.readers }
            denials.clear()
            for (replica in online) {
                replica.sync(server)
                replica.touched.clear()
                // Offline: the phone changes the list on its own view, whose counts stay equal to its recount.
                repeat(rnd.nextInt(1, 9)) { replica.randomChange(rnd)?.let(replica::change) }
                withClue("replica ${replica.id}'s view") {
                    replica.itemCount shouldBe replica.view.size
                    replica.haveCount shouldBe replica.view.values.count { have -> have }
                }
            }
            drain(online)
            withClue("server after round $round") {
                server.itemCount shouldBe server.items.size
                server.haveCount shouldBe server.items.values.count { have -> have }
                server.itemCount shouldBeLessThanOrEqual CAP
            }
            checkNoLostWrites(online)
        }

    /** Sends every queued batch, the next phone at random (each phone's own batches stay in order). */
    private fun drain(online: List<Replica>) {
        val revokeAt = if (rnd.nextInt(3) == 0) rnd.nextInt(online.sumOf { it.queue.size } + 1) else -1
        val revoked = online.random(rnd).id
        var step = 0
        while (online.any { it.queue.isNotEmpty() }) {
            if (step++ == revokeAt) server.readers -= revoked // Stop sharing or a removal while the phones are offline.
            step shouldBeLessThan MAX_STEPS
            val replica = online.filter { it.queue.isNotEmpty() }.random(rnd)
            val batch = replica.id to replica.queue.removeFirst()
            // The phone's last queued change of the item, made after the denied batch (it may supersede it).
            val later = replica.queue.lastOrNull { it.change.itemId == batch.second.change.itemId }?.change
            (if (server.commit(batch.first, batch.second)) null else deny(batch, later))?.let(replica.queue::addLast)
        }
    }

    /** Checks one denial against the server state it was classified on; returns the stale batch planned again. */
    private fun deny(
        batch: Pair<Int, ItemBatch>,
        later: ItemChange?,
    ): ItemBatch? {
        val change = batch.second.change
        val now = server.items[change.itemId]
        val kind = CountedWrites.classify(batch.second, server.view(batch), LaterChanges.of(later))
        denials += change to kind
        kinds += kind
        withClue("replica ${batch.first}, $change, server have $now, itemCount ${server.itemCount}: $kind") {
            // SYNC-02's message only when the list really is unreadable (M2.md L2).
            (kind == AccessLost) shouldBe (batch.first !in server.readers)
            server.explains(kind to batch.second) shouldBe true
        }
        return if (kind == Stale) CountedWrites.batch(change, now) else null
    }

    /** Items changed by one phone only and never denied: the server must hold that phone's last view of them. */
    private fun checkNoLostWrites(online: List<Replica>) {
        val denied = denials.map { it.first.itemId }.toSet()
        for (replica in online.filter { it.id in server.readers }) {
            val others = online.filter { it !== replica }.flatMap { it.touched }.toSet()
            for (item in replica.touched - others - denied) {
                withClue("item $item, changed by replica ${replica.id} only") {
                    server.items[item] shouldBe
                        replica.view[item]
                }
            }
        }
    }
}

/**
 * #39, #207: several phones change one list offline (tick, untick, edit, delete, Undo, add), a server model applies
 * their batches in a random order with the L2 rule checks, and the counts always equal a recount. Every phone that can
 * still read the list ends with the server's state: its queue drains (a stale batch is planned again) and an item only
 * it changed holds its view.
 */
class SyncSimulationTest :
    FunSpec({
        test("random offline changes from several phones keep the counts equal to a recount") {
            val kinds = mutableSetOf<DeniedWrite>()
            checkAll(RUNS, Arb.long()) { seed -> kinds += Simulation(seed).also { it.run() }.kinds }
            // The runs reach every kind of denial the model has, or the property checks less than it says.
            kinds shouldBe DeniedWrite.entries.toSet() - Rejected
        }

        // Negative case: rules without the haveCount check let the #207 second tick through; the recount check sees it.
        test("without L2's haveCount check the counts drift from a recount") {
            val failure =
                shouldThrow<AssertionError> { checkAll(RUNS, Arb.long()) { Simulation(it, checksHave = false).run() } }
            failure.message shouldContain "server after round"
        }

        // The SDK sends a phone's batches without waiting for the answers, so the read after a denial can already show
        // the phone's own later change: offline, A flips x and flips it back while B flips it; a resend would revert A.
        test("a denied batch is not resent over the same phone's later change of the item") {
            checkAll(Arb.boolean()) { h ->
                val server = Server(mapOf("x" to !h), replicas = 2)
                val first = CountedWrites.batch(SetHave("x", h), !h)!!
                server.commit(1, first) shouldBe true
                server.commit(0, first) shouldBe false
                server.commit(0, CountedWrites.batch(SetHave("x", !h), h)!!) shouldBe true
                val kind =
                    CountedWrites.classify(
                        first,
                        server.view(0 to first),
                        later = LaterChanges.of(SetHave("x", !h)),
                    )
                val resend = CountedWrites.batch(first.change, server.items["x"])!!
                if (kind == Stale || kind == Rejected) server.commit(0, resend)
                withClue(kind) { server.items["x"] shouldBe !h }
            }
        }

        // Offline, A deleted x (committed), tapped Undo naming an adder who has left (L5 denies it; the model has no L5
        // rule, so the test skips it) and flipped x, denied as x is missing. The flip needs the Undo: no Superseded.
        test("a denied Undo is resent when the same phone ticked or unticked the restored item since") {
            checkAll(Arb.boolean()) { h ->
                val server = Server(emptyMap(), replicas = 1)
                val undo = CountedWrites.batch(Create("x", h), null)!!
                val flip = CountedWrites.batch(SetHave("x", !h), h)!!
                server.commit(0, flip) shouldBe false
                val kind = CountedWrites.classify(undo, server.view(0 to undo), later = LaterChanges.of(flip.change))
                // Rejected: resent once with createdBy null; once it commits, M2-20.4 plans the later flip again.
                if (kind == Rejected) server.commit(0, CountedWrites.batch(undo.change, null)!!) shouldBe true
                CountedWrites.batch(flip.change, server.items["x"])?.let { server.commit(0, it) }
                withClue(kind) { server.items["x"] shouldBe !h }
            }
        }
    })
