package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/** An item's values as an add or a removal keeps them (M3.md H7); [createdAt] null: the server has not set it yet. */
data class ItemValues(
    val fields: ItemFields,
    val have: Boolean,
    val createdAt: Instant?,
)

/** What one entry of a person's log did to its item (M3.md H7), with the values as the item stores them. */
sealed interface HistoryChange {
    data class Add(
        val item: ItemValues,
    ) : HistoryChange

    /** [mine]: I added the removed item, so I am its adder again when it comes back (H8). */
    data class Remove(
        val item: ItemValues,
        val mine: Boolean,
    ) : HistoryChange

    /** An edit of the [fields] in which [before] and [after] differ; only the values of those mean anything. */
    data class Edit(
        val before: ItemFields,
        val after: ItemFields,
    ) : HistoryChange {
        val fields: Set<ItemField> get() = ItemField.entries.filter { before[it] != after[it] }.toSet()
    }

    /** A tick or untick; the value before is the other one. */
    data class SetHave(
        val have: Boolean,
    ) : HistoryChange
}

/**
 * One entry of a person's log (M3.md H2, H7). [id] starts with the phone's running number at a fixed width, as ids are
 * ordered as text. [at] is the server's time, null only while the server has not confirmed the entry. An Undo or Redo
 * names the change it [undoes] or [redoes], one of the two ([undoes] if both), and of a conflict the [half] it is
 * about. [base]: the newest `updatedAt` my phone had seen when I made the change, null if none (H3).
 */
data class HistoryEntry(
    val id: String,
    val at: Instant?,
    val itemId: String,
    val change: HistoryChange,
    val undoes: String? = null,
    val redoes: String? = null,
    val base: Instant? = null,
    val half: ConflictHalf? = null,
)

/**
 * A change of mine that Undo can take back or Redo put on again: [id], the change's entry, which the next Undo or Redo
 * names, and [last], the entry that wrote it last (the change, its Undo or its Redo; of two Undos or two Redos in a
 * row the first, as only that one counts): the next step reverses that one, so a Redo puts back only what the Undo
 * really took. A conflict has two steps, which the next Undo or Redo names with their [half] (H5): the one of
 * [ConflictHalf.Other] shows what [by] wrote. [reverses]: what the next step reverses when that is not [last]'s
 * change. [first]: the change in conflict, as what others
 * wrote since then stops the step (H4), not only since [last].
 */
data class HistoryStep(
    val id: String,
    val last: HistoryEntry,
    val half: ConflictHalf? = null,
    val reverses: HistoryChange? = null,
    val first: HistoryEntry? = null,
    val by: Set<String> = emptySet(),
) {
    val change: HistoryChange get() = reverses ?: last.change
    val since: Instant? get() = (first ?: last).at

    /** What a dropped step is known by; for a whole change, till a newer entry of mine writes it again. */
    val key: String get() = if (half == null || reverses == null) last.id else "$id $half"
}

/**
 * What Undo and Redo do next: the last of [undo] and of [redo]; empty: the button is off. [unknown]: the changes that
 * an Undo or Redo names and that are not among the entries, so older ones must be read before the stacks are right.
 * Such a change may be nowhere, when the server refused it but not its Undo: once the whole log is read, there is
 * nothing more to read for it, and the stacks leave it out.
 * From the newest entries of a longer log with nothing unknown, [redo] and the last of [undo] are right, but an empty
 * [undo] says only that older entries must be read.
 */
data class HistoryStacks(
    val undo: List<HistoryStep>,
    val redo: List<HistoryStep>,
    val unknown: Set<String>,
)

/** Undo and Redo of one person's own changes in one list, from their log (M3.md H1, H2). */
object History {
    /**
     * The two stacks after my [entries], given in any order, each once: folded by time, then id, those the server has
     * not confirmed last (H2, H7). A change goes on the undo stack and ends the redo; its Undo moves it to the redo
     * stack, its Redo back. A second Undo or Redo of the same change counts once, and one that names no known change
     * does nothing. A Redo that lands after a new change ended the redo still puts its change back on the undo stack,
     * as it wrote the item. [dropped]: the [HistoryStep.key]s of the steps with nothing left to take back (H4), left
     * out till a newer entry of mine that counts (not a second Undo or Redo) writes the change again.
     *
     * [others]: the other members' logs of the list by uid, at least from each entry's base to the entry; null when
     * nobody has looked: then no conflict is found, not with my other phone either. What a write of mine replaced
     * unseen is a step above it, shown first, and stays there till an Undo has written it (H5): an Undo or Redo made
     * before it was seen does not use it up. Below it, an edit's step gives the value from before both.
     */
    fun stacks(
        entries: Collection<HistoryEntry>,
        dropped: Set<String> = emptySet(),
        others: Map<String, Collection<HistoryEntry>>? = null,
    ): HistoryStacks {
        val fold = StackFold(entries.sortedWith(ORDER), others)
        val shown = { step: HistoryStep -> step.key !in dropped && step.change.written().isNotEmpty() }
        val named = entries.mapNotNull { it.undoes ?: it.redoes }
        return HistoryStacks(
            fold.undo().filter(shown),
            fold.redo().filter(shown),
            named.toSet() - entries.map { it.id }.toSet(),
        )
    }
}

