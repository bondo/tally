package dk.bjarkebjarke.tally.domain.list

/**
 * What my last Undos in a row wrote, or my last Redos, so that both run out (M3.md H5). The step of a change in
 * conflict with my other phone writes what is left of that phone's version, so once another step has written over that,
 * it has something to show again. That can be right, but two steps would do it in turn for ever. So such a step may
 * write the same once more only if something new came to its item since it last did: each step writes only a few
 * values, so there is an end to what is new.
 */
internal class ShownSteps {
    /** One field as a step wrote it: [id] and [half] say which step, as in [HistoryStep]. */
    private data class Shown(
        val id: String,
        val half: ConflictHalf?,
        val field: ItemField,
        val value: Any?,
    )

    /** How often something new came to each item, and how often it had when each of these was last written. */
    private val news = mutableMapOf<String, Int>()
    private val shown = mutableMapOf<Shown, Int?>()

    /** Whether my last entry was an Undo, a Redo or, null, a change: only steps the same way count. */
    private var undo: Boolean? = null

    /**
     * My [entry] about the change [id]. It is something new if it wrote what that step had not, or if it [counts]
     * whatever it wrote, as it cannot be taken twice: without a conflict, or a Redo that took an Undo off the stack.
     */
    fun add(
        id: String,
        entry: HistoryEntry,
        counts: Boolean,
    ) {
        val way = if (entry.undoes == null && entry.redoes == null) null else entry.undoes != null
        if (way != undo) shown.clear()
        undo = way
        val wrote = (entry.change as? HistoryChange.Edit)?.let { shown(id, entry.half, it, it.after) }.orEmpty()
        if (counts || !shown.keys.containsAll(wrote)) news.merge(entry.itemId, 1, Int::plus)
        wrote.forEach { shown[it] = news[entry.itemId] }
    }

    /** As the next Undo, or if not [undo] Redo, [step] would write only what it did before, with nothing new since. */
    fun repeats(
        step: HistoryStep,
        undo: Boolean,
    ): Boolean {
        val edit = step.change as? HistoryChange.Edit ?: return false
        val last = shown(step.id, step.half, edit, edit.before).map { shown[it] }
        return undo == this.undo && last.all { it != null && it == news[step.last.itemId] }
    }

    /** What a step writes of the fields of [edit], with their values in [to]. */
    private fun shown(
        id: String,
        half: ConflictHalf?,
        edit: HistoryChange.Edit,
        to: ItemFields,
    ) = edit.fields.map { Shown(id, half, it, to[it]) }
}
