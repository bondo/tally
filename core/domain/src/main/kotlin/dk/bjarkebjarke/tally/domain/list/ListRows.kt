package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/** One row of the Lists screen (LIST-01, wireframe 03). */
data class ListRow(
    val id: String,
    val name: String,
    val progress: Progress,
    val sharing: Sharing,
    /** The list has a newer schemaVersion than this app knows: it opens read-only (M2-80.3). */
    val readOnly: Boolean = false,
    /** The user pinned it: it comes before the others (LIST-05.1). */
    val pinned: Boolean = false,
)

/** How many lists one user can pin, the limit of the rules (LIST-05.7, M2.md N1). */
const val MAX_PINS = 500

/** Whether [listId] can be pinned when [pinned] already are: below [MAX_PINS], or it is one of them. */
fun canPin(
    pinned: Set<String>,
    listId: String,
): Boolean = listId in pinned || pinned.size < MAX_PINS

/**
 * [rows] with the [pinned] lists first and marked (LIST-05.1), each half in the order it came in (the sort is stable),
 * so [rows] must come in the chosen order, as [ListRows.of] gives them: an unpinned list is back in its place only when
 * they are built again. An id of no row shows nothing: a list that is gone or not shared any more (LIST-05.6).
 */
fun pinnedFirst(
    rows: List<ListRow>,
    pinned: Set<String>,
): List<ListRow> = rows.map { it.copy(pinned = it.id in pinned) }.sortedByDescending { it.pinned }

/** Private, or shared with the household; [by] is the creator's display name on someone else's list. */
sealed interface Sharing {
    data object Private : Sharing

    data class Shared(
        val by: String?,
    ) : Sharing
}

/**
 * The Lists screen's rows (LIST-01): the visible lists in [overviewOrder] (OQ-35; [lastOpened] is epoch milliseconds
 * by list id), each with its stored progress (OQ-9) and whether it is private or shared. A shared list made by someone
 * else carries the creator's name from [memberNames] (uid to display name); none when the creator left, is anonymised
 * or has a blank name.
 */
object ListRows {
    fun of(
        lists: List<TallyList>,
        lastOpened: Map<String, Long>,
        myUid: String,
        memberNames: Map<String, String>,
        sort: ListSort = ListSort.LAST_OPENED,
    ): List<ListRow> =
        overviewOrder(lists, lastOpened.mapValues { Instant.ofEpochMilli(it.value) }, sort).map { list ->
            ListRow(list.id, list.name, progress(list), sharingOf(list, myUid, memberNames), !list.editable)
        }

    /** [list] as the Lists screen and the open list show it: private, or shared with the creator's name as in [of]. */
    fun sharingOf(
        list: TallyList,
        myUid: String,
        memberNames: Map<String, String>,
    ): Sharing {
        if (list.sharedWith == null) return Sharing.Private
        val creator = list.createdBy?.takeIf { it != myUid }
        return Sharing.Shared(creator?.let { memberNames[it] }?.takeIf { it.isNotBlank() })
    }
}
