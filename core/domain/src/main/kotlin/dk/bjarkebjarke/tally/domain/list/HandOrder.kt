package dk.bjarkebjarke.tally.domain.list

/** Where a moved item goes: directly above or directly below the row of [anchor]. */
sealed interface Drop {
    val anchor: String

    data class Above(
        override val anchor: String,
    ) : Drop

    data class Below(
        override val anchor: String,
    ) : Drop
}

/** The moves of the handle's menu (ITEM-08.5). */
enum class MoveStep { TOP, UP, DOWN, BOTTOM }

/** The moves offered for [id] among the [shown] rows, each with where it drops the item (M2.md K6). */
fun menuMoves(
    shown: List<String>,
    id: String,
): Map<MoveStep, Drop> = TODO("$shown $id")

/**
 * One move as it is written: [places] to set, entries [takeOut] to delete (K12), and [before], the moved item's place
 * to put back on Undo; null takes its entry out.
 */
data class HandMove(
    val places: Map<String, String>,
    val takeOut: Set<String>,
    val before: String?,
)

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

    fun move(
        items: List<ListItem>,
        id: String,
        drop: Drop,
        unconfirmed: Set<String> = emptySet(),
    ): HandMove? = TODO("$items $id $drop $unconfirmed")
}
