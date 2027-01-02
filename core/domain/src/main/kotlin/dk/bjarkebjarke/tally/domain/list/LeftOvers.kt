package dk.bjarkebjarke.tally.domain.list

/**
 * What is left over of my values in an item of which no change of mine is left to take back ([HistoryStep.isLeftOver]):
 * an Undo of my other phone that had not seen mine can put back what I had undone. [mine]: my entries in order. The old
 * values are those from before all of them, or of my add; not where someone else wrote the field too: by the logs of
 * the [others], or as I found a value there that is not the old one and that I never wrote, and an Undo of mine may
 * have shown it. There are none when nobody has looked.
 */
internal class LeftOvers(
    mine: List<HistoryEntry>,
    others: Map<String, Collection<HistoryEntry>>?,
) {
    private val byId = mine.associateBy { it.id }
    private val logs = mine.takeIf { others != null }.orEmpty().groupBy { it.itemId }
    private val theirs = others.orEmpty().flatMap { it.value }.groupBy { it.itemId }
    private val back = mine.filter(::tookBack).toSet()

    /** My late Undos and Redos of which an Undo of mine took back what they had left over. */
    val taken = back.mapNotNull { it.undoes }.toSet()

    /** My entries, those Undos without their half: they showed nothing of someone else's. */
    val entries = mine.map { if (it in back) it.copy(half = null) else it }

    /**
     * [undo] and, if not [dropped], a step for what is left over of each item that has no other, or only that of my
     * add: then right above that, else below all.
     */
    fun addTo(
        undo: List<HistoryStep>,
        dropped: Set<String>,
    ): List<HistoryStep> {
        val all = undo.toMutableList()
        for ((item, log) in logs) {
            val own = undo.filter { it.last.itemId == item }
            val step = step(item, log).takeIf { own.all { other -> other.change is HistoryChange.Add } }
            if (step != null && step.key !in dropped) all.add(all.indexOf(own.lastOrNull()) + 1, step)
        }
        return all
    }

    private fun step(
        item: String,
        log: List<HistoryEntry>,
    ): HistoryStep? {
        val now = log.fold(NONE) { values, entry -> values.after(entry.change) }.fields
        val change = HistoryChange.Edit(old(item, now), now)
        val last = log.lastOrNull { entry -> entry.change.written().any { it in change.fields } }
        val gone = log.last { it.change !is HistoryChange.Move }.change is HistoryChange.Remove
        return last?.takeIf { !gone && it.isLate() }?.let { HistoryStep(it.id, it, ConflictHalf.Other, change) }
    }

    /** An Undo or Redo of a change that is known: if it is not, older entries must be read first. */
    private fun HistoryEntry.isLate() = about != id && about in byId

    /** This is stored as the Undo of a late Undo or Redo that replaced something of theirs, but put old values back. */
    private fun tookBack(entry: HistoryEntry): Boolean {
        val late = entry.half == ConflictHalf.Other && byId[entry.undoes]?.isLate() == true
        val edit = (entry.change as? HistoryChange.Edit)?.takeIf { late } ?: return false
        val old = old(entry.itemId, edit.before, end = entry)
        return edit.fields.all { old[it] == edit.after[it] }
    }

    /** [now], the fields of [item], with the old values: by the entries before [end] of mine, null: by all. */
    private fun old(
        item: String,
        now: ItemFields,
        end: HistoryEntry? = null,
    ): ItemFields {
        val all = logs[item].orEmpty().takeWhile { it != end }
        val log = all.drop(all.indexOfLast { it.change is HistoryChange.Add && it.about == it.id }.coerceAtLeast(0))
        val first = log.asReversed().fold(NONE) { values, entry -> values.priorTo(entry.change) }.fields
        val hers = theirs[item].orEmpty().filter { end == null || History.ORDER.compare(it, end) < 0 }
        val written = hers.flatMap { it.change.written() }.toSet()
        return now.with(ItemField.entries.filter { it !in written && log.onlyMine(it, first) }, first)
    }

    private fun List<HistoryEntry>.onlyMine(
        field: ItemField,
        old: ItemFields,
    ): Boolean {
        val (own, taps) = filter { field in it.change.written() }.partition { it.about == it.id }
        val shown = taps.filter { it.half == ConflictHalf.Other }.map { NONE.after(it.change)[field] }
        val found = own.map { NONE.priorTo(it.change)[field] } + shown
        val wrote = own.map { NONE.after(it.change)[field] } + old[field]
        return own.isNotEmpty() && wrote.containsAll(found)
    }

    private companion object {
        val NONE = ItemValues(ItemFields(""), have = false, createdAt = null)
    }
}
