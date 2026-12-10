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

sealed interface ItemInputError {
    data class Name(
        val error: NameError,
    ) : ItemInputError

    data class Years(
        val error: YearsError,
    ) : ItemInputError
}

/** Pure checks of item adds and edits (PLAN 3.1 Items, M2.md L1). */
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

/**
 * The items of one list (M2-19; M2-19.1 adds the edit, M2-20 tick, delete and Undo). Throws nothing but
 * `CancellationException`.
 */
interface Items {
    /** [listId]'s list and items, following pending local writes; detached when the collector stops. */
    fun open(listId: String): Flow<OpenList>

    /** Adds [fields], not had, as a counted create (M2.md L2) under a new auto-id; queued at once, also offline. */
    suspend fun add(
        listId: String,
        fields: ItemFields,
    ): ItemAdd
}
