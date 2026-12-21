package dk.bjarkebjarke.tally.testing.android

import java.net.SocketTimeoutException

/** M2-120: the one retry of the emulator calls. A stub until its tests fail: it opens once and never tries again. */
internal object ConnectRetry {
    const val ATTEMPTS = 3

    val LOG: (String) -> Unit = { println("EmulatorRetry: $it") }

    fun <T> open(
        target: String,
        log: (String) -> Unit = LOG,
        connect: () -> T,
    ): T =
        try {
            connect()
        } catch (e: SocketTimeoutException) {
            log("$target: ${e.message}")
            throw e
        }
}
