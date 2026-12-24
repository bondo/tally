package dk.bjarkebjarke.tally.domain.list

/**
 * [mine], my entries in order, folded into the two stacks of [History.stacks]. An edit in conflict has two steps on the
 * undo stack, [ConflictHalf.Other] above [ConflictHalf.Before] (M3.md H5), and is still one change for an Undo or Redo
 * without a half, made before my phone had seen the other version: that one leaves the two steps where they are.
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

    /** The edits whose other version an Undo of mine has shown: my own log says so, also when nobody has looked. */
    private val shown = mine.filter { it.half == ConflictHalf.Other }.mapNotNull { it.undoes }.toSet()
    private val sides = mutableMapOf<String, OtherSide>()

    /** Each item as my entries left it; only the values that they wrote mean anything. */
    private val left = mutableMapOf<String, ItemValues>()
    private val undoable = LinkedHashMap<Key, HistoryStep>()
    private val redoable = LinkedHashMap<Key, HistoryStep>()

    /** Whether each change, or half of a conflict, stands or is undone. */
    private val stands = mutableMapOf<Key, Boolean>()

    init {
        mine.forEach(::add)
    }

    /** What showing the other version writes follows from the item as I left it, also after an Undo without a half. */
    val undo: List<HistoryStep>
        get() =
            undoable.map { (key, step) ->
                val side = sides[key.id].takeIf { key.half == ConflictHalf.Other }
                val now = left.getValue(step.last.itemId).fields
                side?.let { step.copy(reverses = Conflicts.other(now, it), by = it.by) } ?: step
            }

    val redo: List<HistoryStep> get() = redoable.values.toList()

    private fun add(entry: HistoryEntry) {
        val change = entry.change
        val start = ItemValues((change as? HistoryChange.Edit)?.after ?: ItemFields(""), have = false, createdAt = null)
        left[entry.itemId] = (left[entry.itemId] ?: start).after(change)
        val id = entry.undoes ?: entry.redoes ?: entry.id
        // No conflict found (her log is gone, or nobody looked): a half stands for the edit, which is one step then.
        val key = Key(id, entry.half.takeIf { id in sides })
        val step = HistoryStep(id, entry, entry.half, first = byId[id].takeIf { entry.half != null })
        when {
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
                    if (key.half != null || Key(key.id, ConflictHalf.Other) !in undoable) undoable[key] = step
                }
            }

            else -> {
                redoable.clear()
                changed(key, step)
            }
        }
    }

    /** A new change of mine: one step, or the two of a conflict. Those of a removal come with M3-11.1.1. */
    private fun changed(
        key: Key,
        step: HistoryStep,
    ) {
        val (entry, edit) = step.last to step.last.change as? HistoryChange.Edit
        val looked = edit != null && (others != null || key.id in shown)
        val side = if (looked) Conflicts.otherSide(entry, logs.getValue(entry.itemId)) else null
        stands[key] = true
        if (edit == null || side == null) {
            undoable[key] = step
            return
        }
        sides[key.id] = side
        val before = step.copy(half = ConflictHalf.Before, reverses = Conflicts.before(edit, side))
        for (half in listOf(before, step.copy(half = ConflictHalf.Other))) {
            stands[Key(key.id, half.half)] = true
            undoable[Key(key.id, half.half)] = half
        }
    }

    private data class Key(
        val id: String,
        val half: ConflictHalf?,
    )
}
