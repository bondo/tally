package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.Flow

/** What a tap on Undo or Redo did to my newest change left to take back or put on again (M3-04.3; M3.md H4). */
sealed interface ItemStep {
    /** [change] was queued, also offline; [name]: its item's before it. */
    data class Done(
        val change: HistoryChange,
        val name: String,
    ) : ItemStep

    /** The item, last seen as [name], was changed since, or my change refused: nothing written; the next goes on. */
    data class ChangedSince(
        val name: String,
    ) : ItemStep

    /** The item cannot come back past [CountedWrites.MAX_ITEMS] items (M2.md L8): nothing written, the step stays. */
    data object ListFull : ItemStep

    /** The list's `schemaVersion` is newer than this app knows (M2-80): nothing written. */
    data object ReadOnly : ItemStep

    /** There is no such change, or only one made while the tap waited. */
    data object Nothing : ItemStep

    /** Nobody is signed in, the copy has no such list or was terminated, or the check of a refused change took long. */
    data object Failed : ItemStep
}

/**
 * Undo and Redo of this user's own changes of a list since it was first opened ([Items.open]), in memory (M3-04.3;
 * M3.md H1, H4). Throws nothing but `CancellationException`.
 */
interface ItemSteps {
    /**
     * Takes back the newest change of [listId] that still stands, per field and never over what someone else wrote
     * since, written as [Items] writes such a change. Taps go one at a time, each on what the one before left. One
     * waits a few seconds while a refused change is checked, if that tells which change is next. An edit goes back to
     * the item as its sheet opened it.
     */
    suspend fun undo(listId: String): ItemStep

    /** Puts the change last taken back on again, as [undo]; a new change of this user ends that. */
    suspend fun redo(listId: String): ItemStep

    /** Whether [undo] and [redo] have a change to go to, as it changes. */
    fun offered(listId: String): Flow<StepsOffered>

    /**
     * The screen left [listId]: its changes are forgotten. Not when the collector of [Items.open] stops, as that does a
     * while after the app went to the background too.
     */
    fun close(listId: String)
}
