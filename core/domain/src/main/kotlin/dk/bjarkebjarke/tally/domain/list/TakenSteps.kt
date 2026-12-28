package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.Conflicts.saw

/** The steps that an Undo of my add took off with it, each by its change; [mine]: my entries in order. */
internal class TakenSteps(
    mine: List<HistoryEntry>,
) {
    private val order = mine.map { it.id }
    val steps = LinkedHashMap<String, Pair<HistoryStep, HistoryEntry>>()

    /**
     * The steps that stand again before [entry], an Undo or Redo of [id] by a phone that did not know that my add had
     * been undone and redone since, which left the [item]: the change itself, which was still there for it, and below
     * that the last older one with a value that this Undo puts back or this Redo starts from, with all below that one.
     */
    fun back(
        id: String,
        entry: HistoryEntry,
        item: ItemValues,
    ): List<HistoryStep> {
        if (id == entry.id) return emptyList()
        val (at, change) = order.indexOf(id) to entry.change
        val under =
            when {
                entry.undoes != null -> item
                change is HistoryChange.Edit -> item.copy(fields = item.fields.with(change.fields, change.before))
                change is HistoryChange.SetHave -> item.copy(have = !change.have)
                else -> item
            }
        val unseen =
            steps.values
                .filter { (step, undo) -> step.last.itemId == entry.itemId && !entry.saw(undo) }
                .map { it.first }
        val older =
            unseen.indexOfLast { step ->
                val wrote = step.change.written().intersect(change.written())
                order.indexOf(step.id) < at && wrote.any { under[it] == under.after(step.change)[it] }
            }
        val back = unseen.take(older + 1) + unseen.drop(older + 1).filter { it.id == id }
        steps -= back.map { it.id }.toSet()
        return back
    }

    /**
     * What of the stack [undoable] stays above the steps that stand again, the last of which has the entry [top]: my
     * newer changes, and with my add on the stack each change of another item above that, as they go right above it.
     */
    fun <K> above(
        top: HistoryEntry,
        undoable: Map<K, HistoryStep>,
    ): List<K> {
        val add = undoable.values.indexOfLast { it.last.itemId == top.itemId && it.last.change is HistoryChange.Add }
        return undoable.entries
            .drop(add + 1)
            .filter { (_, step) ->
                val other = add >= 0 && step.last.itemId != top.itemId
                other || order.indexOf(step.last.id) > order.indexOf(top.id)
            }.map { it.key }
    }
}

/** What I changed of other items than [item], or put on again, after my entry [id]. */
internal fun List<HistoryEntry>.others(
    item: String,
    id: String?,
) = takeLastWhile { it.id != id }.filter { it.itemId != item }.flatMap { listOfNotNull(it.id, it.redoes) }.toSet()
