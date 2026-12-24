package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/**
 * My changes of one list while it is open on this phone, in memory (M3-04; M3.md H4, step 1), so that Undo and Redo
 * take back and put on again what I ([me]) did since. No log says what others did, so [seen] notes it from the open
 * list's snapshots: the fields that change without a write of this phone, my other phone's too, and all of them when
 * only the time of someone else's write moved. Its limits: what the phone never saw, such as a change below a later
 * write of mine; what only the earlier of two snapshots showed that both waited for a write of mine ([settled]); and a
 * write of mine that the server denied counts as changed by others only when a snapshot shows its value gone. If I
 * wrote the item again, or someone else's same value comes at once, it still looks like mine (for M3-04.1).
 * Every entry's `at` is null: one phone's changes are in the order of their ids.
 *
 * The caller [note]s a write, sends it and at once asks the phone's copy for the item; that answer is [settled]. It
 * passes the snapshots and those answers in the order the copy gave them, and [plan]s once all are settled. When a
 * write cannot be sent (signed out) the whole history goes. Thread-safe.
 */
class OpenHistory(
    private val me: String,
) {
    private val entries = mutableListOf<HistoryEntry>()
    private val dropped = mutableSetOf<String>()
    private val items = HashMap<String, Noted>()

    /**
     * Notes [change] of [itemId], its values as stored (a trimmed name), before it is sent; [item]: the phone's copy it
     * was planned on, null when not there. An Undo or Redo names its step ([HistoryStep.id]) as [undoes] or [redoes].
     * The entry's id, for [settled].
     */
    @Synchronized
    fun note(
        itemId: String,
        item: ListItem?,
        change: HistoryChange,
        undoes: String? = null,
        redoes: String? = null,
    ): String {
        val entry = HistoryEntry(id(entries.size + 1), null, itemId, change, undoes, redoes)
        entries += entry
        items.getOrPut(itemId) { Noted(Shown.of(item)) }.unsettled += entry
        return entry.id
    }

    /** The phone's copy holds the write noted as [id], and [seen] got the snapshots from before that, if any came. */
    @Synchronized
    fun settled(id: String) {
        val entry = entries.first { it.id == id }
        val noted = items.getValue(entry.itemId)
        noted.unsettled -= entry
        noted.shown = noted.shown.after(entry.change)
        if (noted.unsettled.isEmpty()) noted.held?.let { noted.compare(it) }
    }

    /** A snapshot of the open list: [read] answers those of the given items, the ones I changed, that it holds. */
    @Synchronized
    fun seen(read: (Set<String>) -> List<ListItem>) {
        val now = read(items.keys.toSet()).associateBy { it.id }
        items.forEach { (id, noted) -> noted.look(now[id]) }
    }

    /** What Undo and Redo do next, without the steps [plan] dropped. */
    @Synchronized
    fun stacks(): HistoryStacks = History.stacks(entries, dropped)

    /**
     * What the Undo or Redo of [step] writes ([StepPlans.plan]), by the phone's copy of its [item] (null: not there),
     * that item's [createdAt] (null while it is this phone's estimate) and the list's [itemCount]. A Write is then to
     * be [note]d; a step with nothing left is dropped.
     */
    @Synchronized
    fun plan(
        step: HistoryStep,
        item: ListItem?,
        createdAt: Instant?,
        itemCount: Int,
    ): StepPlan {
        val noted = items.getValue(step.last.itemId)
        noted.look(item)
        val since = noted.others.filterValues { it >= step.last.id }.keys
        val others = OthersSince.Wrote(since.filterNotNull().toSet(), null in since)
        val timed = step.copy(last = step.last.copy(at = createdAt)) // an item's createdAt is the time of its add
        return StepPlans.plan(timed, item, itemCount, me, others).also {
            if (it == StepPlan.ChangedSince) dropped += step.last.id
        }
    }

    /**
     * [now], as the phone's copy holds it. While a write of mine is not [settled], an item I wrote last may be from
     * before or after that write, and so may none if I removed it, so it waits; any other is without that write.
     */
    private fun Noted.look(now: ListItem?) {
        val mine = if (now == null) unsettled.any { it.change is HistoryChange.Remove } else now.updatedBy == me
        if (mine && unsettled.isNotEmpty()) {
            held = Shown.of(now)
        } else {
            held?.let { compare(it) } // came before now, so it is without that write too
            compare(Shown.of(now))
        }
    }

    /** Notes what differs in [now] from what was [Noted.shown], which has all my settled writes, as others' writes. */
    private fun Noted.compare(now: Shown) {
        val changed = SLOTS.filter { now[it] != shown[it] }
        val gone = now.fields == null
        val rewritten = changed.isEmpty() && !gone && now.by != me && now.at != shown.at
        val whole = rewritten || gone != (shown.fields == null)
        // seen while a write of mine waits: from before that write, as it comes without it
        val last = unsettled.firstOrNull()?.let { entries.indexOf(it) } ?: entries.size
        (if (whole) SLOTS else changed).forEach { others[it] = id(last) }
        shown = now
        held = null
    }

    /** An item I changed: what others wrote last after which entry of mine ([others]; null: its have). */
    private class Noted(
        var shown: Shown,
    ) {
        val unsettled = mutableListOf<HistoryEntry>()
        val others = HashMap<ItemField?, String>()
        var held: Shown? = null
    }

    /** An item's values, [fields] null when it is not there, and its last write, [at] null: mine, settled. */
    private data class Shown(
        val fields: ItemFields?,
        val have: Boolean = false,
        val at: Instant? = null,
        val by: String? = null,
    ) {
        operator fun get(slot: ItemField?): Any? = if (slot == null) have else fields?.get(slot)

        fun after(change: HistoryChange): Shown =
            when (change) {
                is HistoryChange.Add -> Shown(change.item.fields, change.item.have)
                is HistoryChange.Remove -> Shown(null)
                is HistoryChange.Edit -> Shown(fields?.with(change.fields, change.after), have)
                is HistoryChange.SetHave -> Shown(fields, change.have)
            }

        companion object {
            fun of(item: ListItem?): Shown =
                item?.run { Shown(ItemFields(name, releaseYear, reReleaseYear), have, updatedAt, updatedBy) }
                    ?: Shown(null)
        }
    }

    private companion object {
        /** What of an item is written on its own: each field, and null: its have. */
        val SLOTS: List<ItemField?> = ItemField.entries + null

        const val DIGITS = 19

        fun id(number: Int) = number.toString().padStart(DIGITS, '0')
    }
}
