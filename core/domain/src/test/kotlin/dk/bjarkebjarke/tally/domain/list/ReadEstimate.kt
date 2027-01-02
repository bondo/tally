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

    /** The most items a list holds (PLAN 3.1). */
    const val MAX_ITEMS = 2000

    /** Items per delete batch of the list delete's pass (`ListDeletePass.PAGE`). */
    const val DELETE_PAGE = 5

    /** Log entries per delete batch of the creator's pass (M3.md H15); a member's is [DELETE_PAGE]. */
    const val HISTORY_PAGE = 10

    /** One list of the export: its [items], whether it is shared and whether it is in My order ([hand]). */
    data class ExportList(
        val items: Int,
        val shared: Boolean,
        val hand: Boolean = false,
    )

    /**
     * The two overview queries: the [own] list docs, and the household's, which runs only [inHousehold] and returns the
     * [shared] lists of others and the [ownShared] of my own, billed by both queries (M2-345).
     */
    fun overviewOpen(
        own: Int,
        shared: Int,
        inHousehold: Boolean,
        ownShared: Int = 0,
    ): Int {
        require(ownShared in 0..own) { "only lists of my own are shared by me" }
        require(inHousehold || ownShared == 0) { "a list is shared with a household" }
        return billed(own) + if (inHousehold) billed(shared + ownShared) + SHARED_RULES_READS else 0
    }

    /**
     * The lazy anonymise's counts on one open (M2-25.2), [openList]'s; none by default. [returned] is the nulled items
     * the open list's own listener returns again once their pages are applied, a page's at most.
     */
    data class AnonymiseRun(
        val members: Int = 0,
        val pages: Int = 0,
        val nulled: Int = 0,
        val rereads: Int = 0,
        val returned: Int = 0,
    ) {
        init {
            require(members >= 0 && pages >= 0 && nulled >= 0 && rereads >= 0 && returned >= 0) {
                "counts are never negative"
            }
            require(returned <= pages * FormerMembers.PAGE) { "a page nulls at most a page of items" }
        }
    }

    /**
     * The list doc, its [items], and the rules' reads of the list (plus the household's two when [shared]); with the
     * lazy anonymise of former members, which runs on each open's first state from the server (M2-25.2), [run]'s
     * reads: on a shared list whose items hold a uid that is neither the creator's nor the caller's (a current
     * member's too), its members query, [AnonymiseRun.members] member docs and the household's two rules reads (0 when
     * it makes none); each of its [AnonymiseRun.pages] the rules' get of the list doc and, at most, the household's
     * two; on a shared list [AnonymiseRun.nulled] more, each former uid's `exists()` once per page that nulls it; and
     * each of its [AnonymiseRun.rereads] after a benign page failure, one transaction: the list doc, the failed page's
     * items and, on a shared list, their former uids' member docs (two per item at most), each with at most the rules'
     * read of the list doc and, on a shared list, the household's two; and each of the [AnonymiseRun.returned] items
     * the open list's listener returns again (every other phone with the list open reads them too, on its own bill).
     */
    fun openList(
        items: Int,
        shared: Boolean,
        run: AnonymiseRun = AnonymiseRun(),
    ): Int {
        val read =
            1 + billed(items) + ITEMS_LIST_READ + if (shared) SHARED_RULES_READS + membersQuery(run.members) else 0
        val pages = run.pages * ITEMS_LIST_READ + if (shared) run.pages * SHARED_RULES_READS + run.nulled else 0
        val again = (1 + FormerMembers.PAGE + if (shared) 2 * FormerMembers.PAGE else 0) * rulesPerDoc(shared)
        return read + run.rereads * again + pages + run.returned
    }

    /** At most the rules' read of the list doc and, on a shared list, the household's two, per document read. */
    private fun rulesPerDoc(shared: Boolean): Int = 1 + ITEMS_LIST_READ + if (shared) SHARED_RULES_READS else 0

    /** The order document of a list in My order (M2.md 9.5): the document itself and the rules' reads of the list. */
    fun openOrder(shared: Boolean): Int = rulesPerDoc(shared)

    /** The anonymise's members query of [members] docs, with the household's two rules reads; none when 0. */
    private fun membersQuery(members: Int): Int = if (members > 0) members + SHARED_RULES_READS else 0

    /** A query is billed at least one read, also when it returns nothing. */
    private fun billed(documents: Int): Int = maxOf(1, documents)

    /**
     * One list delete's [passes] (M2-21, PLAN 3.1), each of a list of [items] (at most [MAX_ITEMS]): the list doc
     * (M2-270.7: whether it has an order; when [shared], also the household's two), the items query (billed at least
     * one read, plus the rules' read of the list doc and, when [shared], the household's two), each page batch of
     * [DELETE_PAGE] reading the list doc once (and, shared, the household's two, for a member), and the list delete
     * (shared: the household's two), with the rules' read of the list doc for its order when it is [ordered]. A retry
     * reads the whole pass again, after the re-read of the list from the server (1 doc, plus the household's two when
     * [shared]) that decides it. The re-read that ends the last pass as deleted or failed is left out (R1-05, S1-01,
     * R1-01). With a history, whose [logs] hold that many entries each, also [deleteHistory].
     */
    fun deletePass(
        items: Int,
        shared: Boolean,
        passes: Int = 1,
        ordered: Boolean = false,
        logs: List<Int>? = null,
    ): Int {
        require(items in 0..MAX_ITEMS) { "a list holds 0 to $MAX_ITEMS items" }
        require(passes >= 1) { "a delete makes at least one pass" }
        val household = if (shared) SHARED_RULES_READS else 0
        val query = billed(items) + ITEMS_LIST_READ + household
        val pages = (items + DELETE_PAGE - 1) / DELETE_PAGE * (1 + household)
        val last = household + if (ordered) 1 else 0
        val list = 1 + household
        val history = logs?.let { deleteHistory(it, shared) } ?: 0
        return passes * (list + query + pages + history + last) + (passes - 1) * list
    }

    /**
     * At most, for the history of a deleted list (M3-12.1.3): the query of its logs with the rules' read of the list
     * and, for a [member], the household's two; per log its entries, read a page at a time till a page is not full (an
     * empty one is billed too), each query with the rules' reads of the log and the list, and each batch with one of
     * the list, a member's both with the household's two; and the write that says it is gone, a member's with the two.
     */
    private fun deleteHistory(
        logs: List<Int>,
        member: Boolean,
    ): Int {
        val page = if (member) DELETE_PAGE else HISTORY_PAGE
        val household = if (member) SHARED_RULES_READS else 0
        val perPage = (2 + household) + (1 + household)
        val entries = logs.sumOf { n -> n + (if (n % page == 0) 1 else 0) + (n / page + 1) * perPage }
        return billed(logs.size) + ITEMS_LIST_READ + household + entries + household
    }

    /**
     * To take the user's own id out of a list's history at an account deletion (M3-13, M3.md H9): the query that finds
     * their [logs], however long each is. The rules read nothing for it, nor for the one write that closes each.
     */
    fun closeOwnLogs(logs: Int): Int = billed(logs)

    /**
     * To take [people] who are gone out of an open list's history (M3-13.1, M3.md H9): for each the two queries for an
     * item that names them, and for the write of each of their [logs] the rules' reads, with their member doc if [shared].
     */
    fun closeFormerLogs(
        people: Int,
        logs: Int,
        shared: Boolean,
    ): Int = people * 2 * rulesPerDoc(shared) + logs * (ITEMS_LIST_READ + if (shared) SHARED_RULES_READS + 1 else 0)

    /**
     * What one change of a shared list costs the overview listeners of [phones] phones on the Lists screen, other than
     * the creator's, which reads the list doc once more.
     */
    fun overviewChange(phones: Int): Int = phones * (1 + SHARED_RULES_READS)

    /** The resume at a signed-in start runs the overview's two queries with `deleting == true`, billed alike. */
    fun resumeStart(
        own: Int,
        shared: Int,
        inHousehold: Boolean,
        ownShared: Int = 0,
    ): Int = overviewOpen(own, shared, inHousehold, ownShared)

    /** The export reads each list and its items once (L17), and the order document of one in My order (M2-270.7.1). */
    fun export(lists: List<ExportList>): Int =
        lists.sumOf { openList(it.items, it.shared) + if (it.hand) rulesPerDoc(it.shared) else 0 }

    /** A day of [users] who each open a list of [items] [listOpens] times and the overview of [lists] own lists. */
    fun day(
        users: Int,
        listOpens: Int,
        items: Int,
        overviewOpens: Int,
        lists: Int,
    ): Int = users * (listOpens * openList(items, false) + overviewOpens * overviewOpen(lists, 0, false))
}
