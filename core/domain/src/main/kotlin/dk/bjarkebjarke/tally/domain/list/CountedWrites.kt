package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.list.DeniedWrite.AccessLost
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Benign
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.ItemRemoved
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.ListFull
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Rejected
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Stale
import dk.bjarkebjarke.tally.domain.list.DeniedWrite.Superseded

/** One change of one item (M2.md L2). Each is its own batch: one counted item per batch. */
sealed interface ItemChange {
    val itemId: String

    /** Tick or untick ("I have it"). */
    data class SetHave(
        override val itemId: String,
        val have: Boolean,
    ) : ItemChange

    /** A name or year edit: `update()` of the changed [fields] only (PLAN 3.2); it does not write the list (L2). */
    data class Edit(
        override val itemId: String,
        val fields: Set<ItemField> = ItemField.entries.toSet(),
    ) : ItemChange

    data class Delete(
        override val itemId: String,
    ) : ItemChange

    /** An add (a new auto-id, [have] false) or an Undo (the deleted item's id and [have], PLAN 3.2). */
    data class Create(
        override val itemId: String,
        val have: Boolean,
    ) : ItemChange
}

/** The item half of a batch. A create is a `set()`, so the rules see one on an existing item as an update. */
enum class ItemWrite { Create, Update, Delete }

/**
 * The batch for one [ItemChange] (M2.md L2): the [write] of the item and, when [writesList], the list update with
 * `increment()` of the deltas that are not 0, `countedItem` and `updatedAt`. The rules accept it only when the deltas
 * equal the item's real change on the server.
 */
data class ItemBatch(
    val change: ItemChange,
    val write: ItemWrite,
    val itemCountDelta: Int,
    val haveCountDelta: Int,
) {
    /** False only for an edit: a list update must count something, or the rules deny it. */
    val writesList: Boolean get() = itemCountDelta != 0 || haveCountDelta != 0

    /** The list's `countedItem`, the item whose change the counters follow; null when the list is not written. */
    val countedItem: String? get() = if (writesList) change.itemId else null
}

/**
 * The server's state read after a denial: the list and the item as the backend holds them, without this client's
 * pending writes. Not the listener's cache: the watch stream can lag the write stream, so the cache can predate the
 * write that caused the denial, and a stale delete would then look [DeniedWrite.Rejected]. Not a `Source.SERVER` get
 * either: it merges this client's pending writes (PLAN 3.1 Delete list). M2-20.2 reads it in a transaction, whose reads
 * go to the backend (the data layer's ItemCommits).
 */
sealed interface ServerView {
    /** The list is gone, being deleted (L4) or no longer readable (stop sharing, removal, household deleted). */
    data object Unreadable : ServerView

    /** The server gave no answer, however often it was asked (M2-322): nothing is known of the list or the item. */
    data object Unanswered : ServerView

    /**
     * The list's stored [itemCount] and the item's `have`, null when the item does not exist. Not [editable]: the
     * list's `schemaVersion` is newer than this app knows (LIST-01.8, [ListSchema.editable]), so nothing more is sent.
     * [item]: all of the item, for [CountedWrites.restored]; null too when only its have is known.
     */
    data class Readable(
        val itemCount: Int,
        val have: Boolean?,
        val editable: Boolean = true,
        val item: ListItem? = null,
    ) : ServerView
}

/** Why a batch was denied, as the client shows it (M2.md L2, PLAN 3.2, SYNC-02). */
enum class DeniedWrite {
    /** The server already holds what the batch wanted (a double tick, untick, delete or Undo): show nothing. */
    Benign,

    /**
     * A tick or edit of an item deleted meanwhile: "this item was removed" (PLAN 3.2). Not shown for an item whose own
     * create from this client was denied: held while that create is answered, quiet once it is lost ([DeniedCreates];
     * the data layer's use of it is M2-20.4.1).
     */
    ItemRemoved,

    /** An add or Undo past the 2,000 items of L8: the list is full. */
    ListFull,

