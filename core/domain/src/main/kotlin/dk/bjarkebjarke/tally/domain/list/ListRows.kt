package dk.bjarkebjarke.tally.domain.list

import java.time.Instant

/** One row of the Lists screen (LIST-01, wireframe 03). */
data class ListRow(
    val id: String,
    val name: String,
    val progress: Progress,
    val sharing: Sharing,
)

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
    ): List<ListRow> =
        overviewOrder(lists, lastOpened.mapValues { Instant.ofEpochMilli(it.value) }).map { list ->
            val creator = list.createdBy?.takeIf { it != myUid }
            val by = creator?.let { memberNames[it] }?.takeIf { it.isNotBlank() }
            ListRow(
                list.id,
                list.name,
                progress(list),
                if (list.sharedWith ==
                    null
                ) {
                    Sharing.Private
                } else {
                    Sharing.Shared(by)
                },
            )
        }

    /** The sharing line of the open list (ITEM-05.3): see [of]; not written yet. */
    fun sharingOf(
        list: TallyList,
        myUid: String,
        memberNames: Map<String, String>,
    ): Sharing = Sharing.Shared(memberNames[list.createdBy ?: myUid])
}
