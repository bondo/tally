package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.TreeMap

/** What follows the denial of an item change after [DeniedLists.changeDenied]. */
enum class ListDenial {
    /** Followed as any denied item change: [DeniedCreates], [CountedWrites.classify], [CountedWrites.after]. */
    Classify,

    /** Held till its list's create is answered ([DeniedLists.back], [DeniedLists.lost], [DeniedLists.gone]). */
    Held,

    /** Not sent again, but counted in what the user is told was not saved: its list's own create was lost. */
    Lost,

    /** Not sent again and not told of: the user deleted its list here. */
    Dropped,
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
 * ticks that [DeniedCreates] then holds for it. A create refused for good is [lost] and gives them to be told of, so
 * that "2 changes could not be saved" (SYNC-02.6) counts them (R1-02 of #1393). One whose list is deleted here, also
 * while it is sent again, is [gone] and drops them. One whose read-back gets no answer (no connection) holds them while
 * it is read again, and is [lost] when that fails too (M2-322). Only while the process lives.
 */
class DeniedLists<T : Any> {
    private val lists = HashMap<String, Create<T>>()
    private var latest = 0L
    private val denied = MutableStateFlow<Map<String, ListDenial>>(emptyMap())

    /**
     * M2-128.4.2: the lists whose create was denied, for the screen of one that is open: [ListDenial.Held] until that
     * create is answered for good, then [ListDenial.Lost] or [ListDenial.Dropped]. One given [back] is not in it.
     */
    val creates: StateFlow<Map<String, ListDenial>> = denied.asStateFlow()

    /**
     * A denied create of a list: what it holds by [ChangeRecord] number; once it is [lost] or [gone], the last change
     * made by then ([endedAt]) and what the denial of one made before is ([ended]).
     */
    private class Create<T> {
        val held = TreeMap<Long, T>()
        var endedAt = 0L
        var ended: ListDenial? = null
    }

    /** The item change numbered [number] ([ChangeRecord.note]) was queued, on any list. */
    @Synchronized
    fun changed(number: Long) {
        latest = maxOf(latest, number)
    }

    /**
     * This client's create of [listId] was denied, the first time or a resend: item changes denied now are held, but
     * for a list [lost] or [gone], which stays so.
     */
    @Synchronized
    fun createDenied(listId: String) {
        if (listId in lists) return
        lists[listId] = Create()
        denied.value += listId to ListDenial.Held
    }

    /**
     * The item change numbered [number] on [listId] was denied: [ListDenial.Held], kept with [payload], while the
     * list's create is denied; once that is [lost] or [gone], [ListDenial.Lost] or [ListDenial.Dropped] for a change
     * made before; else [ListDenial.Classify].
     */
    @Synchronized
    fun changeDenied(
        listId: String,
        number: Long,
        payload: T,
    ): ListDenial {
        val create = lists[listId] ?: return ListDenial.Classify
        val ended = create.ended
        return when {
            ended == null -> ListDenial.Held.also { create.held[number] = payload }
            number <= create.endedAt -> ended
            else -> ListDenial.Classify
        }
    }

    /**
     * [listId] is on the server, or its user is gone: what its denied create held, in the order made, given back
     * once; none once it is [lost] or [gone].
     */
    @Synchronized
    fun back(listId: String): List<T> {
        val create = lists[listId]?.takeIf { it.ended == null } ?: return emptyList()
        lists -= listId
        denied.value -= listId
        return create.held.values.toList()
    }

    /**
     * The denied create of [listId] was refused for good: what it held, in the order made, given once to be told of;
     * none once it is [gone].
     */
    @Synchronized
    fun lost(listId: String): List<T> = end(listId, ListDenial.Lost)

    /**
     * [listId] is deleted here: what its denied create held is dropped. Before the first denial of the create nothing
     * is noted: the changes denied behind it are held till the caller, who knows of the delete, says so again.
     */
    @Synchronized
    fun gone(listId: String): List<T> {
        end(listId, ListDenial.Dropped)
        return emptyList()
    }

    private fun end(
        listId: String,
        ended: ListDenial,
    ): List<T> {
        val create = lists[listId]?.takeIf { it.ended == null } ?: return emptyList()
        create.ended = ended
        create.endedAt = latest
        denied.value += listId to ended
        return create.held.values
            .toList()
            .also { create.held.clear() }
    }
}
