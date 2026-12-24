package dk.bjarkebjarke.tally.testing.android

/** `failing_tests.py` cuts a message line at 300 characters. */
private const val LINE_CHARS = 280

/** The most of the whole log that goes below the two short lines, into the HTML report. */
private const val LOG_CHARS = 4_000

/** The command that reads the app's Firestore warnings from [millis] (the device's clock) on. */
fun firestoreLogSince(millis: Long): String = logcatFrom(millis, "Firestore:W")

/**
 * What a timed-out Create household says before the screen (M2-228, #1453): the [log]'s lines, the create's own first
 * so that the cut keeps them, and the [server]'s state, a line each. When the cut dropped something, the whole log
 * follows, its newest kept: the CI summary ends before it, the HTML report holds it.
 */
fun createFacts(
    log: String,
    server: String,
): String {
    val warnings = log.lines().filter { it.isNotBlank() && !it.startsWith("---------") }
    val (own, others) = warnings.partition { "create household" in it }
    val lines = (own + others).joinToString(" | ").ifEmpty { "no Firestore warning" }
    val summary = "create log: ${lines.take(LINE_CHARS)}\nserver: ${server.lines().joinToString(" ").take(LINE_CHARS)}"
    if (lines.length <= LINE_CHARS) return summary
    return "$summary\nfirestore log:\n${warnings.joinToString("\n").takeLast(LOG_CHARS)}"
}

/** Which outcome of a create the household screen says it shows. */
fun createMessageFact(
    createFailed: Boolean,
    needsConnection: Boolean,
    alreadyInHousehold: Boolean,
): String =
    when {
        createFailed -> "screen says create failed"
        needsConnection -> "screen says needs connection"
        alreadyInHousehold -> "screen says already in a household"
        else -> "screen shows no create message"
    }
