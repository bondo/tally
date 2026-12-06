package dk.bjarkebjarke.tally.domain.session

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * #407: [read] through the [connection] the session holds now (the data layer's Firestore instance), which a clear can
 * cut at any time: [SignedOutCleanup] clears as soon as Firebase signs out by itself, also under a read the update gate
 * started, and a read on a terminated instance never answers. Every [checkMs] while [read] runs, this looks whether the
 * session still [holds] the connection; once it does not (the clear has ended), a read without a success is given up
 * and runs once more on the session's new connection. A read on a connection the session still holds is waited for,
 * however slow, and its failure is the answer. The caller's own time limit bounds the whole.
 */
suspend fun <C : Any, T> readAgainIfCut(
    connection: () -> C,
    holds: (C) -> Boolean,
    checkMs: Long,
    read: suspend (C) -> Result<T>,
): Result<T> =
    coroutineScope {
        val first = connection()
        val answer = async { read(first) }
        var done: Result<T>? = null
        while (done == null) {
            done = withTimeoutOrNull(checkMs) { answer.await() }
            if (done?.isSuccess != true && !holds(first)) {
                answer.cancel()
                done = read(connection())
            }
        }
        done
    }
