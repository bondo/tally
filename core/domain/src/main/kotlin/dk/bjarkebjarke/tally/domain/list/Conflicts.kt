package dk.bjarkebjarke.tally.domain.list

/** The half of a conflict that a step, or its Undo or Redo entry, is about (M3.md H5; `step` in H7). */
enum class ConflictHalf {
    /** Between what I wrote and the other version. */
    Other,

    /** Between the other version and the value from before both. */
    Before,
}

/**
 * What an edit or a removal of mine replaced unseen (M3.md H3): the values in [fields] of those it [changed], and the
 * check, [have], if I removed an item whose check was not as I saw it, else null. [mine]: the fields that I had
 * changed myself on another phone, also to the same value; [by]: who wrote the rest, empty when that log is gone.
 */
data class OtherSide(
    val fields: ItemFields,
    val changed: Set<ItemField>,
    val have: Boolean? = null,
    val mine: Set<ItemField> = emptySet(),
    val by: Set<String> = emptySet(),
)

/** The other side of a conflict (M3.md H3); M3-11.1 makes the two steps of its Undo from it (H5). */
internal object Conflicts {
    /**
     * What [write], an entry of mine, replaced unseen, by [log], all known entries of its item in order, each with its
     * writer's uid, null for mine: what the last entries between its base and it left. Null: nothing. A value other
     * than the one I saw, after an Undo or Redo also the same one if someone else wrote it; never the one [write] left.
     * A write without an entry (an older app version) is not a conflict. When their log is gone, my Undo that showed
     * their version says what it was.
     */
    fun otherSide(
        write: HistoryEntry,
        log: List<Pair<String?, HistoryEntry>>,
    ): OtherSide? =
        // A stub, for the failing test: it finds nothing.
        if (log.any { it.second === write }) null else OtherSide(ItemFields(""), emptySet())
}
