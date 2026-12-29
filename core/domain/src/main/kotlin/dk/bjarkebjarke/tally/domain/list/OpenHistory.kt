package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

/**
 * My changes of one list while it is open on this phone, in memory (M3-04; M3.md H4, step 1), so that Undo and Redo
 * take back and put on again what I ([me]) did since. No log says what others did, so [seen] notes it from the open
 * list's snapshots: the fields that change without a write of this phone, my other phone's too, and all of them when
 * only the time of someone else's write moved. Its limits: what the phone never saw, such as a change below a later
 * write of mine; and a value that only the earlier of two snapshots showed that both waited for a write of mine
 * ([settled]), or only one that waited for an add of mine. A removal is seldom lost that way when the snapshots after
 * it come too, but it can be when my other phone had put the item back just before. What I did to an item that others
 * had just removed or put back may count as from before that, so that its step is dropped.
 * A write of mine that the server refused is told of ([denied]), as no snapshot may show it, and so is one sent again
 * ([resent]). Every entry's `at` is null: one phone's changes are in the order of their ids.
 *
 * The caller runs each change in [StepWaits.making], from before its first read of the phone's copy. In it, it [note]s
 * a write, sends it and at once asks the phone's copy for the item; that answer is [settled], also later. It
 * passes the snapshots and those answers in the order the copy gave them, and [plan]s the next step once all are
 * settled ([quiet]). When a write cannot be sent (signed out) the whole history goes ([OpenHistories.end]).
 * Thread-safe.
 */