    /**
     * A delete counted a have the server no longer holds (another phone ticked or unticked the item since): plan it
     * again on the server state ([CountedWrites.batch]) and send it, but not the delete of an Undo or Redo: that is
     * told of (M3-26). Never on a list read-only for this app, where it is [Rejected].
     */
    Stale,

    /**
     * The counts do not explain the denial (an Undo naming an adder the rules no longer accept, L5; a state that
     * changed back before the read; a rules change deployed while it was queued, M2-79). Plan it once more on the
     * server state and send it, an Undo with `createdBy` null (L5); if that is denied again, drop it and tell the user
     * (V4 of docs/TESTING.md section 10): the listener shows the server's state. On a list read-only for this app
     * ([ServerView.Readable.editable], #1137) also a delete that would be [Stale]; it is dropped and told of at once.
     * So is a change the server never explained ([ServerView.Unanswered], M2-322), and the delete of an Undo or
     * Redo (M3-26).
     */
    Rejected,

    /**
     * This client changed the item again after the denied batch (queued, sent or answered: the SDK sends a phone's
     * batches without waiting for the answers, so the read can show that change). It says what the client wants now:
     * no resend and no message. Never for [ListFull] or [AccessLost], which are still shown. A create only by a later
     * delete: a later tick or edit needs it, so a [Rejected] Undo is resent. Those ticks and edits, denied as the item
     * is missing, are held and not classified; once the item exists again, whether by that resend or by another
     * phone's restore, all of them are planned again on the server state, in order ([DeniedCreates],
     * [CountedWrites.replay]; M2-20.4.1 sends them), so none is lost as [Superseded] by another. M2-79.1: a [Rejected]
     * tick only by a later tick or delete, a [Rejected] edit only by a later delete or edits of all its fields, so a
     * change the rules refuse is not dropped unseen behind a change of something else ([LaterChanges]).
     */
    Superseded,

    /**
     * The list cannot be read any more or is being deleted (L4): SYNC-02's message. Never for a list the client can
     * still read and that is not being deleted.
     */
    AccessLost,
}

/** What the client does after a denial it classified (M2.md L2; [CountedWrites.after]). */
enum class AfterDenial {
    /**
     * Nothing: the server holds what the client wants, or a [Stale] batch resent [CountedWrites.MAX_SENDS] times is
     * denied again.
     */
    Drop,

    /** Plan it again on the server state ([CountedWrites.batch]) and send it. */
    Resend,

    /**
     * Tell the user (SYNC-02, PLAN 3.2): an [ItemDenial] on [Items.denials] (M2-20.2.1), which M2-33 shows; for a
     * [Rejected] change, that it was dropped (M2-79); for a [Stale] Undo or Redo, that someone else changed the item.
     */
    Show,
}

/** What a tap on the Undo of a removal's snackbar does first ([CountedWrites.undo], M2-379). */
enum class UndoStart {
    /** It creates the item again. */
    Send,

    /**
     * It reads the server before it sends anything, as after a denial of its create ([CountedWrites.after] with no send
     * yet): the item is created when it is not there, and nothing is written when it is, but on a list kept since the
     * server refused it: then what it lacks is sent ([CountedWrites.restored]).
     */
    Check,

    /** It writes nothing. */
    Nothing,

    /** It writes nothing, and says that the list is full. */
    Full,
}

/**
 * This client's changes of each item, numbered in the order it made them (M2-20.2): the later change of a denied one,
 * which [CountedWrites.classify] takes, is the last change of its item noted after it. Kept for the instance's life:
 * the last change of each item and the numbers of its last tick, delete, create (M2-379, [removed]) and edit of each
 * field (M2-79.1, [after]), all that [CountedWrites]' classify, undo and restored read. A resend keeps its number.
 */
class ChangeRecord {
    private var count = 0L
    private val last = HashMap<Pair<String, String>, Pair<Long, ItemChange>>()
    private val slots = HashMap<Pair<String, String>, HashMap<String, Long>>()

