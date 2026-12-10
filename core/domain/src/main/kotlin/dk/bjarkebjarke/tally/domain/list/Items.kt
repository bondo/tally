package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearsError
import kotlinx.coroutines.flow.Flow

/** An item's editable fields as the add and edit sheets hold them (ITEM-01, ITEM-02); a null year is not set. */
data class ItemFields(
    val name: String,
    val have: Boolean = false,
    val releaseYear: Int? = null,
    val reReleaseYear: Int? = null,
)

enum class ItemField { Name, ReleaseYear, ReReleaseYear }

/**
 * One Save of the edit sheet (PLAN 3.1 Items, M2.md L2): [changed], the fields the uncounted `update()` writes, and
 * [flip], the counted batch of a changed have, sent as its own write so a denied flip never takes the edit with it.
 */
data class ItemSavePlan(
    val changed: Set<ItemField>,
    val flip: ItemChange.SetHave?,
)

sealed interface ItemInputError {
    data class Name(
        val error: NameError,
    ) : ItemInputError

    data class Years(
        val error: YearsError,
    ) : ItemInputError
}

/** Pure checks and planning of item adds and edits (PLAN 3.1 Items, 3.2). */
object ItemEdits {
    /** The name's error first (M2.md L1), then the years' (OQ-6, OQ-19); null when [fields] may be saved. */
    fun input(
        kind: ListKind,
        fields: ItemFields,
        currentYear: Int,
    ): ItemInputError? =
        ListValidation.itemName(fields.name)?.let { ItemInputError.Name(it) }
            ?: ListValidation
                .years(kind, fields.releaseYear, fields.reReleaseYear, currentYear)
                ?.let { ItemInputError.Years(it) }

    /** The Save of [wanted] over [stored]: only the fields that differ, the name as it would be saved. */
    fun plan(
        itemId: String,
        stored: ItemFields,
        wanted: ItemFields,
    ): ItemSavePlan {
        val changed =
            buildSet {
                if (ListValidation.normalizedItemName(wanted.name) != stored.name) add(ItemField.Name)
                if (wanted.releaseYear != stored.releaseYear) add(ItemField.ReleaseYear)
                if (wanted.reReleaseYear != stored.reReleaseYear) add(ItemField.ReReleaseYear)
            }
        return ItemSavePlan(changed, ItemChange.SetHave(itemId, wanted.have).takeIf { wanted.have != stored.have })
    }
}

/** The open list (M2-19): the list doc and its items, from one listener each. */
sealed interface OpenList {
    /** Nothing read yet: the phone's copy does not hold the list. */
    data object Loading : OpenList

    data class Open(
        val list: TallyList,
        val items: List<ListItem>,
    ) : OpenList

    /** The list is gone, being deleted (M2.md L4) or no longer readable (SYNC-02): the screen leaves it. */
    data object AccessLost : OpenList
}

sealed interface ItemAdd {
    data class Added(
        val id: String,
    ) : ItemAdd

    data class Invalid(
        val error: ItemInputError,
    ) : ItemAdd

    /** The list holds [CountedWrites.MAX_ITEMS] items (M2.md L8). */
    data object ListFull : ItemAdd

    /** Nobody is signed in, or the list is not in the phone's copy (not open, gone or being deleted). */
    data object Failed : ItemAdd
}

sealed interface ItemSave {
    data object Saved : ItemSave

    data class Invalid(
        val error: ItemInputError,
    ) : ItemSave

    /** The phone's copy no longer holds the item: "this item was removed" (PLAN 3.2). */
    data object Removed : ItemSave

    /** Nobody is signed in, or the list is not in the phone's copy. */
    data object Failed : ItemSave
}

/** A queued write the server denied after its call answered, as the open list shows it (PLAN 3.2, SYNC-02). */
data class ItemNotice(
    val listId: String,
    val itemId: String,
    val denied: DeniedWrite,
)

/** The items of one list (M2-19; M2-20 adds tick, delete and Undo). Throws nothing but `CancellationException`. */
interface Items {
    /** [listId]'s list and items, following pending local writes; detached when the collector stops. */
    fun open(listId: String): Flow<OpenList>

    /** Adds [fields] (have false) as a counted create (M2.md L2) under a new auto-id; queued at once, also offline. */
    suspend fun add(
        listId: String,
        fields: ItemFields,
    ): ItemAdd

    /** Saves [fields] over the item as [ItemEdits.plan] splits it; queued at once, also offline. */
    suspend fun save(
        listId: String,
        itemId: String,
        fields: ItemFields,
    ): ItemSave

    /** Denials of queued edits that the server answered later: an edit of an item deleted meanwhile (PLAN 3.2). */
    fun notices(): Flow<ItemNotice>
}
