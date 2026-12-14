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
 * item ([CountedWrites.replay]). A tick or edit queued while the create is denied (the item is back in the phone's
 * copy with the resend) is sent after it and lands before the replay, so [back] leaves out what it changes again: a
 * held tick, the held edits' fields. A create that is lost for good ([gone]: the list is full, a resend denied again,
 * a later delete, no read) drops what it held, and a later denial of its item shows no "this item was removed" (S1-02
 * of #667): the item is gone because the client's own create was. A tick or edit belongs to the last create of its
 * item noted before it. A phone's writes are answered in the order it made them, so a create is denied before the
 * later changes that need it, and once a create is answered nothing made before it is still unanswered: [back]
 * forgets it and the item's older creates. Only while the process lives, as the [ChangeRecord].
 */
class DeniedCreates<T : Any> {
    private val creates = HashMap<Pair<String, String>, TreeMap<Long, Create<T>>>()

    /** One create: whether it was denied or lost, what it holds, and the ticks and edits queued while it was denied. */
    private class Create<T> {
        var state = State.Sent
        val held = TreeMap<Long, Pair<T, ItemChange>>()
        val queued = TreeMap<Long, ItemChange>()
    }

    private enum class State { Sent, Denied, Gone }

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
        creates[listId to itemId]?.get(number)?.takeIf { it.state == State.Sent }?.state = State.Denied
    }

    /** The tick or edit [change] numbered [number] was queued: noted when the item's create is denied meanwhile. */
    @Synchronized
    fun updateSent(
        listId: String,
        number: Long,
        change: ItemChange,
    ) {
        val create = creates[listId to change.itemId]?.lowerEntry(number)?.value
        if (create?.state == State.Denied) create.queued[number] = change
    }

    /**
     * The tick or edit [change] numbered [number] on [listId] was denied: [UpdateDenial.Held], kept with [payload],
     * while the item's last create noted before it is denied and not answered; [UpdateDenial.Quiet] once that create
     * is lost; else [UpdateDenial.Classify].
     */
    @Synchronized
    fun updateDenied(
        listId: String,
        number: Long,
        change: ItemChange,
        payload: T,
    ): UpdateDenial {
        val create = creates[listId to change.itemId]?.lowerEntry(number)?.value
        return when (create?.state) {
            State.Denied -> UpdateDenial.Held.also { create.held[number] = payload to change }
            State.Gone -> UpdateDenial.Quiet
            else -> UpdateDenial.Classify
        }
    }

    /**
     * The item of the create numbered [number] exists on the server (the create or its resend committed, or a denial
     * found it there): what it held, in the order the changes were made, without what a tick or edit queued since its
     * denial changes again (an edit keeps its other fields). Given back once; nothing for a lost create.
     */
    @Synchronized
    fun back(
        listId: String,
        itemId: String,
        number: Long,
    ): List<Pair<T, ItemChange>> {
        val item = creates[listId to itemId]
        val create = item?.get(number)?.takeIf { it.state != State.Gone } ?: return emptyList()
        create.state = State.Sent // stub (test first): nothing forgotten, nothing left out
        create.queued.clear()
        return create.held.values.also { item.isEmpty() }.mapNotNull { held ->
            rest(held.second, create.queued.values)?.let { held.first to it }
        }
    }

    /** The create numbered [number] will not be sent again, its item not there: what it held is dropped. */
    @Synchronized
    fun gone(
        listId: String,
        itemId: String,
        number: Long,
    ) {
        val create = creates[listId to itemId]?.get(number) ?: return
        create.state = State.Gone
        create.held.clear()
    }

    /** What of [change] the [later] ticks and edits leave to send; null when they change it all again. */
    private fun rest(
        change: ItemChange,
        later: Collection<ItemChange>,
    ): ItemChange? =
        when (change) {
            is ItemChange.SetHave -> {
                if (later.any { it is ItemChange.SetHave }) null else change
            }

            is ItemChange.Edit -> {
                val fields = change.fields - later.filterIsInstance<ItemChange.Edit>().flatMap { it.fields }.toSet()
                change.copy(fields = fields).takeIf { fields.isNotEmpty() }
            }

            else -> {
                change
            }
        }
}