    /** Notes [change] of an item on [listId]; its number, larger than every number noted before. */
    @Synchronized
    fun note(
        listId: String,
        change: ItemChange,
    ): Long {
        count += 1
        last[listId to change.itemId] = count to change
        val at = slots.getOrPut(listId to change.itemId) { HashMap() }
        when (change) {
            is ItemChange.SetHave -> at[HAVE] = count
            is ItemChange.Edit -> change.fields.forEach { at[it.name] = count }
            is ItemChange.Delete -> at[DELETE] = count
            is ItemChange.Create -> at[CREATE] = count
        }
        return count
    }

    /** The last change of [itemId] on [listId] noted after the change numbered [number]; null when none. */
    @Synchronized
    fun later(
        listId: String,
        itemId: String,
        number: Long,
    ): ItemChange? = last[listId to itemId]?.takeIf { it.first > number }?.second

    /** Whether this client removed [itemId] on [listId] and did not create it again since. */
    @Synchronized
    fun removed(
        listId: String,
        itemId: String,
    ): Boolean = slots[listId to itemId].orEmpty().let { (it[DELETE] ?: 0L) > (it[CREATE] ?: 0L) }

    /** This client's changes of [itemId] on [listId] noted after the change numbered [number]. */
    @Synchronized
    fun after(
        listId: String,
        itemId: String,
        number: Long,
    ): LaterChanges {
        val at = slots[listId to itemId].orEmpty()
        val since = { slot: String -> (at[slot] ?: 0L) > number }
        val fields = ItemField.entries.filter { since(it.name) }.toSet()
        return LaterChanges(later(listId, itemId, number), since(HAVE), fields, since(DELETE))
    }

    /**
     * As [after], of the Undo numbered [undo], but from the removal that it takes back on: what was changed between, as
     * the server refused that removal, is newer than what the Undo brings back. A removal since the Undo counts too.
     */
    @Synchronized
    fun afterRemoval(
        listId: String,
        itemId: String,
        undo: Long,
    ): LaterChanges = after(listId, itemId, minOf(undo, slots[listId to itemId]?.get(DELETE) ?: undo))

    private companion object {
        const val HAVE = "have"
        const val DELETE = "delete"
        const val CREATE = "create"
    }
}

/**
 * This client's changes of an item after one of its changes ([ChangeRecord.after]): the [last] of them, and whether
 * one ticked or unticked it ([have]), which fields one edited ([fields]) and whether one deleted it ([deleted]).
 */
data class LaterChanges(
    val last: ItemChange?,
    val have: Boolean = false,
    val fields: Set<ItemField> = emptySet(),
    val deleted: Boolean = false,
) {
    val set: Set<ItemField?> get() = if (have) fields + null else fields // null: its have

    companion object {
        /** [change] alone after it; nothing for null. */
        fun of(change: ItemChange?) =
            LaterChanges(
                change,
                change is ItemChange.SetHave,
                (change as? ItemChange.Edit)?.fields.orEmpty(),
                change is ItemChange.Delete,
            )
    }
}

/** Pure planning and classification of counted item writes (M2.md L2, L8; #207). */
object CountedWrites {
    /** L8: items per list. The counted create of the 2,001st item is denied. */
    const val MAX_ITEMS = 2000

    /** How often one change is sent at most: a [Stale] one is resent while another phone keeps changing the item. */
    const val MAX_SENDS = 3

    /**
     * What follows a denial classified as [kind] of a batch sent [sends] times (M2.md L2): [Benign] and [Superseded]
     * nothing; [ItemRemoved], [ListFull] and [AccessLost] a message; [Stale] a resend while [sends] < [MAX_SENDS];
     * [Rejected] one resend, after its first send only, then a message that the change was dropped (M2-79, V4). On a
     * list not [editable] by this app ([ServerView.Readable.editable]) nothing is resent (LIST-01.8, #1137). [late]:
     * the change, if not read back at once (M2-322): another phone may have taken back a [Rejected] tick or delete;
     * null for one held here and never sent.
     * [stepped]: the delete of an Undo or Redo: [Stale] or [Rejected], it is told of and not sent again, so an item
     * that someone else ticked stays (M3-26; M3.md H4, Refused).
     * An Undo that was only checked ([UndoStart.Check], M2-379) was sent 0 times: [Rejected], it is sent now.
     */
    fun after(
        kind: DeniedWrite,
        sends: Int,
        editable: Boolean,
        late: ItemChange? = null,
        stepped: Boolean = false,
    ): AfterDenial =
        when (kind) {
            Benign, Superseded -> AfterDenial.Drop
            ItemRemoved, ListFull, AccessLost -> AfterDenial.Show
            Stale if stepped -> AfterDenial.Show
            Stale -> if (editable && sends < MAX_SENDS) AfterDenial.Resend else AfterDenial.Drop
            Rejected if (stepped || late is ItemChange.SetHave || late is ItemChange.Delete) -> AfterDenial.Show
            Rejected -> if (editable && sends <= 1) AfterDenial.Resend else AfterDenial.Show
        }

