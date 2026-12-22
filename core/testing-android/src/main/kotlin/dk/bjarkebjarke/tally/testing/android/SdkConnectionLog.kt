package dk.bjarkebjarke.tally.testing.android

/** Stub. */
object SdkConnectionLog {
    fun describe(
        mark: String,
        logcat: List<String>,
    ): String = logcat.filter { mark in it }.take(0).joinToString()
}
