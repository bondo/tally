package dk.bjarkebjarke.tally.data.list

/**
 * Whether one listener may still report. Its teardown can run off the thread its callbacks run on (M2-129, the open
 * list's flow is collected off the main thread), so a callback already under way must neither run beside the close nor
 * report after it: the report would have no listener left to take it back.
 */
internal class ListenerGate {
    private var closed = false

    @Synchronized
    fun report(block: () -> Unit) {
        if (!closed) block()
    }

    @Synchronized
    fun close(teardown: () -> Unit) {
        closed = true
        teardown()
    }
}
