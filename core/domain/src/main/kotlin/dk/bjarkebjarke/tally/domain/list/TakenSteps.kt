package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.Conflicts.saw
import java.time.Instant

/** The [steps] that stand again; [lone]: beside them a value is back of which the change was undone, or refused. */
internal class Again(
    val steps: List<HistoryStep> = emptyList(),
    val lone: Boolean = false,
)

/** The steps that an Undo of my add took off with it, each by its change; [mine]: my entries in order. */
internal class TakenSteps(
    mine: List<HistoryEntry>,
) {
    private val order = mine.map { it.id }
    val steps = LinkedHashMap<String, Pair<HistoryStep, HistoryEntry>>()

    /**
     * The steps that stand again before [entry], an Undo or Redo of [id] by a phone that did not know that my add had
     * been undone and redone since, which left the [item]: the change itself, which was still there for it, and below
     * that each older one with a value that is back: the last that wrote what this Undo puts back or this Redo starts
     * from, then the last that wrote what that one had replaced, and so on, down to what my add wrote.
     */
    fun back(
        id: String,
        entry: HistoryEntry,
        item: ItemValues,
    ): Again {
        val unseen = steps.values.filter { (step, undo) -> step.last.itemId == entry.itemId && !entry.saw(undo) }
        if (id == entry.id || unseen.isEmpty()) return Again()
        val off = unseen.last().second.change
        val add = item.after(off).of(off) // what my add wrote, as its Undo took it off
        val start = if (entry.undoes != null) item else item.priorTo(entry.change)
        val open = (start.of(entry.change) - add).toMutableSet() // the values that are back, still without a change
        val back = mutableListOf<HistoryStep>()
        for (step in unseen.map { it.first }.asReversed()) {
            val change = step.change
            val again = order.indexOf(step.id) < order.indexOf(id) && open.removeAll(item.after(change).of(change))
            if (again) open += item.priorTo(change).of(change) - add
            if (again || step.id == id) back.add(0, step)
        }
        steps -= back.map { it.id }.toSet()
        return Again(back, lone = open.isNotEmpty())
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

/** This item before [change]; before a removal as it was removed. */
internal fun ItemValues.priorTo(change: HistoryChange): ItemValues =
    when (change) {
        is HistoryChange.Edit -> copy(fields = fields.with(change.fields, change.before))
        is HistoryChange.SetHave -> copy(have = !change.have)
        else -> after(change)
    }

/** The values of what [change] wrote, each with its field. */
private fun ItemValues.of(change: HistoryChange) = change.written().map { it to this[it] }.toSet()

/** What I changed of other items than [item], or put on again, after my entry [id]. */
internal fun List<HistoryEntry>.others(
    item: String,
    id: String?,
) = takeLastWhile { it.id != id }.filter { it.itemId != item }.flatMap { listOfNotNull(it.id, it.redoes) }.toSet()

/**
 * How far to count my Undos as seen for what there was before this edit, which [wrote] is about: as far as my phone
 * had [seen] them, but if [wrote] is an Undo or Redo of my other phone that it had not seen, not those that landed
 * after this edit.
 */
internal fun HistoryEntry.seenBefore(
    wrote: HistoryEntry?,
    seen: Instant?,
) = at.takeIf { landedBy(seen) && !wrote.landedBy(seen) } ?: seen

/** Up to when the phone that made this entry had seen all when it made it, but no later than [time]. */
internal fun HistoryEntry.seenByBoth(time: Instant?) = time?.let { minOf(it, base ?: Instant.MIN) }

/** The server had this entry at [time]. */
internal fun HistoryEntry?.landedBy(time: Instant?) = this?.at != null && time != null && at <= time

/** The item as my Redo of the add wrote it after this entry, by [log]; null: none before what someone else wrote. */
internal fun HistoryEntry.onAgain(log: List<Pair<String?, HistoryEntry>>): ItemFields? {
    val alone = log.takeWhile { it.first == null }.map { it.second }
    val redone = alone.dropWhile { it != this }.filter { it.redoes != null }
    return redone.firstNotNullOfOrNull { (it.change as? HistoryChange.Add)?.item?.fields }
}

/**
 * The fields that this step of an edit without a conflict wrote back to what [standing] leaves of the value before it,
 * as an older change of mine that wrote that value is undone: there is nothing of this one to take back. Nor is there
 * once the item, as I [left] it, shows what stands below in place of the value before it, as after an Undo of a step
 * below. Not where someone else wrote the value before it too, unseen by that older change, by the [log] of its item:
 * then it is theirs to show. The log is empty when nobody has looked.
 */
internal fun HistoryStep.undoneBelow(
    log: List<Pair<String?, HistoryEntry>>,
    left: ItemFields,
    standing: (ItemField, ItemFields) -> ItemFields,
): Set<ItemField> {
    val edit = (change as? HistoryChange.Edit)?.takeIf { log.isNotEmpty() } ?: return emptySet()
    val after = ItemValues(edit.after, have = false, createdAt = null)
    val wrote = { entry: HistoryEntry, field: ItemField -> after.after(entry.change)[field] == edit.before[field] }
    val (mine, theirs) = log.takeWhile { it.second != last }.partition { it.first == null }
    val before = mine.map { it.second }.takeWhile { it.id != id }.filter { (it.undoes ?: it.redoes) == null }
    return edit.fields
        .filter {
            val below = standing(it, edit.before)[it]
            below == edit.after[it] || (below != edit.before[it] && below == left[it])
        }.filter { field ->
            val older = before.lastOrNull { wrote(it, field) }
            theirs.none { (_, entry) -> older?.saw(entry) != true && wrote(entry, field) }
        }.toSet()
}
