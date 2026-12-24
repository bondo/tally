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
 * changed myself on another phone, also to the same value; [by]: the uids of who else wrote the rest and the check, as
 * far as their logs are still there.
 */
data class OtherSide(
    val fields: ItemFields,
    val changed: Set<ItemField>,
    val have: Boolean? = null,
    val mine: Set<ItemField> = emptySet(),
    val by: Set<String> = emptySet(),
)

/** The other side of a conflict (M3.md H3); M3-11.1 makes the two steps of its Undo from it (H5). */
internal object Conflicts {
    /**
     * What [write], an entry of mine, replaced unseen, by [log], all known entries of its item in order, each with its
     * writer's uid, null for mine: what the last entries between its base and it left. Null: nothing. A value other
     * than the one I saw, after an Undo or Redo also the same one if someone else wrote it; never the one [write] left.
     * A write without an entry (an older app version) is not a conflict. When their log is gone, or a part of it, my
     * Undo that showed their version says what it was.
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
        val unseen = unseen(write, log)
        val now = unseen.fold(seen) { item, (_, entry) -> item.after(entry.change) }
        val writers = unseen.flatMap { (uid, entry) -> entry.change.written().map { it to uid } }.toMap()

        val wrote = change.written().filterNotNull().filter { it in writers }
        val differ = wrote.filter { now.fields[it] != seen.fields[it] }.toSet()
        val theirs = wrote.filter { writers[it] != null }
        // An item comes back as a whole. What I have been shown, or took back, may be as I saw it at first.
        val whole = change is HistoryChange.Remove && differ.any { it in theirs }
        val all = whole || unseen.any { it.first == GONE } || write.undoes != null || write.redoes != null
        val found = if (all) differ + theirs else differ
        val changed = found.filter { change !is HistoryChange.Edit || now.fields[it] != change.after[it] }.toSet()
        val have = now.have.takeIf { change is HistoryChange.Remove && it != seen.have }
        val mine = differ.filter { writers[it] == null }.toSet()
        val by = (changed + setOfNotNull(have).map { null }).mapNotNull { writers[it] }.toSet() - GONE
        return OtherSide(now.fields, changed, have, mine, by)
            .takeIf { changed.isNotEmpty() || mine.isNotEmpty() || have != null }
    }

    /**
     * The entries of [log] that landed before [write] and that my phone had not seen when I made it. First, so that
     * what is left of their logs says more, my Undo that showed their version, as written by [GONE].
     */
    private fun unseen(
        write: HistoryEntry,
        log: List<Pair<String?, HistoryEntry>>,
    ): List<Pair<String?, HistoryEntry>> {
        val shown = log.find { (_, entry) -> entry.undoes == write.id && entry.half == ConflictHalf.Other }
        val before = log.takeWhile { (uid, entry) -> uid != null || entry.id != write.id }
        return listOfNotNull(shown?.copy(first = GONE)) +
            before.filterNot { (_, entry) -> entry.at != null && write.base != null && entry.at <= write.base }
    }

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

    /** Stands for who wrote what only my Undo still shows; no uid is empty. */
    private const val GONE = ""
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
