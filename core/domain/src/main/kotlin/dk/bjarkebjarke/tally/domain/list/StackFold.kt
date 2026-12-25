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

    /** The fields that each edit in conflict, or its last Redo without a half, wrote; none after such an Undo. */
    private val there = mutableMapOf<String, Set<ItemField>>()

    /** The fields of the other version of each edit that an Undo of mine has put on the list, till its Redo. */
    private val put = mutableMapOf<String, Set<ItemField>>()

    init {
        mine.forEach(::add)
    }

    /**
     * What the steps of a conflict write follows from the item as I left it, also after an Undo without a half. But the
     * lower one, once it was put on again, reverses what that Redo wrote.
     */
    val undo: List<HistoryStep>
        get() =
            undoable.mapNotNull { (key, step) ->
                val side = sides[key.id].takeIf { key.half != null } ?: return@mapNotNull step
                val item = left.getValue(step.last.itemId)
                if (key.id in removals) {
                    val gone = last[step.last.itemId to null]?.change as? HistoryChange.Remove
                    val back = Conflicts.back(item, gone, side, key.check) ?: return@mapNotNull null
                    val plain = step.copy(half = null, reverses = back)
                    return@mapNotNull if (side.isEmpty) plain else step.copy(reverses = back, by = side.by)
                }
                val now = item.fields
                val edit = byId.getValue(key.id).change as HistoryChange.Edit
                when {
                    key.half == ConflictHalf.Other -> step.copy(reverses = Conflicts.other(now, side), by = side.by)
                    step.last.half == ConflictHalf.Before -> step
                    else -> step.copy(reverses = Conflicts.before(edit, put(key.id, now), there.getValue(key.id)))
                }
            }

    /** The Undo of a removal in conflict is reversed on the item as I left it, as my other phone may write a part. */
    val redo: List<HistoryStep>
        get() =
            redoable.values.map { step ->
                val now = HistoryChange.Add(left.getValue(step.last.itemId))
                val other = step.id in removals && step.last.change is HistoryChange.Add && step.last.change != now
                if (other) step.copy(reverses = now) else step
            }

    /** The other version of the edit [id] as far as I put it on the list, else what I [left] there (H4). */
    private fun put(
        id: String,
        left: ItemFields,
    ) = sides.getValue(id).let { it.copy(fields = left.with(put[id].orEmpty(), it.fields)) }

    /** An Undo or Redo about [key] leaves [mine] of my edit on the list, or [theirs] of the other version. */
    private fun leaves(
        key: Key,
        mine: Set<ItemField>,
        theirs: Set<ItemField>,
    ) {
        when (key.half) {
            null -> there[key.id] = mine
            ConflictHalf.Other -> put[key.id] = theirs
            ConflictHalf.Before -> Unit
        }
    }

    private fun add(entry: HistoryEntry) {
        val change = entry.change
        val start = ItemValues((change as? HistoryChange.Edit)?.after ?: ItemFields(""), have = false, createdAt = null)
        val id = entry.undoes ?: entry.redoes ?: entry.id
        if (id == entry.id) forget(entry)
        left[entry.itemId] = (left[entry.itemId] ?: start).after(change)
        change.written().forEach { last[entry.itemId to it] = entry }
        val wrote = change.written().filterNotNull().toSet()
        val key = key(id, entry)
        val step = step(id, entry)
        when {
            id in removals && change.written().size > ItemField.entries.size -> { // an add or a removal
                whole(key, step)
            }

            entry.undoes != null -> {
                if (stands[key] == true) {
                    stands[key] = false
                    leaves(key, mine = emptySet(), theirs = wrote)
                    undoable -= key
                    redoable[key] = step
                }
            }

            entry.redoes != null -> {
                if (stands[key] == false) {
                    stands[key] = true
                    leaves(key, mine = wrote, theirs = emptySet())
                    redoable -= key
                    redone(key, step)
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
        val first = removals[id] ?: byId[id].takeIf { !whole }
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
     * A Redo without a half, made before the other version was shown, makes the edit my newest change again, and so its
     * two steps; the one that shows the other version stays dropped if it was, unless the Redo wrote some of it (H4).
     */
    private fun redone(
        key: Key,
        step: HistoryStep,
    ) {
        if (key.half != null || Key(key.id, ConflictHalf.Other) !in undoable) {
            undoable[key] = step
            return
        }
        val halves = undoable.filterKeys { it.id == key.id }
        undoable -= halves.keys
        val wrote =
            step.last.change
                .written()
                .any { it in sides.getValue(key.id).changed }
        for ((of, old) in halves) {
            val again = wrote || of.half == ConflictHalf.Before
            undoable[of] = if (again) step.copy(half = of.half, first = byId[key.id]) else old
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
                .toSet()
        for ((id, side) in sides) {
            if (byId.getValue(id).itemId != entry.itemId) continue
            sides[id] = side.copy(changed = side.changed - (theirs - put[id].orEmpty()))
        }
    }

    /** A new change of mine: one step, or the two of a conflict. */
    private fun changed(
        key: Key,
        step: HistoryStep,
    ) {
        val (entry, edit) = step.last to step.last.change as? HistoryChange.Edit
        val looked = others != null || key.id in shown
        val side = if (looked) Conflicts.otherSide(entry, logs.getValue(entry.itemId)) else null
        stands[key] = true
        if (side == null) {
            undoable[key] = step
            return
        }
        sides[key.id] = side
        if (edit == null) removals[key.id] = entry else there[key.id] = edit.fields
        val halves = listOf(ConflictHalf.Before, ConflictHalf.Other).map { Key(key.id, it) }
        for (of in if (edit == null) parts(key.id) else halves) {
            stands[of] = true
            undoable[of] = step.copy(half = of.half)
        }
    }

    private data class Key(
        val id: String,
        val half: ConflictHalf?,
        val check: Boolean = false,
    )
}
