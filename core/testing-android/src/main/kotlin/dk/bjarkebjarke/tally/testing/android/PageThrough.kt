package dk.bjarkebjarke.tally.testing.android

/**
 * M2-260.1.1: brings every row of a long list on screen, a screenful per jump instead of an animated scroll: [scrollTo]
 * puts the row of an index on screen, [shown] reads the rows there. Each screen must be a run of [rows], and the next
 * jump starts on its last row; anything else fails, so no row is passed by and none is out of order.
 */
fun <T> pageThrough(
    rows: List<T>,
    scrollTo: (Int) -> Unit,
    shown: () -> List<T>,
) {
    // Not built yet: the first screen only.
    scrollTo(0)
    check(shown().size <= rows.size)
}
