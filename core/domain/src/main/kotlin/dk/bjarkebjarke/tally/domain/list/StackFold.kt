package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.Conflicts.saw
import java.time.Instant

/**
 * [mine], my entries in order, folded into the two stacks of [History.stacks]. An edit in conflict has two steps on the
 * undo stack, [ConflictHalf.Other] above [ConflictHalf.Before] (M3.md H5), and is still one change for an Undo or Redo
 * without a half, made before my phone had seen the other version: that one leaves the two steps where they are.
 * A removal in conflict has only the first, in two parts, as one write cannot do both once an Undo has brought the item
 * back: its name and years, and below that its check ([Part.Check]). While the item is gone, the first part brings it
 * back as a whole. A late Undo or Redo that replaced something unseen has that first step too, under its own id.
 * [leftOvers]: those of which an Undo took back what they had left over ([LeftOvers]), a step without a conflict.
 */
internal class StackFold(
    private val mine: List<HistoryEntry>,
    private val others: Map<String, Collection<HistoryEntry>>?,
    leftOvers: Set<String>,
) {
    /** All entries of each item, but the moves of others: those count for nothing here (M2.md K17). */
    private val logs =
        (others.orEmpty().flatMap { (uid, log) -> log.map { uid to it } } + mine.map { null to it })
            .filter { (uid, entry) -> uid == null || entry.change !is HistoryChange.Move }
            .sortedWith(compareBy(History.ORDER) { it.second })
            .groupBy { it.second.itemId }
    private val byId = mine.associateBy { it.id }

    /** The changes whose other version an Undo of mine has shown: my own log says so, also when nobody has looked. */
    private val shown = mine.filter { it.half == ConflictHalf.Other }.mapNotNull { it.undoes }.toSet()
    private val conflicts = mutableMapOf<String, Conflict>()

    /** Each item as my entries left it; only the values that they wrote mean anything. */
    private val left = mutableMapOf<String, ItemValues>()

    /** My last entry so far about each item, but a move. */
    private val latest = mutableMapOf<String, HistoryEntry>()
    private val writes = MyWrites()

    /** What of a change without a conflict is not mine to take back: a late Undo or Redo of mine found theirs (H4). */
    private val lost = mutableMapOf<String, Set<ItemField?>>()

    /** The two steps of a change in conflict stay here: [conflicts] says what is in them, if anything. */
    private val undoable = LinkedHashMap<Key, HistoryStep>()
    private val redoable = LinkedHashMap<Key, HistoryStep>()

    /** Whether each change without a conflict stands or is undone. */
    private val stands = mutableMapOf<String, Boolean>()

    /** The Undo of my add of each item that it took off the list. */
    private val undoneAdds = mutableMapOf<String, HistoryEntry>()
    private val taken = TakenSteps(mine)
    private val shownSteps = ShownSteps(mine)

    /** My entries that replaced what someone else wrote, which my Undo of them can say when their log is gone. */
    private val shared = mutableSetOf<String>()

    init {
        for (entry in mine) {
            val id = entry.about
            val undos = conflicts[id]?.undos.orEmpty().size
            val leftOver = entry.undoes in leftOvers && id !in conflicts
            if (leftOver && id !in stands) {
                stands[id] = true
                undoable[Key(id)] = byId.getValue(id).step(id, null)
            }
            add(entry)
            val conflict = conflicts[id]
            val counts = conflict == null || conflict.undos.size < undos
            // An Undo that writes a field of someone else's is new to the steps of newer changes too: that value was
            // not there at their turn. An Undo of mine can count as theirs in a conflict, so someone must be known to
            // have written that very field last. That is meant to leave out one whose log is gone: the newer steps get
            // no second turn then.
            val theirs =
                conflict != null && entry.change.written().any { it in conflict.theirs && it in conflict.hers }
            val both = theirs || (conflict != null && entry.undoes == null)
            // That of a left-over is new to no step: one of them could show its value again after each.
            if (!leftOver) shownSteps.add(id, entry, counts, both)
        }
    }

    /** What the steps of a conflict write follows from the item as I left it, also after an Undo without a half. */
    val undo: List<HistoryStep>
        get() =
            undoable.mapNotNull { (key, step) ->
                if (step.change is HistoryChange.Move) return@mapNotNull step
                val item = left.getValue(step.last.itemId)
                val gone = latest.getValue(step.last.itemId).takeIf { it.change is HistoryChange.Remove }
                val conflict = conflicts[key.id]
                if (key.part == null || conflict == null) {
                    val log = logs.getValue(step.last.itemId).takeIf { others != null }.orEmpty()
                    val undone = step.undoneBelow(log, item.fields) { f, now -> standing(key.id, f, now) }
                    step.without(lost[key.id].orEmpty() + undone)
                } else {
                    val back =
                        conflict.undo(key.part, item, gone) { values ->
                            ItemField.entries.fold(values) { now, f -> now.with(setOf(f), standing(key.id, f, now)) }
                        }
                    // What someone else wrote is offered only till it was shown, so that runs out anyway.
                    back?.takeUnless {
                        conflict.ours.containsAll(it.change.written()) && shownSteps.repeats(it, undo = true)
                    }
                }
            }

    val redo: List<HistoryStep>
        get() =
            redoable.values.mapNotNull { step ->
                val conflict = conflicts[step.id] ?: return@mapNotNull step
                val again = conflict.redo(step, left.getValue(step.last.itemId))
                again.takeUnless { shownSteps.repeats(it, undo = false) }
            }

    /**
     * A later entry of mine wrote over what the Undo of [step] left, so its Redo would find nothing to put on again: of
     * an edit over all of it, of a removal over any of it, as an item is taken as a whole. The Redo of an add and that
     * of a conflict say so only when they are tapped.
     */
    fun overwritten(step: HistoryStep): Boolean {
        if (step.change is HistoryChange.Move) return false
        val (item, undo) = left.getValue(step.last.itemId) to step.change
        val gone = latest.getValue(step.last.itemId).change is HistoryChange.Remove
        val same = undo.written().filter { item[it] == item.after(undo)[it] }
        return step.id !in conflicts &&
            when (undo) {
                is HistoryChange.Remove -> false
                is HistoryChange.Add -> gone || same.size < undo.written().size
                else -> gone || same.isEmpty()
            }
    }

    /**
     * The values [now] from before my change [id], of which only [field] counts: where an earlier edit of mine wrote
     * it, what is left of that edit, as it may be undone, or show the other version, or as my Redo of the add wrote the
     * whole item since. Where an Undo of mine wrote it, what is left from before the edit that it took back.
     * Where that edit wrote what my other phone had left there already, the value is that phone's change's, whether the
     * edit itself was undone or stands.
     * [seen]: up to then my phone had seen all when it made the change. If the last entry about any other edit is
     * no Undo and had landed by then, its value stays, also when my Undo of the add took the edit off since.
     * [undone]: the same for my Undos, but below an edit that was undone only later, the phone that made that edit must
     * have seen them too, as what is below was there then. If the edit was undone by then and its value was there all
     * the same, it was put back or is someone else's, so it stays.
     */
    private fun standing(
        id: String,
        field: ItemField,
        now: ItemFields,
        seen: Instant? = byId.getValue(id).base,
        undone: Instant? = seen,
    ): ItemFields {
        val wrote =
            writes.before[id to field]?.takeIf { (it.change as? HistoryChange.Edit)?.after?.get(field) == now[field] }
        val edit = byId[wrote?.undoes ?: wrote?.redoes ?: wrote?.id]
        val was = (edit?.change as? HistoryChange.Edit)?.before ?: return now
        val about = writes.about.getValue(edit.id to field)
        val put = about.last()
        val conflict = conflicts[edit.id]
        val left =
            put.onAgain(logs.getValue(edit.itemId)) ?: conflict?.now?.fields ?: if (put.undoes != null) was else now
        val off = edit.seenBefore(wrote, undone)
        // My other phone had written the same there, so the value is that change's: it goes when that one is undone.
        val alike = field in conflict?.alike.orEmpty()
        return when {
            wrote?.undoes != null -> standing(edit.id, field, now, seen, off)
            about.lastOrNull { it.landedBy(off) }?.undoes != null -> now
            alike -> standing(edit.id, field, now, seen, off)
            put.undoes == null && put.landedBy(seen) -> now
            put.undoes != null -> standing(edit.id, field, left, seen, edit.seenByBoth(off))
            else -> left
        }
    }

    private fun add(entry: HistoryEntry) {
        val id = entry.about
        if (id == entry.id) forget(entry)
        val log = logs.getValue(entry.itemId)
        val side = if (others != null || entry.id in shown) Conflicts.otherSide(entry, log) else null
        val before = leave(entry, side)
        val seen = standAgain(id, entry, before)
        val step = entry.step(id, conflicts[id]?.from ?: byId[id].takeIf { !entry.whole })
        val conflict = conflicts[id]
        when {
            conflict != null -> {
                ofConflict(conflict, Undone(step, seen))
            }

            id == entry.id -> {
                redoable.clear()
                conflicts.values.forEach { it.ended() }
                stands[id] = true
                if (side == null) undoable[Key(id)] = step else conflict(step, side, late = false)
            }

            stands[id] == (entry.undoes != null) -> { // a second one is the same once more (H2)
                val (from, to) = if (entry.undoes != null) undoable to redoable else redoable to undoable
                stands[id] = entry.undoes == null
                from -= Key(id)
                to[Key(id)] = step
                if (entry.redoes != null) lost[id] = above(id, entry)
            }
        }
        if (id != entry.id && side != null) landed(id, entry, side)
        ofAdd(id, entry)
    }

    /**
     * Before [entry], a late Undo or Redo of [id]: what my Undo of the add took off and that stands again, by [taken].
     * An edit in conflict has its two steps again, as they were. But one that this Undo takes back to values that
     * still stand has nothing of the other version left to show, so it is an edit without a conflict from here on.
     * Answers with the [item] before [entry] as its phone saw it: with [id] on it, if that stands again.
     */
    private fun standAgain(
        id: String,
        entry: HistoryEntry,
        item: ItemValues,
    ): ItemValues {
        if (entry.change is HistoryChange.Move) {
            // It wrote no value, so nothing else stands again, and has no base: my phone offers no move that is taken.
            taken.steps.remove(id)?.let { (step, _) ->
                stands[id] = true
                undoable[Key(id)] = step
                undoable.raise(taken.above(step.last, undoable))
            }
            return item
        }
        val back = taken.back(id, entry, left.getValue(entry.itemId))
        val last = back.steps.lastOrNull { it.id != entry.undoes } ?: back.steps.lastOrNull() // that one is off again
        val above = last?.let { taken.above(it.last, undoable) }.orEmpty()
        for (step in back.steps) {
            redoable.keys.removeAll { it.id == step.id }
            if (step.id == entry.undoes && !back.lone) {
                conflicts -= step.id
                undoable.keys.removeAll { it.id == step.id }
            }
            val conflict = conflicts[step.id]
            if (conflict == null) {
                stands[step.id] = true
                undoable[Key(step.id)] = step
            } else {
                conflict.standAgain()
                undoable.raise(conflict.parts.map { Key(step.id, it) })
            }
        }
        undoable.raise(above)
        return if (back.steps.any { it.id == id }) item.priorTo(entry.change) else writes.seen(entry, item)
    }

    /**
     * [entry] is about [id]. An Undo of my add of an item that nobody else wrote since took off all that I did to it
     * too, so no step of that is left. If my other phone then undoes a removal from before that once more, the item is
     * there by that, and my add can be undone again, after what I later did to other items.
     */
    private fun ofAdd(
        id: String,
        entry: HistoryEntry,
    ) {
        val (item, change) = entry.itemId to byId[id]?.change
        val log = logs.getValue(item)
        if (entry.change is HistoryChange.Add) {
            val undo = undoneAdds.remove(item)
            val add = undo?.undoes?.takeIf { change is HistoryChange.Remove && others != null }
            if (add == null || log.between(add, undo).none { it.second.id == id } ||
                !log.alone(add, entry, shared)
            ) {
                return
            }
            stands[add] = true
            redoable -= Key(add)
            undoable[Key(add)] = HistoryStep(add, entry)
            val later = mine.others(item, add)
            undoable.raise(undoable.keys.filter { it.id in later })
        } else if (change is HistoryChange.Add && stands[id] == false) {
            undoneAdds[item] = entry
            if (!log.alone(id, entry, shared)) return
            val later = log.between(id, entry).map { it.second.id }.toSet()
            for ((key, step) in undoable.filterKeys { it.id in later }) {
                if (key.part == null) undoable -= key
                if (key.part == null || conflicts[key.id]?.tookOff == true) taken.steps[key.id] = step to entry
            }
            stands += later.filter { it in stands }.associateWith { false }
        }
    }

    /**
     * What [entry], which replaced [side] unseen, leaves on the list, a move nothing (M2.md K16); answers with the item
     * before it.
     */
    private fun leave(
        entry: HistoryEntry,
        side: OtherSide?,
    ): ItemValues {
        // The Undo of an add has a side only when someone else wrote the item.
        val add = entry.undoes != null && entry.change is HistoryChange.Remove
        if (side != null && (add || side.theirs.any { it !in side.mine })) shared += entry.id
        val change = entry.change
        val start = ItemValues((change as? HistoryChange.Edit)?.after ?: ItemFields(""), have = false, createdAt = null)
        if (change is HistoryChange.Move) return start
        val before = left.getOrDefault(entry.itemId, start)
        left[entry.itemId] = before.after(change)
        latest[entry.itemId] = entry
        writes.add(entry)
        val other = byId[entry.undoes]
        if (other != null) {
            val off = other.change is HistoryChange.Add && logs.getValue(entry.itemId).alone(other.id, entry, shared)
            conflicts.values.forEach { it.tookBack(other, change, off) }
        }
        return before
    }

    /**
     * My [entry], a late Undo or Redo of [id], replaced [side] unseen: a step shows what others wrote of that (H3).
     * They wrote it after all that I had there, so nothing below it is mine to take back or to show (H4). What my other
     * phone wrote has its own step, but the item of an add comes back with that too.
     */
    private fun landed(
        id: String,
        entry: HistoryEntry,
        side: OtherSide,
    ) {
        val theirs = side.theirs - side.mine
        val nothing =
            if (entry.undoes != null && entry.change is HistoryChange.Remove) {
                // An add: she wrote the item. It comes back as it was, unless the step of a removal brings all of that.
                val log = logs.getValue(entry.itemId)
                side.mine.all { side.item[it] == left.getValue(entry.itemId)[it] } &&
                    conflicts.values.any { it.shows(theirs) && log.alone(it.write.id, entry) }
            } else {
                theirs.isEmpty()
            }
        if (nothing) return
        conflicts.values.filter { it.write.itemId == entry.itemId }.forEach { it.replaced(theirs, mine = theirs) }
        lost[id] = lost[id].orEmpty() + theirs
        conflict(HistoryStep(entry.id, entry), side, late = true)
    }

    /**
     * [redo] puts [id] on again. What a later Undo or Redo of mine replaced unseen stays above it, and above an add
     * what any later change did, and any change that was made on what [id] wrote, unless [redo] removes the item or is
     * a move. Answers with what of [id] is theirs then.
     */
    private fun above(
        id: String,
        redo: HistoryEntry,
    ): Set<ItemField?> {
        val ours = logs.getValue(redo.itemId).filter { it.first == null }.map { it.second.id }
        val later = ours.drop(ours.indexOf(id) + 1).toSet()
        val add = redo.change is HistoryChange.Add
        val above = later.mapNotNull { conflicts[it] }.filter { it.late || add || writes.madeOn(it.write, id) }
        val alone = redo.change is HistoryChange.Remove || redo.change is HistoryChange.Move
        if (alone || above.isEmpty()) return emptySet()
        above.forEach { it.under(redo) }
        val keys = undoable.keys.filter { it.id in later }
        for (key in keys.dropWhile { key -> above.none { it.write.id == key.id } }) {
            undoable.remove(key)?.let { undoable[key] = it }
        }
        // Below the value from before both of an edit comes mine again, but an add is taken back as a whole.
        val theirs = above.filter { add || Part.Before !in it.parts }.flatMap { it.theirs }.toSet()
        // Someone else wrote the item before my late Undo of the add, so the add is not mine to take back now (H4).
        return if (add && above.any { it.write.undoes == id }) redo.change.written() else theirs
    }

    /**
     * An Undo or a Redo, [tap], of the change in [conflict]. A Redo that counts makes what it is about my newest change
     * again: that step, or both, with the first one on top.
     */
    private fun ofConflict(
        conflict: Conflict,
        tap: Undone,
    ) {
        val (id, entry) = tap.step.id to tap.step.last
        if (entry.undoes != null) {
            conflict.undone(tap)
        } else if (conflict.redone(tap, logs.getValue(entry.itemId).takeWhile { it.second != entry })) {
            val only = entry.part().takeIf { entry.half != null && it != Part.Before && !conflict.gone }
            for (key in conflict.parts.filter { only == null || it == only }.map { Key(id, it) }) {
                undoable.remove(key)?.let { undoable[key] = it }
            }
            above(id, entry).let { conflict.replaced(it, mine = it) }
        }
        val undos = conflict.undos.associate { Key(id, undo = it.step.last.id) to it.step }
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
                .filter {
                    seen[it] != now[it] &&
                        writes.last[entry.itemId to it]?.let { mine -> entry.saw(mine) } == true
                }.toSet()
        conflicts.values.filter { it.write.itemId == entry.itemId }.forEach { it.replaced(theirs) }
    }

    private fun conflict(
        step: HistoryStep,
        side: OtherSide,
        late: Boolean,
    ) {
        val conflict = Conflict(step.last, side, logs.getValue(step.last.itemId), late)
        conflicts[step.id] = conflict
        for (part in conflict.parts) undoable[Key(step.id, part)] = step
    }

    /** [undo]: for the Undo of a change in conflict, its entry, as there can be more than one. */
    private data class Key(
        val id: String,
        val part: Part? = null,
        val undo: String? = null,
    )
}