/** [mine], my entries in order, folded into the two stacks. */
private class StackFold(
    private val mine: List<HistoryEntry>,
    private val others: Map<String, Collection<HistoryEntry>>?,
) {
    private val logs =
        (others.orEmpty().flatMap { (uid, log) -> log.map { uid to it } } + mine.map { null to it })
            .sortedWith(compareBy(ORDER) { it.second })
            .groupBy { it.second.itemId }
    private val places = mine.withIndex().associate { (place, entry) -> entry.id to place }
    private val sides = mutableMapOf<String, OtherSide>()

    /** What each step of the other version on the undo stack has yet to show. */
    private val shows = mutableMapOf<Key, OtherSide>()

    /** My last entry about each item, and the item as my entries left it: only the values they wrote mean anything. */
    private val last = mine.associateBy { it.itemId }
    private val left = mutableMapOf<String, ItemValues>()
    private val undo = LinkedHashMap<Key, HistoryStep>()
    private val redo = LinkedHashMap<Key, HistoryStep>()

    /** Every step so far, whether its change stands or is undone. */
    private val stands = mutableMapOf<Key, Boolean>()

    init {
        mine.forEach(::add)
    }

    /** The undo stack; what showing the other version writes follows from my last entry about the item. */
    fun undo(): List<HistoryStep> =
        undo.map { (key, step) ->
            val item = step.last.itemId
            val write = mine[places.getValue(key.id)]
            shows[key]?.let { Conflicts.other(write, it, last.getValue(item), left.getValue(item)) } ?: step
        }

    fun redo(): List<HistoryStep> = redo.values.toList()

    private fun add(entry: HistoryEntry) {
        val side = others?.let { Conflicts.otherSide(entry, logs.getValue(entry.itemId)) }
        val unknown = ItemValues(entry.change.leaves() ?: ItemFields(""), have = false, createdAt = null)
        left[entry.itemId] = (left[entry.itemId] ?: unknown).after(entry.change)
        val key = key(entry)
        val first = places[key.id]?.let(mine::get).takeIf { key.half != null }
        val step = HistoryStep(key.id, entry, key.half, first = first)
        when {
            entry.undoes != null -> if (stands[key] == true || key in undo) undone(key, step)
            entry.redoes != null -> if (stands[key] == false) redone(key, step)
            else -> changed(key, step, side)
        }
        if (side != null) {
            sides[entry.id] = side
            stands[Key(entry.id, null)] = true
            val other = Key(entry.id, ConflictHalf.Other)
            stands[other] = true
            show(other, step, side)
        }
    }

    /**
     * The step [entry] is about. An Undo that was to show the other version, but landed on a newer one, counts as an
     * Undo of my change made before that one was seen, and so does its Redo.
     */
    private fun key(entry: HistoryEntry): Key {
        val id = entry.undoes ?: entry.redoes ?: entry.id
        val side = sides[id].takeIf { entry.half == ConflictHalf.Other }
        val early =
            when {
                side == null -> false
                entry.undoes == null -> stands[Key(id, entry.half)] == true
                else -> side.changed.isNotEmpty() && missing(side, entry) == side.changed
            }
        return Key(id, entry.half.takeIf { !early })
    }

    /** The fields of [side] whose values are not on the item as I leave it with [entry]. */
    private fun missing(
        side: OtherSide,
        entry: HistoryEntry,
    ): Set<ItemField> {
        val now = left.getValue(entry.itemId).fields
        return side.changed.filter { now[it] != side.fields[it] }.toSet()
    }

    private fun put(
        key: Key,
        step: HistoryStep,
    ) {
        stands[key] = true
        undo[key] = step
    }

    private fun changed(
        key: Key,
        step: HistoryStep,
        side: OtherSide?,
    ) {
        redo.clear()
        val edit = step.change as? HistoryChange.Edit
        when {
            side == null -> put(key, step)
            edit != null -> put(Key(key.id, ConflictHalf.Before), Conflicts.before(step.last, edit, side))
        }
    }

    /** A step is undone; that of the other version stays for the fields it did not show. */
    private fun undone(
        key: Key,
        step: HistoryStep,
    ) {
        stands[key] = false
        redo[key] = step
        undo -= key
        val side = sides[key.id].takeIf { key.half == ConflictHalf.Other } ?: return
        val hidden = missing(side, step.last)
        if (hidden.isNotEmpty()) show(key, step, side.copy(changed = hidden))
    }

    private fun show(
        key: Key,
        step: HistoryStep,
        side: OtherSide,
    ) {
        undo[key] = step
        shows[key] = side
    }

    /**
     * A change of mine is there again, below what my writes since it replaced unseen: that is shown first, and what
     * someone else wrote of it is not mine to take back (H4). A conflict that is not shown yet has its own steps.
     */
    private fun redone(
        key: Key,
        step: HistoryStep,
    ) {
        stands[key] = true
        redo -= key
        if (key.half == ConflictHalf.Other) sides[key.id]?.let { shows[key] = it }
        if (key.half == null && Key(key.id, ConflictHalf.Other) in undo) return
        val since =
            undo.filter { (other, own) ->
                val later = places.getValue(other.id) > places.getValue(key.id)
                other.half == ConflictHalf.Other && own.last.itemId == step.last.itemId && later
            }
        val theirs = since.keys.map { sides.getValue(it.id) }.flatMap { it.changed - it.mine }
        val edit = step.change as? HistoryChange.Edit
        val left = edit?.copy(before = edit.before.with(theirs, edit.after))
        undo[key] = step.copy(reverses = left.takeIf { theirs.isNotEmpty() })
        undo -= since.keys
        undo += since
    }

    private data class Key(
        val id: String,
        val half: ConflictHalf?,
    )
}

/** The order of entries: by time, those not confirmed last, then id (H2, H7). */
internal val ORDER = compareBy<HistoryEntry, Instant?>(nullsLast()) { it.at }.thenBy { it.id }

internal operator fun ItemFields.get(field: ItemField): Any? =
    when (field) {
        ItemField.Name -> name
        ItemField.ReleaseYear -> releaseYear
        ItemField.ReReleaseYear -> reReleaseYear
    }
