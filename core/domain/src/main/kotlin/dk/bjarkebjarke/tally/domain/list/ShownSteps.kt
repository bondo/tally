package dk.bjarkebjarke.tally.domain.list

/**
 * What my last Undos in a row wrote, or my last Redos, so that both run out (M3.md H5). The step of a change in
 * conflict with my other phone writes what is left of that phone's version, so once another step has written over that,
 * it has something to show again. That can be right, but two steps would do it in turn for ever. So such a step may
 * write the same once more only if something new came to its item since it last did: each step writes only a few
 * values, so there is an end to what is new. [mine]: my entries in order.
 */
internal class ShownSteps(
    mine: List<HistoryEntry>,
) {
    /** One field of an [item] as a step wrote it: [id] and [half] say which step, as in [HistoryStep]. */
    private data class Shown(
        val item: String,
        val id: String,
        val half: ConflictHalf?,
        val field: ItemField,
        val value: Any?,
    )

    private val order = mine.withIndex().associate { (at, entry) -> entry.id to at }

    /** What was written, and whether something new came to its step since that last wrote it. */
    private val shown = mutableMapOf<Shown, Boolean>()

    /** Whether my last entry was an Undo, a Redo or, null, a change: only steps the same way count. */
    private var undo: Boolean? = null

    /**
     * My [entry] about the change [id]. It is something new if it is an edit and wrote what that step had not, or if
     * it [counts] whatever it wrote, as it cannot be taken twice: without a conflict, or a Redo that took an Undo off
     * the stack.
     * Unless [both], it is new only to the steps that come after it on the way: for an Undo those of older changes, for
     * a Redo those of newer ones. The others had their turn before it.
     */
    fun add(
        id: String,
        entry: HistoryEntry,
        counts: Boolean,
        both: Boolean,
    ) {
        val way = if (entry.undoes == null && entry.redoes == null) null else entry.undoes != null
        if (way != undo) shown.clear()
        undo = way
        if (way == null) return
        val edit = entry.change as? HistoryChange.Edit
        val wrote = edit?.let { shown(entry.itemId, id, entry.half, it, it.after) }.orEmpty()
        if (counts || !shown.keys.containsAll(wrote)) {
            shown.replaceAll { step, isNew ->
                isNew || (step.item == entry.itemId && (both || (at(step.id) < at(id)) == way))
            }
        }
        shown += wrote.associateWith { false }
    }

    /** As the next Undo, or if not [undo] Redo, [step] would write only what it did before, with nothing new since. */
    fun repeats(
        step: HistoryStep,
        undo: Boolean,
    ): Boolean {
        val edit = step.change as? HistoryChange.Edit ?: return false
        val next = shown(step.last.itemId, step.id, step.half, edit, edit.before)
        return undo == this.undo && next.all { shown[it] == false }
    }

    private fun at(id: String) = order[id] ?: -1

    /** What a step writes of the fields of [edit], with their values in [to]. */
    private fun shown(
        item: String,
        id: String,
        half: ConflictHalf?,
        edit: HistoryChange.Edit,
        to: ItemFields,
    ) = edit.fields.map { Shown(item, id, half, it, to[it]) }
}
