package dk.bjarkebjarke.tally.testing.android

/**
 * M2-139 (#1209): once in the `ui` job an Auth request ended with "unexpected end of stream", thrown inside the
 * Firebase Auth SDK, where [ConnectRetry] does not reach. The cause is not shown. One candidate: the Auth emulator
 * closes an idle connection (it announces 5 s; Node may take about a second more), while the phone keeps it for reuse.
 * So this adds to such a failure how long ago Auth last answered and whether a new connection opens. A short time makes
 * the candidate unlikely, unless an older pooled connection was reused. The failed request is not sent again.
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

    /**
     * What an ID token listener calls, saying whether a user is signed in. Its first call comes from being added, with
     * no request to Auth (a user may be kept from an earlier run), so it is no answer; a sign-out is none either.
     */
    fun tokenListener(): (signedIn: Boolean) -> Unit {
        var added = false
        return { signedIn ->
            if (added && signedIn) answered()
            added = true
        }
    }

    /** [failure] itself, unless it or a cause of it is a dropped request: then one that says more, with it as cause. */
    fun explain(failure: Throwable): Throwable {
        if (generateSequence(failure) { it.cause }.none(::isAuthDrop)) return failure
        val idle = answeredAt?.let { "${nowMs() - it} ms ago" } ?: "none seen"
        val opens = runCatching(connect).fold({ "opens" }, { "does not open (${it.message})" })
        return AssertionError(
            "${failure.message}\nlast Auth token change: $idle (the emulator announces that it closes a " +
                "connection idle for 5 s); a new connection to the Auth emulator: $opens",
            failure,
        )
    }

    /** The Auth SDK's wrapping of a dropped request; the REST helper's own drops carry no such first sentence. */
    private fun isAuthDrop(failure: Throwable): Boolean {
        val message = failure.message.orEmpty()
        return SDK_ERROR in message && DROPPED in message
    }

    /** [block]'s value; its failure as [explain] words it. */
    fun <T> around(block: () -> T): T = runCatching(block).getOrElse { throw explain(it) }

    companion object {
        private const val SDK_ERROR = "An internal error has occurred"
        private const val DROPPED = "unexpected end of stream"

        /** The test process's one report: Auth's answers outlast a test, as its kept connections do. */
        val SHARED =
            AuthDropReport({ System.nanoTime() / 1_000_000 }) {
                EmulatorRest.requireReachable(EmulatorRest.HOST, EmulatorRest.AUTH_PORT, "Auth")
            }
    }
}
