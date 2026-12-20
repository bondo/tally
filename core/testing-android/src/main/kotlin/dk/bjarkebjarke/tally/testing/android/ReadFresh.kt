package dk.bjarkebjarke.tally.testing.android

/** M2-102.1: stub. */
fun <R> readFresh(
    isStale: (Throwable) -> Boolean,
    read: () -> R,
): R = runCatching(read).getOrElse { if (isStale(it)) throw it else throw it }
