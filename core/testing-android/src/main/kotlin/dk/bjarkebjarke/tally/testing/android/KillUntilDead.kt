package dk.bjarkebjarke.tally.testing.android

/**
 * Ends the process [before] with [kill] and answers whether it is gone ([pid] is then null or another id) within
 * [timeoutMs].
 */
fun killUntilDead(
    timeoutMs: Long,
    clock: PollClock,
    before: String,
    pid: () -> String?,
    kill: () -> Unit,
): Boolean {
    kill()
    return pollUntil(timeoutMs, clock, read = { pid() != before }, accept = { it }) != null
}
