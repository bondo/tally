package dk.bjarkebjarke.tally.domain.list

import java.util.TreeMap

/** What follows the denial of a tick or edit (an [ItemWrite.Update]) after [DeniedCreates.updateDenied]. */
enum class UpdateDenial {
    /** Classified and followed as M2-20.2 does ([CountedWrites.classify], [CountedWrites.after]). */
    Classify,

    /** Held till its item's denied create is answered ([DeniedCreates.back], [DeniedCreates.gone]). */
    Held,

    /** Classified as [Classify], but an [DeniedWrite.ItemRemoved] is not shown: the item's own create was lost. */
    Quiet,
}

/**
 * M2-20.4: this client's creates of each item (an add or an Undo), by the number its [ChangeRecord] gave them, and the
 * ticks and edits of the item denied while its create was denied and not yet answered. A tick or edit made after a
 * create of its item needs that create (R3-01 of #667): while the create is denied, the item is missing on the server,
 * so they are denied too, and classified they would read as [DeniedWrite.ItemRemoved] or be [DeniedWrite.Superseded]
 * by each other and lost (R4-01). So they are held, and once the item exists again, by the create's resend or by
 * another phone's restore, [back] gives them back in the order they were made, to be planned again on the server's
 * item ([CountedWrites.replay]). A create that is lost for good ([gone]: the list is full, a resend denied again, a
 * later delete, no read) drops them, and a later denial of its item shows no "this item was removed" (S1-02 of #667):
 * the item is gone because the client's own create was. A denied tick or edit belongs to the last create of its item
 * noted before it. A phone's writes are answered in the order it made them, so a create is denied before the later
 * changes that need it. Only while the process lives, as the [ChangeRecord].
 */
class DeniedCreates<T : Any> {
    private val creates = HashMap<Pair<String, String>, TreeMap<Long, Create<T>>>()

    /** One create: sent, denied and not answered, answered with its item there, or lost; and what it holds. */
    private class Create<T> {
        var state = State.Sent
        val held = TreeMap<Long, T>()
    }

    private enum class State { Sent, Denied, Back, Gone }

    /** The create numbered [number] of [itemId] on [listId] was queued. */
    @Synchronized
    fun sent(
        listId: String,
        itemId: String,
        number: Long,
    ) {
        creates.getOrPut(listId to itemId) { TreeMap() }[number] = Create()
    }

    /** The create numbered [number] was denied, the first time or a resend: the later ticks and edits are held. */
    @Synchronized
    fun denied(
        listId: String,
        itemId: String,
        number: Long,
    ) {
        create(listId, itemId, number)?.takeIf { it.state == State.Sent }?.state = State.Denied
    }

    /**
     * The tick or edit numbered [number] of [itemId] on [listId] was denied: [UpdateDenial.Held], kept as [payload],
     * while the item's last create noted before it is denied and not answered; [UpdateDenial.Quiet] once that create
     * is lost; else [UpdateDenial.Classify].
     */
    @Synchronized
    fun updateDenied(
        listId: String,
        itemId: String,
        number: Long,
        payload: T,
    ): UpdateDenial {
        val create = creates[listId to itemId]?.lowerEntry(number)?.value
        return when (create?.state) {
            State.Denied -> UpdateDenial.Held.also { create.held[number] = payload }
            State.Gone -> UpdateDenial.Quiet
            else -> UpdateDenial.Classify
        }
    }

    /**
     * The item of the create numbered [number] exists on the server (the create or its resend committed, or a denial
     * found it there): what it held, in the order the changes were made, given back once. A later denial of a tick or
     * edit of the item is classified. Nothing for a lost create.
     */
    @Synchronized
    fun back(
        listId: String,
        itemId: String,
        number: Long,
    ): List<T> {
        val create = create(listId, itemId, number)?.takeIf { it.state != State.Gone } ?: return emptyList()
        create.state = State.Back
        return create.held.values
            .toList()
            .also { create.held.clear() }
    }

    /** The create numbered [number] will not be sent again, its item not there: what it held is dropped. */
    @Synchronized
    fun gone(
        listId: String,
        itemId: String,
        number: Long,
    ) {
        val create = create(listId, itemId, number)?.takeIf { it.state != State.Back } ?: return
        create.state = State.Gone
        create.held.clear()
    }

    private fun create(
        listId: String,
        itemId: String,
        number: Long,
    ): Create<T>? = creates[listId to itemId]?.get(number)
}
