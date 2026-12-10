package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearsError
import kotlinx.coroutines.flow.Flow

/** An item's editable fields as the add and edit sheets hold them (ITEM-01, ITEM-02); a null year is not set. */
data class ItemFields(
    val name: String,
    val releaseYear: Int? = null,
    val reReleaseYear: Int? = null,
)

/** The open list (M2-19): the list doc and its items, from one listener each. */
sealed interface OpenList {
    /** Nothing read yet: the phone's copy holds neither the list nor, for a list with items, any of its items. */
    data object Loading : OpenList

    data class Open(
        val list: TallyList,
        val items: List<ListItem>,
    ) : OpenList

    /**
     * The list is gone, being deleted (M2.md L4) or no longer readable (SYNC-02): the screen leaves it. It follows the
     * list doc's listener, so a removal or a deleted household shows only once the list doc changes (R1-06).
     */
    data object AccessLost : OpenList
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

    /** Nobody is signed in, or the list is not in the phone's copy (not open, gone or being deleted). */
    data object Failed : ItemAdd
}

/**
 * The items of one list (M2-19; M2-19.1 adds the edit, M2-20 tick, delete and Undo). Throws nothing but
 * `CancellationException`.
 */
interface Items {
    /** [listId]'s list and items with pending local writes, till the collector stops; collect each call once. */
    fun open(listId: String): Flow<OpenList>

    /** Adds [fields], not had, as a counted create (M2.md L2) under a new auto-id; queued at once, also offline. */
    suspend fun add(
        listId: String,
        fields: ItemFields,
    ): ItemAdd
}
