package dk.bjarkebjarke.tally.testing.android

import android.util.Log

/**
 * M2-158 (#1279): the Firestore SDK's own lines about its connection, for a failure message. It gives up on a channel
 * still connecting after 15 s and opens a new one, and logs that only with debug logging on
 * (`FirebaseFirestore.setLoggingEnabled(true)`). [mark] writes a line to logcat; [since] reports what came after it.
 */
object SdkConnectionLog {
    private const val TAG = "TallySteps"
    private const val SDK_PART = "[GrpcCallProvider]"
    private const val RESET = "connectivityAttemptTimer elapsed"
    private const val MAX_LINES = 30

    internal val COMMAND = listOf("logcat", "-d", "-v", "time", "-s", "Firestore:D", "$TAG:I")

    fun mark(mark: String) {
        Log.i(TAG, mark)
    }

    /** [describe] of [read], by default this process's logcat (an app may read its own). Never throws. */
    fun since(
        mark: String,
        read: () -> List<String> = ::logcat,
    ): String = runCatching { describe(mark, read()) }.getOrElse { "SDK connection: logcat not read (${it.message})" }

    private fun logcat(): List<String> =
        Runtime
            .getRuntime()
            .exec(COMMAND.toTypedArray())
            .inputStream
            .bufferedReader()
            .use { it.readLines() }

    /** A summary line, then the SDK's connection lines after the last [mark] line of [logcat], the newest kept. */
    fun describe(
        mark: String,
        logcat: List<String>,
    ): String {
        val at = logcat.indexOfLast { it.endsWith(mark) }
        val lines = logcat.drop(at + 1).filter { SDK_PART in it }
        val summary =
            when {
                lines.isEmpty() -> "no connection line in logcat, which shows nothing either way"
                lines.any { RESET in it } -> "it gave up on a connect and reset its channel"
                else -> "no channel reset logged"
            }
        val older = if (at < 0 && lines.isNotEmpty()) " (mark not found: the lines may be older)" else ""
        return (listOf("SDK connection: $summary$older") + lines.takeLast(MAX_LINES)).joinToString("\n")
    }
}
