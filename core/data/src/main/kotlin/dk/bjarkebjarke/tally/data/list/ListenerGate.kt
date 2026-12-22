package dk.bjarkebjarke.tally.data.list

/** One listener's open or closed. */
internal class ListenerGate {
    fun report(block: () -> Unit) = block()

    fun close(teardown: () -> Unit) = teardown()
}
