package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.DeniedWrite.AccessLost
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Benign
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Rejected
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Superseded

/** A queued write of a list doc the server may deny (M2-128): the list's [name], as stored, after it. */
sealed interface ListChange {
    val name: String

    /** Create list (LIST-02). */
    data class Create(
        val kind: ListKind,
        override val name: String,
    ) : ListChange

    /** Rename list (LIST-03). */
    data class Rename(
        override val name: String,
    ) : ListChange
}

/**
 * This client's creates, renames and deletes of lists, numbered in the order it made them, and why the server denied
 * one (M2-128). [CountedWrites.after] then says what follows, as for an item's write (SYNC-02.6). Kept for the
 * instance's life. A resend keeps its number.
 */
class ListChanges {
    private var count = 0L
    private val last = HashMap<String, Pair<Long, String?>>()
    private val deniedCreates = HashSet<String>()

    /** Notes a change that leaves [listId] named [name], or deleted (null); its number, larger than those before. */
    @Synchronized
    fun note(
        listId: String,
        name: String?,
    ): Long {
        count += 1
        last[listId] = count to name
        return count
    }

    /** The create of [listId] was answered: [denied], or the list is on the server. */
    @Synchronized
    fun createAnswered(
        listId: String,
        denied: Boolean,
    ) {
        if (denied) deniedCreates += listId else deniedCreates -= listId
    }

    /**
     * What to send again of [change]: a create under the last name this client gave the list, as the renames queued
     * after it were denied with it.
     */
    @Synchronized
    fun again(
        listId: String,
        change: ListChange,
    ): ListChange = if (change is ListChange.Create) change.copy(name = last[listId]?.second ?: change.name) else change

    /**
     * Why [change], noted as [number], was denied, from [server]: the list's name read after the denial, null when it
     * cannot be read or is being deleted. A change this client followed with a delete, or a rename with another one, is
     * [Superseded], and so is a rename of a list whose own create was denied: the create, sent again, has its name.
     */
    @Synchronized
    fun classify(
        listId: String,
        number: Long,
        change: ListChange,
        server: String?,
    ): DeniedWrite {
        val later = last[listId]?.takeIf { it.first > number }
        return when {
            later != null && later.second == null -> Superseded
            change is ListChange.Create -> if (server == null) Rejected else Benign
            server == null -> if (listId in deniedCreates) Superseded else AccessLost
            server == change.name -> Benign
            later != null -> Superseded
            else -> Rejected
        }
    }
}
