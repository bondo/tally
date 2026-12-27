package dk.bjarkebjarke.tally.data.list

/** [read] of a source, which keeps what it made of the last one: an open list's items of a snapshot. */
internal class LastRead<S : Any, R : Any>(
    private val read: (S) -> R,
) {
    fun of(source: S): R = read(source)
}
