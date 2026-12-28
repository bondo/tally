package dk.bjarkebjarke.tally.domain.list

import java.util.TreeMap

/** What follows the denial of a tick or edit (an [ItemWrite.Update]) after [DeniedCreates.updateDenied]. */
enum class UpdateDenial {
    /** Classified and followed as M2-20.2 does ([CountedWrites.classify], [CountedWrites.after]). */
    Classify,

    /**
     * Held till its item's denied create is answered ([DeniedCreates.back], [DeniedCreates.gone]), or once found, till
     * the ticks and edits queued before are ([DeniedCreates.answered]).
     */
    Held,

    /** Classified as [Classify], but an [DeniedWrite.ItemRemoved] is not shown: the item's own create was lost. */
    Quiet,
}

/** What a found create gives back once answered: the server's item it was found with, [have], and the [changes]. */
data class GivenBack<T>(
    val have: Boolean?,
    val changes: List<Pair<T, ItemChange>>,
) {
    /**
     * R1-04 of #1590: as found with the other have than its last tick or untick sets, when that was [unsent], held here
     * and never sent, so that it is planned: the item may have been found before an older tick of this phone landed.
     */
    fun sure(unsent: (T) -> Boolean): GivenBack<T> {
        val (made, last) = changes.lastOrNull { it.second is ItemChange.SetHave } ?: return this
        return if (unsent(made)) copy(have = !(last as ItemChange.SetHave).have) else this
    }
}

/**
 * M2-20.4: this client's creates of each item (adds, Undos) by [ChangeRecord] number. While a create is denied its item
 * is missing, so the ticks and edits that need it (R3-01 of #667) are denied too and would read as
 * [DeniedWrite.ItemRemoved] or be [DeniedWrite.Superseded] by each other (R4-01). They are held; once the item exists
 * (the resend, another phone's restore) [back] gives them back in order for [CountedWrites.replay], less what a later
 * tick or edit queued after the create sets again (one that landed wins; one also held comes back itself: S1-01, R1-01
 * of #926). A lost create ([gone]) drops them; denials of changes made before the loss show no "this item was removed"
 * (S1-02 of #667, #926). A tick or edit belongs to its item's last create before it. Writes are answered in the order
 * made, so once a create is answered [back] forgets it and the item's older creates. M2-20.4.2: a denied create whose
 * read-back found its item ([found]) came after its own denial, not after the ticks and edits queued before the
 * read-back: a rejection restarts the write stream. It holds their denials too and gives all back once each of them is
 * [answered] (S1-01 of #957, R4-01 of #667); till then a later create's give-back does not forget it, and each found
 * create done waiting gives back, the oldest first (S1-01 of #973). Only while the process lives. M2-321.1:
 * [dropped] is told, once, of each change held that will not be given back.
 */
