package dk.bjarkebjarke.tally.domain.list

/** The overview's lists from its two queries (M2.md L19, PLAN 3.1 LIST-01). */
object ListOverview {
    /**
     * The `createdBy == uid` lists [own] and the `sharedWith == householdId` lists [shared] as one: own first, then the
     * shared ones not already there (a list I created and shared is in both), each in the order given, and no list
     * being deleted (L4). Sorting is the screen's (L12).
     */
    fun visible(
        own: List<TallyList>,
        shared: List<TallyList>,
    ): List<TallyList> = (own + shared).distinctBy { it.id }.filterNot { it.deleting }
}
