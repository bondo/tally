package dk.bjarkebjarke.tally.domain.list

/**
 * An item with the place it is ordered by. [open] is an add the server has not confirmed (K5): it is last, and its
 * place is only good until then.
 */
private data class Row(
    val item: ListItem,
    val place: String,
    val open: Boolean,
)

private val byPlace =
    compareBy<Row> { it.place }.thenBy { it.item.createdAt }.thenBy { it.item.id }

/**
 * A list's My order (M2.md section 9) as `order/hand` holds it: the [start] ids and the [placed] items. An entry that
 * is not a place counts as none. The items given must be all the list's, not the filtered ones; `unconfirmed` holds the
 * ids whose `createdAt` is this phone's guess.
 */
class HandOrder(
    start: List<String>,
    private val placed: Map<String, String>,
) {
    // The first of a repeated id wins.
    private val startIndex = start.withIndex().reversed().associate { it.value to it.index }

    fun sort(
        items: List<ListItem>,
        unconfirmed: Set<String> = emptySet(),
    ): List<ListItem> = rows(items, unconfirmed).map { it.item }

    private fun rows(
        items: List<ListItem>,
        unconfirmed: Set<String>,
    ): List<Row> {
        val (open, set) =
            items
                .map { item ->
                    val stored = placed[item.id]?.takeIf(Places::valid) ?: startIndex[item.id]?.let(Places::ofStart)
                    Row(item, stored ?: Places.ofCreation(item.createdAt), stored == null && item.id in unconfirmed)
                }.partition { it.open }
        val rows = set.sortedWith(byPlace).toMutableList()
        // An unconfirmed add stays after everything, also when this phone's clock is behind.
        for (row in open.sortedWith(byPlace)) {
            val last = rows.lastOrNull()?.place
            rows +=
                if (last == null ||
                    row.place > last
                ) {
                    row
                } else {
                    row.copy(place = Places.between(last, null, 1)?.single() ?: last)
                }
        }
        return rows
    }
}
