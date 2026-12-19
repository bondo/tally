package dk.bjarkebjarke.tally.testing.android

/**
 * #1057: reads until [accept] takes the value, for at most [timeoutMs] on [clock]; null when it never does. The
 * wait is on the state wanted (a field showing what was typed), not a fixed sleep.
 */
fun <T> pollUntil(
    timeoutMs: Long,
    clock: PollClock,
    read: () -> T,
    accept: (T) -> Boolean,
): T? {
    val deadline = clock.now() + timeoutMs
    while (true) {
        val value = read()
        if (accept(value)) return value
        if (clock.now() >= deadline) return null
        clock.pause()
    }
}
