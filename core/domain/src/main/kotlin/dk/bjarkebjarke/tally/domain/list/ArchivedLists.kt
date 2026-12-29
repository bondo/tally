package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.Flow

/** What came of an archive or a bring back (LIST-06). */
enum class Archiving {
    /** Queued on the phone: it shows at once and is sent later when offline (LIST-06.6). */
    Sent,

    /** [MAX_ARCHIVED] lists are archived already: nothing was queued (LIST-06.6). */
    Full,

    /**
     * Nobody is signed in, or a sign-out is under way; or the phone has too little free space, which [Items.denials]
     * tells of (M2-372.1).
     */
    Failed,
}

/** The lists I archived, kept in my own record (M2.md 8.2): put away for me only, and they follow me. */
interface ArchivedLists {
    /** The archived list ids, again at every change; empty while signed out or unreadable. */
    fun archived(): Flow<Set<String>>

    /** Archives [listId] and takes its pin off in the same write (M2.md N13). */
    suspend fun archive(listId: String): Archiving

    /**
     * Brings [listId] back, not pinned (LIST-06.4): the same write takes off the archive mark and any pin,
     * so a pin that another phone had set by then goes too (M2.md N13).
     */
    suspend fun unarchive(listId: String): Archiving
}

/** How many lists one user can archive, the limit of the rules (LIST-06.6, M2.md N1). */
const val MAX_ARCHIVED = 500

/** Whether [listId] can be archived when [archived] already are: below [MAX_ARCHIVED], or it is one of them. */
fun canArchive(
    archived: Set<String>,
    listId: String,
): Boolean = listId in archived || archived.size < MAX_ARCHIVED

/** The stored `archived` field as list ids, read as [pinnedIds] reads `pinned`. */
fun archivedIds(stored: Any?): Set<String> = pinnedIds(stored)

/** The lists split by the archive mark, each part in the order it came in. */
data class ByArchive(
    val current: List<TallyList>,
    val archived: List<TallyList>,
)

/**
 * These lists split into those in [archived] and the others (LIST-06.2). An id of no list shows nothing. Only the
 * others are then pinned, so a list with both marks counts as archived (M2.md N13).
 */
fun List<TallyList>.byArchive(archived: Set<String>): ByArchive {
    val (away, current) = partition { it.id in archived }
    return ByArchive(current, away)
}
