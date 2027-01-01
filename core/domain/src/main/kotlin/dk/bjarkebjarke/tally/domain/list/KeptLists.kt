package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * An open list in the phone's copy: its [items] also while it has no list, and the [unconfirmed] of them, as
 * [OpenList.Open]'s; [synced]: list and items were read from the server, with no write of the list pending. An item
 * found there may leave for a moment when the list is read first, but not while a change made here to it is open.
 */
data class ListCopy(
    val state: OpenList,
    val items: List<ListItem>,
    val synced: Boolean = false,
    val unconfirmed: Set<String> = emptySet(),
)

/**
 * M2-128.4.2.2: what is shown of a new list the server refused, and what a change of it is planned on, till all of it
 * was sent again. Its items leave the phone's copy one by one meanwhile. One shown before stays while the list's create
 * is denied ([DeniedLists.creates]) or its own is ([DeniedCreates.waiting]), but for one whose add here is open no
 * more, and then till the copy has it or the server's items were read since with no change of it open; not one removed
 * here or [lost]. One in the copy is shown as it is there, but for what an open change made here set: its add may be
 * sent again behind that change, or before it.
 *
 * It is told of each state of the copy ([seen]); of each refusal of a list, also when no screen listens ([refused]); of
 * each change made here, before it is queued or held ([changed]); and once that is open no more, also after it was sent
 * again: it landed or is not needed ([settled]), or is [lost], also when no read-back could tell; not of a tick or edit
 * [DeniedCreates.back] left out or dropped with its add. Only while the process lives.
 */
class KeptLists {
    private val lists = HashMap<String, Kept>()
    private val shown = MutableStateFlow<Map<String, OpenList.Open>>(emptyMap())

    /** The refused lists, each counting the items it shows (for the cap of M2.md L8): what a change is planned on. */
    val kept: StateFlow<Map<String, OpenList.Open>> = shown.asStateFlow()

    /**
     * An item as shown, whether its add is [unconfirmed] ([OpenList.Open]), and the numbers of its last create here and
     * of the last change of each field (null: have).
     */
    private data class Entry(
        val item: ListItem,
        val unconfirmed: Boolean,
        val created: Long = 0,
        val made: Map<ItemField?, Long> = emptyMap(),
    )

    /**
     * The copy last read, what is shown, the changes [open], the last removal or loss of each item, and the items
     * [away]: not in the copy and with no more reason to stay than an open change.
     */
    private class Kept {
        var copy = ListCopy(OpenList.Loading, emptyList())
        var list: TallyList? = null
        var refused = false
        var entries: Map<String, Entry> = emptyMap()
        val open = HashMap<Long, ItemChange>()
        val removed = HashMap<String, Long>()
        var away = emptySet<String>()

        /**
         * Shows the items of [copy] with what the open changes set, and those not in it but for [away]. While an add
         * of an item is open it stays, as the copy may be older, with all that was changed here: that add may be sent
         * again behind an Undo that landed.
         */
        fun show() {
            val adding = open.values.filterIsInstance<ItemChange.Create>().mapTo(HashSet()) { it.itemId }
            val there =
                copy.items.filter { removed[it.id] !in open }.associate { item ->
                    val unconfirmed = item.id in copy.unconfirmed
                    val entry = entries[item.id] ?: Entry(item, unconfirmed)
                    val set = entry.made.filterValues { item.id in adding || it in open }.keys
                    item.id to entry.copy(item = item.with(entry.item, set), unconfirmed = unconfirmed)
                }
            entries = there +
                entries.filter { (id, entry) ->
                    id !in there && (id in adding || id !in away || entry.made.values.any { it in open })
                }
        }

        /** Whether [id]'s last add here is open no more: the server had it, or an older add still open brings it. */
        fun added(id: String) = (entries[id]?.created ?: 0L).let { it > 0 && it !in open }

        /** Whether [copy], read from the server, is all there is to show, with nothing open nor [waiting]. */
        fun isCopied(waiting: (String) -> Boolean): Boolean {
            val adds = open.values.any { it is ItemChange.Create } || entries.keys.any(waiting)
            val last = entries.values.flatMap { it.made.values } + removed.values
            return copy.synced && !adds && last.none { it in open } && entries.values.map { it.item } == copy.items
        }
    }

    /**
     * The copy of [listId] is [copy], its create stands as [create] ([DeniedLists.creates]), and [waiting] says which
     * items wait for theirs. Once the server let it in and its items are the copy's, or it is lost, nothing is kept.
     */
    @Synchronized
    fun seen(
        listId: String,
        copy: ListCopy,
        create: ListDenial?,
        waiting: (String) -> Boolean,
    ) {
        val refused = create == ListDenial.Held
        if (!refused && (create != null || copy.state == OpenList.AccessLost)) return gone(listId)
        val list = lists.getOrPut(listId, ::Kept)
        val again = copy == list.copy // the server's items were not read since
        list.refused = list.refused || refused
        list.list = (copy.state as? OpenList.Open)?.list ?: list.list
        list.copy = copy
        val waits = { id: String ->
            (!list.added(id) && (refused || waiting(id))) || if (again) id !in list.away else !copy.synced
        }
        val stays = { id: String -> list.refused && id !in list.removed && waits(id) }
        list.away = (list.entries.keys - copy.items.map { it.id }.toSet()).filterNot(stays).toSet()
        list.show()
        if (!refused && list.isCopied(waiting)) lists -= listId
        publish(listId)
    }

    /** The server refused [listId] ([DeniedLists.createDenied]): what was shown of it last is kept from now on. */
    @Synchronized
    fun refused(listId: String) {
        lists[listId]?.refused = true
        publish(listId)
    }

