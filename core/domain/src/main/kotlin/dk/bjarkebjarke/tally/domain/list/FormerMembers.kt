package dk.bjarkebjarke.tally.domain.list

/**
 * One item's update in the lazy anonymise (M2.md L6, Q1 A; PLAN 3.1 Items): it sets [createdBy] and/or [updatedBy] to
 * null when true, and names no other key, so `updatedAt` and have stay and an edit made meanwhile is never undone.
 */
data class Anonymise(
    val itemId: String,
    val createdBy: Boolean,
    val updatedBy: Boolean,
)

/**
 * The lazy anonymise of former members (M2-25; the rule is M2-13's): the reader of an open list nulls each item uid
 * that is neither the list's creator's nor in the current set, which the caller builds from what it read from the
 * server. On a list that is read-only for this version it nulls none ([TallyList.editable], LIST-01.8, M2-377).
 */
object FormerMembers {
    /** Items per batch: the rules make one `M()` call per nulled uid, two per item at most (PLAN M2 batch sizes). */
    const val PAGE = 3

    /** Whether [uid] is set, not [list]'s creator's and not in [current]. */
    fun isFormer(
        uid: String?,
        list: TallyList,
        current: Set<String>,
    ): Boolean = uid != null && uid != list.createdBy && uid !in current

    /**
     * Whether the household's members can change the pages of [items] or which of [writers] are [gone] for [caller]:
     * [list] is editable and shared, and a uid of either is neither its creator's nor the caller's. When not, the
     * caller alone stands for every member set, and the members are not read (PLAN 3.3).
     */
    fun needsMembers(
        list: TallyList,
        caller: String,
        items: List<ListItem>,
        writers: Set<String?> = emptySet(),
    ): Boolean {
        val uids = items.flatMap { listOf(it.createdBy, it.updatedBy) } + writers
        return list.editable && list.sharedWith != null && uids.any { isFormer(it, list, setOf(caller)) }
    }

    /**
     * Those of [writers], who have logs in [list]'s history (null: a closed one), whose logs are to be closed (M3.md
     * H9): the former ones, so never the creator; nobody when [list] is not editable.
     */
    fun gone(
        list: TallyList,
        current: Set<String>,
        writers: Set<String?>,
    ): Set<String?> = writers.filter { list.editable && isFormer(it, list, current) }.toSet()

    /**
     * The updates that null every former uid of [items], in their order, in pages of [PAGE]; none when [list] is not
     * editable.
     */
    fun pages(
        list: TallyList,
        current: Set<String>,
        items: List<ListItem>,
    ): List<List<Anonymise>> =
        items
            .takeIf { list.editable }
            .orEmpty()
            .mapNotNull { item ->
                val createdBy = isFormer(item.createdBy, list, current)
                val updatedBy = isFormer(item.updatedBy, list, current)
                Anonymise(item.id, createdBy, updatedBy).takeIf { createdBy || updatedBy }
            }.chunked(PAGE)
}
