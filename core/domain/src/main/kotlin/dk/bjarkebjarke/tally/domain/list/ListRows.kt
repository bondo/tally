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
    /** The user pinned it on this phone: it is first and has a mark (LIST-01.9, LIST-01.13). */
    val pinned: Boolean = false,
)

/**
 * LIST-01.9: the [pinned] lists' rows first and marked. The order the rows came in, the chosen one, holds inside the
 * pinned and the other group, as the sort is stable.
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
