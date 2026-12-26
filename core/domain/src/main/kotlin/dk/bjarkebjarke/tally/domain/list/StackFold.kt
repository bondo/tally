package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.Conflicts.saw

/**
 * [mine], my entries in order, folded into the two stacks of [History.stacks]. An edit in conflict has two steps on the
 * undo stack, [ConflictHalf.Other] above [ConflictHalf.Before] (M3.md H5), and is still one change for an Undo or Redo
 * without a half, made before my phone had seen the other version: that one leaves the two steps where they are.
 * A removal in conflict has only the first, in two parts, as one write cannot do both once an Undo without a half has
 * brought the item back: its name and years, and below that its check ([Key.check]). While the item is gone, the first
 * part brings it back as a whole.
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
    private val sides = mutableMapOf<String, OtherSide>()
    private val edits = mutableMapOf<String, EditConflict>()

    /** The last entry that removed the item, of each removal in conflict: the removal or its Redo. */
    private val removals = mutableMapOf<String, HistoryEntry>()

    /** Each item as my entries left it; only the values that they wrote mean anything. */
    private val left = mutableMapOf<String, ItemValues>()

    /** My last entry so far that wrote each field of each item. */
    private val last = mutableMapOf<Pair<String, ItemField?>, HistoryEntry>()
    private val undoable = LinkedHashMap<Key, HistoryStep>()
    private val redoable = LinkedHashMap<Key, HistoryStep>()

    /** Whether each change, or half of a conflict, stands or is undone. */
    private val stands = mutableMapOf<Key, Boolean>()

    init {
        mine.forEach(::add)
    }

    /** What the steps of a conflict write follows from the item as I left it, also after an Undo without a half. */
    val undo: List<HistoryStep>
        get() =
            undoable.mapNotNull { (key, step) ->
                val side = sides[key.id].takeIf { key.half != null } ?: return@mapNotNull step
                val item = left.getValue(step.last.itemId)
                key.half?.let { edits[key.id]?.undo(it, item.fields) }?.let { return@mapNotNull it }
                val gone = last[step.last.itemId to null]?.change as? HistoryChange.Remove
                val back = Conflicts.back(item, gone, side, key.check) ?: return@mapNotNull null
                if (side.isEmpty) step.copy(half = null, reverses = back) else step.copy(reverses = back, by = side.by)
            }

    /** The Undo of a removal in conflict is reversed on the item as I left it, as my other phone may write a part. */
    val redo: List<HistoryStep>
        get() =
            redoable.values.map { step ->
                edits[step.id]?.let { return@map it.redo(step, left.getValue(step.last.itemId).fields) }
                val now = HistoryChange.Add(left.getValue(step.last.itemId))
                val other = step.id in removals && step.last.change is HistoryChange.Add && step.last.change != now
                if (other) step.copy(reverses = now) else step
            }

    private fun add(entry: HistoryEntry) {
        val change = entry.change
        val start = ItemValues((change as? HistoryChange.Edit)?.after ?: ItemFields(""), have = false, createdAt = null)
        val id = entry.undoes ?: entry.redoes ?: entry.id
        if (id == entry.id) forget(entry)
        val before = left.getOrDefault(entry.itemId, start)
        left[entry.itemId] = before.after(change)
        change.written().forEach { last[entry.itemId to it] = entry }
        val key = key(id, entry)
        val step = step(id, entry)
        val edit = edits[id]
        when {
            edit != null -> {
                ofEdit(edit, Undone(step, before.fields))
            }

            id in removals && change.written().size > ItemField.entries.size -> { // an add or a removal
                whole(key, step)
            }

            entry.undoes != null -> {
                if (stands[key] == true) {
                    stands[key] = false
                    undoable -= key
                    redoable[key] = step
                }
            }

            entry.redoes != null -> {
                if (stands[key] == false) {
                    stands[key] = true
                    redoable -= key
                    undoable[key] = step
                }
            }

            else -> {
                redoable.clear()
                changed(key, step)
            }
        }
    }

    /** An [entry] that wrote the whole item replaced all before it, so without a conflict only what is later counts. */
    private fun step(
        id: String,
        entry: HistoryEntry,
    ): HistoryStep {
        val whole = entry.change is HistoryChange.Add || entry.change is HistoryChange.Remove
        val first = removals[id] ?: edits[id]?.from ?: byId[id].takeIf { !whole }
        return HistoryStep(id, entry, entry.half, first = first.takeIf { entry.half != null })
    }

    /** The step of [id] that [entry] is about. */
    private fun key(
        id: String,
        entry: HistoryEntry,
    ): Key {
        // No conflict found (her log is gone, or nobody looked): a half stands for the change, which is one step then.
        val half = entry.half.takeIf { id in sides }
        return Key(id, half, check = half != null && entry.change is HistoryChange.SetHave)
    }

    /**
     * An Undo or a Redo of a removal in conflict that wrote the whole item. An Undo that showed the other version
     * leaves nothing of it to show, one without a half all of it, also when an Undo had shown it before. A Redo makes
     * it one step again, a plain one if nothing of the other version [remains].
     */
    private fun whole(
        key: Key,
        step: HistoryStep,
    ) {
        val (id, entry) = key.id to step.last
        val (item, parts) = Key(id, null) to parts(id)
        val undone = entry.undoes != null
        val shows = undone && key.half != null
        if (stands[item] != undone && parts.none { stands[it] == shows }) return // the same once more (H2)
        stands[item] = !undone
        parts.forEach { stands[it] = !shows }
        redoable -= redoable.keys.filter { it.id == id }.toSet()
        if (undone) {
            redoable[item] = step
        } else {
            removals[id] = entry
            sides[id] = remains(id, entry)
        }
        if (shows || !undone) undoable -= parts.toSet()
        val removal = HistoryStep(id, removals.getValue(id), ConflictHalf.Other)
        if (!shows) parts.forEach { undoable.putIfAbsent(it, removal) }
    }

    /**
     * The other version of the removal [id] without what someone else wrote between it and its Redo, [redo]: that is
     * not their last value any more (H4).
     */
    private fun remains(
        id: String,
        redo: HistoryEntry,
    ): OtherSide {
        val log = logs.getValue(redo.itemId)
        val since = log.subList(log.indexOf(null to byId.getValue(id)), log.indexOf(null to redo))
        val wrote = since.filter { it.first != null }.flatMap { it.second.change.written() }.toSet()
        val side = sides.getValue(id)
        val changed = side.changed.filter { it !in wrote }.toSet()
        return side.copy(changed = changed, have = side.have.takeIf { null !in wrote })
    }

    /** The two parts of the step of a removal in conflict, the lower one first. */
    private fun parts(id: String) = listOf(true, false).map { Key(id, ConflictHalf.Other, check = it) }

    /**
     * An Undo or a Redo, [tap], of an edit in [conflict]. A Redo that counts makes what it is about my newest change
     * again: the step of the other version, or both, with that one on top.
     */
    private fun ofEdit(
        conflict: EditConflict,
        tap: Undone,
    ) {
        val (id, entry) = tap.step.id to tap.step.last
        if (entry.undoes != null) {
            conflict.undone(tap)
        } else if (conflict.redone(entry, logs.getValue(entry.itemId).takeWhile { it.second != entry })) {
            val halves =
                undoable.filterKeys {
                    it.id == id &&
                        it.half in setOf(entry.half ?: it.half, ConflictHalf.Other)
                }
            undoable -= halves.keys
            undoable += halves
        }
        val undos = conflict.undos.associate { Key(id, it.step.half, undo = it.step.last.id) to it.step }
        redoable -= redoable.keys.filter { it.id == id && it !in undos }.toSet()
        undos.forEach { (key, undo) -> redoable.putIfAbsent(key, undo) }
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
            if (byId.getValue(id).itemId != entry.itemId) continue
            sides[id] = side.copy(changed = side.changed - theirs)
            edits[id]?.replaced(theirs)
        }
    }

    /** A new change of mine: one step, or the two of a conflict. */
    private fun changed(
        key: Key,
        step: HistoryStep,
    ) {
        edits.values.forEach { it.ended() }
        val (entry, edit) = step.last to step.last.change as? HistoryChange.Edit
        val looked = others != null || key.id in shown
        val log = logs.getValue(entry.itemId)
        val side = if (looked) Conflicts.otherSide(entry, log) else null
        stands[key] = true
        if (side == null) {
            undoable[key] = step
            return
        }
        sides[key.id] = side
        if (edit == null) removals[key.id] = entry else edits[key.id] = EditConflict(entry, edit, side, log)
        val halves = listOf(ConflictHalf.Before, ConflictHalf.Other).map { Key(key.id, it) }
        for (of in if (edit == null) parts(key.id) else halves) {
            stands[of] = true
            undoable[of] = step.copy(half = of.half)
        }
    }

    /** [undo]: for the Undo of an edit in conflict, its entry, as there can be more than one of a half. */
    private data class Key(
        val id: String,
        val half: ConflictHalf?,
        val check: Boolean = false,
        val undo: String? = null,
    )
}

