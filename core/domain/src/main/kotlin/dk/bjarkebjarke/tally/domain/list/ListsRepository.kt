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
     * VIS-02: shares the caller's own private list [listId] with their household (`sharedWith`, Update list shape 2),
     * read from the server first and the write awaited. It needs a connection (SYNC-03): a screen runs it through
     * `Connectivity.whenOnline`, as for `Households`.
     */
    suspend fun share(listId: String): ListSharing

    /** VIS-04: sets `sharedWith` of the caller's own shared list [listId] back to null, as [share] does its write. */
    suspend fun stopSharing(listId: String): ListSharing

    /**
     * LIST-04, PLAN 3.1 Delete list (M2.md L4): sets the `deleting` flag, queued at once also offline, so the list
     * leaves the overview at once; then, once the server acknowledged the flag, deletes the items read from the server
     * in pages of 5 and then the list. It returns when that pass ends, so a caller that must not wait runs it in the
     * application scope; a pass that could not end is finished by [finishDeletes] at a later start.
     */
    suspend fun delete(listId: String): ListDeletion

    /**
     * The resume of PLAN 3.1 Delete list, at an app start: once this phone's queued writes are sent, finishes the
     * delete of every list flagged `deleting` that the user can read (own, or shared with their household).
     */
    suspend fun finishDeletes()
}

/** How a share or a stop sharing ended (VIS-02, VIS-04). */
sealed interface ListSharing {
    /** The server holds the list's new `sharedWith`. */
    data object Done : ListSharing

    /** Share only: the caller is in no household (OQ-20). Nothing written. */
    data object NoHousehold : ListSharing

    /**
     * Nobody is signed in, the list is not the caller's own in the state the action needs (private to share, shared to
     * stop sharing, not being deleted), or the server could not be reached or refused.
     */
    data object Failed : ListSharing
}

/** How [Lists.delete] ended. */
sealed interface ListDeletion {
    /**
     * The list and its items are gone, or the list can no longer be read (gone or no access, which a client cannot tell
     * apart): finished either way, with no SYNC-02 message (PLAN 3.1 Delete list).
     */
    data object Deleted : ListDeletion

    /** The flag is queued or written, but the pass stopped (no server read, a sign-out); a later start ends it. */
    data object Left : ListDeletion

    /** Nobody is signed in, or the list is not one of the visible ones. Nothing written. */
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
