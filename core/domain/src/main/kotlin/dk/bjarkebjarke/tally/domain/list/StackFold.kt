package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.Conflicts.saw

/**
 * [mine], my entries in order, folded into the two stacks of [History.stacks]. An edit in conflict has two steps on the
 * undo stack, [ConflictHalf.Other] above [ConflictHalf.Before] (M3.md H5), and a removal in conflict only the first, or
 * two of it. Which steps those are, and what they write, follows from how my entries about the change left the item and
 * from what they have shown ([Conflict]); so an Undo or Redo made before my phone had seen the other version needs no
 * rule of its own.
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

    /** The changes whose other version an Undo of mine has shown: my own log says so, also when nobody has looked. */
    private val shown = mine.filter { it.half == ConflictHalf.Other }.mapNotNull { it.undoes }.toSet()
    private val conflicts = mutableMapOf<String, Conflict>()

    /** Each item as my entries left it; only the values that they wrote mean anything. */
    private val left = mutableMapOf<String, ItemValues>()

    /** My last entry so far that wrote each field of each item. */
    private val last = mutableMapOf<Pair<String, ItemField?>, HistoryEntry>()

    /** By change; one in conflict stays, as its steps come from [conflicts]. */
    private val undoable = LinkedHashMap<String, HistoryStep>()
    private val redoable = mutableListOf<Undone>()

    /** Whether each change without a conflict stands or is undone. */
    private val stands = mutableMapOf<String, Boolean>()

    init {
        mine.forEach(::add)
    }

    val undo: List<HistoryStep>
        get() =
            undoable.flatMap { (id, step) ->
                conflicts[id]?.undo(left.getValue(step.last.itemId)) ?: listOf(step)
            }

    val redo: List<HistoryStep>
        get() =
            redoable.map { undone ->
                val last = redoable.first { it.step.id == undone.step.id } === undone
                conflicts[undone.step.id]?.redo(undone, last) ?: undone.step
            }

    private fun add(entry: HistoryEntry) {
        val change = entry.change
        val start = ItemValues((change as? HistoryChange.Edit)?.after ?: ItemFields(""), have = false, createdAt = null)
        val id = entry.undoes ?: entry.redoes ?: entry.id
        if (id == entry.id) forget(entry)
        val before = left[entry.itemId] ?: start
        left[entry.itemId] = before.after(change)
        change.written().forEach { last[entry.itemId to it] = entry }
        val conflict = conflicts[id]
        // An entry that wrote the whole item replaced all before it, so without a conflict only what is later counts.
        val first = conflict?.from ?: byId[id].takeIf { change.written().size <= ItemField.entries.size }
        val step = HistoryStep(id, entry, entry.half, first = first.takeIf { entry.half != null })
        when {
            id == entry.id -> changed(step)
            conflict == null -> plain(step)
            entry.undoes != null -> conflict.undone(step, before, redoable)
            else -> redone(conflict, entry)
        }
    }

    /** An Undo or Redo of a change without a conflict; a second one is the same once more (H2). */
    private fun plain(step: HistoryStep) {
        val undone = step.last.undoes != null
        if (stands[step.id] != undone) return
        stands[step.id] = !undone
        undoable -= step.id
        redoable.removeAll { it.step.id == step.id }
        if (undone) redoable += Undone(step, left.getValue(step.last.itemId)) else undoable[step.id] = step
    }

    /** A Redo that counts makes the change in [conflict] my newest one again, with what is left of its steps. */
    private fun redone(
        conflict: Conflict,
        entry: HistoryEntry,
    ) {
        val landed = logs.getValue(entry.itemId).takeWhile { it.second != entry }
        if (conflict.redone(entry, redoable, landed)) {
            val id = conflict.write.id
            undoable.remove(id)?.let { undoable[id] = it }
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
        conflicts.values.filter { it.write.itemId == entry.itemId }.forEach {
            it.replaced(
                theirs.toSet().intersect(it.shows),
            )
        }
    }

    /** A new change of mine: one step, or those of a conflict. */
    private fun changed(step: HistoryStep) {
        val entry = step.last
        val log = logs.getValue(entry.itemId)
        val looked = others != null || step.id in shown
        val side = if (looked) Conflicts.otherSide(entry, log) else null
        redoable.clear()
        conflicts.values.forEach { it.noRedo() }
        stands[step.id] = true
        undoable[step.id] = step
        if (side != null) conflicts[step.id] = Conflict(entry, side, log.takeWhile { it.second != entry })
    }
}

