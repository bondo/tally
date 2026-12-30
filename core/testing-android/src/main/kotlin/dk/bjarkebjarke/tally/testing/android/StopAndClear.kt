package dk.bjarkebjarke.tally.testing.android

/**
 * Stops the app with [stop], waits until [activities] answers none of it, and then clears its data with [clear].
 * Answers the activities still there after [timeoutMs]; the data is cleared only when the answer is empty.
 * #1567: the system removes a stopped app's task when its data is cleared. While it still holds an activity of that
 * task (one stopped in front stays until its close animation ends), it waits one second for the activity to report
 * that it was destroyed, which a dead process never does, and then kills every process of the package: the next
 * launch's too.
 */
fun stopAndClear(
    timeoutMs: Long,
    clock: PollClock,
    stop: () -> Unit,
    activities: () -> Set<String>,
    clear: () -> Unit,
): Set<String> {
    stop()
    var left = emptySet<String>()
    val gone = pollUntil(timeoutMs, clock, { activities().also { left = it } }) { it.isEmpty() }
    if (gone != null) clear()
    return left
}