/** Makes [keys] the last ones of this map, in this order. */
private fun <K, V> MutableMap<K, V>.raise(keys: List<K>) = keys.forEach { key -> remove(key)?.let { put(key, it) } }

/** What this entry is about: the change that it undoes or redoes, or itself. */
internal val HistoryEntry.about get() = undoes ?: redoes ?: id

/** It wrote the whole item, and so replaced all before it: without a conflict only what is later counts. */
private val HistoryEntry.whole get() = change is HistoryChange.Add || change is HistoryChange.Remove

/** The step of [id] that this entry wrote last; [first]: the change, if it is in conflict. */
private fun HistoryEntry.step(
    id: String,
    first: HistoryEntry?,
) = HistoryStep(id, this, half, first = first.takeIf { half != null })

/** My entries, in order, by what they wrote. */
private class MyWrites {
    private val order = mutableMapOf<String?, Int>()

    /** The last one that wrote each field of each item. */
    val last = mutableMapOf<Pair<String, ItemField?>, HistoryEntry>()

    /** For each entry, by its id, the one before it that wrote each field. */
    val before = mutableMapOf<Pair<String, ItemField?>, HistoryEntry>()

    /** For each change, by its id, those about it that wrote each field, in order, itself first. */
    val about = mutableMapOf<Pair<String, ItemField?>, MutableList<HistoryEntry>>()

