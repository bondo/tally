package dk.bjarkebjarke.tally.testing.android

private const val MAX_FINDS = 3

/**
 * #1052: finds an object and acts on it; when the act fails because the object went stale (a UiObject2 held across a
 * window change, such as the app switch through Recents), finds it again and acts on the new one, up to [MAX_FINDS]
 * finds in all. Returns null when nothing is found. Other errors, and the stale error of the last find, are rethrown.
 */
fun <T : Any, R> actOnFresh(
    find: () -> T?,
    act: (T) -> R,
    isStale: (Throwable) -> Boolean,
): R? {
    var finds = 0
    while (true) {
        val node = find() ?: return null
        finds++
        val outcome = runCatching { act(node) }
        val error = outcome.exceptionOrNull() ?: return outcome.getOrThrow()
        if (!isStale(error) || finds >= MAX_FINDS) throw error
    }
}