    /**
     * What the Undo of a removal does first (M2-379): it creates the item again, unless that removal was taken back
     * already ([undone]) or the phone's copy has the item: then this phone or another put it [back], and nothing is
     * written. But when this client [removed] it last, the copy may have it only as the server refused that removal,
     * and till the listener has caught up. The item can be gone from the server all the same, as when the removal
     * landed and its answer was lost, so only the server can tell, also whether the list is [full].
     */
    fun undo(
        back: Boolean,
        undone: Boolean,
        removed: Boolean,
        full: Boolean,
    ): UndoStart =
        when {
            undone -> UndoStart.Nothing
            !back -> if (full) UndoStart.Full else UndoStart.Send
            removed -> UndoStart.Check
            else -> UndoStart.Nothing
        }

    /**
     * M2-128.4.2.2.7: what is left to send of a create that found its item on the server, as [there]: when it is the
     * Undo of a removal, the edit and the flip that make it the item brought back, [wanted]; of [mine], what this
     * client ever changed of it, only, as the rest is another member's, and less what it changed [later], from that
     * removal on ([ChangeRecord.afterRemoval]); none once it removed the item again. [racing]: an older tick or untick
     * of this client is on its way, and may land after that read, so the flip is sent also when the item is so already.
     * A name or year another member changed as well is written over, as by any later change (SYNC-02.2).
     */
    fun restored(
        wanted: ListItem,
        there: ListItem,
        mine: LaterChanges,
        later: LaterChanges,
        racing: Boolean,
    ): List<ItemBatch> {
        if (!mine.deleted || later.deleted) return emptyList()
        val plan = ItemSavePlan.of(there, wanted.fields, wanted.have)
        val fields = plan.changed intersect mine.fields - later.fields
        val edit = ItemChange.Edit(there.id, fields).takeIf { fields.isNotEmpty() }
        val flip = ItemChange.SetHave(there.id, wanted.have).takeIf { mine.have && (racing || plan.flip != null) }
        return listOfNotNull(edit, flip?.takeUnless { later.have }).mapNotNull {
            batch(it, if (it is ItemChange.SetHave) !it.have else there.have)
        }
    }

    /** The add item UI says the list is full instead of adding (L8). */
    fun isFull(itemCount: Int): Boolean = itemCount >= MAX_ITEMS

    /**
     * The batch for [change] on the client's view of the item, [have] (null: not there), or null when the change
     * changes nothing in that view (a tick of a ticked item, a delete of an absent one): it would count nothing.
     */
    fun batch(
        change: ItemChange,
        have: Boolean?,
    ): ItemBatch? {
        val target = (change as? ItemChange.SetHave)?.have
        if (if (change is ItemChange.Create) have != null else have == null || have == target) return null
        return when (change) {
            is ItemChange.SetHave -> ItemBatch(change, ItemWrite.Update, 0, if (change.have) 1 else -1)
            is ItemChange.Edit -> ItemBatch(change, ItemWrite.Update, 0, 0)
            is ItemChange.Delete -> ItemBatch(change, ItemWrite.Delete, -1, if (have == true) -1 else 0)
            is ItemChange.Create -> ItemBatch(change, ItemWrite.Create, 1, if (change.have) 1 else 0)
        }
    }

