package dk.bjarkebjarke.tally.domain.list

import java.math.BigInteger
import java.time.Instant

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
): Map<MoveStep, Drop> {
    val at = shown.indexOf(id)
    return buildMap {
        if (at > 0) {
            put(MoveStep.TOP, Drop.Above(shown.first()))
            put(MoveStep.UP, if (at == 1) Drop.Above(shown.first()) else Drop.Below(shown[at - 2]))
        }
        if (at >= 0 && at < shown.lastIndex) {
            put(MoveStep.DOWN, Drop.Below(shown[at + 1]))
            put(MoveStep.BOTTOM, Drop.Below(shown.last()))
        }
    }
}

/**
 * One move of [item] as it is written: [places] to set, entries [takeOut] to delete (K12), and [before], the moved
 * item's place to put back on Undo; null: it had none of its own ([HandOrder.ownPlace]).
 */
data class HandMove(
    val item: ListItem,
    val places: Map<String, String>,
    val takeOut: Set<String>,
    val before: String?,
) {
    /** What Undo takes back of it: the places it gave to other items stay (K4, K16). */
    val change get() = HistoryChange.Move(before, places[item.id])
}

/** How many entries without an item are left alone before a move takes them out (K12). */
private const val KEPT_ORPHANS = 500

/**
 * An item with the place it is ordered by. [open] is an add the server has not confirmed (K5): it is last, and its
 * place is only good until then. A move gives it a place after the row above ([stepped]).
 */
private data class Row(
    val item: ListItem,
    val place: String,
    val open: Boolean,
)

private val byPlace =
    compareBy<Row> { it.place }.thenBy { it.item.createdAt }.thenBy { it.item.id }

/**
 * The rows a move works with: an unconfirmed add's place is a step after the row above, never made from this phone's
 * guess of the time. The guess only orders the adds among themselves; a move writes these places, and a clock that is
 * ahead must not get into them (K5).
 */
private fun stepped(rows: List<Row>): List<Row> {
    val out = mutableListOf<Row>()
    for (row in rows) {
        val last = out.lastOrNull()?.place
        out += if (row.open) row.copy(place = Places.between(last, null, 1)?.single() ?: checkNotNull(last)) else row
    }
    return out
}

/**
 * A list's My order (M2.md section 9) as `order/hand` holds it: the [start] ids and the [placed] items. An entry that
 * is not a place counts as none. The items given must be all the list's, not the filtered ones; `unconfirmed` holds the
 * ids whose `createdAt` is this phone's guess.
 */
class HandOrder(
    private val start: List<String>,
    private val placed: Map<String, String>,
) {
    // The first of a repeated id wins.
    private val startIndex = start.withIndex().reversed().associate { it.value to it.index }

    /** The place that [id] was given, null for none: the item is then where its start or its time puts it. */
    fun place(id: String): String? = placed[id]?.takeIf(Places::valid)

    /**
     * The place that [id] has without one of its own (K2): from the start, else from its [createdAt], null while that
     * is this phone's guess, which no write may hold (K5): it has none then.
     */
    internal fun ownPlace(
        id: String,
        createdAt: Instant?,
    ): String? = startIndex[id]?.let(Places::ofStart) ?: createdAt?.let(Places::ofCreation)

    /** This order once [move] is written. */
    fun after(move: HandMove) = HandOrder(start, placed - move.takeOut + move.places)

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
                    val stored = place(item.id) ?: startIndex[item.id]?.let(Places::ofStart)
                    Row(item, stored ?: Places.ofCreation(item.createdAt), stored == null && item.id in unconfirmed)
                }.partition { it.open }
        // An unconfirmed add stays after everything, also when this phone's clock is behind.
        return set.sortedWith(byPlace) + open.sortedWith(byPlace)
    }

    /** The write that puts [id] at [drop] among all [items]; null when that changes nothing. */
    fun move(
        items: List<ListItem>,
        id: String,
        drop: Drop,
        unconfirmed: Set<String> = emptySet(),
    ): HandMove? {
        val rows = stepped(rows(items, unconfirmed))
        val from = rows.indexOfFirst { it.item.id == id }
        val others = rows.filter { it.item.id != id }
        val anchor = others.indexOfFirst { it.item.id == drop.anchor }
        val to = anchor + if (drop is Drop.Below) 1 else 0
        if (from < 0 || anchor < 0 || to == from) return null
        val moved = rows[from]
        val places = Placement(others, moved, from, to).places()
        val orphans = placed.keys - items.map { it.id }.toSet()
        return HandMove(
            moved.item,
            places,
            if (orphans.size > KEPT_ORPHANS) orphans else emptySet(),
            // Taking the entry out puts an unconfirmed add back, unless another one now has an entry: only then is this
            // phone's guess stored.
            place(id)
                ?: moved.place.takeIf { moved.open && others.any { row -> row.open && row.item.id in places } },
        )
    }
}

/** Finds the places for [moved], taken from index [from] and put at index [to] of [others]. */
private class Placement(
    private val others: List<Row>,
    private val moved: Row,
    private val from: Int,
    private val to: Int,
) {
    // Parsed once: a full gap tries thousands of windows.
    private val numbers = HashMap<String, BigInteger>()

    /**
     * The moved item's place, with new places for as few neighbours as it takes. When an unconfirmed add ends up above
     * the item, those above it before or after the move are written too: their places would change when the server
     * confirms them (K5).
     */
    fun places(): Map<String, String> {
        val written = if (others.take(to).any { it.open }) maxOf(from, to) else 0
        val kept = others.take(written).filter { it.open }.associate { it.item.id to it.place }
        for (extra in 0..others.size) {
            for (down in 0..extra) {
                val start = to - down
                val end = to + extra - down
                if (start >= 0 && end <= others.size) fit(start, end)?.let { return kept + it }
            }
        }
        // Only places no app writes leave no room on one side of the old place: renumber, so the move still lands. As
        // places of `start`, so that later adds are still last.
        return ids(0, others.size).withIndex().associate { it.value to Places.ofStart(it.index) }
    }

    private fun ids(
        start: Int,
        end: Int,
    ): List<String> = (others.subList(start, to) + moved + others.subList(to, end)).map { it.item.id }

    /**
     * New places for the moved item and `others[start until end]`, or null when they do not fit. What was above the
     * moved item stays below its old place and what was below it stays above, so putting that place back restores the
     * order (K4).
     */
    private fun fit(
        start: Int,
        end: Int,
    ): Map<String, String>? {
        val above = (minOf(end, from) - start).coerceAtLeast(0) + if (to < from) 1 else 0
        val below = end - start + 1 - above
        val previous = others.getOrNull(start - 1)?.place
        // An unconfirmed add bounds the window only when it is written too (above the item).
        val next = others.getOrNull(end)?.takeUnless { it.open && end >= maxOf(from, to) }?.place
        val aboveHigh = listOfNotNull(next, moved.place).min()
        val belowLow = listOfNotNull(previous, moved.place).max()
        if (!fits(previous, aboveHigh, above) || !fits(belowLow, next, below)) return null
        val first = checkNotNull(Places.between(previous, aboveHigh, above))
        val second = checkNotNull(Places.between(belowLow, next, below))
        return ids(start, end).zip(first + second).toMap()
    }

    private fun fits(
        low: String?,
        high: String?,
        count: Int,
    ) = Places.fits(low?.let(::number), high?.let(::number), count)

    private fun number(place: String) = numbers.getOrPut(place) { Places.whole(place) }
}
