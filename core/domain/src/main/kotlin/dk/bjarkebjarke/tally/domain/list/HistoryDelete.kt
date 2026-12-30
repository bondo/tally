package dk.bjarkebjarke.tally.domain.list

/**
 * What one user's delete of a list takes of its history (M3.md H11, H15; M3-12.1.3): all of it when they are the list's
 * [creator], else only what is from [shared] on, as a member cannot read what is older. [created] is the list's
 * `createdAt`, [shared] its `historyFrom`: its history's start, or the last share since; [private]: a share since then
 * may have left some that is older.
 */
class HistoryDelete<T : Comparable<T>>(
    creator: Boolean,
    created: T,
    shared: T,
    private: Boolean,
) {
    /** The time of the oldest entry that goes, itself included. */
    val from: T = if (creator) created else shared

    /** Entries at a time: a creator's delete costs the rules one read, a member's three, of the 20 a batch has. */
    val page: Int = if (creator) CREATOR_PAGE else MEMBER_PAGE

    /** Whether nothing is left once all logs are through, so that the list may go; else the creator does the rest. */
    val whole: Boolean = creator || !private

    /** Whether a page of a log on which [entries] were read is its last one. */
    fun isLast(entries: Int): Boolean = entries < page

    /** Whether the document of a log begun at [since] goes with its last page: not when it is older, or not known. */
    fun takesLog(since: T?): Boolean = since != null && since >= from

    private companion object {
        const val CREATOR_PAGE = 10
        const val MEMBER_PAGE = 5
    }
}
