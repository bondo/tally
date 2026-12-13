package dk.bjarkebjarke.tally.domain.list

/**
 * The per-screen Firestore read estimate of PLAN 3.3 (M2.md L20), in whole numbers. Billed: every document a query or
 * listener returns (at least one read per query, also an empty one), and every document a rule reads with `get()` or
 * `exists()`. A query is billed again as a new one after its listener was detached for more than 30 minutes, so each
 * "open" here is one such open. Rules reads, per query: a list of one's own (`createdBy == uid`) none; a shared list
 * the membership doc and the household doc ([SHARED_RULES_READS]); an item query also reads the list doc
 * ([ITEMS_LIST_READ]).
 */
object ReadEstimate {
    /** `exists(member)` and `get(household)` of a list shared with a household (PLAN 3.1). */
    const val SHARED_RULES_READS = 2

    /** An items query's rules read the list doc. */
    const val ITEMS_LIST_READ = 1

    /** One list of the export: its [items] and whether it is shared. */
    data class ExportList(
        val items: Int,
        val shared: Boolean,
    )

    /** The two overview queries: [own] and [shared] list docs returned; the shared query runs only [inHousehold]. */
    fun overviewOpen(
        own: Int,
        shared: Int,
        inHousehold: Boolean,
    ): Int = billed(own) + if (inHousehold) billed(shared) + SHARED_RULES_READS else 0

    /** The lazy anonymise's counts on one open (M2-25.1), [openList]'s; none by default. */
    data class AnonymiseRun(
        val members: Int = 0,
        val pages: Int = 0,
        val nulled: Int = 0,
        val rereads: Int = 0,
    ) {
        init {
            require(members >= 0 && pages >= 0 && nulled >= 0 && rereads >= 0) { "counts are never negative" }
        }
    }

    /**
     * The list doc, its [items], and the rules' reads of the list (plus the household's two when [shared]); with the
     * lazy anonymise of former members, which runs on an open whose items hold a former member's uid (M2-25.1): on a
     * shared list its members query, [members] member docs and the household's two rules reads (0 when it makes none:
     * every uid is the creator's or the caller's); each of its [pages] the rules' get of the list doc and, at most, the
     * household's two; and on a shared list each of the [nulled] uids one more, its `exists()` of the member doc.
     */
    fun openList(
        items: Int,
        shared: Boolean,
        run: AnonymiseRun = AnonymiseRun(),
    ): Int {
        val (members, pages, nulled) = run
        return 1 + billed(items) + ITEMS_LIST_READ + pages * ITEMS_LIST_READ +
            if (shared) SHARED_RULES_READS + membersQuery(members) + pages * SHARED_RULES_READS + nulled else 0
    }

    /** The anonymise's members query of [members] docs, with the household's two rules reads; none when 0. */
    private fun membersQuery(members: Int): Int = if (members > 0) members + SHARED_RULES_READS else 0

    /** A query is billed at least one read, also when it returns nothing. */
    private fun billed(documents: Int): Int = maxOf(1, documents)

    /** The export reads each list and its items once (L17). */
    fun export(lists: List<ExportList>): Int = lists.sumOf { openList(it.items, it.shared) }

    /** A day of [users] who each open a list of [items] [listOpens] times and the overview of [lists] own lists. */
    fun day(
        users: Int,
        listOpens: Int,
        items: Int,
        overviewOpens: Int,
        lists: Int,
    ): Int = users * (listOpens * openList(items, false) + overviewOpens * overviewOpen(lists, 0, false))
}