    fun add(entry: HistoryEntry) {
        order[entry.id] = order.size
        for (field in entry.change.written()) {
            about.getOrPut(entry.about to field) { mutableListOf() } += entry
            last.put(entry.itemId to field, entry)?.let { before[entry.id to field] = it }
        }
    }

    /** [entry] was made on what my change [other] had written. */
    fun madeOn(
        entry: HistoryEntry,
        other: String,
    ) = entry.change.written().filterNotNull().any { field ->
        before[entry.id to field]?.let { it.undoes == null && (it.redoes ?: it.id) == other } == true
    }

    /**
     * The [item] before my [entry]; but as its phone saw it where that Undo takes back what an Undo of an older change
     * of mine, which it did not know, had taken off the list already: a Redo puts it on again.
     */
    fun seen(
        entry: HistoryEntry,
        item: ItemValues,
    ): ItemValues {
        val undo = (entry.change as? HistoryChange.Edit)?.takeIf { entry.undoes in order } ?: return item
        val change = order.getValue(entry.undoes)
        val off =
            undo.fields.filter { field ->
                val other = before[entry.id to field]?.takeIf { !entry.saw(it) }
                order[other?.undoes]?.let { it < change } == true
            }
        return item.copy(fields = item.fields.with(off, undo.before))
    }
}