/** What my [write], an [edit], replaced unseen by [log], [side], and how far my Undos and Redos of it have come. */
private class EditConflict(
    private val write: HistoryEntry,
    private val edit: HistoryChange.Edit,
    private var side: OtherSide,
    log: List<Pair<String?, HistoryEntry>>,
) {
    private val before = log.map { it.second }.takeWhile { it != write }

    /** The edit, or its last Redo without a half: what others wrote from here on stops its steps (H4). */
    var from = write
        private set

    /** Its fields as my last entry about this edit left them. */
    private var now = edit.after

    /** What of the other version no Undo of mine has shown yet. */
    private var shows = side.changed

    /** The fields that the lower step has still to take back: what was left alone (H4) is done. */
    private var there = edit.fields

    /** The entries that last put on what the two steps take back. */
    private var lasts = ConflictHalf.entries.associateWith { write }

    /** My last Undo that was to show the other version. */
    private var showed: HistoryEntry? = null

    /** Its Undos that can be redone, and the first of them, also once it was redone. */
    val undos = mutableListOf<Undone>()
    private var start: Undone? = null

    /** A new change of mine ends the redo (H1), also for a Redo that lands later. */
    fun ended() {
        undos.clear()
        start = null
    }

    /** The step of [half] on the item as I [left] it. */
    fun undo(
        half: ConflictHalf,
        left: ItemFields,
    ): HistoryStep {
        val other = half == ConflictHalf.Other
        val before = HistoryChange.Edit(now.with(there - side.mine, edit.before), now)
        val reverses = if (other) Conflicts.other(left, side.copy(changed = shows)) else before
        return HistoryStep(write.id, lasts.getValue(half), half, reverses, from, if (other) side.by else emptySet())
    }

    /**
     * The Redo of [step], one of [undos], on the item as I [left] it: back to how it was before that; the last one puts
     * on again all of mine. Another change of mine may have put back what that Undo had left: it starts from that then.
     */
    fun redo(
        step: HistoryStep,
        left: ItemFields,
    ): HistoryStep {
        val undone = undos.first { it.step == step }
        val undo = now.after(step.last)
        val now = now.with(undone.fields.filter { left[it] == undo[it] }, undo)
        val first = start.takeIf { undone === undos.first() }
        val back = if (first == null) now.with(undone.fields, undone.was) else now.with(edit.fields, first.was)
        return step.copy(reverses = HistoryChange.Edit(back, now))
    }

    /** An Undo of this edit, [tap]; the same once more is no new step for Redo (H2). */
    fun undone(tap: Undone) {
        val (undo, old) = tap.step.last to tap.copy(was = now.with(tap.fields, tap.was))
        now = now.after(undo)
        if (undos.isEmpty()) start = old
        if (undo.half == ConflictHalf.Other) {
            showed = undo
            shownBy(undo.change.fields())
            shows -= shows.filter { undo.passed(it) }.toSet()
            there += undo.change.fields()
        } else {
            // What a Redo that this phone did not know has put on again is still there.
            there = if (undo.saw(lasts.getValue(ConflictHalf.Before))) emptySet() else there - undo.change.fields()
        }
        if (now != old.was) undos += old
    }

    /** Of the fields I [wrote], the other version is shown now where that is on the list, not where it is not. */
    private fun shownBy(wrote: Set<ItemField>) {
        shows = shows - wrote + side.changed.filter { it in wrote && now[it] != side.fields[it] }
    }

    /** This Undo left [field] alone, though my phone knew their last write: someone wrote it since, so it is done. */
    private fun HistoryEntry.passed(field: ItemField) =
        field !in change.written() && before.all { field !in it.change.written() || saw(it) }

    /**
     * [redo], a Redo of this edit; false when it is the same once more (H2). One without a half puts the whole edit on
     * again: what others wrote before that, in [landed], replaced the other version, so no step shows it (H4).
     */
    fun redone(
        redo: HistoryEntry,
        landed: List<Pair<String?, HistoryEntry>>,
    ): Boolean {
        val (old, wrote) = now to redo.change.fields()
        now = now.after(redo)
        if (now == old) return false
        there += wrote
        if (redo.half == null) {
            val since = landed.dropWhile { it.second != from }.filter { it.first != null }
            val theirs = since.flatMap { it.second.change.fields() }.toSet()
            replaced(theirs)
            there -= theirs - wrote
            from = redo
            lasts += ConflictHalf.Before to redo
            if (wrote.any { it in side.changed }) lasts += ConflictHalf.Other to redo
        } else {
            lasts += redo.half to redo
            // A field that was back at its value from before both is on the list again: the lower step counts as new.
            if (wrote.any { old[it] == edit.before[it] }) lasts += ConflictHalf.Before to redo
        }
        // The lower step leaves out what my other phone wrote, so the other version there is always to be shown again.
        val knew = redo.half != null || showed?.let { redo.saw(it) } == true
        shownBy(if (knew) wrote else wrote.intersect(side.mine))
        takeOff(redo)
        return true
    }

    /**
     * Takes the last of [undos] off, as [redo] is about it. But the way back to the [start] stays when [redo] did not
     * know what my other phone had put on again, and wrote over that.
     */
    private fun takeOff(redo: HistoryEntry) {
        val rest = start?.takeIf { first -> redo.change.fields().any { now[it] != first.was[it] } }
        if (rest == null || undos.size > 1) {
            undos.removeLastOrNull()
        } else if (undos.isEmpty()) {
            undos += rest
        }
    }

    /** Someone wrote [fields] after the other version: that is not to be shown any more. */
    fun replaced(fields: Set<ItemField>) {
        side = side.copy(changed = side.changed - fields)
        shows -= fields
    }

    private fun ItemFields.after(entry: HistoryEntry) = ItemValues(this, false, null).after(entry.change).fields
}

/** An Undo of an edit in conflict, [step], and how the fields of the item were before it. */
private data class Undone(
    val step: HistoryStep,
    val was: ItemFields,
) {
    val fields get() = step.last.change.fields()
}

/** The name and years that this change wrote. */
private fun HistoryChange.fields(): Set<ItemField> = written().filterNotNull().toSet()
