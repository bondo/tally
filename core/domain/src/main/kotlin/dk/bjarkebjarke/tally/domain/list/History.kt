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
 * about. [base]: the newest `updatedAt` my phone had seen when I made the change, for an edit when its sheet opened,
 * not at Save; an Undo that shows the other version had seen what it read for that; null if none (H3).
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
 * really took. An edit in conflict has two steps, and the next Undo or Redo names the [half] too (M3.md H5); the Undo
 * of [ConflictHalf.Other] shows what [by] wrote, as far as their logs are there. [reverses]: what the next step
 * reverses when that is not [last]'s change. [first]: the edit in conflict.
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

    /** What others wrote from here on stops the step (H4): a half of a conflict also after its Undo and Redo. */
    val since: Instant? get() = (first ?: last).at

    /** What a dropped step is known by: the halves of a conflict can have the same [last]. */
    val key: String get() = if (half == null) last.id else "${last.id} $half"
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
     * [others]: the other members' logs of the list by uid, at least from each edit's base to the edit; null when
     * nobody has looked: then no conflict is found, not with my other phone either, but one that an Undo of mine has
     * shown. What an edit of mine replaced unseen is a step above it, and below that one the step to the value from
     * before both (H5). For M3-11.1.1: what a removal, a late Undo or a late Redo of mine replaced.
     */
    fun stacks(
        entries: Collection<HistoryEntry>,
        dropped: Set<String> = emptySet(),
        others: Map<String, Collection<HistoryEntry>>? = null,
    ): HistoryStacks {
        require(others.orEmpty().keys.none { it.isEmpty() }) { "no uid is empty" }
        val undo = LinkedHashMap<String, HistoryStep>()
        val redo = LinkedHashMap<String, HistoryStep>()
        val undone = mutableSetOf<String>()
        for (entry in entries.sortedWith(ORDER)) {
            val id = entry.undoes ?: entry.redoes ?: entry.id
            val step = HistoryStep(id, entry)
            when {
                entry.undoes != null -> {
                    if (undo.remove(id) != null) {
                        undone += id
                        redo[id] = step
                    }
                }

                entry.redoes != null -> {
                    if (undone.remove(id)) {
                        redo -= id
                        undo[id] = step
                    }
                }

                else -> {
                    undo[id] = step
                    redo.clear()
                }
            }
        }
        val named = entries.mapNotNull { it.undoes ?: it.redoes }
        return HistoryStacks(
            undo.values.filter { it.last.id !in dropped },
            redo.values.filter { it.last.id !in dropped },
            named.toSet() - entries.map { it.id }.toSet(),
        )
    }

    private val ORDER = compareBy<HistoryEntry, Instant?>(nullsLast()) { it.at }.thenBy { it.id }
}

internal operator fun ItemFields.get(field: ItemField): Any? =
    when (field) {
        ItemField.Name -> name
        ItemField.ReleaseYear -> releaseYear
        ItemField.ReReleaseYear -> reReleaseYear
    }
