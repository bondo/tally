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

    /** The list doc, its [items], and the rules' reads of the list (plus the household's two when [shared]). */
    fun openList(
        items: Int,
        shared: Boolean,
    ): Int = 1 + billed(items) + ITEMS_LIST_READ + if (shared) SHARED_RULES_READS else 0

    /** A list delete's pass (M2-21.1); not counted yet. */
    fun deletePass(
        items: Int,
        shared: Boolean,
    ): Int = items + if (shared) 1 else 0

    /** The resume's two start queries (M2-21.1); not counted yet. */
    fun finishDeletes(
        own: Int,
        shared: Int,
        inHousehold: Boolean,
    ): Int = own + shared + if (inHousehold) 1 else 0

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