/** What a step of a change in conflict takes back. */
private enum class Part { Other, Before, Check }

/**
 * This Undo left [field] alone, though my phone knew their last write of the entries [before] the change: someone wrote
 * it since, so it is done. Not so the check, which has its own step.
 */
private fun HistoryEntry.passed(
    field: ItemField?,
    before: List<HistoryEntry>,
) = change is HistoryChange.Edit && field != null && field !in change.fields && knew(field, before)

/** My phone knew their last write of [field] of the entries [before] the change. */
private fun HistoryEntry.knew(
    field: ItemField?,
    before: List<HistoryEntry>,
) = before.all { field !in it.change.written() || saw(it) }

/** What this entry, about a change in conflict, says something about, if it names a half. */
private fun HistoryEntry.part() =
    when {
        half == ConflictHalf.Before -> Part.Before
        change is HistoryChange.SetHave -> Part.Check
        else -> Part.Other
    }

/** What is left of this step without [theirs]: of an add or a removal nothing, as an item is taken as a whole. */
private fun HistoryStep.without(theirs: Set<ItemField?>): HistoryStep {
    if (theirs.none { it in change.written() }) return this
    val edit = change as? HistoryChange.Edit ?: HistoryChange.Edit(ItemFields(""), ItemFields(""))
    return copy(reverses = edit.copy(before = edit.before.with(theirs, edit.after)))
}

