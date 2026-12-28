package dk.bjarkebjarke.tally.data.list

/**
 * [read] of a source, which keeps what it made of the last one.
 * For an open list's items of a snapshot. Not thread safe.
 */
internal class LastRead<S : Any, R : Any>(
    private val read: (S) -> R,
) {
    private var last: Pair<S, R>? = null

    /** What [read] makes of [source]; of the same object as the last one, what it made then. */
    fun of(source: S): R = last?.takeIf { it.first === source }?.second ?: read(source).also { last = source to it }
}
