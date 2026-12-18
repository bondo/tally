package dk.bjarkebjarke.tally.testing.android

/** Test-first stub (#1052): acts once and gives up on a stale object, as the flaky code did. */
fun <T : Any, R> actOnFresh(
    find: () -> T?,
    act: (T) -> R,
    isStale: (Throwable) -> Boolean,
): R? = find()?.let { node -> runCatching { act(node) }.getOrElse { if (isStale(it)) null else throw it } }
