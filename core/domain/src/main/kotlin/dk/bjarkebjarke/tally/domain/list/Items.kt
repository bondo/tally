package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearsError
import kotlinx.coroutines.flow.Flow

/** An item's editable fields as the add and edit sheets hold them (ITEM-01, ITEM-02); a null year is not set. */
data class ItemFields(
    val name: String,
    val releaseYear: Int? = null,
    val reReleaseYear: Int? = null,
)

/** A field a Save writes with an uncounted `update()`; a changed have is the counted flip instead (M2.md L2). */
enum class ItemField { Name, ReleaseYear, ReReleaseYear }

/**
 * One Save of the edit sheet (wireframe 08, PLAN 3.1 Items): [changed], the fields the uncounted `update()` writes, and
 * [flip], a changed have as M2-06's counted batch of its own, so a denied flip never takes the edit with it.
 */
data class ItemSavePlan(
    val changed: Set<ItemField>,
    val flip: ItemChange.SetHave?,
) {
    companion object {
        /** [fields] and [have] saved over [opened], the item as the sheet opened it: exactly what differs from it. */
        fun of(
            opened: ListItem,
            fields: ItemFields,
            have: Boolean,
        ): ItemSavePlan {
            val changed =
                setOfNotNull(
                    ItemField.Name.takeIf { ListValidation.normalizedItemName(fields.name) != opened.name },
                    ItemField.ReleaseYear.takeIf { fields.releaseYear != opened.releaseYear },
                    ItemField.ReReleaseYear.takeIf { fields.reReleaseYear != opened.reReleaseYear },
                )
            return ItemSavePlan(changed, ItemChange.SetHave(opened.id, have).takeIf { have != opened.have })
        }
    }
}

/** The open list (M2-19): the list doc and its items, from one listener each. */
sealed interface OpenList {
    /** Nothing read yet: the phone's copy holds neither the list nor, for a list with items, any of its items. */
    data object Loading : OpenList

    /**
     * [unconfirmed] holds the ids of the items whose `createdAt` is still this phone's estimate: adds the server has
     * not confirmed, which My order keeps last ([HandOrder], M2.md K5).
     */
    data class Open(
        val list: TallyList,
        val items: List<ListItem>,
        val unconfirmed: Set<String> = emptySet(),
    ) : OpenList

    /**
     * The list is gone, being deleted (M2.md L4) or no longer readable (SYNC-02), also as the user was removed from its
     * household or that was deleted (M2-225): the screen leaves it.
     */
    data object AccessLost : OpenList

    /**
     * The list was made on this phone and the server refused it for good, so nobody else ever had it (M2-128.4.2): the
     * screen leaves it, and [Items.denials] tells of it and its items as changes that were not saved (SYNC-02.6).
     */
    data object NeverSaved : OpenList
}

sealed interface ItemAdd {
    data class Added(
        val id: String,
    ) : ItemAdd

    data class InvalidName(
        val error: NameError,
    ) : ItemAdd

    /** A year out of range (OQ-6), or any year on a plain list (OQ-19). */
    data class InvalidYears(
        val error: YearsError,
    ) : ItemAdd

    /** The list holds [CountedWrites.MAX_ITEMS] items (M2.md L8). */
    data object ListFull : ItemAdd

    /** The list's `schemaVersion` is newer than this app knows (M2-80): nothing written. */
    data object ReadOnly : ItemAdd

    /**
     * Nobody is signed in, or the list is not in the phone's copy (not open, gone or being deleted). Not when that is
     * as the server refused the new list: it is sent again, and the add behind it ([KeptLists]).
     */
    data object Failed : ItemAdd

    /** The phone has too little free space ([FreeSpace]): nothing written, and told of on [Items.denials] (M2-372). */
    data object NoRoom : ItemAdd
}

sealed interface ItemSave {
    data object Saved : ItemSave

    data class InvalidName(
        val error: NameError,
    ) : ItemSave

    /** A year out of range (OQ-6), or any year on a plain list (OQ-19). */
    data class InvalidYears(
        val error: YearsError,
    ) : ItemSave

    /** The phone's copy does not hold the item, nor is it kept ([KeptLists]): "this item was removed" (PLAN 3.2). */
    data object Removed : ItemSave

    /** The list's `schemaVersion` is newer than this app knows (M2-80): nothing written. */
    data object ReadOnly : ItemSave

    /**
     * Nobody is signed in, the list is not in the phone's copy (not open, gone or being deleted), or the instance a
     * sign-out terminated. Not when the server refused the new list with the item: it is sent again, and the Save
     * behind it ([KeptLists]). Or the phone has too little free space, which [Items.denials] tells of (M2-372).
     */
    data object Failed : ItemSave
}

/** A tick or untick (ITEM-04), queued at once as a counted batch, also offline (M2-20). */
enum class ItemTick {
    /**
     * Queued, or held till the server has the item ([KeptLists]), or nothing to send: the phone's copy holds that have
     * already, and what is kept of the item too.
     */
    Queued,

