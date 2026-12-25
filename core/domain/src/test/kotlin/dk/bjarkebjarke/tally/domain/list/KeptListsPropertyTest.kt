package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.ItemChange.Create
import dk.bjarkebjarke.tally.domain.list.ItemChange.Delete
import dk.bjarkebjarke.tally.domain.list.ItemChange.Edit
import dk.bjarkebjarke.tally.domain.list.ItemChange.SetHave
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll

// trace: M2-128.4.2.2 SYNC-01.2 SYNC-02.6

private enum class RefusedStep { Add, Tick, Rename, Remove, Undo, Answer, Refuse, ReadBack, Listen, LandUnseen }

/** The queued write [batch], its change's [number], [now] its item with it; the list's create has no batch. */
private data class RefusedWrite(
    val number: Long,
    val batch: ItemBatch?,
    val now: ListItem,
    val sends: Int = 1,
) {
    val id = now.id
    val change get() = checkNotNull(batch).change
    val update = batch?.write == ItemWrite.Update

    fun on(items: MutableMap<String, ListItem>) {
        when (batch?.change) {
            null -> Unit
            is Create -> items[id] = now
            is Delete -> items -= id
            is SetHave -> items.computeIfPresent(id) { _, item -> item.copy(have = now.have) }
            is Edit -> items.computeIfPresent(id) { _, item -> item.copy(name = now.name) }
        }
    }
}

/**
 * A phone and the server that refuses its new list, following a denial as ItemCommits and ListCommits do. A change of
 * an item not in the copy is held if it would be given back. [mine] is what the user made and nobody else changes.
 */
private class RefusedPhone {
    val seen = mutableSetOf<String>()
    val mine = LinkedHashMap<String, ListItem>()
    private val removed = LinkedHashMap<String, ListItem>()
    private val created = HashMap<String, Long>()
    private val kept = KeptLists()
    private val lists = DeniedLists<RefusedWrite>()
    private val creates = DeniedCreates<RefusedWrite>()
    private val record = ChangeRecord()
    private val queue = ArrayDeque(listOf(RefusedWrite(0, null, keptItem("list"))))
    private val checks = ArrayDeque<() -> Unit>() // read-backs on their way
    private var server: Map<String, ListItem>? = null
    private val read = LinkedHashMap<String, ListItem>() // the items the phone read, or knows have landed
    private var listRead = false
    private var synced = false
    val idle get() = queue.isEmpty() && checks.isEmpty()
    val over get() = lists.creates.value["l"] == ListDenial.Lost
    val serverItems get() = server.orEmpty().values.toSet()

    private fun copy() = LinkedHashMap(read).also { items -> queue.forEach { it.on(items) } }

    /** What the screen shows once the copy was read. */
    fun shown(): OpenList {
        val items = copy().values.toList()
        val state = if (listRead || queue.any { it.batch == null }) keptOpen(items) else OpenList.Loading
        val create = lists.creates.value["l"]
        kept.seen("l", ListCopy(state, items, synced), create) { creates.waiting("l", it) }
        return kept.shown("l", create, state)
    }

    fun step(
        step: RefusedStep,
        pick: Int,
    ) {
        when (step) {
            RefusedStep.Answer -> queue.removeFirstOrNull()?.let { answered(it, refuse = false) }
            RefusedStep.Refuse -> queue.removeFirstOrNull()?.let { answered(it, refuse = true) }
            RefusedStep.ReadBack -> checks.removeFirstOrNull()?.invoke()
            RefusedStep.Listen -> server?.let(::listen)
            RefusedStep.LandUnseen -> landUnseen(pick)
            RefusedStep.Add -> keptItem("i${record.note("m", Delete("x"))}").let { made(Create(it.id, false), it) }
            RefusedStep.Undo -> undo()
            else -> mine.values.elementAtOrNull(pick % mine.size.coerceAtLeast(1))?.let { change(step, it) }
        }
    }

