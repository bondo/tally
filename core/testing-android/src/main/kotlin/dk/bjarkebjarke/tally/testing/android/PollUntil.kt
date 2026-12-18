package dk.bjarkebjarke.tally.testing.android

/** Test-first stub (#1057): reads once and never waits. */
fun <T> pollUntil(
    timeoutMs: Long,
    clock: PollClock,
    read: () -> T,
    accept: (T) -> Boolean,
): T? = read().takeIf { accept(it) && timeoutMs >= 0 && clock.now() >= 0 }
