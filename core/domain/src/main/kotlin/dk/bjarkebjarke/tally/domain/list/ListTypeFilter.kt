package dk.bjarkebjarke.tally.domain.list

/** Which lists the Lists screen shows (LIST-07). Not built yet. */
enum class ListTypeFilter(
    val stored: String,
    val kind: ListKind?,
) {
    ALL("all", null),
    PLAIN("plain", ListKind.PLAIN),
    COLLECTION("collection", ListKind.COLLECTION),
    ;

    fun shows(kind: ListKind): Boolean = this.kind == kind

    companion object {
        fun fromStored(value: String?): ListTypeFilter = entries.firstOrNull { it.stored == value } ?: COLLECTION
    }
}

fun hidesEveryList(
    lists: List<TallyList>,
    filter: ListTypeFilter,
): Boolean = lists.none { filter.shows(it.kind) }

fun List<TallyList>.shownBy(filter: ListTypeFilter): List<TallyList> =
    take(
        if (filter ==
            ListTypeFilter.ALL
        ) {
            0
        } else {
            size
        },
    )
