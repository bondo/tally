package dk.bjarkebjarke.tally.testing.android

/**
 * M2-139 (#1209): once in the `ui` job an Auth request ended with "unexpected end of stream", thrown inside the
 * Firebase Auth SDK, where [ConnectRetry] does not reach. The cause is not shown. The Auth emulator closes a connection
 * idle for [IDLE_CLOSE_MS] ms, while the phone keeps it for reuse, so this adds to such a failure how long ago Auth
 * last answered (the connection was idle at most that long) and whether a new connection opens. It changes the text
 * only.
 */
class AuthDropReport(
    private val nowMs: () -> Long,
    private val connect: () -> Unit,
) {
    @Volatile
    private var answeredAt: Long? = null

    /** Auth has just answered: call it on each token change. Requests that change no token are not seen. */
    fun answered() {
        answeredAt = nowMs()
    }

    /** [failure] itself, unless it or a cause of it is a dropped request: then one that says more, with it as cause. */
    fun explain(failure: Throwable): Throwable {
        if (generateSequence(failure) { it.cause }.none { DROPPED in it.message.orEmpty() }) return failure
        val idle = answeredAt?.let { "${nowMs() - it} ms ago" } ?: "none seen"
        val opens = runCatching(connect).fold({ "opens" }, { "does not open (${it.message})" })
        return AssertionError(
            "${failure.message}\nlast Auth token change: $idle (the emulator closes a connection idle for " +
                "$IDLE_CLOSE_MS ms); a new connection to the Auth emulator: $opens",
            failure,
        )
    }

    /** [block]'s value; its failure as [explain] words it. */
    fun <T> around(block: () -> T): T = runCatching(block).getOrElse { throw explain(it) }

    companion object {
        /** Node's default `keepAliveTimeout`, which the Auth emulator answers with (`Keep-Alive: timeout=5`). */
        private const val IDLE_CLOSE_MS = 5_000
        private const val DROPPED = "unexpected end of stream"

        /** The test process's one report: Auth's answers outlast a test, as its kept connections do. */
        val SHARED =
            AuthDropReport({ System.nanoTime() / 1_000_000 }) {
                EmulatorRest.requireReachable(EmulatorRest.HOST, EmulatorRest.AUTH_PORT, "Auth")
            }
    }
}
