package dk.bjarkebjarke.tally.testing.android

private const val MAX_READS = 3

/**
 * M2-102.1 (CI fix on #1153): reads the screen; when the read fails because an object went stale (the launcher
 * redraws while Recents opens, so a node found a moment ago can be gone when its label is read), reads it all again,
 * up to [MAX_READS] reads in all. Other errors, and the stale error of the last read, are rethrown.
 */
fun <R> readFresh(
    isStale: (Throwable) -> Boolean,
    read: () -> R,
): R {
    var reads = 0
    while (true) {
        reads++
        val outcome = runCatching(read)
        val error = outcome.exceptionOrNull() ?: return outcome.getOrThrow()
        if (!isStale(error) || reads >= MAX_READS) throw error
    }
}