/** What my [write], an edit or a removal, replaced unseen, and how far my Undos and Redos of it have come. */
private class Conflict(
    val write: HistoryEntry,
    private var side: OtherSide,
    private val before: List<Pair<String?, HistoryEntry>>,
) {
    private val edit = write.change as? HistoryChange.Edit

    /** The write, or its last Redo as a whole: what others wrote from here on stops its steps (H4). */
    var from = write
        private set

    /** The item as my last entry about this change left it; [gone]: not there. */
    private var now = ItemValues(edit?.after ?: ItemFields(""), have = false, createdAt = null).after(write.change)
    private var gone = edit == null

    /** What of the other version no Undo of mine has shown yet, null for the check. */
    var shows = side.theirs
        private set

    /** The first Undo of this change that is on the redo stack, with how the item was before it. */
    private var start: Undone? = null

    /** The fields that the step below has still to take back: what was left alone (H4) is done. */
    private var there = edit?.fields.orEmpty()

    /** The entries that last put on what the two steps take back. */
    private var lasts = mapOf(ConflictHalf.Other to write, ConflictHalf.Before to write)

    /** The steps on the undo stack, the next one last, on the item as I [left] it. */
    fun undo(left: ItemValues): List<HistoryStep> {
        val rest = side.copy(changed = shows.filterNotNull().toSet(), have = side.have.takeIf { null in shows })
        val removal = from.change as? HistoryChange.Remove
        val other = { check: Boolean ->
            val back = Conflicts.back(left, removal.takeIf { gone }, rest, check)
            back?.let { step(ConflictHalf.Other, it).copy(by = side.by) }
        }
        val old = now.fields.with(there - side.mine, edit?.before ?: now.fields)
        val before = step(ConflictHalf.Before, HistoryChange.Edit(old, now.fields)).takeIf { edit != null }
        val steps = listOfNotNull(before ?: other(true), other(false))
        return if (gone && side.isEmpty) steps.map { HistoryStep(write.id, from, reverses = it.reverses) } else steps
    }

    private fun step(
        half: ConflictHalf,
        reverses: HistoryChange,
    ) = HistoryStep(write.id, lasts.getValue(half), half, reverses, first = from)

    /** The Redo of [undone], from the item as this change left it to how it was; the [last] one goes to the start. */
    fun redo(
        undone: Undone,
        last: Boolean,
    ): HistoryStep {
        val (_, was, gone) = if (last) start ?: undone else undone
        val of = (if (last) write else undone.step.last).change.written()
        val fields = now.fields.with(of.filterNotNull(), was.fields)
        val reverses =
            when {
                gone -> HistoryChange.Add(now)
                fields == now.fields && null in of && was.have != now.have -> HistoryChange.SetHave(now.have)
                else -> HistoryChange.Edit(fields, now.fields)
            }
        return undone.step.copy(reverses = reverses)
    }

    /** An Undo of this change, [step], on the item as I [left] it; the same once more is no new Redo step (H2). */
    fun undone(
        step: HistoryStep,
        left: ItemValues,
        redoable: MutableList<Undone>,
    ) {
        val undo = step.last
        val old = Undone(step, now.with(undo.change.written(), left), gone)
        now = now.after(undo.change)
        gone = false
        if (redoable.none { it.step.id == write.id }) start = old
        if (step.half == ConflictHalf.Other) {
            shownBy(undo)
            shows -= shows.filter { undo.passed(it) }.toSet()
            there += undo.change.written().filterNotNull()
        } else {
            there = emptySet()
            if (edit == null) shows = side.theirs // it wrote the whole item, so nothing of theirs is there any more
        }
        if (old.gone || now != old.was) redoable += old
    }

    /** Of what [entry] wrote, the other version is shown now where that is on the list, and not where it is not. */
    private fun shownBy(entry: HistoryEntry) {
        val wrote = entry.change.written()
        shows = shows - wrote + side.theirs.filter { it in wrote && now[it] != side.item[it] }
    }

    /**
     * My phone had seen their last write of [field] and yet this Undo left it alone, as someone had written it since:
     * it is done (H4). Not when my phone knew only an older one, nor the check, which has its own step.
     */
    private fun HistoryEntry.passed(field: ItemField?) =
        field != null && change is HistoryChange.Edit && field !in change.written() &&
            before.all { (_, it) -> field !in it.change.written() || saw(it) }

    /**
     * [entry], a Redo of this change, takes its Undo off [redoable]; false when it is the same once more (H2).
     * [landed]: all that was written before it.
     */
    fun redone(
        entry: HistoryEntry,
        redoable: MutableList<Undone>,
        landed: List<Pair<String?, HistoryEntry>>,
    ): Boolean {
        val (old, wrote) = now to entry.change.written()
        val removed = entry.change is HistoryChange.Remove
        now = now.after(entry.change)
        if (gone || (!removed && now == old)) return false
        gone = removed
        there += wrote.filterNotNull()
        if (removed || entry.half == null) putOn(entry, landed)
        if (entry.half != null || wrote.any { it in side.theirs }) lasts += (entry.half ?: ConflictHalf.Other) to entry
        if (removed) {
            shows = side.theirs
            redoable.removeAll { it.step.id == write.id }
        } else {
            if (entry.half != null) shownBy(entry)
            takeOff(entry, redoable)
        }
        return true
    }

    /**
     * Takes the Undo that [redo] is about off [redoable]. But when my other phone had put on more of this change, which
     * [redo] did not know and wrote over, one stays: the step back to the [start].
     */
    private fun takeOff(
        redo: HistoryEntry,
        redoable: MutableList<Undone>,
    ) {
        val steps = redoable.filter { it.step.id == write.id }
        val rest = start?.takeIf { first -> redo.change.written().any { now[it] != first.was[it] } }
        when {
            rest == null || steps.size > 1 -> redoable -= listOfNotNull(steps.lastOrNull { it.redoneBy(redo) }).toSet()
            steps.isEmpty() -> redoable += rest
        }
    }

    /** A new change of mine ended the redo. */
    fun noRedo() {
        start = null
    }

    /**
     * [redo] put on the whole change again: what others wrote before that, in [landed], replaced the other version, so
     * no step shows it (H4), and what they write from here on stops the steps.
     */
    private fun putOn(
        redo: HistoryEntry,
        landed: List<Pair<String?, HistoryEntry>>,
    ) {
        val since = landed.dropWhile { it.second != from }.filter { it.first != null }
        replaced(since.flatMap { it.second.change.written() }.toSet())
        from = redo
        lasts += ConflictHalf.Before to redo
    }

    /** Someone wrote [fields] after the other version, null for the check: that is not to be shown any more. */
    fun replaced(fields: Set<ItemField?>) {
        side =
            side.copy(
                changed = side.changed - fields.filterNotNull().toSet(),
                have = side.have.takeIf { null !in fields },
            )
        shows -= fields
    }
}

/** An Undo on the redo stack, [step]; of a change in conflict also how the item [was] before it, or if [gone]. */
private data class Undone(
    val step: HistoryStep,
    val was: ItemValues,
    val gone: Boolean = false,
) {
    fun redoneBy(entry: HistoryEntry) =
        !gone && step.half == entry.half &&
            step.last.change
                .written()
                .any { it in entry.change.written() }
}

private fun ItemValues.with(
    wrote: Set<ItemField?>,
    from: ItemValues,
) = copy(fields = fields.with(wrote.filterNotNull(), from.fields), have = if (null in wrote) from.have else have)
