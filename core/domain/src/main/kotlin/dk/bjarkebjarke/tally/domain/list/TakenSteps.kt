package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.Conflicts.saw

/** The steps that an Undo of my add took off with it, by [mine], my entries in order. */
internal class TakenSteps(
    mine: List<HistoryEntry>,
) {
    private val order = mine.map { it.id }

    /** Each by its change, with that Undo. */
    private val steps = LinkedHashMap<String, Pair<HistoryStep, HistoryEntry>>()

    fun add(
        step: HistoryStep,
        undo: HistoryEntry,
    ) {
        steps[step.id] = step to undo
    }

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
}

/** What I changed of other items than [item], or put on again, after my entry [id]. */
internal fun List<HistoryEntry>.others(
    item: String,
    id: String?,
) = takeLastWhile { it.id != id }.filter { it.itemId != item }.flatMap { listOfNotNull(it.id, it.redoes) }.toSet()
