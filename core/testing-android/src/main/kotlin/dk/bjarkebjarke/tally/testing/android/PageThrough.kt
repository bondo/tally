package dk.bjarkebjarke.tally.testing.android

/**
 * M2-260.1.1: brings every row of a long list on screen, a screenful per jump instead of an animated scroll: [scrollTo]
 * puts the row of an index on screen, [shown] reads the rows there. Each screen must be a run of [rows], and the next
 * jump starts on its last row; anything else fails, so no row is passed by and none is out of order. The [rows] must
 * all differ, as a screen is found in them by its first row.
 */
fun <T> pageThrough(
    rows: List<T>,
    scrollTo: (Int) -> Unit,
    shown: () -> List<T>,
) {
    var next = 0
    while (true) {
        scrollTo(next)
        val screen = shown()
        // At the end of the list the screen starts before the row asked for.
        val first = screen.firstOrNull()?.let(rows::indexOf) ?: -1
        check(first in 0..next && rows.drop(first).take(screen.size) == screen) {
            "asked for row $next of ${rows.size}, the screen holds $screen"
        }
        val last = first + screen.lastIndex
        if (last >= rows.lastIndex) return
        check(last > next) { "the screen at row $next does not reach past it: $screen" }
        next = last
    }
}