class DeniedCreates<T : Any>(
    private val dropped: (T) -> Unit = {},
) {
    private val creates = HashMap<Pair<String, String>, TreeMap<Long, Create<T>>>()
    private var latest = 0L // the largest number noted by [sent] or [updateSent], in whatever order (S2-01 of #926)

    /**
     * One create: whether it was denied, found (with the server's [have]) or lost (at [lostAt]), what it holds, the
     * ticks and edits queued after it, and those of them it owns not answered yet, noted till it is found ([open]).
     */
    private class Create<T> {
        var state = State.Sent
        var lostAt = 0L
        var have: Boolean? = null
        val held = TreeMap<Long, Pair<T, ItemChange>>()
        val queued = TreeMap<Long, ItemChange>()
        val open = HashSet<Long>()
    }

    private enum class State { Sent, Denied, Found, Gone }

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

    /**
     * The tick or edit [change] numbered [number] was queued: noted on each create of its item before it not lost, and
     * till it is [answered] on its own, the item's last create before it, if not found yet (S2-01 of #973).
     */
    @Synchronized
    fun updateSent(
        listId: String,
        number: Long,
        change: ItemChange,
    ) {
        val item = creates[listId to change.itemId]
        item?.headMap(number)?.values?.forEach { if (it.state != State.Gone) it.queued[number] = change }
        val own = item?.lowerEntry(number)?.value
        if (own?.state == State.Sent || own?.state == State.Denied) own.open += number
        latest = maxOf(latest, number)
    }

    /**
     * The tick or edit [change] numbered [number] on [listId] was denied: [UpdateDenial.Held], kept with [payload],
     * while the item's last create noted before it is denied and not answered, or [found] and [change] was queued
     * before; [UpdateDenial.Quiet] once that create is lost, for a change made before the loss; else
     * [UpdateDenial.Classify].
     */
    @Synchronized
    fun updateDenied(
        listId: String,
        number: Long,
        change: ItemChange,
        payload: T,
    ): UpdateDenial {
        val create = creates[listId to change.itemId]?.lowerEntry(number)?.value
        val holds = create?.state == State.Denied || (create?.state == State.Found && number in create.open)
        return when {
            holds -> UpdateDenial.Held.also { create.held[number] = payload to change }
            create?.state == State.Gone -> if (number <= create.lostAt) UpdateDenial.Quiet else UpdateDenial.Classify
            else -> UpdateDenial.Classify
        }
    }

    /**
     * The item of the create numbered [number] exists on the server (the create or its resend committed, or a denial
     * found it there): what it held, in the order the changes were made, without what a later tick or edit queued since
     * it changes again (an edit keeps its other fields). Given back once; nothing for a lost create. It and the item's
     * older creates are forgotten, but for a [found] one still waiting for answers (S1-01 of #973).
     */
    @Synchronized
    fun back(
        listId: String,
        itemId: String,
        number: Long,
    ): List<Pair<T, ItemChange>> {
        val item = creates[listId to itemId]
        val create = item?.get(number)?.takeIf { it.state != State.Gone } ?: return emptyList()
        val older = item.headMap(number).filterValues { it.state != State.Found || it.open.isEmpty() } // S1-01 of #973
        item -= older.keys + number
        if (item.isEmpty()) creates -= listId to itemId
        val rests =
            create.held.map { (made, held) ->
                held.first to rest(held.second, create.queued.tailMap(made, false).values)
            }
        older.values.forEach { it.drop() }
        rests.forEach { (payload, rest) -> if (rest == null) dropped(payload) }
        return rests.mapNotNull { (payload, rest) -> rest?.let { payload to it } }
    }

    /**
     * M2-20.4.2: the denied create numbered [number] found its item on the server with [have] (its read-back, before
     * the answers of the ticks and edits queued since it was made): [back] at once when each of those was answered;
     * else nothing yet, it holds their denials too and [answered] gives all back. Nothing for a lost create.
     */
    @Synchronized
    fun found(
        listId: String,
        itemId: String,
        number: Long,
        have: Boolean?,
    ): List<Pair<T, ItemChange>> {
        val create = creates[listId to itemId]?.get(number)
        if (create == null || create.state == State.Gone || create.open.isEmpty()) return back(listId, itemId, number)
        create.state = State.Found
        create.have = have
        return emptyList()
    }

    /**
     * M2-20.4.2: the tick or edit numbered [number] of [itemId] on [listId] was answered (landed, denied after
     * [updateDenied], or failed): what each [found] create with every change queued before it now answered gives back,
     * as [back] does, with the server's item it was found with, the oldest first (S1-01 of #973); none when none is.
     */
    @Synchronized
    fun answered(
        listId: String,
        itemId: String,
        number: Long,
    ): List<GivenBack<T>> {
        val item = creates[listId to itemId] ?: return emptyList()
        item.values.forEach { it.open -= number }
        val ready = item.filterValues { it.state == State.Found && it.open.isEmpty() }
        return ready.map { (at, create) -> GivenBack(create.have, back(listId, itemId, at)) }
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
        create.lostAt = latest
        create.drop()
    }

    private fun Create<T>.drop() {
        val payloads = held.values.map { it.first }
        held.clear()
        payloads.forEach(dropped)
    }

    /**
     * R1-03 of #1502: whether [itemId]'s last create was denied and is not answered, or [found] and waiting. Missing
     * from the phone's copy, nobody else removed the item then: it is sent again, or the listener is about to show it.
     */
    @Synchronized
    fun waiting(
        listId: String,
        itemId: String,
    ): Boolean =
        creates[listId to itemId]
            ?.lastEntry()
            ?.value
            ?.state
            .let { it == State.Denied || it == State.Found }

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