    private fun change(
        step: RefusedStep,
        item: ListItem,
    ) = when (step) {
        RefusedStep.Tick -> made(SetHave(item.id, !item.have), item.copy(have = !item.have))
        RefusedStep.Rename -> made(Edit(item.id, setOf(ItemField.Name)), item.copy(name = item.name + "'"))
        else -> made(Delete(item.id), item)
    }

    /** Not of a list found on the server: an Undo that finds its item loses its tick or name (M2-128.4.2.2.2). */
    private fun undo() {
        val item = removed.values.lastOrNull().takeUnless { "unseen" in seen } ?: return
        seen += "undo"
        made(Create(item.id, item.have), item)
    }

    private fun listen(items: Map<String, ListItem>) {
        read.clear()
        read += items
        listRead = true
        synced = true
    }

    /** The list and [more] writes land, but the connection is lost before their answers. */
    private fun landUnseen(more: Int) {
        val next = queue.firstOrNull() ?: return
        if (server != null || next.batch != null || "undo" in seen) return
        server = LinkedHashMap<String, ListItem>().also { queue.take(more + 1).forEach { sent -> sent.on(it) } }
        seen += "unseen"
    }

    private fun made(
        change: ItemChange,
        now: ListItem,
    ) {
        val number = record.note("l", change)
        val shown = mine.remove(now.id)
        val copy = copy()[now.id]
        // a flip the copy has already is sent when an add still queued may be why
        val adds = queue.any { it.batch?.change is Create && it.id == now.id }
        val batch =
            CountedWrites.batch(change, (copy ?: shown)?.have)
                ?: CountedWrites.batch(change, shown?.have).takeIf { adds }
        val sent = RefusedWrite(number, batch ?: ItemBatch(change, ItemWrite.Update, 0, 0), now)
        kept.changed("l", number, change, now)
        lists.changed(number)
        if (change is Delete) removed[now.id] = now else mine[now.id] = now
        if (change is Create) {
            removed -= now.id
            created[now.id] = number
            creates.sent("l", now.id, number)
        }
        if (sent.update) creates.updateSent("l", number, change)
        if (batch == null) {
            kept.settled("l", number)
        } else if (change is Create || copy != null || !held(sent)) {
            queue += sent
            return
        } else {
            seen += "held here"
        }
        if (sent.update) giveBack(creates.answered("l", now.id, number))
    }

    private fun held(sent: RefusedWrite) =
        lists.changeDenied("l", sent.number, sent) == ListDenial.Held || heldByAdd(sent)

    private fun heldByAdd(sent: RefusedWrite) =
        sent.update && creates.updateDenied("l", sent.number, sent.change, sent) == UpdateDenial.Held

    private fun answered(
        sent: RefusedWrite,
        refuse: Boolean,
    ) {
        if (sent.batch == null) return listAnswered(sent, refuse)
        val counts = CountedWrites.batch(sent.change, server?.get(sent.id)?.have)
        val refused = refuse && sent.change is Create && sent.sends > 1
        if (server != null && counts?.haveCountDelta == sent.batch.haveCountDelta && !refused) {
            server = LinkedHashMap(server).also(sent::on)
            sent.on(read)
            kept.settled("l", sent.number)
            if (sent.change is Create) {
                giveBack(
                    listOf(GivenBack(sent.now.have, creates.back("l", sent.id, sent.number))),
                )
            }
        } else if (lists.changeDenied("l", sent.number, sent) != ListDenial.Held) {
            followed(sent)
        }
        if (sent.update) giveBack(creates.answered("l", sent.id, sent.number))
    }

    private fun listAnswered(
        sent: RefusedWrite,
        refuse: Boolean,
    ) {
        if (server == null && !refuse) {
            server = LinkedHashMap()
            listRead = true
            return lists.back("l").forEach { followed(it, landed = true) }
        }
        lists.createDenied("l")
        checks += {
            if (server != null) {
                lists.back("l").forEach { followed(it) }
            } else if (sent.sends == 1) {
                queue += sent.copy(sends = 2)
            } else {
                lists.lost("l")
            }
        }
    }

