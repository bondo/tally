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
