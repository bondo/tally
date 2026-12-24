package dk.bjarkebjarke.tally.testing.android

/** `failing_tests.py` cuts a message line at 300 characters. */
private const val LINE_CHARS = 280

/** The command that reads the app's Firestore warnings from [millis] (the device's clock) on. */
fun firestoreLogSince(millis: Long): String = logcatFrom(millis, "Firestore:W")

/**
 * What a timed-out Create household says before the screen (M2-228, #1453): the [log]'s lines, the create's own first
 * so that the cut keeps them, and the [server]'s state, a line each.
 */
fun createFacts(
    log: String,
    server: String,
): String {
    val (own, others) =
        log
            .lines()
            .filter { it.isNotBlank() && !it.startsWith("---------") }
            .partition { "create household" in it }
    val lines = (own + others).joinToString(" | ").ifEmpty { "no Firestore warning" }
    return "create log: ${lines.take(LINE_CHARS)}\nserver: ${server.lines().joinToString(" ").take(LINE_CHARS)}"
}

/** Which outcome of a create the household screen says it shows. */
fun createMessageFact(
    createFailed: Boolean,
    needsConnection: Boolean,
    alreadyInHousehold: Boolean,
): String = "$createFailed $needsConnection $alreadyInHousehold"
