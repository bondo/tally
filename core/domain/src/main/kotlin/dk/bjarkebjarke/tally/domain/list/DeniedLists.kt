package dk.bjarkebjarke.tally.domain.list

import java.util.TreeMap

/** What follows the denial of an item change after [DeniedLists.changeDenied]. */
enum class ListDenial {
    /** Followed as any denied item change: [DeniedCreates], [CountedWrites.classify], [CountedWrites.after]. */
    Classify,

    /** Held till its list's denied create is answered ([DeniedLists.back], [DeniedLists.gone]). */
    Held,

    /** Not followed and not told of: its list's own create was lost, whose message says it. */
    Dropped,

    /** Told of as not saved: its list's own create was lost. */
    Lost,
}

/**
 * M2-128.4: the item changes denied behind this client's own create of their list. While that create is denied the
 * list is missing, so every change queued on it is denied too and would read as [DeniedWrite.AccessLost], also when
 * the create sent again lands. They are held, as [DeniedCreates] holds the ticks and edits of an item, but whatever
 * the change (an add, a tick, an edit, a delete, an Undo).
 *
 * Writes are answered in the order made, and the create is sent again behind the changes that were denied with it. So
 * once it lands, or its read-back finds the list, each held change was denied for the missing list, or can be read
 * back like any other: [back] gives them in the order made and each is followed as if denied now, an add before the
 * ticks that [DeniedCreates] then holds for it. A create told of as lost, or whose list is deleted here, also while
 * it is sent again, is [gone] and drops them. One whose read-back says nothing (no connection) gives [back] too: the
 * read-backs of the changes may still tell of the loss. Only while the process lives.
 */
class DeniedLists<T : Any> {
    private val lists = HashMap<String, Create<T>>()
    private var latest = 0L

    /** A denied create of a list: what it holds by [ChangeRecord] number, and the last change made when it was lost. */
    private class Create<T> {
        val held = TreeMap<Long, T>()
        var lostAt: Long? = null
    }

    /** The item change numbered [number] ([ChangeRecord.note]) was queued, on any list. */
    @Synchronized
    fun changed(number: Long) {
        latest = maxOf(latest, number)
    }

    /**
     * This client's create of [listId] was denied, the first time or a resend: item changes denied now are held, but
     * for a list [gone], which stays lost.
     */
    @Synchronized
    fun createDenied(listId: String) {
        lists.getOrPut(listId) { Create() }
    }

    /**
     * The item change numbered [number] on [listId] was denied: [ListDenial.Held], kept with [payload], while the
     * list's create is denied; [ListDenial.Dropped] once that is lost, for a change made before the loss; else
     * [ListDenial.Classify].
     */
    @Synchronized
    fun changeDenied(
        listId: String,
        number: Long,
        payload: T,
    ): ListDenial {
        val create = lists[listId] ?: return ListDenial.Classify
        val lostAt = create.lostAt
        return when {
            lostAt == null -> ListDenial.Held.also { create.held[number] = payload }
            number <= lostAt -> ListDenial.Dropped
            else -> ListDenial.Classify
        }
    }

    /**
     * [listId] is on the server, or nothing is known of it: what its denied create held, in the order made, given back
     * once; none for a lost create.
     */
    @Synchronized
    fun back(listId: String): List<T> {
        val create = lists[listId]?.takeIf { it.lostAt == null } ?: return emptyList()
        lists -= listId
        return create.held.values.toList()
    }

    /** The denied create of [listId] was refused for good: what it held, in the order made, to be told of. */
    @Synchronized
    fun lost(listId: String): List<T> {
        gone(listId)
        return emptyList()
    }

    /** The denied create of [listId] is not sent again, or its list no longer wanted: what it held is dropped. */
    @Synchronized
    fun gone(listId: String) {
        val create = lists[listId]?.takeIf { it.lostAt == null } ?: return
        create.lostAt = latest
        create.held.clear()
    }
}
