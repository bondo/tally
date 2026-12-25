package dk.bjarkebjarke.tally.data.list

import com.google.android.gms.tasks.Task

/** How often a refused change is read back in all, before it is told of as not saved. */
internal const val READ_TRIES = 5

/** The wait before each further read: a client that just lost its connection first has to notice. */
internal const val READ_AGAIN_MS = 1_000L

/**
 * [first], a read-back after a denial, and when it is not [answered] (no connection), the same [read] made again each
 * time the server is [reached], [READ_TRIES] times in all: the first answer, or the last failure. Null, and nothing
 * more read, once [follows] is false, as another user signed in or a sign-out came between, or the server cannot be
 * [reached] any more.
 */
internal suspend fun <T> readAgain(
    first: Task<T>,
    follows: () -> Boolean,
    answered: (Task<T>) -> Boolean,
    reached: suspend () -> Boolean,
    read: () -> Task<T>,
): Task<T>? = first.takeIf { follows() && reached() && !answered(it) } ?: read()
