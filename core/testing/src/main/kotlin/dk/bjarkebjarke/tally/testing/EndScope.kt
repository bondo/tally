package dk.bjarkebjarke.tally.testing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job

/**
 * M2-242 (#1466): cancels this scope and suspends until all its work has finished, also work that goes on after the
 * cancel (a clear is NonCancellable). Nothing of the scope runs after this returns.
 */
suspend fun CoroutineScope.endAndAwait() = coroutineContext.job.cancelAndJoin()
