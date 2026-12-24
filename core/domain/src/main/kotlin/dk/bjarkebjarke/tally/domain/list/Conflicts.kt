package dk.bjarkebjarke.tally.domain.list

/** The half of a conflict that a step, or its Undo or Redo entry, is about (M3.md H5; `step` in H7). */
enum class ConflictHalf {
    /** Between what I wrote and the other version. */
    Other,

    /** Between the other version and the value from before both. */
    Before,
}

/**
 * What an edit or a removal of mine replaced unseen (M3.md H3): the values in [fields] of those it [changed], and the
 * check, [have], if I removed an item whose check was not as I saw it, else null. [mine]: the fields that I had
 * changed myself on another phone, also to the same value; [by]: who wrote the rest, empty when that log is gone.
 */
data class OtherSide(
    val fields: ItemFields,
    val changed: Set<ItemField>,
    val have: Boolean? = null,
    val mine: Set<ItemField> = emptySet(),
    val by: Set<String> = emptySet(),
)

/** The other side of a conflict and the two steps of its Undo (M3.md H3, H5). */
internal object Conflicts {
    /**
     * What [write], an entry of mine, replaced unseen, by [log], all known entries of its item in order, each with its
     * writer's uid, null for mine: what the last entries between its base and it left. Null: nothing. A value other
     * than the one I saw, after an Undo or Redo also the same one if someone else wrote it; never the one [write] left.
     * A write without an entry (an older app version) is not a conflict. When their log is gone, my Undo that showed
     * their version says what it was.
     */
    fun otherSide(
        write: HistoryEntry,
        log: List<Pair<String?, HistoryEntry>>,
    ): OtherSide? {
        val change = write.change
        val seen =
            when (change) {
                is HistoryChange.Edit -> ItemValues(change.before, have = false, createdAt = null)
                is HistoryChange.Remove -> change.item
                else -> null
            } ?: return null
        val unseen = log.takeWhile { it.second !== write }.filterNot { it.second.seenBy(write) }
        val now = unseen.fold(seen) { item, (_, entry) -> item.after(entry.change) }
        val writers = unseen.flatMap { (uid, entry) -> entry.change.written().map { it to uid } }.toMap()
        val shown = log.map { it.second }.find { it.undoes == write.id && it.half == ConflictHalf.Other }?.change

        val wrote = change.written().filterNotNull().filter { it in writers }
        val differ = wrote.filter { now.fields[it] != seen.fields[it] }.toSet()
        val all = write.countsAll(differ.isNotEmpty() || shown != null)
        val found = differ + wrote.filter { all && writers[it] != null }
        val changed = found.filter { change !is HistoryChange.Edit || now.fields[it] != change.after[it] }.toSet()
        val have = now.have.takeIf { change is HistoryChange.Remove && it != seen.have }
        val by = (changed + setOfNotNull(have).map { null }).mapNotNull { writers[it] }.toSet()
        val mine = differ.filter { writers[it] == null }.toSet()
        return if (changed.isNotEmpty() || mine.isNotEmpty() || have != null) {
            OtherSide(now.fields, changed, have, mine, by)
        } else {
            shown?.leaves()?.let { OtherSide(it, shown.written().filterNotNull().toSet()) }
        }
    }

    private fun HistoryEntry.seenBy(write: HistoryEntry) = at != null && write.base != null && at <= write.base

    /**
     * Whether all that others wrote counts, also a value like the one I saw: for an Undo or Redo, and for a removal
     * once [any] of it counts, as the item comes back as a whole.
     */
    private fun HistoryEntry.countsAll(any: Boolean) =
        undoes != null || redoes != null || (change is HistoryChange.Remove && any)

    /**
     * The step whose Undo shows [side], which [write] replaced, on the item that my [last] entry about it left as
     * [left]. Once a removal is undone without them, the check is shown only when no name or year is.
     */
    fun other(
        write: HistoryEntry,
        side: OtherSide,
        last: HistoryEntry,
        left: ItemValues,
    ): HistoryStep {
        val theirs = left.fields.with(side.changed, side.fields)
        val change =
            when {
                last.change is HistoryChange.Remove -> {
                    last.change.copy(item = left.copy(fields = theirs, have = side.have ?: left.have))
                }

                side.changed.isEmpty() && side.have == !left.have -> {
                    HistoryChange.SetHave(left.have)
                }

                else -> {
                    HistoryChange.Edit(theirs, left.fields)
                }
            }
        return HistoryStep(write.id, last, ConflictHalf.Other, change, write, side.by)
    }

    /**
     * The step below it, whose Undo gives the values from before both once [side] is shown: the fields of [edit]
     * without a conflict and those that someone else wrote. What I wrote myself has its own step.
     */
    fun before(
        write: HistoryEntry,
        edit: HistoryChange.Edit,
        side: OtherSide,
    ): HistoryStep {
        val after = edit.after.with(side.changed, side.fields)
        val change = HistoryChange.Edit(edit.before.with(side.mine, after), after)
        return HistoryStep(write.id, write, ConflictHalf.Before, change)
    }
}

/** What this change wrote; null is the check. */
internal fun HistoryChange.written(): Set<ItemField?> =
    when (this) {
        is HistoryChange.Edit -> fields
        is HistoryChange.SetHave -> setOf(null)
        is HistoryChange.Add, is HistoryChange.Remove -> ItemField.entries.toSet() + null
    }

/** The name and years this change left, for an edit only those it wrote; null: none. */
internal fun HistoryChange.leaves(): ItemFields? =
    (this as? HistoryChange.Edit)?.after ?: (this as? HistoryChange.Add)?.item?.fields

/** This item after [change]; after a removal as it was removed. */
internal fun ItemValues.after(change: HistoryChange): ItemValues =
    when (change) {
        is HistoryChange.Edit -> copy(fields = fields.with(change.fields, change.after))
        is HistoryChange.SetHave -> copy(have = change.have)
        is HistoryChange.Add -> change.item
        is HistoryChange.Remove -> change.item
    }
