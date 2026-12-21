package dk.bjarkebjarke.tally.testing.android

import java.net.SocketTimeoutException

/**
 * M2-120 (#1207 T-03): the one retry of the emulator calls. Now and then the phone emulator cannot open a connection to
 * the host for some seconds. Only that step is tried again: [open] wraps the connect and nothing else, so nothing was
 * sent. A refused connection (nothing listens) and anything after the connection opened are not retried. Every retry is
 * logged, so that a run which passed only on a retry says so in the test's log.
 */
internal object ConnectRetry {
    const val ATTEMPTS = 3

    /**
     * On the phone this is logcat, which Gradle keeps per test under `build/outputs/androidTest-results`. The `ui` job
     * uploads only the HTML report, so CI does not show the retries of a run yet (M2-120.2).
     */
    val LOG: (String) -> Unit = { println("EmulatorRetry: $it") }

    fun <T> open(
        target: String,
        log: (String) -> Unit = LOG,
        connect: () -> T,
    ): T {
        var attempt = 1
        while (true) {
            try {
                return connect()
            } catch (e: SocketTimeoutException) {
                if (attempt >= ATTEMPTS) throw e
                attempt++
                log("$target: the connection did not open (${e.message}), trying again: $attempt of $ATTEMPTS")
            }
        }
    }
}
