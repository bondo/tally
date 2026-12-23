package dk.bjarkebjarke.tally.domain.list

/**
 * Which lists the Lists screen shows (LIST-07): every type or one [kind]. The choice is kept on the device only, under
 * [stored].
 */
enum class ListTypeFilter(
    val stored: String,
    val kind: ListKind?,
) {
    ALL("all", null),
    PLAIN("plain", ListKind.PLAIN),
    COLLECTION("collection", ListKind.COLLECTION),
    ;

    fun shows(kind: ListKind): Boolean = this.kind == null || this.kind == kind

    companion object {
        /** The choice stored as [value]; All for nothing stored or a name this version does not know. */
        fun fromStored(value: String?): ListTypeFilter = entries.firstOrNull { it.stored == value } ?: ALL
    }
}

/** There are lists to show and [filter] lets none of them through; a list being deleted counts as gone. */
fun hidesEveryList(
    lists: List<TallyList>,
    filter: ListTypeFilter,
): Boolean {
    val visible = lists.filter { !it.deleting }
    return visible.isNotEmpty() && visible.none { filter.shows(it.kind) }
}

/** The lists of the types [filter] shows, in the order given: the order is applied to these (LIST-07). */
fun List<TallyList>.shownBy(filter: ListTypeFilter): List<TallyList> = filter { filter.shows(it.kind) }
