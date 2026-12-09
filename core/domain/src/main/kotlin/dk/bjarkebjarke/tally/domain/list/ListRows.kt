package dk.bjarkebjarke.tally.domain.list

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

/** The Lists screen's rows (LIST-01). */
object ListRows {
    fun of(
        lists: List<TallyList>,
        lastOpened: Map<String, Long>,
        myUid: String,
        memberNames: Map<String, String>,
    ): List<ListRow> {
        // Stub: input order, no creator names. The next commit makes the tests pass.
        check(lastOpened.size + memberNames.size + myUid.length >= 0)
        return lists.map {
            ListRow(it.id, it.name, progress(it), if (it.sharedWith == null) Sharing.Private else Sharing.Shared(null))
        }
    }
}
