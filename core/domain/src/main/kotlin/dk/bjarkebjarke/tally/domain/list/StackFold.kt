package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.Conflicts.saw

/**
 * [mine], my entries in order, folded into the two stacks of [History.stacks]. An edit in conflict has two steps on the
 * undo stack, [ConflictHalf.Other] above [ConflictHalf.Before] (M3.md H5), and is still one change for an Undo or Redo
 * without a half, made before my phone had seen the other version: that one leaves the two steps where they are.
 * A removal in conflict has only the first. What a late Undo or Redo of mine replaced is for M3-11.1.3.
 */
internal class StackFold(
    private val mine: List<HistoryEntry>,
    private val others: Map<String, Collection<HistoryEntry>>?,
) {
    private val logs =
        (others.orEmpty().flatMap { (uid, log) -> log.map { uid to it } } + mine.map { null to it })
            .sortedWith(compareBy(History.ORDER) { it.second })
            .groupBy { it.second.itemId }

    /** The writes whose other version an Undo of mine has shown: my own log says so, also when nobody has looked. */
    private val shown = mine.filter { it.half == ConflictHalf.Other }.mapNotNull { it.undoes }.toSet()
    private val conflicts = mutableMapOf<String, Conflict>()

    /** Each item as my entries left it; only the values that they wrote mean anything. */
    private val left = mutableMapOf<String, ItemValues>()
    private val latest = mine.associateBy { it.itemId }

    /** My last entry so far that wrote each field of each item. */
    private val last = mutableMapOf<Pair<String, ItemField?>, HistoryEntry>()
    private val undoable = LinkedHashMap<Key, HistoryStep>()

    /** Has a step twice when one Undo showed a part of the other version and the next one the rest. */
    private val redoable = mutableListOf<Pair<Key, HistoryStep>>()

    /** Whether each change, or half of a conflict, stands or is undone. */
    private val stands = mutableMapOf<Key, Boolean>()

    /** What others wrote from this entry on stops a change (H4): the change, or its last Redo without a half. */
    private val from = mutableMapOf<String, HistoryEntry>()

    /** The changes in conflict that an Undo took back which was to show the other version, till a Redo. */
    private val early = mutableSetOf<String>()

    init {
        mine.forEach(::add)
    }

    /**
     * What the steps of a conflict write follows from the item as I left it, also after an Undo without a half. But the
     * lower one, once it was put on again, reverses what that Redo wrote.
     */
    val undo: List<HistoryStep>
        get() =
            undoable.flatMap { (key, step) ->
                val conflict = conflicts[key.id].takeIf { key.half != null } ?: return@flatMap listOf(step)
                val now = left.getValue(step.last.itemId)
                if (key.half == ConflictHalf.Other) {
                    val gone = latest[step.last.itemId]?.change as? HistoryChange.Remove
                    conflict.other(now, gone).map { step.copy(reverses = it, by = conflict.side.by) }
                } else {
                    val before = conflict.before(now.fields).takeIf { step.last.half != ConflictHalf.Before }
                    listOf(step.copy(reverses = before))
                }
            }

    val redo: List<HistoryStep> get() = redoable.map { it.second }

    private fun add(entry: HistoryEntry) {
        val change = entry.change
        val start = ItemValues((change as? HistoryChange.Edit)?.after ?: ItemFields(""), have = false, createdAt = null)
        val id = entry.undoes ?: entry.redoes ?: entry.id
        if (id == entry.id) forget(entry)
        left[entry.itemId] = (left[entry.itemId] ?: start).after(change)
        change.written().forEach { last[entry.itemId to it] = entry }
        val conflict = conflicts[id]
        val rest = conflict?.rest(entry, left.getValue(entry.itemId), logs.getValue(entry.itemId)).orEmpty()
        val key = key(id, entry, rest)
        val half = if (conflict == null) entry.half else key.half
        val step = HistoryStep(id, entry, half, first = from[id].takeIf { half != null })
        when {
            entry.undoes != null -> undone(key, step, rest)
            entry.redoes != null -> if (stands[key] == false) redone(key, step)
            else -> changed(key, step)
        }
    }

    /**
     * The step of [id] that [entry] is about. An Undo that was to show the other version but showed nothing of it, as
     * my phone had not seen the last one, counts as one without a half, and so does its Redo.
     */
    private fun key(
        id: String,
        entry: HistoryEntry,
        rest: Set<ItemField?>,
    ): Key {
        // No conflict found (her log is gone, or nobody looked): a half stands for the edit, which is one step then.
        val conflict = conflicts[id] ?: return Key(id, null)
        val other = Key(id, ConflictHalf.Other)
        val none = stands[other] == true && rest == conflict.shows
        val early = if (entry.undoes == null) id in early else none
        return Key(id, entry.half.takeIf { it != other.half || !early })
    }

    /** An Undo of [key]; its step stays while there is a [rest] to show. A second one that shows no more is nothing. */
    private fun undone(
        key: Key,
        step: HistoryStep,
        rest: Set<ItemField?>,
    ) {
        if (stands[key] != true && (key !in undoable || rest == conflicts[key.id]?.shows)) return
        stands[key] = false
        if (key.half == null && step.last.half == ConflictHalf.Other) early += key.id
        redoable += key to step
        conflicts[key.id]?.undone(key.half, step.last.change.written(), rest)
        if (key.half == ConflictHalf.Other && rest.isNotEmpty()) undoable[key] = step else undoable -= key
    }

    /**
     * A Redo without a half, made before the other version was shown, makes the edit my newest change again, and so its
     * two steps; the one that shows the other version stays dropped if it was, unless the Redo wrote some of it (H4).
     */
    private fun redone(
        key: Key,
        step: HistoryStep,
    ) {
        redoable.indexOfLast { it.first == key }.takeIf { it >= 0 }?.let(redoable::removeAt)
        stands[key] = redoable.none { it.first == key }
        val (redo, conflict) = step.last to conflicts[key.id]
        val wrote = redo.change.written()
        if (key.half == null) {
            val others = logs.getValue(redo.itemId).filter { it.first != null }.map { it.second }
            val since = others.filter { History.ORDER.compare(it, from.getValue(key.id)) > 0 }
            conflict?.replaced(since.flatMap { it.change.written() }.toSet())
            from[key.id] = redo
            early -= key.id
        }
        conflict?.redone(key.half, wrote)
        if (key.half != null || conflict == null || Key(key.id, ConflictHalf.Other) !in undoable) {
            undoable[key] = step
            return
        }
        val halves = undoable.filterKeys { it.id == key.id }
        undoable -= halves.keys
        val whole = redo.change is HistoryChange.Remove || wrote.any { it in conflict.shows }
        for ((of, old) in halves) {
            val again = whole || of.half == ConflictHalf.Before
            undoable[of] = if (again) step.copy(half = of.half) else old
        }
    }

    /**
     * [entry], made when my phone had seen my last write of a field, found another value there than I left: someone
     * wrote it without an entry. Theirs replaced the other version of that field too, if I had not been shown that yet,
     * so no step shows it (H4). If I had, the step below still starts from it: it is what I left.
     */
    private fun forget(entry: HistoryEntry) {
        val seen =
            when (val change = entry.change) {
                is HistoryChange.Edit -> change.before
                is HistoryChange.Remove -> change.item.fields
                else -> null
            }
        val now = left[entry.itemId]?.fields
        if (seen == null || now == null) return
        val theirs =
            entry.change
                .written()
                .filterNotNull()
                .filter { seen[it] != now[it] && last[entry.itemId to it]?.let { mine -> entry.saw(mine) } == true }
                .toSet()
        conflicts.values.filter { it.write.itemId == entry.itemId }.forEach { it.replaced(theirs) }
    }

    /** A new change of mine: one step, or those of a conflict. */
    private fun changed(
        key: Key,
        step: HistoryStep,
    ) {
        val entry = step.last
        val looked = others != null || key.id in shown
        val side = if (looked) Conflicts.otherSide(entry, logs.getValue(entry.itemId)) else null
        redoable.clear()
        stands[key] = true
        from[key.id] = entry
        if (side == null) {
            undoable[key] = step
            return
        }
        conflicts[key.id] = Conflict(entry, side)
        val before = ConflictHalf.Before.takeIf { entry.change is HistoryChange.Edit }
        for (half in listOfNotNull(before, ConflictHalf.Other)) {
            stands[Key(key.id, half)] = true
            undoable[Key(key.id, half)] = step.copy(half = half)
        }
    }

    private data class Key(
        val id: String,
        val half: ConflictHalf?,
    )
}

