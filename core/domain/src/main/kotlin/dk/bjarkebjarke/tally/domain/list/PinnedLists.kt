package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.Flow

/** What came of a pin or an unpin (LIST-05). */
enum class Pinning {
    /** Queued on the phone: it shows at once and is sent later when offline (LIST-05.5). */
    Sent,

    /** [MAX_PINS] lists are pinned already: nothing was queued (LIST-05.7). */
    Full,

    /** Nobody is signed in, or a sign-out is under way. */
    Failed,
}

/** The lists I pinned, kept in my own record (M2.md 8.2): only I see them, and they follow me to a new phone. */
interface PinnedLists {
    /** The pinned list ids, again at every change; empty while signed out or unreadable. */
    fun pinned(): Flow<Set<String>>

    suspend fun pin(listId: String): Pinning

    suspend fun unpin(listId: String): Pinning
}

/** The stored `pinned` field as list ids. */
fun pinnedIds(stored: Any?): Set<String> = setOf(stored.toString()) - stored.toString()