    /**
     * M2-20.4: [changes], this client's ticks and edits of an item held while its own create was denied
     * ([DeniedCreates]), in the order it made them, planned again one after the other on [have], the server's item
     * once it exists again: each on the item the ones before it leave, so every batch counts the item's real change
     * (L2); null for one that changes nothing there (a tick of an item another phone's restore brought back ticked).
     */
    fun replay(
        changes: List<ItemChange>,
        have: Boolean?,
    ): List<ItemBatch?> {
        var now = have
        return changes.map { change ->
            batch(change, now)?.also {
                now =
                    when (change) {
                        is ItemChange.SetHave -> change.have
                        is ItemChange.Edit -> now
                        is ItemChange.Delete -> null
                        is ItemChange.Create -> change.have
                    }
            }
        }
    }

    /**
     * M2-20.4.2: what [backs] give back, each create's changes planned again on its own have ([replay]), the oldest
     * create first (S1-01, R2-01 of #973): each change's payload with its batch, less those that change nothing there.
     * M2-192: also less what this client changed again after they were taken out of [DeniedCreates], by [later], its
     * changes after a payload's ([ChangeRecord.after]); not for a later delete, which an Undo may have followed.
     */
    fun <T> replayed(
        backs: List<GivenBack<T>>,
        later: (T) -> LaterChanges = { LaterChanges(null) },
    ): List<Pair<T, ItemBatch>> =
        backs.flatMap { back ->
            val left = back.changes.mapNotNull { (held, change) -> rest(change, later(held))?.let { held to it } }
            val batches = replay(left.map { it.second }, back.have)
            left.zip(batches).mapNotNull { (held, batch) -> batch?.let { held.first to it } }
        }

    /** What of a held tick or edit [change] the [later] changes leave to send, as [DeniedCreates.back]; else null. */
    private fun rest(
        change: ItemChange,
        later: LaterChanges,
    ): ItemChange? =
        unrestated(change, later).takeUnless {
            if (it is ItemChange.Edit) it.fields.isEmpty() else it is ItemChange.SetHave && later.have
        }

    /**
     * Why [batch] was denied, from the [server] state read after the denial (see [ServerView]); [later]: this client's
     * changes of the same item after [batch] ([ChangeRecord.after]).
     */
    fun classify(
        batch: ItemBatch,
        server: ServerView,
        later: LaterChanges,
    ): DeniedWrite {
        val kind =
            when (server) {
                ServerView.Unreadable -> return AccessLost
                ServerView.Unanswered -> Rejected
                is ServerView.Readable -> byCounts(batch, server)
            }
        val change = batch.change
        val restated =
            later.deleted ||
                when (change) {
                    is ItemChange.SetHave -> later.have
                    is ItemChange.Edit -> later.fields.containsAll(change.fields)
                    else -> true
                }
        val superseded =
            when {
                later.last == null -> false
                batch.write == ItemWrite.Create -> later.last is ItemChange.Delete
                else -> kind != Rejected || restated // M2-79.1: a Rejected tick or edit only when restated since
            }
        return if (superseded && kind != ListFull) Superseded else kind
    }

    /**
     * M2-79.1: what of a [Rejected] [change] is resent, or of a held one given back (M2-192): an edit less the fields
     * this client edited again ([later]).
     */
    fun unrestated(
        change: ItemChange,
        later: LaterChanges,
    ): ItemChange = if (change is ItemChange.Edit) change.copy(fields = change.fields - later.fields) else change

    private fun byCounts(
        batch: ItemBatch,
        server: ServerView.Readable,
    ): DeniedWrite {
        val change = batch.change
        val have = server.have
        val counted = if (have == true) -1 else 0 // what a delete of the server's item counts
        return when {
            change is ItemChange.Create && have != null -> Benign
            change is ItemChange.Create -> if (isFull(server.itemCount)) ListFull else Rejected
            have == null -> if (change is ItemChange.Delete) Benign else ItemRemoved
            change is ItemChange.SetHave && change.have == have -> Benign
            change is ItemChange.Delete && batch.haveCountDelta != counted && server.editable -> Stale
            else -> Rejected
        }
    }
}