    /**
     * What the screen shows of [listId], whose copy is [state] and whose create stands as [create]: one refused for
     * good was never saved, one refused before it was seen is loading.
     */
    fun shown(
        listId: String,
        create: ListDenial?,
        state: OpenList,
    ): OpenList =
        when {
            create == ListDenial.Lost -> OpenList.NeverSaved
            create != ListDenial.Held && state == OpenList.AccessLost -> state
            else -> kept.value[listId] ?: state.takeUnless { it == OpenList.AccessLost } ?: OpenList.Loading
        }

    /**
     * The list a change of an item of [listId] is planned on: the phone's [copy], or, when that has none, what is kept.
     * It counts the items that are kept, as the copy of a list sent again may still be empty (the cap of M2.md L8).
     */
    fun plannedOn(
        listId: String,
        copy: TallyList?,
    ): TallyList? {
        val list = kept.value[listId]?.list ?: return copy
        return copy?.copy(itemCount = list.itemCount) ?: list
    }

    /**
     * What a removal of [copy], an item of [listId] in the phone's copy, takes away (M2-128.4.2.2.7): the item as the
     * copy has it, also with what others changed, and on it each change of the [record] that is open still, as the copy
     * may lack it: of an open Undo what was ever changed here, of an add found on the server nothing. While an add is
     * [queued], the copy has that alone: all that was changed here. For an Undo: [gone] with what was changed since.
     */
    @Synchronized
    fun latest(
        listId: String,
        copy: ListItem,
        record: ChangeRecord,
        queued: Boolean,
        gone: ListItem? = null,
    ): ListItem {
        val list = lists[listId]?.takeIf { it.refused }
        val entry = list?.entries?.get(copy.id)
        val mine = record.after(listId, copy.id, 0)
        val set =
            entry?.made.orEmpty().filter { (field, number) ->
                val open = list?.open?.get(number)
                queued || (open != null && (open !is ItemChange.Create || (mine.deleted && field in mine.set)))
            }
        val now = copy.with(entry?.item ?: copy, set.keys)
        return gone?.with(now, record.afterRemoval(listId, copy.id, Long.MAX_VALUE).set) ?: now
    }

    /**
     * The user made [change], numbered [number] ([ChangeRecord.note]), on [listId]; [now]: its item with it, a created
     * one [unconfirmed] when the server is to set its time.
     */
    @Synchronized
    fun changed(
        listId: String,
        number: Long,
        change: ItemChange,
        now: ListItem,
        unconfirmed: Boolean = false,
    ) {
        val list = lists[listId] ?: return
        val id = change.itemId
        val set =
            when (change) {
                is ItemChange.Create -> ItemField.entries.toSet() + null
                is ItemChange.SetHave -> setOf(null)
                is ItemChange.Edit -> change.fields
                is ItemChange.Delete -> emptySet()
            }
        val entry = if (change is ItemChange.Create) Entry(now, unconfirmed, number) else list.entries[id]
        list.open[number] = change
        if (change is ItemChange.Create) list.removed -= id
        if (change is ItemChange.Delete) {
            list.removed[id] = number
            list.entries -= id
        } else if (entry != null) {
            val made = entry.made + set.associateWith { number }
            list.entries += id to entry.copy(item = entry.item.with(now, set), made = made)
        }
        publish(listId)
    }

    /**
     * The change numbered [number] on [listId] [landed], and shows till the copy is told of again ([seen]), as it may
     * be older; or it is not needed, as the server has it or a later one says it: then what the copy has shows, as it
     * may be newer (a removed item stays away till it is told of again).
     */
    @Synchronized
    fun settled(
        listId: String,
        number: Long,
        landed: Boolean,
    ) {
        val list = lists[listId]
        val change = list?.open?.remove(number) ?: return
        if (landed || change is ItemChange.Create) list.away -= change.itemId
        if (landed || change is ItemChange.Delete) return
        list.show()
        publish(listId)
    }

    /**
     * [change], numbered [number], on [listId] is not sent again: an item added by it leaves, unless created again
     * since; what another one changed is as in the copy again, unless changed since.
     */
    @Synchronized
    fun lost(
        listId: String,
        number: Long,
        change: ItemChange,
    ) {
        val list = lists[listId] ?: return
        val entry = list.entries[change.itemId]
        list.open -= number
        if (change is ItemChange.Create) {
            if (entry == null || entry.created > number) return
            list.removed[change.itemId] = number
            list.entries -= change.itemId
        } else if (entry != null) {
            list.entries += change.itemId to entry.copy(made = entry.made.filterValues { it != number })
        } else if (list.removed[change.itemId] == number) {
            list.removed -= change.itemId
        }
        list.show()
        publish(listId)
    }

    /** [listId] was refused for good or is deleted here: nothing of it is kept. */
    @Synchronized
    fun gone(listId: String) {
        lists -= listId
        publish(listId)
    }

    private fun publish(listId: String) {
        val list = lists[listId]?.takeIf { it.refused }
        val entries = list?.entries.orEmpty()
        val items = entries.values.map { it.item }
        val unconfirmed = entries.filterValues { it.unconfirmed }.keys
        val open = list?.list?.copy(itemCount = items.size, haveCount = items.count { it.have })
        if (open == null) shown.value -= listId else shown.value += listId to OpenList.Open(open, items, unconfirmed)
    }
}

/** This item with what [set] names (null: have) as [now] has it. */
private fun ListItem.with(
    now: ListItem,
    set: Set<ItemField?>,
) = copy(
    have = if (null in set) now.have else have,
    name = if (ItemField.Name in set) now.name else name,
    releaseYear = if (ItemField.ReleaseYear in set) now.releaseYear else releaseYear,
    reReleaseYear = if (ItemField.ReReleaseYear in set) now.reReleaseYear else reReleaseYear,
)