    /** The phone's copy does not hold the item, nor is it kept ([KeptLists]): "this item was removed" (PLAN 3.2). */
    Removed,

    /** The list's `schemaVersion` is newer than this app knows (M2-80): nothing written. */
    ReadOnly,

    /**
     * Signed out (also the instance it terminated), list not in the phone's copy, nor is it kept ([KeptLists]), or no
     * room ([ItemDenial.noRoom]).
     */
    Failed,
}

/** A delete (ITEM-03), queued at once as a counted batch, also offline (M2-20). */
sealed interface ItemDelete {
    /**
     * The [item] as the phone's copy held it when deleted, with the changes made here that it lacked, or as it was kept
     * when the copy had none ([KeptLists.latest]): what an [Items.undo] restores.
     */
    data class Deleted(
        val item: ListItem,
    ) : ItemDelete

    /**
     * The phone's copy does not hold the item (deleted meanwhile, also by another phone), nor is it kept ([KeptLists]).
     */
    data object Removed : ItemDelete

    /** The list's `schemaVersion` is newer than this app knows (M2-80): nothing written. */
    data object ReadOnly : ItemDelete

    /**
     * Signed out (also the instance it terminated), list not in the phone's copy, nor is it kept ([KeptLists]), or no
     * room ([ItemDenial.noRoom]).
     */
    data object Failed : ItemDelete
}

/** The Undo of a delete (ITEM-03, PLAN 3.2), queued at once as a counted create, also offline (M2-20.3). */
enum class ItemUndo {
    /**
     * Queued, or nothing to send: the phone's copy holds the item again (another phone's Undo, or a second tap), or it
     * is kept again ([KeptLists]), or [ItemSteps] took the removal back already, also when the item was removed again
     * since; or not known yet, as the server is asked first ([Items.undo]).
     */
    Queued,

    /** The list holds [CountedWrites.MAX_ITEMS] items (M2.md L8). */
    ListFull,

    /** The list's `schemaVersion` is newer than this app knows (M2-80): nothing written. */
    ReadOnly,

    /**
     * Nobody is signed in, the list is not in the phone's copy, nor is it kept ([KeptLists]), the deleted item has no
     * id, or the instance a sign-out terminated; or the phone has too little free space, which [Items.denials] tells of
     * (M2-372).
     */
    Failed,
}

/** An Undo, or a [redo], of an add or a removal: it deleted the item, last seen here as [name] (M3-26). */
data class RefusedStep(
    val name: String,
    val redo: Boolean,
)

/**
 * A lost change the user is told of (SYNC-02, PLAN 3.2; M2-33 shows it), denied by the server or a Save of an item no
 * longer there ([gone], M2-128.3): [kind] is [DeniedWrite.ItemRemoved], [DeniedWrite.ListFull],
 * [DeniedWrite.AccessLost] or [DeniedWrite.Rejected] (dropped after its resend, M2-79, or not resent as the
 * list is read-only for this app, #1137), the kinds [CountedWrites.after] shows, of [itemId] on [listId], or of the
 * list itself, a new list, a rename or its delete, when [itemId] is null (M2-128.2, M2-324); or [DeniedWrite.Stale]
 * with the [step], an Undo or Redo that someone else's change of the item ended. The delete of an Undo or Redo is not
 * sent again, also when [DeniedWrite.Rejected] (M3-26). Whoever shows its message runs [onShown] once that was shown to
 * its end, so what was lost is told of at the next start if it never is (M2-213.4), but not a change never sent. Or
 * the phone had no room for the change ([noRoom], M2-372).
 */
data class ItemDenial(
    val listId: String,
    val itemId: String?,
    val kind: DeniedWrite,
    val step: RefusedStep? = null,
    /** It was not made, or not sent again, as the phone has too little free space ([FreeSpace], M2-372). */
    val noRoom: Boolean = false,
) {
    /** Outside the equality, as two denials that say the same are equal, and not in a copy. */
    var onShown: () -> Unit = {}
        private set

    constructor(
        listId: String,
        itemId: String?,
        kind: DeniedWrite,
        step: RefusedStep? = null,
        onShown: () -> Unit,
    ) : this(listId, itemId, kind, step) {
        this.onShown = onShown
    }

    companion object {
        /** The Save of [opened] was answered [ItemSave.Removed]: nothing was sent. */
        fun gone(
            listId: String,
            opened: ListItem,
        ) = ItemDenial(listId, opened.id, DeniedWrite.ItemRemoved)

        /** Not saved, as [DeniedWrite.Rejected] is, but for want of space: not sent, or not sent again ([noRoom]). */
        fun noRoom(
            listId: String,
            itemId: String?,
            onShown: () -> Unit = {},
        ) = ItemDenial(listId, itemId, DeniedWrite.Rejected, noRoom = true).also { it.onShown = onShown }
    }
}