/**
 * What my [write], an edit or a removal, replaced unseen by [log], [side], and how far I am with undoing it. [late]: it
 * is itself an Undo or Redo.
 */
private class Conflict(
    val write: HistoryEntry,
    private var side: OtherSide,
    private val log: List<Pair<String?, HistoryEntry>>,
    val late: Boolean,
) {
    private val before = log.map { it.second }.takeWhile { it != write }

    private val edit = write.change as? HistoryChange.Edit

    /** Its two steps, the lower one first. */
    val parts = listOfNotNull(if (edit == null) Part.Check else Part.Before.takeIf { !late }, Part.Other)

    /** The change, or its last Redo as a whole: what others wrote from here on stops its steps (H4). */
    var from = write
        private set

    /** The item as my last entry about this change left it, or as it was removed if that made it [gone]. */
    var now = ItemValues(edit?.after ?: ItemFields(""), have = false, createdAt = null).after(write.change)
        private set
    var gone = edit == null
        private set

    /** What of the other version someone else wrote, and what I did, on my other phone. */
    val theirs get() = side.theirs - side.mine
    val ours get() = side.mine

    /** The fields in which my other phone had left just what this edit wrote. */
    val alike get() = side.mine.filterNotNull().filter { side.fields[it] == edit?.after?.get(it) }

    /** What someone else is known to have written last there; the rest of [theirs] only an Undo of mine showed. */
    val hers = Conflicts.hers(write, log)

    /** What of the other version no Undo of mine has shown yet; null is the check. */
    private var shows: Set<ItemField?> = side.theirs
    val isOpen get() = shows.isNotEmpty()

    /** My Undo of the add took off what my other phone had written before this removal. */
    private var stale = false

    /** It took this edit off while something of it still stood, so that may stand again ([TakenSteps]). */
    var tookOff = false
        private set

    /** Puts back what was there before that. What had been undone by then cannot be redone any more. */
    var standAgain: () -> Unit = {}
        private set

    /** The fields that the lower step of an edit has still to take back: what was left alone (H4) is done. */
    private var there: Set<ItemField?> = edit?.fields.orEmpty()

    /** What a later entry of mine found theirs: an Undo that did not know that does not put it back in [there]. */
    private val lost = mutableSetOf<ItemField?>()

    /** The entries that last put on what the steps take back. */
    private var lasts = parts.associateWith { write }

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

    /**
     * The step of [part] on the item as I [left] it; null: there is nothing in it. It brings the item back only
     * while my entry [away] left it removed (an Undo of another removal may have brought it back), and only if this
     * change left it [gone] or has something left to show: then my Undo of the add removed it, also under an edit.
     * [standing]: these values without what I have taken back of them since.
     */
    fun undo(
        part: Part,
        left: ItemValues,
        away: HistoryEntry?,
        standing: (ItemFields) -> ItemFields,
    ): HistoryStep? {
        // An item that I added and nobody else wrote stays gone with the add.
        val open = gone || (shows.isNotEmpty() && (edit == null || side.touched(log, away)))
        // The item of an edit was removed by an Undo, or by the Redo of one that had brought it back.
        val taken = if (edit == null) from else away?.takeIf { it.undoes != null || it.redoes == write.id }
        val removal = (taken?.change as? HistoryChange.Remove).takeIf { away != null && open }
        // It comes back as a whole: also with what of theirs was shown before my Undo of the add took it away.
        val shows = if (removal != null) shows + theirs else shows
        val fields = side.fields.with(side.mine, standing(side.fields))
        val rest = OtherSide(fields, shows.filterNotNull().toSet(), side.have.takeIf { null in shows })
        val back =
            if (part == Part.Before && edit != null) {
                val off = side.off(fields, this.now.fields, left.fields)
                // My other phone's Undo may have put the other version there.
                val now = now.fields.with(theirs.filter { left[it] == side.item[it] }, left.fields)
                HistoryChange.Edit(now.with(there - (side.mine - off), standing(edit.before)), now)
            } else {
                Conflicts.back(left, removal, rest, part == Part.Check)
            }
        val plain = removal != null && side.isEmpty // nothing of the other version is left to show
        val half = if (part == Part.Before) ConflictHalf.Before else ConflictHalf.Other.takeIf { !plain }
        val by = if (half == ConflictHalf.Other) side.by else emptySet()
        return back?.let { HistoryStep(write.id, lasts.getValue(part), half, it, from, by) }
    }

    /**
     * The Redo of [step], one of [undos], on the item as I [left] it: back to how it was before that; the last one puts
     * on again all of mine. Another change of mine may have put back what that Undo had left: it starts from that then.
     */
    fun redo(
        step: HistoryStep,
        left: ItemValues,
    ): HistoryStep {
        val undone = undos.first { it.step == step }
        if (undone.gone) return step.copy(reverses = HistoryChange.Add(left))
        val undo = now.after(step.last.change)
        val now = now.with(undone.wrote.filter { left[it] == undo[it] }, undo)
        val first = start.takeIf { undone === undos.first() }
        val all = first != null && edit != null
        val back = if (all) now.with(edit.fields, first.was) else now.with(undone.wrote, undone.was)
        val check = back.fields == now.fields && back.have != now.have
        val reverses = if (check) HistoryChange.SetHave(now.have) else HistoryChange.Edit(back.fields, now.fields)
        return step.copy(reverses = reverses)
    }

    /**
     * An Undo of this change, [tap]; the same once more is no new step for Redo (H2). One that brought the whole item
     * back replaced all before it, also when it was there: the way back is to remove it.
     */
    fun undone(tap: Undone) {
        val undo = tap.step.last
        val whole = undo.change is HistoryChange.Add
        val was = if (whole) now else now.with(tap.wrote, tap.was)
        val old = tap.copy(was = was, gone = whole)
        now = now.after(undo.change)
        val counts = gone || old.cameBack(edit, undos) || tap.wrote.any { now[it] != was[it] }
        gone = false
        if (whole && counts && edit == null) undos.clear()
        if (undos.isEmpty()) start = old
        if (Part.Before !in parts || undo.half == ConflictHalf.Other) {
            val knew = showed?.let { undo.saw(it) } != false // else it may have left alone what that one wrote since
            showed = undo
            shownBy(tap.wrote, undo)
            if (knew) shows -= shows.filter { undo.passed(it, before) }.toSet()
            there += tap.wrote - lost
        } else {
            // What a Redo that this phone did not know has put on again is still there.
            there = if (undo.saw(lasts.getValue(Part.Before))) emptySet() else there - tap.wrote
        }
        if (counts) undos += old
    }

    /**
     * Of what I [wrote], the other version is shown now where that is on the list, not where it is not. An [undo] of a
     * removal that names no half had not looked for theirs: it showed nothing, also where it wrote the same.
     */
    private fun shownBy(
        wrote: Set<ItemField?>,
        undo: HistoryEntry? = null,
    ) {
        if (undo == null || undo.half != null) shows -= wrote
        shows += side.theirs.filter { it in wrote && now[it] != side.item[it] }
    }

    /**
     * [tap], a Redo of this change; false when it is the same once more (H2). One without a half, or one that removes
     * the item, puts the whole change on again: what others wrote before that, in [landed], replaced the other version,
     * so no step shows it (H4).
     */
    fun redone(
        tap: Undone,
        landed: List<Pair<String?, HistoryEntry>>,
    ): Boolean {
        val redo = tap.step.last
        if (stale) replaced(side.mine.filter { tap.was[it] != side.item[it] }.toSet())
        stale = false
        val (old, wrote) = now to redo.change.written()
        val removes = edit == null && redo.change is HistoryChange.Remove
        // An edit whose Undo had brought the item back: that is gone again.
        val again = undos.lastOrNull()?.takeIf { !removes && redo.change is HistoryChange.Remove }
        now = again?.was ?: now.after(redo.change)
        if (if (removes) gone else now == old) return false
        there += wrote
        if (removes || redo.half == null) {
            whole(redo, landed)
        } else {
            lasts += redo.part() to redo
            // A field that was back at its value from before both is on the list again: the lower step counts as new.
            if (edit != null && wrote.any { it != null && old[it] == edit.before[it] }) lasts += Part.Before to redo
        }
        if (removes) {
            gone = true
            shows = side.theirs
            ended()
        } else {
            takeOff(redo)
        }
        return true
    }

    /** [redo] puts the whole change on again, after what has [landed]. */
    private fun whole(
        redo: HistoryEntry,
        landed: List<Pair<String?, HistoryEntry>>,
    ) {
        val wrote = redo.change.written()
        val since = landed.dropWhile { it.second != from }.filter { it.first != null }
        val theirs = since.flatMap { it.second.change.written() }.toSet()
        replaced(theirs)
        there -= theirs - wrote
        // What my other phone had written alike, as I knew then, is there by this change now.
        val alike = wrote.filter { it !in side.theirs && redo.knew(it, before) }
        side = side.copy(mine = side.mine - alike.toSet())
        from = redo
        lasts += parts.first() to redo
        if (edit == null || wrote.any { it in side.theirs }) lasts += Part.Other to redo
    }

    /**
     * Takes the last of [undos] off, as [redo] is about it: the other version is to be shown again. But the way back
     * to the [start] stays: that of a removal, and when [redo] did not know what my other phone had put on again, and
     * wrote over that.
     */
    private fun takeOff(redo: HistoryEntry) {
        val wrote = redo.change.written()
        // The lower step leaves out what my other phone wrote: the other version there is always to be shown again.
        val knew = redo.half != null || showed?.let { redo.saw(it) } == true
        shownBy(if (knew) wrote else wrote.intersect(side.mine))
        val rest = start?.takeIf { first -> first.gone || wrote.any { now[it] != first.was[it] } }
        if (rest == null || undos.size > 1 || redo.change is HistoryChange.Remove) {
            undos.removeLastOrNull()
        } else if (undos.isEmpty()) {
            undos += rest
        }
    }

    /**
     * My Undo of [other] made [change]: what is shown of [other], from before this removal, is not any more. If it took
     * the item [off], an add that nobody else wrote since, there is nothing left to take back or to show.
     */
    fun tookBack(
        other: HistoryEntry,
        change: HistoryChange,
        off: Boolean,
    ) {
        if (other !in before) return
        if (off) {
            stale = edit == null
            val stood = there.filterNotNull().filter { now.fields[it] == edit?.after?.get(it) }
            tookOff = edit != null && stood.isNotEmpty()
            if (tookOff) {
                val (item, open, own) = Triple(now, shows, there)
                standAgain = {
                    now = item
                    shows = open
                    there = own
                    ended()
                }
            }
            now = now.copy(fields = now.fields.with(stood, edit?.before ?: now.fields))
            shows = emptySet()
            there = emptySet()
        } else if (edit == null) {
            val its = side.item.after(other.change)
            shows -= change.written().filter { it in side.mine && its[it] == side.item[it] }.toSet()
        }
    }

    /** [redo] of an earlier change of mine wrote over what this step had shown: that is to be shown again. */
    fun under(redo: HistoryEntry) {
        val again = redo.change.written().intersect(theirs)
        if (again.isNotEmpty()) lasts += Part.Other to redo
        shows += again
    }

    /**
     * Someone wrote [fields] after the other version, null for the check: that is not to be shown any more. Of [mine]
     * nothing is left to take back either.
     */
    fun replaced(
        fields: Set<ItemField?>,
        mine: Set<ItemField?> = emptySet(),
    ) {
        side =
            side.copy(
                changed = side.changed - fields.filterNotNull().toSet(),
                have = side.have.takeIf { null !in fields },
            )
        shows -= fields
        there -= mine
        lost += mine
    }
}