class OpenHistory(
    val me: String,
) {
    internal val entries = mutableListOf<HistoryEntry>()
    private val dropped = mutableSetOf<String>()
    internal val denied = mutableSetOf<String>()
    private val items = HashMap<String, Noted>()

    /** The last name seen of each item I moved. */
    private val moved = HashMap<String, String>()
    private val steps = MutableStateFlow(StepsOffered())

    /** Whether Undo and Redo have a step to take: their buttons are on. */
    val offered: StateFlow<StepsOffered> = steps.asStateFlow()

    /**
     * What the next tap waits for: my changes begun and not noted yet ([StepWaits.making]), the writes not [settled],
     * and the [denied] ones in [StepWaits.checks].
     */
    val waits = StepWaits(this)

    /** Whether every write noted is [settled]. */
    val quiet: StateFlow<Boolean> get() = waits.quiet

    /**
     * Notes [change] of [itemId], its values as stored (a trimmed name), before it is sent; [item]: the phone's copy it
     * was planned on, null when not there. An Undo or Redo names its step ([HistoryStep.id]) as [undoes] or [redoes].
     * The entry's id, for [settled], [denied] and [resent]. A move is noted once it is queued, and none of those follow
     * (M2.md K11): it is a step as any change of mine, but no part of what is noted of its item's fields (K16).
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
        if (change is HistoryChange.Move) return entry.id // no step yet
        entries += entry
        if (change is HistoryChange.Move) {
            moved[itemId] = item?.name.orEmpty()
        } else {
            items.getOrPut(itemId) { Noted(Shown.of(item)) }.wrote(entry, item)
        }
        waits.noted(entry.id)
        steps.value = stacks().offered
        if (change is HistoryChange.Move) waits.settled(entry.id)
        return entry.id
    }

    /** The phone's copy holds the write noted as [id], and [seen] got the snapshots from before that, if any came. */
    @Synchronized
    fun settled(id: String) {
        val entry = entries.first { it.id == id }
        val noted = items.getValue(entry.itemId)
        // I add an item only when it is not there, also when no snapshot told that someone else removed it.
        if (entry.change is HistoryChange.Add) noted.compare(Shown(null))
        noted.unsettled -= entry
        noted.reached = maxOf(noted.reached - 2, 0)
        noted.shown = noted.shown.after(entry.change)
        if (noted.unsettled.isEmpty()) noted.held?.let { noted.compare(it) }
        // Last: who waits for quiet may be resumed in place, and plans at once.
        waits.settled(id)
    }

    /**
     * The server refused the write noted as [id], so it is as if never made (M3.md H2: a denied batch leaves no entry):
     * no step, and an Undo or Redo gives its step back. What it wrote counts as changed by others since all the same:
     * the server may hold someone else's value there, which looks like mine if I wrote the item again (S1-01 of #1420).
     * So an older step of mine of the same field, or the one given back, is dropped at its tap, also when nobody did.
     * Not when the server then answers that an add was refused as the list is [full], and that it holds no such item:
     * told of that, all is as before the refusal, so the removal it took back can be, when there is room. Unless the
     * item was seen, or a write of mine on it noted or refused, since; what others did unseen meanwhile is not known.
     * Nor is the delete of an Undo or Redo sent again (M3-26): told that it was [stepped], the step it gave back is
     * dropped, as the user is told of the refusal itself, not at the next tap (M3.md H4, Refused).
     */
    @Synchronized
    fun denied(
        id: String,
        full: Boolean = false,
        stepped: Boolean = false,
    ) {
        denied += id
        val entry = entries.first { it.id == id }
        val mine = entries.filter { it.itemId == entry.itemId && it.change !is HistoryChange.Move }
        items.getValue(entry.itemId).run {
            val before = refused?.takeIf { full && it.id == id }
            val last = entry.change.whole && entry == mine.last()
            heard = false
            refused = if (last && !full) Refused(id, others.toMap(), dropped.toSet()) else null
            entry.change.written().forEach { others[it] = maxOf(others[it] ?: id, id) }
            if (before != null) {
                restore(before)
                dropped -= mine.map { it.id }.toSet() - before.dropped
            }
        }
        val step = stacks().run { undo + redo }.takeIf { stepped }?.find { it.id == (entry.undoes ?: entry.redoes) }
        if (step != null) dropped += step.last.id
        steps.value = stacks().offered
    }

    /**
     * The write noted as [id], once [denied], is sent again, planned on what the server held then, so it is a step
     * again. What it wrote still counts as changed by others since: it may have landed on a change of someone else that
     * this phone never showed, which its Undo would write over.
     * So is a removal not sent again as the server answers that the item is [gone] (M2-379.1): it may have landed and
     * only its answer was lost, so all is as if it was not refused, also while my copy still has the item
     * ([Noted.there]). Not when the item was seen changed since, or I wrote it again; and once I do, other than by an
     * Undo of this step, it counts as refused after all.
     */
    @Synchronized
    fun resent(
        id: String,
        gone: Boolean = false,
    ) {
        if (gone) {
            val entry = entries.first { it.id == id }
            items.getValue(entry.itemId).run {
                val before = refused?.takeIf { it.id == id } ?: return
                stale = shown.takeIf { it.fields != null }
                restore(before)
                landed = entry
            }
        }
        denied -= id
        steps.value = stacks().offered
    }

    /** A snapshot of the open list: [read] answers those of the given items, the ones I changed, that it holds. */
    @Synchronized
    fun seen(read: (Set<String>) -> List<ListItem>) {
        val now = read(items.keys + moved.keys).associateBy { it.id }
        moved.replaceAll { id, name -> now[id]?.name ?: name }
        items.forEach { (id, noted) -> noted.look(noted.there(now[id])) }
    }

    /** What Undo and Redo do next, without the steps [plan] dropped and the entries [without]. */
    @Synchronized
    fun stacks(without: Set<String> = denied): HistoryStacks =
        History.stacks(entries.filter { it.id !in without }, dropped)

    /**
     * My last removal of [itemId], which the Undo of its snackbar takes back whatever others did since (ITEM-03.1), so
     * also one that [plan] dropped; taken back already when [HistoryStep.last] undoes it. Null: none was noted, or the
     * server refused it; not while it is checked, as it may have landed (M2-379.1).
     */
    @Synchronized
    fun removal(itemId: String): HistoryStep? {
        val mine = entries.filter { it.itemId == itemId }
        val made = mine.lastOrNull { it.change is HistoryChange.Remove && it.undoes == null && it.redoes == null }
        val refused = denied - waits.checks.value
        if (made == null || made.id in refused) return null
        return HistoryStep(made.id, mine.last { it.id !in refused && made.id in setOf(it.id, it.undoes, it.redoes) })
    }

    /** The last name the item [itemId], one I changed, was seen with. */
    @Synchronized
    fun name(itemId: String): String = items[itemId]?.name ?: moved.getValue(itemId)

    /**
     * What the Undo or Redo of [step] writes ([StepPlans.plan]), by the phone's copy of its [item] (null: not there),
     * that item's [createdAt] (null while it is this phone's estimate) and the list's [itemCount]; of a move, by the
     * item's own [place] in My order (null: none). A Write is then to be [note]d, and a Move too; a step with
     * nothing left is dropped.
     */
    @Synchronized
    fun plan(
        step: HistoryStep,
        item: ListItem?,
        createdAt: Instant?,
        itemCount: Int,
        place: String? = null,
    ): StepPlan {
        val change = step.change
        val plan =
            if (change is HistoryChange.Move) {
                item?.let { moved[it.id] = it.name }
                StepPlans.move(change, item, place)
            } else {
                val noted = items.getValue(step.last.itemId)
                val there = noted.there(item)
                val count = if (there == null && item != null) itemCount - 1 else itemCount // it still counts that one
                noted.look(there)
                val since = noted.others.filterValues { it >= step.last.id }.keys
                val others = OthersSince.Wrote(since.filterNotNull().toSet(), null in since)
                // an item's createdAt is the time of its add
                val timed = step.copy(last = step.last.copy(at = createdAt))
                StepPlans.plan(timed, there, count, me, others)
            }
        if (plan == StepPlan.ChangedSince || plan == StepPlan.MovedSince) dropped += step.last.id
        steps.value = stacks().offered
        return plan
    }

    /**
     * [now], as the phone's copy holds it. While a write of mine is not [settled], an item I wrote last may be from
     * before or after that write, and so may none if I removed it, so it waits; any other is without that write.
     * Snapshots come in the order of my writes, and I add an item only when it is not there. So an item that goes or
     * comes back once more than fits those that wait was removed, or added, by someone else: before them, for all we
     * know.
     */
    private fun Noted.look(now: ListItem?) {
        val mine = if (now == null) unsettled.any { it.change is HistoryChange.Remove } else now.updatedBy == me
        if (mine && unsettled.isNotEmpty()) {
            // whether the item is there: settled, and before and after each write that waits
            val there =
                unsettled.fold(listOf(shown.fields != null)) { was, write ->
                    when (write.change) {
                        is HistoryChange.Add -> was + false + true
                        is HistoryChange.Remove -> was + was.last() + false
                        else -> was + was.last() + was.last()
                    }
                }
            val step = (reached..there.lastIndex).firstOrNull { there[it] == (now != null) }
            if (step == null) compare(shown, whole = true)
            reached = step ?: 0
            held = Shown.of(now)
        } else {
            // What waited came before now, so it is without that write too: an item that went or came back in it
            // did so by someone else.
            compare(held ?: shown, whole = reached > 0)
            reached = 0
            compare(Shown.of(now))
        }
    }

    /**
     * Notes what differs in [now] from what was [Noted.shown], which has all my settled writes, as others' writes;
     * [whole]: all of the item, whatever differs.
     */
    private fun Noted.compare(
        now: Shown,
        whole: Boolean = false,
    ) {
        val changed = SLOTS.filter { now[it] != shown[it] }
        val gone = now.fields == null
        val rewritten = changed.isEmpty() && !gone && now.by != me && now.at != shown.at
        val all = whole || rewritten || gone != (shown.fields == null)
        // seen while a write of mine waits: from before that write, as it comes without it
        val last = unsettled.firstOrNull()?.let { entries.indexOf(it) } ?: entries.size
        val theirs = if (all) SLOTS else changed
        theirs.forEach { others[it] = maxOf(others[it].orEmpty(), id(last)) }
        if (!gone && theirs.isNotEmpty() && !isBack(now)) refused = null
        shown = now
        held = null
    }

    /** An item I changed: what others wrote last after which entry of mine ([others]; null: its have). */
    private inner class Noted(
        first: Shown,
    ) {
        var name = first.fields?.name.orEmpty()
            private set
        var shown = first
            set(now) {
                field = now
                now.fields?.let { name = it.name }
            }
        val unsettled = mutableListOf<HistoryEntry>()
        val others = HashMap<ItemField?, String>()
        var held: Shown? = null

        /** My last write of the item, an add or removal [denied], while nothing else happened to the item. */
        var refused: Refused? = null

        /** What each write of mine but an add was planned on, by its id. */
        val planned = HashMap<String, Shown>()

        /** A removal [refused] as the item was gone, my last write; and what my copy still had of it, once seen. */
        var landed: HistoryEntry? = null
        var stale: Shown? = null

        /** My copy was without the item since the last refusal, so it is there again only if someone put it back. */
        var heard = false

        /** [entry] of mine, planned on my copy's [item], is about to be sent. */
        fun wrote(
            entry: HistoryEntry,
            item: ListItem?,
        ) {
            unsettled += entry
            refused = null
            if (!entry.change.whole && there(item) == null) { // for me it is there: maybe my other phone put it back
                shown = Shown.of(item)
                stale = null
                SLOTS.forEach { others[it] = id(entries.size - 1) }
            }
            landed?.takeIf { (entry.undoes ?: entry.redoes) != it.step }?.let { denied += it.id }
            landed = null
            planned[entry.id] = Shown.of(item.takeUnless { entry.change is HistoryChange.Add })
        }

        /** The item is not there, and all is as [before] that was denied. */
        fun restore(before: Refused) {
            shown = Shown(null)
            others.clear()
            others += before.others
            refused = null
        }

        /**
         * Whether [now] is only the item from before a write that was refused, my last removal of it at the latest. Its
         * time may differ only if it was this phone's estimate, for an earlier write of mine noted here: else my other
         * phone put the same values back (R2-01 and S2-01 of #1824). So may one from before the list was opened, not
         * sent yet then, but that is not known here: a removal after it is then no step.
         */
        fun isBack(now: Shown): Boolean =
            planned.filterKeys { it == landed?.id || it in denied }.any { (id, was) ->
                now == if (now.by == me && !heard && id > planned.keys.min()) was.copy(at = now.at) else was
            }

        /** [item], my copy's, unless the server has it no more. */
        fun there(item: ListItem?): ListItem? {
            if (item == null) heard = true
            val now = Shown.of(item ?: return null)
            if (landed != null && stale == null && isBack(now)) stale = now
            return item.takeUnless { now == stale }
        }

        /**
         * How far in [unsettled] the last snapshot that waited is at least ([look]), two steps for each write; 0 after
         * one that did not wait.
         */
        var reached = 0
    }

    /** What was noted before the write [id] was denied: what others wrote of its item, and the steps [dropped]. */
    private class Refused(
        val id: String,
        val others: Map<ItemField?, String>,
        val dropped: Set<String>,
    )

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
                is HistoryChange.Move -> this
            }

        companion object {
            fun of(item: ListItem?): Shown =
                item?.run { Shown(fields, have, updatedAt, updatedBy) }
                    ?: Shown(null)
        }
    }

    private companion object {
        /** What of an item is written on its own: each field, and null: its have. */
        val SLOTS: List<ItemField?> = ItemField.entries + null

        const val DIGITS = 19

        /** Whether it writes all of the item. */
        val HistoryChange.whole get() = this is HistoryChange.Add || this is HistoryChange.Remove

        /** The id of the step it is of: the change, which its Undo or Redo names. */
        val HistoryEntry.step get() = undoes ?: redoes ?: id

        fun id(number: Int) = number.toString().padStart(DIGITS, '0')
    }
}

/** Notes [move], which is queued, or one that [undoes] or [redoes] a step ([OpenHistory.note]). */
fun OpenHistory.moved(
    move: HandMove,
    undoes: String? = null,
    redoes: String? = null,
): String = note(move.item.id, move.item, move.change, undoes, redoes)