/** The adder an Undo writes (M2.md L5, PLAN 3.2, owner decision 7000527780). */
object UndoAdder {
    /**
     * [createdBy], the deleted item's adder, where the item create rule can take it from [caller] on [list], the
     * phone's copy: the caller, the list's creator, or anyone on a shared list (the rules check that they are a member
     * of its household); null otherwise. On a shared list the uid of someone who left the household is sent too: the
     * rules deny it, and M2-20.2 resends that Undo with null (DeniedWrite.Rejected).
     */
    fun of(
        createdBy: String?,
        caller: String,
        list: TallyList,
    ): String? = createdBy?.takeIf { it == caller || it == list.createdBy || list.sharedWith != null }

    /**
     * The adder a [DeniedWrite.Rejected] create is resent with (M2.md L5): [createdBy] when it is [caller], whom the
     * rules always take, else null, so an Undo naming someone who left the household is created again without one.
     * One not sent yet ([sends] 0, M2-379) keeps it.
     */
    fun resent(
        createdBy: String?,
        caller: String,
        sends: Int = 1,
    ): String? = createdBy?.takeIf { it == caller || sends == 0 }
}

/**
 * The items of one list (M2-19; M2-19.1 the edit, M2-20 tick and delete, M2-20.3 the Undo, M2-20.2.1 the denials told
 * of). Throws nothing but `CancellationException`.
 */
interface Items {
    /**
     * The lost changes the user is told of ([ItemDenial], M2-20.2.1): the denied writes, each once it is classified,
     * and a [save] answered [ItemSave.Removed] (M2-128.3); hot, so a denial while nobody collects is not kept. One per
     * denied batch, so several queued writes on one list tell of several: the open list shows one message per kind
     * (M2-33), the home one per kind, or per name, for all other lists (M2-128.1, M2-266); of refused Undos and Redos
     * both show one per name (M3-26). The new lists, renames and deletes of [Lists] denied too come here (M2-128.2,
     * M2-324), and so does each change the phone has no room for (M2-372).
     */
    val denials: Flow<ItemDenial>

    /** Undo and Redo of what this user did here while a list is open. */
    val steps: ItemSteps

    /**
     * [listId]'s list and items with pending local writes, till the collector stops or it ends with
     * [OpenList.AccessLost] or [OpenList.NeverSaved]; collect each call once. Its first
     * state read from the server also nulls the uids of former members on the items (M2.md L6, Q1 A; M2-25.2), which
     * goes on after the collector stops (M2-385).
     */
    fun open(listId: String): Flow<OpenList>

    /**
     * Adds [fields], had when [have] (the add sheet's box, ITEM-01.10), as a counted create (M2.md L2) under a new
     * auto-id; queued at once, also offline.
     */
    suspend fun add(
        listId: String,
        fields: ItemFields,
        have: Boolean = false,
    ): ItemAdd

    /**
     * Saves [fields] and [have] as [ItemSavePlan.of] splits them from [opened], the item as the edit sheet opened it
     * (M2-19.1): only what the user changed is written, so a field another phone changed meanwhile is kept (PLAN 3.2,
     * last write wins per field). Checked as [add] checks, then queued at once, also offline; [ItemSave.Removed] when
     * the phone's copy no longer holds the item, nor is it kept ([KeptLists]). A queued edit the server denies is
     * classified as the counted writes are (M2-20.2).
     */
    suspend fun save(
        listId: String,
        opened: ListItem,
        fields: ItemFields,
        have: Boolean,
    ): ItemSave

    /**
     * Sets the have of [itemId] (ITEM-04) as M2-06's counted batch, planned on the phone's copy of the item, or on
     * the item as it is kept when the copy has none ([KeptLists]): nothing is sent when both hold [have] already (the
     * rules would deny a batch that counts nothing).
     */
    suspend fun setHave(
        listId: String,
        itemId: String,
        have: Boolean,
    ): ItemTick

    /**
     * Deletes [itemId] (ITEM-03) as M2-06's counted batch, planned on the phone's copy of the item, or on the item as
     * it is kept when the copy has none ([KeptLists]).
     */
    suspend fun delete(
        listId: String,
        itemId: String,
    ): ItemDelete

    /**
     * Creates [deleted] again under its id with its fields, have and `createdAt` (OQ-37), and the adder of [UndoAdder],
     * as M2-06's counted create (PLAN 3.2), planned on the phone's copy, or on what is kept of a new list the server
     * refused ([KeptLists]): nothing is sent when that holds the item again, but for one that this phone removed last
     * the server is asked first (M2-379); nor when [steps] took this removal back already, and [ItemUndo.ListFull] past
     * the cap of M2.md L8. An item deleted before its add reached the server, or while it was only kept, gets the
     * server's time as `createdAt`: only this phone's estimate was known.
     */
    suspend fun undo(
        listId: String,
        deleted: ListItem,
    ): ItemUndo
}
