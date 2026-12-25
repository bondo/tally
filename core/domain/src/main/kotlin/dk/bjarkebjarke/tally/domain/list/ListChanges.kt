package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.DeniedWrite.AccessLost
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Benign
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Rejected
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Superseded

/** A queued write of a list doc: its [name], as stored; Create list as [kind] (LIST-02), a rename without (LIST-03). */
data class ListChange(
    val name: String,
    val kind: ListKind? = null,
)

/**
 * This client's creates, renames and deletes of lists, numbered in the order it made them, and why the server denied
 * one (M2-128.2). [CountedWrites.after] then says what follows, as for an item's write (SYNC-02.6). Kept for the
 * instance's life. A resend keeps its number.
 */
class ListChanges {
    private var count = 0L
    private val last = HashMap<String, Pair<Long, String?>>()
    private val creates = HashMap<String, Long>()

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

    /**
     * The create of [listId] was [denied], or the list is on the server. Kept for a denied one only: the changes made
     * till it lands are its own ([classify]), also one read back before it landed and classified after.
     */
    @Synchronized
    fun createAnswered(
        listId: String,
        denied: Boolean,
    ) {
        if (denied) creates[listId] = Long.MAX_VALUE else creates.replace(listId, Long.MAX_VALUE, count)
    }

    /** [change] as sent again: a create under the list's last name, as the renames after it were denied with it. */
    @Synchronized
    fun again(
        listId: String,
        change: ListChange,
    ): ListChange = if (change.kind != null) change.copy(name = last[listId]?.second ?: change.name) else change

    /** Whether the last change noted of [listId] is its delete here: nothing made on it before is still wanted. */
    @Synchronized
    fun deleted(listId: String): Boolean = last[listId]?.let { it.second == null } ?: false

    /**
     * Why [change], noted as [number], was denied, from [server]: the list's name read after the denial, null when it
     * cannot be read or is being deleted. A change this client followed with a delete, or a rename with another one, is
     * [Superseded], and so is a rename denied as the list's own create was: that create, if sent again, has its name.
     * Not [answered]: the server told nothing (M2-322), so the list of a rename is not known to be lost.
     */
    @Synchronized
    fun classify(
        listId: String,
        number: Long,
        change: ListChange,
        server: String?,
        answered: Boolean = true,
    ): DeniedWrite {
        val later = last[listId]?.takeIf { it.first > number }
        return when {
            later != null && later.second == null -> Superseded
            change.kind != null -> if (server == null) Rejected else Benign
            server == null && number <= (creates[listId] ?: 0L) -> Superseded
            server == null && answered -> AccessLost
            server == change.name -> Benign
            later != null -> Superseded
            else -> Rejected
        }
    }
}
