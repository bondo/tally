package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.NameError
import kotlinx.coroutines.flow.Flow

/** The lists of the signed-in user (M2.md L1 to L4, L19). Throws nothing but `CancellationException`. */
interface Lists {
    /**
     * The visible lists as a [ListsOverview], from the user's own lists and, while in a household, the
     * lists shared with it; follows both queries and the household. Follows pending local writes too.
     * Null when the lists could not be read, as [OverviewReads.overview] says (M2-152); collecting again reads them
     * again.
     */
    fun overview(): Flow<ListsOverview?>

    /**
     * Creates a private list with counts 0 under a new auto-id, named as [ListValidation.normalizedListName] says. The
     * write is queued at once, also offline (M2.md L4): the answer does not wait for the server.
     */
    suspend fun create(
        kind: ListKind,
        name: String,
    ): ListCreation

    /** Renames [listId] with an update of `name` and `updatedAt` only; queued at once like [create]. */
    suspend fun rename(
        listId: String,
        name: String,
    ): ListRename

    /**
     * VIS-02: shares the caller's own private list [listId], read from the server, with their household, awaited.
     * It needs a connection (SYNC-03): a screen runs it through `Connectivity.whenOnline`, as for `Households`. Its
     * write is never queued (M2-333): one that loses the connection is [ListSharing.Failed] and is not sent later.
     * A list that the server has as asked already is [ListSharing.Done] (M2-335, [isAsAsked]).
     */
    suspend fun share(listId: String): ListSharing

    /** VIS-04: sets `sharedWith` of the caller's own shared list [listId] back to null, as [share] does its write. */
    suspend fun stopSharing(listId: String): ListSharing

    /**
     * LIST-04, PLAN 3.1 Delete list (M2.md L4): the `deleting` flag, queued at once also offline (the list leaves the
     * overview), then once it is acknowledged the items read from the server, deleted in pages of 5, then its history,
     * then the list, which stays for its creator when only they can delete a part of that ([HistoryDelete]).
     * Returns when that pass ends (a caller that must not wait runs it in the application scope); [finishDeletes]
     * resumes it. The delete of a shared list needs a connection (LIST-04.3): a screen runs it through
     * `Connectivity.whenOnline`, as for [share]. Its flag is never queued (M2-330.1): it is sent only while the
     * list is as the user saw it ([SeenList.isStill]), and once more when the rules refuse it.
     */
    suspend fun delete(listId: String): ListDeletion

    /**
     * PLAN 3.1 Delete list's resume at an app start (M2-21.1): once this phone's queued writes are acknowledged, the
     * flagged lists of the user's own and (in a household) its shared lists from the server, and [delete]'s pass on
     * each, one by one; each list found with how its pass ended. A list flagged only by a write still queued here is
     * left to the call that queued it. Offline the wait never answers while a write is queued, nor the household's
     * read while the user's doc is not cached; else it finds nothing. M2-21.2 runs it in the app's scope, and again at
     * a later start in the same process unless it was [FinishedDeletes.complete] (M2-173), and on a later day when
     * lists are [FinishedDeletes.waiting].
     */
    suspend fun finishDeletes(): FinishedDeletes
}

/**
 * How a [Lists.finishDeletes] ended: each of the [lists] it found with how its pass ended, and whether the server
 * [answered] the wait for the queued writes and every query it sent. A query the server denied is answered; the
 * household asked for is the one this phone knew, and a run that could not read the household is not answered, nor is
 * one that asked for nothing as the phone has too little free space ([FreeSpace], M2-372.4). [waiting]: those of
 * [lists] whose history goes on on a later day, as today's [HistoryBudget] is used up (M3-12.1.2).
 */
data class FinishedDeletes(
    val lists: Map<String, ListDeletion>,
    val answered: Boolean,
    val waiting: Set<String> = emptySet(),
) {
    /** Whether the run counts as the process's one that day: all answered, and no pass stopped but the [waiting]. */
    val complete: Boolean get() = answered && lists.none { (id, end) -> end == ListDeletion.Left && id !in waiting }
}

/** How a share or a stop sharing ended (VIS-02, VIS-04). */
sealed interface ListSharing {
    /** The server holds the list's `sharedWith` as asked, by this change or already before it (M2-335). */
    data object Done : ListSharing

    /** Share only: the caller is in no household (OQ-20). Nothing written. */
    data object NoHousehold : ListSharing

    /** The list's `schemaVersion` is newer than this app knows (M2-80): nothing written. */
    data object ReadOnly : ListSharing

    /** As [ListCreation.NoRoom], before the server is asked (M2-372.1). */
    data object NoRoom : ListSharing

    /** Signed out, not the caller's own list in the state needed (not deleting), offline, cut off, or refused. */
    data object Failed : ListSharing
}

/** How [Lists.delete] ended. */
sealed interface ListDeletion {
    /**
     * List and items gone, or the list no longer readable: finished either way, no SYNC-02 message (PLAN 3.1). Also
     * when all that is left is a history from before the share, which only the list's creator can delete: the list
     * stays hidden, and their app ends it at its next start (M3.md H11).
     */
    data object Deleted : ListDeletion

    /**
     * The flag is queued or written, but the pass stopped (offline server read, a sign-out, too little free space on
     * the phone); a later start ends it, on a later day when the day's [HistoryBudget] is used up (M3-12.1.2).
     * Also when a sign-out came while a refused flag was checked: the list is then back.
     */
    data object Left : ListDeletion

    /**
     * The list's `schemaVersion` is newer than this app knows (M2-80): nothing written or deleted. When it was raised
     * after the flag was queued and the server refused that, the user is told ([Items.denials]).
     */
    data object ReadOnly : ListDeletion

    /**
     * Signed out, the list not one of the visible ones, or the server refused the flag, also when it was sent once
     * more, or its check was never answered; the user is told of a refused one ([Items.denials], SYNC-02.6). So is a
     * shared list that someone changed just before the flag came, and a flag that the phone has too little free space
     * to send, or to send again ([FreeSpace], M2-372.2). Nothing deleted.
     */
    data object Failed : ListDeletion

    /**
     * A shared list whose flag got no answer from the server, as the connection was lost: nothing is queued
     * (M2-330.1). When only the answer was lost, the server holds the flag, and a later start finishes the delete.
     */
    data object NeedsConnection : ListDeletion
}

sealed interface ListCreation {
    data class Created(
        val id: String,
    ) : ListCreation

    data class InvalidName(
        val error: NameError,
    ) : ListCreation

    /** Nobody is signed in, or a sign-out is ending. Nothing written. */
    data object Failed : ListCreation

    /** The phone has too little free space ([FreeSpace], M2-372.2): nothing written; told of on [Items.denials]. */
    data object NoRoom : ListCreation
}

sealed interface ListRename {
    data object Renamed : ListRename

    data class InvalidName(
        val error: NameError,
    ) : ListRename

    /** The list's `schemaVersion` is newer than this app knows (M2-80): nothing written. */
    data object ReadOnly : ListRename

    /** Nobody is signed in, a sign-out is ending, or the list is not one of the visible ones. Nothing written. */
    data object Failed : ListRename

    /** As [ListCreation.NoRoom]. */
    data object NoRoom : ListRename
}
