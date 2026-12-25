package dk.bjarkebjarke.tally.domain.list

import java.util.concurrent.ConcurrentHashMap

/**
 * The overview: the [lists]; [partial] while a failed query has no server answer since (LIST-01.9); [answered] once
 * both queries have one or one failed (LIST-01.10); [householdFailed], and [checking] while its check runs (.15).
 */
data class ListsOverview(
    val lists: List<TallyList>,
    val partial: Boolean = false,
    val answered: Boolean = true,
    val householdFailed: Boolean = false,
    val checking: Boolean = false,
)

/** One query's last answer: null [lists] is a failure; [query] names it across collections, for its mark. */
data class QueryRead(
    val query: String,
    val lists: List<TallyList>?,
    val fromServer: Boolean,
)

/** Which queries are unread, for as long as the app runs: one per [Lists] instance. Safe to call from any thread. */
class OverviewReads {
    private val unread = ConcurrentHashMap.newKeySet<String>()

    /** Of the [own] and [shared] (null: no household) queries; null when unread with no list, not "no lists" (.13). */
    fun overview(
        own: QueryRead,
        shared: QueryRead?,
    ): ListsOverview? {
        val partial = unread(own) or (shared != null && unread(shared)) // `or`: both marks are kept
        val lists = ListOverview.visible(own.lists.orEmpty(), shared?.lists.orEmpty())
        val queries = listOfNotNull(own, shared)
        return ListsOverview(
            lists,
            partial,
            answered = queries.any { it.lists == null } || queries.all { it.fromServer },
            householdFailed = shared != null && shared.lists == null,
        ).takeUnless { partial && lists.isEmpty() }
    }

    /** A failure marks a query until the server answers it: the phone's copy may lack those lists. */
    private fun unread(read: QueryRead): Boolean {
        if (read.lists == null) {
            unread.add(read.query)
        } else if (read.fromServer) {
            unread.remove(read.query)
        }
        return read.query in unread
    }
}
