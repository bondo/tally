package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.Flow

/** What came of a pin or an unpin (LIST-05). */
enum class Pinning {
    /** Queued on the phone: it shows at once and is sent later when offline (LIST-05.5). */
    Sent,

    /** [MAX_PINS] lists are pinned already: nothing was queued (LIST-05.7). */
    Full,

    /**
     * Nobody is signed in, or a sign-out is under way; or the phone has too little free space, which [Items.denials]
     * tells of (M2-372.1).
     */
    Failed,
}

/** The lists I pinned, kept in my own record (M2.md 8.2): only I see them, and they follow me to a new phone. */
interface PinnedLists {
    /** The pinned list ids, again at every change; empty while signed out or unreadable. */
    fun pinned(): Flow<Set<String>>

    suspend fun pin(listId: String): Pinning

    suspend fun unpin(listId: String): Pinning
}

private val LIST_ID = Regex("[A-Za-z0-9]{20}")

/**
 * The stored `pinned` field as list ids. A missing field, one of another type and one with any entry that is not an
 * auto-id read as none: the rules allow no build to write such a field.
 */
fun pinnedIds(stored: Any?): Set<String> {
    val entries = stored as? List<*> ?: return emptySet()
    val ids = entries.mapNotNull { entry -> (entry as? String)?.takeIf(LIST_ID::matches) }
    return if (ids.size == entries.size) ids.toSet() else emptySet()
}