/** There is something left to show, and the item then comes back with all of these [fields] of the others. */
private fun Conflict.shows(fields: Set<ItemField?>) = isOpen && theirs.containsAll(fields)

/** An Undo of a change in conflict, [step], and what its Redo goes back to: the item [gone], or as it [was]. */
private data class Undone(
    val step: HistoryStep,
    val was: ItemValues,
    val gone: Boolean = false,
) {
    val wrote get() = step.last.change.written()
}

/**
 * This Undo brought the item of an [edit] back, which an Undo of my add had removed: that counts also when it came back
 * as the edit had left it, but only once ([undos]: those before it).
 */
private fun Undone.cameBack(
    edit: HistoryChange.Edit?,
    undos: List<Undone>,
) = gone && edit != null && undos.none { it.gone }

/** Someone else wrote the item too, by its [log] before my entry [until]; without their log, what is shown says so. */
private fun OtherSide.touched(
    log: List<Pair<String?, HistoryEntry>>,
    until: HistoryEntry?,
) = theirs.any { it !in mine } || log.takeWhile { it.second != until }.any { it.first != null }

/**
 * What my other phone wrote is its own change's to take back, but not where that is undone, so that [fields] is what is
 * left of it, and [now], what I wrote, is still on the list as I [left] it. But if an older change of mine wrote the
 * same and that is what is left, it is that change's to take back.
 */
private fun OtherSide.off(
    fields: ItemFields,
    now: ItemFields,
    left: ItemFields,
): Set<ItemField?> {
    val there = mine.filterNotNull().filter { left[it] == now[it] }
    return there.filter { fields[it] != this.fields[it] && fields[it] != now[it] }.toSet()
}

/** This item with the [wrote] fields, null for the check, as in [from]. */
internal fun ItemValues.with(
    wrote: Collection<ItemField?>,
    from: ItemValues,
) = copy(fields = fields.with(wrote, from.fields), have = if (null in wrote) from.have else have)
