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

/** A list's My order (M2.md section 9) as `order/hand` holds it: the [start] ids and the [placed] items. */
class HandOrder(
    private val start: List<String>,
    private val placed: Map<String, String>,
) {
    fun sort(
        items: List<ListItem>,
        unconfirmed: Set<String> = emptySet(),
    ): List<ListItem> = TODO("$start $placed $items $unconfirmed")

    fun move(
        items: List<ListItem>,
        id: String,
        drop: Drop,
        unconfirmed: Set<String> = emptySet(),
    ): HandMove? = TODO("$items $id $drop $unconfirmed")
}
