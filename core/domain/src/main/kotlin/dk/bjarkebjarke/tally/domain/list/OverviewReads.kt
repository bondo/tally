package dk.bjarkebjarke.tally.domain.list

import java.util.concurrent.ConcurrentHashMap

/**
 * The overview as the screen gets it: the [lists] as [ListOverview.visible] makes them; [partial] while a query that
 * failed has not been answered by the server since, so lists may be missing (LIST-01.9); [answered] once the server has
 * answered both queries or one has failed, which ends a retry (LIST-01.10); [householdFailed] when the read of the
 * household's lists failed; and [checking] while the membership check that failure asked for still runs (LIST-01.15).
 */
data class ListsOverview(
    val lists: List<TallyList>,
    val partial: Boolean = false,
    val answered: Boolean = true,
    val householdFailed: Boolean = false,
    val checking: Boolean = false,
)

/**
 * What one query last said: its [lists], null when it failed, and whether that is the server's answer rather than the
 * phone's copy. [query] names the query across collections, so its mark outlives them.
 */
data class QueryRead(
    val query: String,
    val lists: List<TallyList>?,
    val fromServer: Boolean,
)

/** Which queries are unread, for as long as the app runs: one per [Lists] instance. Safe to call from any thread. */
class OverviewReads {
    private val unread = ConcurrentHashMap.newKeySet<String>()

    /**
     * The overview of the user's [own] lists and the household's [shared] ones (null outside a household); null when a
     * query is unread and there is no list to show, which is not "no lists" (LIST-01.13).
     */
    fun overview(
        own: QueryRead,
        shared: QueryRead?,
    ): ListsOverview? {
        val ownUnread = unread(own)
        val sharedUnread = shared != null && unread(shared)
        val partial = ownUnread || sharedUnread
        val lists = ListOverview.visible(own.lists.orEmpty(), shared?.lists.orEmpty())
        val queries = listOfNotNull(own, shared)
        return ListsOverview(
            lists,
            partial,
            answered = queries.any { it.lists == null } || queries.all { it.fromServer },
            householdFailed = shared != null && shared.lists == null,
        ).takeUnless { partial && lists.isEmpty() }
    }

    /** A failure marks a query until the server answers it: the phone's copy may lack the very lists that failed. */
    private fun unread(read: QueryRead): Boolean {
        if (read.lists == null) {
            unread.add(read.query)
        } else if (read.fromServer) {
            unread.remove(read.query)
        }
        return read.query in unread
    }
}
