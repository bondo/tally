package dk.bjarkebjarke.tally.testing.android

/**
 * Ends the process [before] with [kill] and answers whether it is gone ([pid] is then null or another id) within
 * [timeoutMs].
 * #1906: `am kill` leaves alone, without a word, a process the system does not yet hold safe to kill, such as one whose
 * activity has not stopped after Home. So the kill is sent again at every poll while the old process lives.
 */
fun killUntilDead(
    timeoutMs: Long,
    clock: PollClock,
    before: String,
    pid: () -> String?,
    kill: () -> Unit,
): Boolean {
    fun dead() = pid() != before
    val sent = pollUntil(timeoutMs, clock, read = { dead().also { if (!it) kill() } }, accept = { it })
    if (sent != null) return true
    // The last kill was sent after the last read, and a process takes a moment to go.
    clock.pause()
    return dead()
}
