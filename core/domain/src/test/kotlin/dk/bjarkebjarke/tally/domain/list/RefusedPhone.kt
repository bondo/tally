package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.ItemChange.Create
import dk.bjarkebjarke.tally.domain.list.ItemChange.Delete
import dk.bjarkebjarke.tally.domain.list.ItemChange.Edit
import dk.bjarkebjarke.tally.domain.list.ItemChange.SetHave
import io.kotest.matchers.shouldBe

/**
 * What happens next in [RefusedPhone]: the user's changes; the first writes [Land], their answers on their way, which
 * a [Cut] connection loses, so all is sent again; the first write is answered, or refused, [Deny]; a read-back
 * answers ([Check]), or fails, [Offline]; the listener of the [List] or of its [Items] tells; another member's change.
 */
internal enum class Event { Add, Tick, Name, Remove, Undo, Land, Cut, Answer, Deny, Check, Offline, List, Items, They }

/**
 * The queued write [batch], its change's [number], [now] its item with it; the list's create has no batch. [here]: it
 * was held before it was sent. [landed]: on the server, not answered yet, when the items were read that many times.
 */
private data class RefusedWrite(
    val number: Long,
    val batch: ItemBatch?,
    val now: ListItem,
    val sends: Int = 1,
    val here: Boolean = false,
    val landed: Int? = null,
) {
    val id = now.id
    val change get() = checkNotNull(batch).change
    val adds = batch?.change is Create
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
 * M2-128.4.2.2.4: a phone with a new list open, and the server that refuses it. A denial is followed as ItemCommits
 * and ListCommits do; a change is planned, and held here, as the rows M2-128.4.2.2.5 and .6 say; an Undo whose item
 * the copy has is checked first, and one that finds its item on the server sends what differs, as M2-128.4.2.2.7 says.
 * [KeptLists] is told of the copy only when that or the list's denial changed, as the listeners do.
 */
internal class RefusedPhone {
    val seen = mutableSetOf<String>() // what came up in this run

    /** The items as the user last changed them; [loose]: those another member or a lost change changed too. */
    private val mine = LinkedHashMap<String, ListItem>()
    private val loose = mutableSetOf<String>()

    /** Not on the screen, as the list was read before its items, and no change of it was open. */
    private var left = emptySet<String>()

    /**
     * Shown right only once the copy changes again, known limits of [KeptLists]: a tick or edit is told to have landed
     * after the items were read without its item, or an add is lost after its Undo, or not needed after its removal.
     */
    private val late = mutableSetOf<String>()
    private val removed = LinkedHashMap<String, ListItem>()
    private val undos = mutableSetOf<Long>()
    private val created = HashMap<String, Long>() // the last add or Undo of each item
    private val open = HashMap<Long, ItemChange>() // less what a later one replaced, as KeptLists sees it
    private val kept = KeptLists()
    private val lists = DeniedLists<RefusedWrite>()
    private val creates = DeniedCreates<RefusedWrite>()
    private val record = ChangeRecord()
    private var queue = listOf(RefusedWrite(0, null, keptItem("list")))
    private val checks = ArrayList<(Boolean) -> Unit>() // the read-backs on their way, told whether they are answered
    private var server: Map<String, ListItem>? = null
    private val read = LinkedHashMap<String, ListItem>() // the items as last read, and what landed since
    private var reads = 0 // of the items
    private var count: Int? = null // the list's, as last read or landed; null: the copy has at most a queued list
    private var listRead = false // since a write of it landed
    private var told: Pair<ListCopy, ListDenial?>? = null

    var over = false // the list is lost
        private set
    val stored get() = server.orEmpty().values.map { it.name to it.have }
    val idle get() = queue.isEmpty() && checks.isEmpty()
    private val shown get() =
        (kept.shown("l", lists.creates.value["l"], checkNotNull(told).first.state) as OpenList.Open).items

    init {
        tell()
    }

    private fun copy() = LinkedHashMap(read).also { items -> queue.forEach { it.on(items) } }

    private fun tell() {
        val items = copy().values.toList()
        val there = count != null || queue.any { it.batch == null }
        val state = if (there) keptOpen(items, count = count ?: 0) else OpenList.Loading
        val synced = listRead && reads > 0 && queue.none { it.batch?.writesList != false }
        val now = ListCopy(state, items, synced) to lists.creates.value["l"]
        if (now == told) return
        if (now.first != told?.first) late.clear()
        told = now
        kept.seen("l", now.first, now.second) { creates.waiting("l", it) }
    }

    fun on(
        event: Event,
        pick: Int,
    ) {
        when (event) {
            Event.Land -> land(pick + 1)
            Event.Cut -> cut()
            Event.Answer, Event.Deny -> queue.firstOrNull()?.let { answered(it, event == Event.Deny) }
            Event.Check, Event.Offline -> readBack(pick, event == Event.Check)
            Event.List -> server?.let(::readList)
            Event.Items -> server?.let(::readItems)
            Event.They -> theirs(pick)
            Event.Add -> keptItem("i${record.note("m", Delete("x"))}").let { made(Create(it.id, false), it) }
            else -> user(event, shown.elementAtOrNull(pick % shown.size.coerceAtLeast(1)))
        }
        over = over || lists.creates.value["l"] == ListDenial.Lost
        if (!over) tell()
    }

    /** The screen shows what the user made, each item once, and a removal would take away what it shows. */
    fun check() {
        val copy = checkNotNull(told).first
        val ids = shown.map { it.id }
        val away = mine.keys - loose - ids.toSet()
        val mayLeave = if (copy.synced) away - copy.items.map { it.id } - open.values.map { it.itemId } else emptySet()
        left = left.intersect(away) + mayLeave
        ids shouldBe ids.distinct()
        shown.filter { it.id !in loose }.forEach { (copied(it.id) ?: it) shouldBe it }
        shown.filter { it.id !in loose }.toSet() shouldBe mine.values.filter { it.id !in loose + left }.toSet()
    }

    /** All is sent and read: the server has what the user made, and the screen shows the server's. */
    fun checkEnd() {
        val there = server.orEmpty().values
        there.filter { it.id !in loose }.toSet() shouldBe mine.values.filter { it.id !in loose }.toSet()
        shown.filter { it.id !in late }.toSet() shouldBe there.filter { it.id !in late }.toSet()
    }

    private fun user(
        event: Event,
        item: ListItem?,
    ) {
        if (event == Event.Undo) removed.values.lastOrNull()?.let(::undone)
        if (item == null) return
        when (event) {
            Event.Tick -> made(SetHave(item.id, !item.have), item.copy(have = !item.have))
            Event.Name -> made(Edit(item.id, setOf(ItemField.Name)), item.copy(name = item.name + "'"))
            Event.Remove -> made(Delete(item.id), copied(item.id) ?: item)
            else -> Unit
        }
    }

    /** [id] in the copy with what is held here of it, which a removal takes away; null when it is not there. */
    private fun copied(id: String) =
        copy()[id]?.let { item ->
            kept.latest("l", item, record.after("l", id, 0), queued = queue.any { it.id == id && it.adds })
        }

    /** The Undo of the removal of [gone] brings it back with what was changed since, once that was refused. */
    private fun undone(gone: ListItem) {
        val since = record.afterRemoval("l", gone.id, Long.MAX_VALUE).set
        val back = copied(gone.id)?.let { gone.with(it, since) } ?: gone
        made(Create(back.id, back.have), back)
    }

    /** Another member ticks, renames or removes an item. */
    private fun theirs(pick: Int) {
        val items = server.orEmpty()
        val item = items.values.elementAtOrNull(pick / 3) ?: return
        loose += item.id
        seen += "theirs"
        server =
            when (pick % 3) {
                0 -> items + (item.id to item.copy(have = !item.have))
                1 -> items + (item.id to item.copy(name = item.name + "*"))
                else -> items - item.id
            }
    }

    private fun readBack(
        pick: Int,
        answered: Boolean,
    ) {
        if (checks.isNotEmpty()) checks.removeAt(pick % checks.size)(answered)
    }

    private fun readList(items: Map<String, ListItem>) {
        count = items.size
        listRead = true
    }

    private fun readItems(items: Map<String, ListItem>) {
        read.clear()
        read += items
        reads++
    }

    /** The first [most] writes land, as far as the server takes them. */
    private fun land(most: Int) {
        val landing = queue.take(most).takeWhile { it.landed != null || taken(it) }
        queue = landing.map { it.copy(landed = it.landed ?: reads) } + queue.drop(landing.size)
    }

    /** The answers are lost, the list's own with them; connected again, a phone that read the items does so first. */
    private fun cut() {
        val unseen = queue.filter { it.landed != null }
        if (unseen.none { it.batch == null }) return
        seen += "unseen"
        if (reads > 0 && unseen.any { it.batch != null && !it.adds }) readItems(server.orEmpty())
        queue = queue.map { it.copy(landed = null) }
    }

    /** Whether the server takes [sent], and has it then: its counts must be the item's real change. */
    private fun taken(sent: RefusedWrite): Boolean {
        val items = server
        if (sent.batch == null) return (items == null).also { if (it) server = emptyMap() }
        val real = items?.let { CountedWrites.batch(sent.change, it[sent.id]?.have) }
        return (real?.haveCountDelta == sent.batch.haveCountDelta).also {
            if (it) {
                server =
                    LinkedHashMap(items).also(sent::on)
            }
        }
    }

    /** The user makes [change], planned on the item [there], or else on the one shown; [now]: the item with it. */
    private fun made(
        change: ItemChange,
        now: ListItem,
        there: ListItem? = copy()[now.id],
    ) {
        val have = (there ?: shown.find { it.id == now.id })?.have.takeIf { change !is Create }
        // a flip the copy has already is sent when a write of the item on its way may be why: it may be refused
        val onItsWay = queue.any { it.id == now.id }
        val batch = CountedWrites.batch(change, have) ?: CountedWrites.batch(change, have?.not()).takeIf { onItsWay }
        val sent = RefusedWrite(record.note("l", change), batch ?: ItemBatch(change, ItemWrite.Update, 0, 0), now)
        noted(sent)
        if (change is Create && there != null) {
            denied(sent.copy(sends = 0)) // the server may be without it: read first (M2-379)
        } else if (batch == null) {
            settled(sent.number, landed = false)
        } else if (change is Create || there != null || !held(sent.copy(here = true))) {
            queue += sent
            return
        } else {
            seen += "held here"
        }
        if (sent.update) giveBack(creates.answered("l", now.id, sent.number))
    }

    private fun noted(sent: RefusedWrite) {
        open.values.removeIf { it.itemId == sent.id && it !is Create && (sent.adds || it::class == sent.change::class) }
        open[sent.number] = sent.change
        kept.changed("l", sent.number, sent.change, sent.now)
        lists.changed(sent.number)
        mine -= sent.id
        if (sent.change is Delete) removed[sent.id] = sent.now else mine[sent.id] = sent.now
        if (sent.update) creates.updateSent("l", sent.number, sent.change)
        if (!sent.adds) return
        if (removed.remove(sent.id) != null) undos += sent.number
        created[sent.id] = sent.number
        creates.sent("l", sent.id, sent.number)
    }

    /** What [undo] brings back and [there], the server's item, has otherwise is sent. */
    private fun restored(
        undo: RefusedWrite,
        there: ListItem,
    ) {
        val ever = record.after("l", undo.id, 0)
        val later = record.afterRemoval("l", undo.id, undo.number)
        val racing = queue.any { it.id == undo.id && it.number < undo.number && it.batch?.change is SetHave }
        CountedWrites.restored(undo.now, there, ever, later, racing).forEach { batch ->
            seen += "restored"
            val sent = RefusedWrite(record.note("l", batch.change), batch, mine[undo.id] ?: undo.now)
            noted(sent)
            queue += sent
        }
    }

    private fun answered(
        sent: RefusedWrite,
        deny: Boolean,
    ) {
        queue = queue.drop(1)
        // an item's own write is refused only when sent again: of a list never refused nothing is kept
        val refused = deny && (sent.batch == null || sent.sends > 1)
        val landed = sent.landed != null || (!refused && taken(sent))
        if (sent.batch == null) return if (landed) listLanded() else listDenied(sent)
        if (landed) landed(sent) else denied(sent)
        if (sent.update) giveBack(creates.answered("l", sent.id, sent.number))
    }

    private fun denied(sent: RefusedWrite) {
        if (lists.changeDenied("l", sent.number, sent) != ListDenial.Held) followed(sent)
    }

    /** The phone is told that [sent] landed; the items as read since have it already. */
    private fun landed(sent: RefusedWrite) {
        if (sent.landed == null || sent.landed == reads) sent.on(read)
        if (sent.batch?.writesList == true) listRead = false
        if (!sent.adds && sent.id !in copy()) late += sent.id
        settled(sent.number, landed = true)
        if (sent.adds) giveBack(listOf(GivenBack(sent.now.have, creates.back("l", sent.id, sent.number))))
    }

    private fun listLanded() {
        count = 0
        lists.back("l").forEach { followed(it, landed = true) }
    }

    private fun listDenied(sent: RefusedWrite) {
        lists.createDenied("l")
        kept.refused("l")
        checks += { answered ->
            if (!answered) {
                over = true // told of as not saved with its items, also when the server has it
            } else if (server != null) {
                lists.back("l").forEach { followed(it) }
            } else if (sent.sends == 1) {
                queue += sent.copy(sends = 2)
            } else {
                lists.lost("l")
            }
        }
    }

    /** Whether a tick or untick of [id] is on its way. */
    private fun flips(id: String) = queue.any { it.id == id && it.batch?.change is SetHave }

    private fun held(sent: RefusedWrite) =
        lists.changeDenied("l", sent.number, sent) == ListDenial.Held || heldByAdd(sent)

    private fun heldByAdd(sent: RefusedWrite) =
        sent.update && creates.updateDenied("l", sent.number, sent.change, sent) == UpdateDenial.Held

    /** What follows the denial of [sent]; not read back when its list just [landed], as that is empty. */
    private fun followed(
        sent: RefusedWrite,
        landed: Boolean = false,
    ) {
        if (sent.adds) creates.denied("l", sent.id, sent.number)
        if (heldByAdd(sent)) return
        if (landed) return classified(sent, null)
        checks += { if (it) classified(sent, server?.get(sent.id)) else lost(sent) }
    }

    private fun classified(
        sent: RefusedWrite,
        there: ListItem?,
    ) {
        val later = record.after("l", sent.id, sent.number)
        val kind = CountedWrites.classify(checkNotNull(sent.batch), ServerView.Readable(0, there?.have), later)
        val again = CountedWrites.batch(CountedWrites.unrestated(sent.change, later), there?.have)
        if (CountedWrites.after(kind, sent.sends, true) == AfterDenial.Resend && again != null) {
            queue += sent.copy(batch = again, sends = sent.sends + 1)
        } else if (kind != DeniedWrite.Benign && kind != DeniedWrite.Superseded) {
            lost(sent)
        } else if (sent.adds && there != null && kind == DeniedWrite.Benign) {
            seen += "item found"
            if ("l" in kept.kept.value) restored(sent, there) // on any other list nothing is sent (M2-379)
            settled(sent.number, landed = false)
            giveBack(listOf(GivenBack(there.have, creates.found("l", sent.id, sent.number, there.have))))
        } else {
            settled(sent.number, landed = false)
            if (!sent.adds) return
            creates.gone("l", sent.id, sent.number)
            late += sent.id
        }
    }

    private fun settled(
        number: Long,
        landed: Boolean,
    ) {
        open -= number
        kept.settled("l", number, landed)
    }

    /** [sent] is not sent again: an add takes its item along, unless the server or an older add still has it. */
    private fun lost(sent: RefusedWrite) {
        open -= sent.number
        kept.lost("l", sent.number, sent.change)
        if (!sent.adds || sent.number in undos || server?.containsKey(sent.id) == true) loose += sent.id
        if (!sent.adds) return
        creates.gone("l", sent.id, sent.number)
        if (created[sent.id] != sent.number) {
            late += sent.id
        } else if (mine.remove(sent.id) != null) {
            seen += "item lost"
        }
    }

    /**
     * As ItemCommits.checkedBack: what changes nothing on the item its add was found with is left out, but for a change
     * held here; the rest is planned on the item as read then. When that fails, a change held here is sent anyway,
     * as it is while an older flip is on its way, which may land after that read (R1-02 of #1754).
     */
    private fun giveBack(backs: List<GivenBack<RefusedWrite>>) {
        val (due, not) =
            CountedWrites.replayed(backs).toMap().let { planned ->
                backs.flatMap { it.changes }.map { it.first }.partition { it in planned || it.here }
            }
        not.forEach { settled(it.number, landed = false) }
        if (due.isEmpty()) return
        checks += { answered ->
            val have = server?.get(due.first().id)?.have.takeIf { answered }
            val later = { sent: RefusedWrite -> record.after("l", sent.id, sent.number) }
            val now = backs.map { back -> GivenBack(have ?: back.have, back.changes.filter { it.first in due }) }
            val planned = CountedWrites.replayed(now, later).toMap()
            due.forEach { sent ->
                val unsure = have == null || flips(sent.id)
                val flip = (sent.change as? SetHave)?.takeIf { unsure && sent.here && !later(sent).have }
                val batch = planned[sent] ?: flip?.let { CountedWrites.batch(it, !it.have) }
                if (batch != null) queue += sent.copy(batch = batch, sends = sent.sends + 1)
                if (batch == null) settled(sent.number, landed = false) else seen += "given back"
            }
        }
    }
}
