package dk.bjarkebjarke.tally.domain.list

/**
 * What the steps of changes in conflict wrote since I last turned round, so that Undo and Redo run out (M3.md H5). Such
 * a step writes what is left of the other version, so once another step has written over that, it has something to show
 * again. That can be right, but two steps would do it in turn for ever. So a step may write the same once more only if
 * something new came since it last did: each step writes only a few values, so there is an end to what is new.
 */
internal class ShownSteps {
    /** One field as a step wrote it: [id] and [half] say which step, as in [HistoryStep]. */
    private data class Shown(
        val id: String,
        val half: ConflictHalf?,
        val field: ItemField,
        val value: Any?,
    )

    /** How often something new came, and how often it had when each of these was last written. */
    private var news = 0
    private val shown = mutableMapOf<Shown, Int>()

    /** Whether my last entry was an Undo, a Redo or, null, a change: only steps the same way count. */
    private var undo: Boolean? = null

    /**
     * My [entry] about the change [id], on the item as I [left] it before that. It is something new if it wrote what no
     * step had, or over a value that its phone had not seen there, or if it is [new] for another reason.
     */
    fun add(
        id: String,
        entry: HistoryEntry,
        left: ItemValues?,
        new: Boolean,
    ) {
        val way = if (entry.undoes == null && entry.redoes == null) null else entry.undoes != null
        if (way != undo) shown.clear()
        undo = way
        val edit = entry.change as? HistoryChange.Edit
        val wrote = edit?.let { shown(id, entry.half, it, it.after) }.orEmpty()
        val unseen = edit == null || edit.fields.any { left?.fields?.get(it) != edit.before[it] }
        if (new || unseen || !shown.keys.containsAll(wrote)) news++
        wrote.forEach { shown[it] = news }
    }

    /** As the next Undo, or if not [undo] Redo, [step] would write only what it did before, with nothing new since. */
    fun repeats(
        step: HistoryStep,
        undo: Boolean,
    ): Boolean {
        val edit = step.change as? HistoryChange.Edit
        return undo == this.undo && edit != null &&
            shown(step.id, step.half, edit, edit.before).all { shown[it] == news }
    }

    /** What a step writes of the fields of [edit], with their values in [to]. */
    private fun shown(
        id: String,
        half: ConflictHalf?,
        edit: HistoryChange.Edit,
        to: ItemFields,
    ) = edit.fields.map { Shown(id, half, it, to[it]) }
}