    /** What follows the denial of [sent]; not read back when its list just [landed], as that is empty. */
    private fun followed(
        sent: RefusedWrite,
        landed: Boolean = false,
    ) {
        if (sent.change is Create) creates.denied("l", sent.id, sent.number)
        if (heldByAdd(sent)) return
        if (landed) classified(sent) else checks += { classified(sent) }
    }

    private fun classified(sent: RefusedWrite) {
        val view = ServerView.Readable(server.orEmpty().size, server?.get(sent.id)?.have)
        val later = record.after("l", sent.id, sent.number)
        val kind = CountedWrites.classify(checkNotNull(sent.batch), view, later)
        val again = CountedWrites.batch(CountedWrites.unrestated(sent.change, later), view.have)
        if (CountedWrites.after(kind, sent.sends, true) == AfterDenial.Resend && again != null) {
            queue += sent.copy(batch = again, sends = sent.sends + 1)
            return
        }
        val quiet = kind == DeniedWrite.Benign || kind == DeniedWrite.Superseded
        if (quiet) kept.settled("l", sent.number) else kept.lost("l", sent.number, sent.change)
        if (sent.change is Create && kind == DeniedWrite.Benign) {
            seen += "item found"
            giveBack(listOf(GivenBack(view.have, creates.found("l", sent.id, sent.number, view.have))))
        } else if (sent.change is Create) {
            creates.gone("l", sent.id, sent.number)
            if (created[sent.id] == sent.number && mine.remove(sent.id) != null) seen += "item lost"
        }
    }

    private fun giveBack(backs: List<GivenBack<RefusedWrite>>) {
        val held = backs.flatMap { it.changes }.map { it.first }
        if (held.isEmpty()) return
        checks += {
            val now = backs.map { GivenBack(server?.get(held.first().id)?.have ?: it.have, it.changes) }
            val due = CountedWrites.replayed(now) { record.after("l", it.id, it.number) }.toMap()
            held.filter { it !in due }.forEach { kept.settled("l", it.number) }
            due.forEach { (sent, batch) -> queue += sent.copy(batch = batch, sends = sent.sends + 1) }
            if (due.isNotEmpty()) seen += "given back"
        }
    }
}

class KeptListsPropertyTest :
    FunSpec({
        // Property: over random refusals, resends, finds, losses and changes, the items shown are those the user made,
        // as last changed here, less the removed and the lost, each once; and once all is sent, the server has them.
        test("the items shown of a refused list are those the user made, as last changed here") {
            val seen = mutableSetOf<String>()
            val end = List(200) { listOf(RefusedStep.Answer, RefusedStep.ReadBack, RefusedStep.Listen)[it % 3] to 0 }
            checkAll(2000, Arb.list(Arb.pair(Arb.element(RefusedStep.entries), Arb.int(0..5)), 10..60)) { run ->
                val phone = RefusedPhone().also { it.shown() } // opened as it is made
                (run + end).forEachIndexed { at, (step, pick) ->
                    if (phone.over || (at >= run.size && phone.idle)) return@forEachIndexed
                    phone.step(step, pick)
                    withClue("$step at $at of $run") {
                        val shown = (phone.shown() as? OpenList.Open)?.items?.sortedBy { it.id }
                        shown shouldBe
                            phone.mine.values
                                .sortedBy { it.id }
                                .takeUnless { phone.over }
                    }
                }
                if (!phone.over) withClue("the end of $run") { phone.serverItems shouldBe phone.mine.values.toSet() }
                seen += phone.seen + if (phone.over) "list lost" else "let in"
            }
            seen shouldBe
                setOf("undo", "held here", "unseen", "item found", "item lost", "given back", "list lost", "let in")
        }
    })
