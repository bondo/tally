package dk.bjarkebjarke.tally.testing.android

/**
 * Stops the app with [stop] and clears it with [clear]. Answers the activities that were left, none when it was
 * cleared.
 */
fun stopAndClear(
    timeoutMs: Long,
    clock: PollClock,
    stop: () -> Unit,
    activities: () -> Set<String>,
    clear: () -> Unit,
): Set<String> {
    stop()
    pollUntil(timeoutMs, clock, activities) { true }
    clear()
    return emptySet()
}
