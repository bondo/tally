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

/** What a found create gives back once answered: the server's item it was found with, [have], and the [changes]. */
data class GivenBack<T>(
    val have: Boolean?,
    val changes: List<Pair<T, ItemChange>>,
)

/**
 * M2-20.4: this client's creates of each item (adds, Undos) by [ChangeRecord] number. While a create is denied its item
 * is missing, so the ticks and edits that need it (R3-01 of #667) are denied too and would read as
 * [DeniedWrite.ItemRemoved] or be [DeniedWrite.Superseded] by each other (R4-01). They are held; once the item exists
 * (the resend, another phone's restore) [back] gives them back in order for [CountedWrites.replay], less what a later
 * tick or edit queued after the create sets again (one that landed wins; one also held comes back itself: S1-01, R1-01
 * of #926). A lost create ([gone]) drops them; denials of changes made before the loss show no "this item was removed"
 * (S1-02 of #667, #926). A tick or edit belongs to its item's last create before it. Writes are answered in the order
 * made, so once a create is answered [back] forgets it and the item's older creates. Only while the process lives.
 */
class DeniedCreates<T : Any> {
    private val creates = HashMap<Pair<String, String>, TreeMap<Long, Create<T>>>()
    private var latest = 0L // the largest number noted by [sent] or [updateSent], in whatever order (S2-01 of #926)

    /** One create: whether it was denied or lost (at [lostAt]), what it holds, the ticks and edits queued after it. */
    private class Create<T> {
        var state = State.Sent
        var lostAt = 0L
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
        latest = maxOf(latest, number)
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

    /** The tick or edit [change] numbered [number] was queued: noted on each create of its item before it not lost. */
    @Synchronized
    fun updateSent(
        listId: String,
        number: Long,
        change: ItemChange,
    ) {
        creates[listId to change.itemId]?.headMap(number)?.values?.forEach {
            if (it.state != State.Gone) it.queued[number] = change
        }
        latest = maxOf(latest, number)
    }

    /**
     * The tick or edit [change] numbered [number] on [listId] was denied: [UpdateDenial.Held], kept with [payload],
     * while the item's last create noted before it is denied and not answered; [UpdateDenial.Quiet] once that create
     * is lost, for a change made before the loss; else [UpdateDenial.Classify].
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
            State.Gone -> if (number <= create.lostAt) UpdateDenial.Quiet else UpdateDenial.Classify
            else -> UpdateDenial.Classify
        }
    }

    /**
     * The item of the create numbered [number] exists on the server (the create or its resend committed, or a denial
     * found it there): what it held, in the order the changes were made, without what a later tick or edit queued since
     * it changes again (an edit keeps its other fields). Given back once; nothing for a lost create.
     */
    @Synchronized
    fun back(
        listId: String,
        itemId: String,
        number: Long,
    ): List<Pair<T, ItemChange>> {
        val item = creates[listId to itemId]
        val create = item?.get(number)?.takeIf { it.state != State.Gone } ?: return emptyList()
        item.headMap(number, true).clear()
        if (item.isEmpty()) creates -= listId to itemId
        return create.held.mapNotNull { (made, held) ->
            rest(held.second, create.queued.tailMap(made, false).values)?.let { held.first to it }
        }
    }

    /** M2-20.4.2 (stub): the denied create numbered [number] found its item there with [have]. */
    @Synchronized
    fun found(
        listId: String,
        itemId: String,
        number: Long,
        have: Boolean?,
    ): List<Pair<T, ItemChange>> = back(listId, itemId, number).also { have.hashCode() }

    /** M2-20.4.2 (stub): the tick or edit numbered [number] of [itemId] on [listId] was answered. */
    @Synchronized
    fun answered(
        listId: String,
        itemId: String,
        number: Long,
    ): GivenBack<T>? = null.also { listOf(listId, itemId, number).hashCode() }

    /** The create numbered [number] will not be sent again, its item not there: what it held is dropped. */
    @Synchronized
    fun gone(
        listId: String,
        itemId: String,
        number: Long,
    ) {
        val create = creates[listId to itemId]?.get(number) ?: return
        create.state = State.Gone
        create.lostAt = latest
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