/** What my [write], an edit or a removal, replaced unseen, and how far my Undos have shown that. */
private class Conflict(
    val write: HistoryEntry,
    side: OtherSide,
) {
    var side = side
        private set

    /** What of it no Undo of mine has shown yet; null is the check. */
    var shows = side.theirs
        private set

    /** The fields of the other version that an Undo of mine has put on the list, till its Redo. */
    private var put = emptySet<ItemField?>()

    /** The fields that the edit, or its last Redo without a half, wrote; none after such an Undo. */
    private var there = (write.change as? HistoryChange.Edit)?.fields.orEmpty()

    /**
     * What the step that shows the other version reverses on the item as I [left] it. After my [removal] it brings the
     * item back; when an early Undo did that, the check is one more step below, as one write cannot do both.
     */
    fun other(
        left: ItemValues,
        removal: HistoryChange.Remove?,
    ): List<HistoryChange> {
        val fields = left.fields.with(shows.filterNotNull(), side.fields)
        val have = if (null in shows) side.item.have else left.have
        if (removal != null && write.change is HistoryChange.Remove) {
            return listOf(removal.copy(item = left.copy(fields = fields, have = have)))
        }
        val check = HistoryChange.SetHave(left.have).takeIf { have != left.have }
        return listOfNotNull(check, HistoryChange.Edit(fields, left.fields))
    }

    /** What the step below reverses: the other version as far as I put that on the list, else what I [left] (H4). */
    fun before(left: ItemFields): HistoryChange.Edit {
        val now = side.copy(fields = left.with(put.filterNotNull(), side.fields))
        return Conflicts.before(write.change as HistoryChange.Edit, now, there)
    }

    /**
     * What [undo], which left the item as [now], does not show yet: what my phone had not seen when I made it, and
     * after an edit the check, as one write cannot do both.
     */
    fun rest(
        undo: HistoryEntry,
        now: ItemValues,
        log: List<Pair<String?, HistoryEntry>>,
    ): Set<ItemField?> {
        val (wrote, unseen) = undo.change.written() to log.map { it.second }.filterNot { undo.saw(it) }
        return shows
            .filter { field ->
                val later = field == null || unseen.any { field in it.change.written() }
                if (field in wrote) now[field] != side.item[field] else later
            }.toSet()
    }

    /** An Undo about [half] [wrote] something and leaves [rest] to show. */
    fun undone(
        half: ConflictHalf?,
        wrote: Set<ItemField?>,
        rest: Set<ItemField?>,
    ) {
        if (half == null) there = emptySet()
        if (half != ConflictHalf.Other) return
        put += wrote - rest
        shows = rest
    }

    /** A Redo about [half] [wrote] something. */
    fun redone(
        half: ConflictHalf?,
        wrote: Set<ItemField?>,
    ) {
        if (half == null) there = wrote.filterNotNull().toSet()
        if (half != ConflictHalf.Other) return
        put -= wrote
        shows = side.theirs
    }

    /** Someone wrote [fields] after the other version: that is not shown any more, if it was not yet. */
    fun replaced(fields: Set<ItemField?>) {
        val gone = fields - put
        side = side.copy(changed = side.changed.filter { it !in gone }.toSet())
        shows -= gone
    }
}
