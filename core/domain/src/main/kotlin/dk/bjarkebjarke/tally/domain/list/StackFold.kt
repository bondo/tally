package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.Conflicts.saw

/**
 * [mine], my entries in order, folded into the two stacks of [History.stacks]. An edit in conflict has two steps on the
 * undo stack, [ConflictHalf.Other] above [ConflictHalf.Before] (M3.md H5), and is still one change for an Undo or Redo
 * without a half, made before my phone had seen the other version: that one leaves the two steps where they are.
 */
internal class StackFold(
    private val mine: List<HistoryEntry>,
    private val others: Map<String, Collection<HistoryEntry>>?,
) {
    private val logs =
        (others.orEmpty().flatMap { (uid, log) -> log.map { uid to it } } + mine.map { null to it })
            .sortedWith(compareBy(History.ORDER) { it.second })
            .groupBy { it.second.itemId }
    private val byId = mine.associateBy { it.id }

    /** The edits whose other version an Undo of mine has shown: my own log says so, also when nobody has looked. */
    private val shown = mine.filter { it.half == ConflictHalf.Other }.mapNotNull { it.undoes }.toSet()
    private val sides = mutableMapOf<String, OtherSide>()

    /** Each item as my entries left it; only the values that they wrote mean anything. */
    private val left = mutableMapOf<String, ItemValues>()

    /** My last entry so far that wrote each field of each item. */
    private val last = mutableMapOf<Pair<String, ItemField?>, HistoryEntry>()
    private val undoable = LinkedHashMap<Key, HistoryStep>()
    private val redoable = LinkedHashMap<Key, HistoryStep>()

    /** Whether each change, or half of a conflict, stands or is undone. */
    private val stands = mutableMapOf<Key, Boolean>()

    /** The fields that each edit in conflict, or its last Redo without a half, wrote; none after such an Undo. */
    private val there = mutableMapOf<String, Set<ItemField>>()

    /** The fields of the other version of each edit that an Undo of mine has put on the list, till its Redo. */
    private val put = mutableMapOf<String, Set<ItemField>>()

    init {
        mine.forEach(::add)
    }

    /**
     * What the steps of a conflict write follows from the item as I left it, also after an Undo without a half. But the
     * lower one, once it was put on again, reverses what that Redo wrote.
     */
    val undo: List<HistoryStep>
        get() =
            undoable.map { (key, step) ->
                val side = sides[key.id].takeIf { key.half != null } ?: return@map step
                val now = left.getValue(step.last.itemId).fields
                val edit = byId.getValue(key.id).change as HistoryChange.Edit
                when {
                    key.half == ConflictHalf.Other -> step.copy(reverses = Conflicts.other(now, side), by = side.by)
                    step.last.half == ConflictHalf.Before -> step
                    else -> step.copy(reverses = Conflicts.before(edit, put(key.id, now), there.getValue(key.id)))
                }
            }

    val redo: List<HistoryStep> get() = redoable.values.toList()

    /** The other version of the edit [id] as far as I put it on the list, else what I [left] there (H4). */
    private fun put(
        id: String,
        left: ItemFields,
    ) = sides.getValue(id).let { it.copy(fields = left.with(put[id].orEmpty(), it.fields)) }

    /** An Undo or Redo about [key] leaves [mine] of my edit on the list, or [theirs] of the other version. */
    private fun leaves(
        key: Key,
        mine: Set<ItemField>,
        theirs: Set<ItemField>,
    ) {
        when (key.half) {
            null -> there[key.id] = mine
            ConflictHalf.Other -> put[key.id] = theirs
            ConflictHalf.Before -> Unit
        }
    }

    private fun add(entry: HistoryEntry) {
        val change = entry.change
        val start = ItemValues((change as? HistoryChange.Edit)?.after ?: ItemFields(""), have = false, createdAt = null)
        val id = entry.undoes ?: entry.redoes ?: entry.id
        if (id == entry.id) forget(entry)
        left[entry.itemId] = (left[entry.itemId] ?: start).after(change)
        change.written().forEach { last[entry.itemId to it] = entry }
        val wrote = change.written().filterNotNull().toSet()
        // No conflict found (her log is gone, or nobody looked): a half stands for the edit, which is one step then.
        val key = Key(id, entry.half.takeIf { id in sides })
        val step = HistoryStep(id, entry, entry.half, first = byId[id].takeIf { entry.half != null })
        when {
            entry.undoes != null -> {
                if (stands[key] == true) {
                    stands[key] = false
                    leaves(key, mine = emptySet(), theirs = wrote)
                    undoable -= key
                    redoable[key] = step
                }
            }

            entry.redoes != null -> {
                if (stands[key] == false) {
                    stands[key] = true
                    leaves(key, mine = wrote, theirs = emptySet())
                    redoable -= key
                    redone(key, step)
                }
            }

            else -> {
                redoable.clear()
                changed(key, step)
            }
        }
    }

    /**
     * A Redo without a half, made before the other version was shown, makes the edit my newest change again, and so its
     * two steps; the one that shows the other version stays dropped if it was, unless the Redo wrote some of it (H4).
     */
    private fun redone(
        key: Key,
        step: HistoryStep,
    ) {
        if (key.half != null || Key(key.id, ConflictHalf.Other) !in undoable) {
            undoable[key] = step
            return
        }
        val halves = undoable.filterKeys { it.id == key.id }
        undoable -= halves.keys
        val wrote =
            step.last.change
                .written()
                .any { it in sides.getValue(key.id).changed }
        for ((of, old) in halves) {
            val again = wrote || of.half == ConflictHalf.Before
            undoable[of] = if (again) step.copy(half = of.half, first = byId[key.id]) else old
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
        for ((id, side) in sides) {
            val shows = byId.getValue(id).itemId == entry.itemId && stands[Key(id, ConflictHalf.Other)] == true
            if (shows) sides[id] = side.copy(changed = side.changed - theirs)
        }
    }

    /** A new change of mine: one step, or the two of a conflict. Those of a removal come with M3-11.1.1. */
    private fun changed(
        key: Key,
        step: HistoryStep,
    ) {
        val (entry, edit) = step.last to step.last.change as? HistoryChange.Edit
        val looked = edit != null && (others != null || key.id in shown)
        val side = if (looked) Conflicts.otherSide(entry, logs.getValue(entry.itemId)) else null
        stands[key] = true
        if (edit == null || side == null) {
            undoable[key] = step
            return
        }
        sides[key.id] = side
        there[key.id] = edit.fields
        for (half in listOf(ConflictHalf.Before, ConflictHalf.Other)) {
            stands[Key(key.id, half)] = true
            undoable[Key(key.id, half)] = step.copy(half = half)
        }
    }

    private data class Key(
        val id: String,
        val half: ConflictHalf?,
    )
}
