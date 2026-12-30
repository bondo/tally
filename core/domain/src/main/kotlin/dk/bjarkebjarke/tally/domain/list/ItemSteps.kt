package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.Flow

/** What a tap on Undo or Redo did to my newest change left to take back or put on again (M3-04.3; M3.md H4). */
sealed interface ItemStep {
    /** [change] was queued, also offline; [name]: its item's before it. */
    data class Done(
        val change: HistoryChange,
        val name: String,
    ) : ItemStep

    /** Nothing written: of a change of mine of one item, last seen as [name], nothing was left, or it was refused. */
    data class ChangedSince(
        val name: String,
    ) : ItemStep

    /** Nothing written: the item of a move of mine, last seen as [name], has another place since (M2.md K16). */
    data class MovedSince(
        val name: String,
    ) : ItemStep

    /**
     * [count] changes of mine had nothing left to take back: the tap passed over them (M3-28; M3.md H4) and came to
     * [end], of an older one: [Done] or [ListFull]; any other says that it took nothing back.
     */
    data class Skipped(
        val count: Int,
        val end: ItemStep,
    ) : ItemStep

    /** The item cannot come back past [CountedWrites.MAX_ITEMS] items (M2.md L8): nothing written, the step stays. */
    data object ListFull : ItemStep

    /** The list's `schemaVersion` is newer than this app knows (M2-80): nothing written. */
    data object ReadOnly : ItemStep

    /** There is no such change, or only one made while the tap waited. */
    data object Nothing : ItemStep

    /**
     * Signed out, the copy has no such list (or no order document, for a move) or ended, a refused change took long, or
     * no room ([ItemDenial.noRoom]).
     */
    data object Failed : ItemStep
}

/**
 * Undo and Redo of this user's own changes of a list since it was first opened ([Items.open]), its moves
 * ([ItemOrders.move]) among them (M2.md K16), in memory (M3-04.3; M3.md H1, H4). Throws nothing but
 * `CancellationException`.
 */
interface ItemSteps {
    /**
     * Takes back the newest change of [listId] that still stands, also one that was still being made at the tap,
     * per field and never over what someone else wrote since, written as [Items] writes such a change. One with nothing
     * left to take back is passed over, and the same tap goes on ([ItemStep.Skipped]), but not past one that was
     * refused while the tap was under way. Taps go one at a time, each on what the one before left. An edit goes back
     * to the item as its sheet opened it. A tap may wait a few seconds for what follows a refused change.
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
