package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.NameError
import kotlinx.coroutines.flow.Flow

/** The lists of the signed-in user (M2.md L1 to L4, L19). Throws nothing but `CancellationException`. */
interface Lists {
    /**
     * The visible lists as [ListOverview.visible] makes them, from the user's own lists and, while in a household, the
     * lists shared with it; follows both queries and the household. Follows pending local writes too.
     */
    fun overview(): Flow<List<TallyList>>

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
     * It needs a connection (SYNC-03): a screen runs it through `Connectivity.whenOnline`, as for `Households`.
     */
    suspend fun share(listId: String): ListSharing

    /** VIS-04: sets `sharedWith` of the caller's own shared list [listId] back to null, as [share] does its write. */
    suspend fun stopSharing(listId: String): ListSharing

    /**
     * LIST-04, PLAN 3.1 Delete list (M2.md L4): the `deleting` flag, queued at once also offline (the list leaves the
     * overview), then once it is acknowledged the items read from the server, deleted in pages of 5, then the list.
     * Returns when that pass ends (a caller that must not wait runs it in the application scope); [finishDeletes]
     * resumes it.
     */
    suspend fun delete(listId: String): ListDeletion

    /**
     * The resume of PLAN 3.1 Delete list, at an app start (M2-21.1): once this phone's queued writes are acknowledged
     * (its own flag included), the server's flagged lists of the two start queries, `createdBy == uid` and, while in a
     * household, `sharedWith == householdId`, each with `deleting == true`, and [delete]'s pass on each list found, one
     * after the other. A query that fails (denied, offline) skips only itself. Answers each list found with how its
     * pass ended; empty when signed out or nothing is found. Offline the wait never answers: the caller runs it in
     * the application scope (M2-21.2).
     */
    suspend fun finishDeletes(): Map<String, ListDeletion>
}

/** How a share or a stop sharing ended (VIS-02, VIS-04). */
sealed interface ListSharing {
    /** The server holds the list's new `sharedWith`. */
    data object Done : ListSharing

    /** Share only: the caller is in no household (OQ-20). Nothing written. */
    data object NoHousehold : ListSharing

    /** Signed out, not the caller's own list in the state needed (not deleting), offline, or refused. */
    data object Failed : ListSharing
}

/** How [Lists.delete] ended. */
sealed interface ListDeletion {
    /** List and items gone, or the list no longer readable: finished either way, no SYNC-02 message (PLAN 3.1). */
    data object Deleted : ListDeletion

    /** The flag is queued or written, but the pass stopped (offline server read, a sign-out); a later start ends it. */
    data object Left : ListDeletion

    /** Signed out, the list not one of the visible ones, or the server refused the flag. Nothing deleted. */
    data object Failed : ListDeletion
}

sealed interface ListCreation {
    data class Created(
        val id: String,
    ) : ListCreation

    data class InvalidName(
        val error: NameError,
    ) : ListCreation

    /** Nobody is signed in. */
    data object Failed : ListCreation
}

sealed interface ListRename {
    data object Renamed : ListRename

    data class InvalidName(
        val error: NameError,
    ) : ListRename

    /** Nobody is signed in, or the list is not one of the visible ones. */
    data object Failed : ListRename
}
