package dk.bjarkebjarke.tally.testing.android

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/** Whether an emulator listens (#1165). The connect is a seam for the tests: the test JVM blocks every socket. */
internal object Reachability {
    const val ATTEMPTS = 3

    fun require(
        host: String,
        port: Int,
        service: String,
        connect: (String, Int) -> Unit = ::connectOnce,
        log: (String) -> Unit = ConnectRetry.LOG,
    ) {
        try {
            connectWithRetry(host, port, connect)
        } catch (e: IOException) {
            log("$service: ${e.message}")
            throw AssertionError(
                "The $service emulator is not reachable at $host:$port. Run the tests in `firebase emulators:exec`.",
                e,
            )
        }
    }

    /** A timed-out connect is tried again (an emulator under load, #1165); a refused one fails at once. */
    private fun connectWithRetry(
        host: String,
        port: Int,
        connect: (String, Int) -> Unit,
    ) {
        var attempt = 1
        while (true) {
            try {
                return connect(host, port)
            } catch (e: SocketTimeoutException) {
                if (attempt >= ATTEMPTS) throw e
                attempt++
            }
        }
    }

    private fun connectOnce(
        host: String,
        port: Int,
    ) = Socket().use { it.connect(InetSocketAddress(host, port), EmulatorRest.CONNECT_TIMEOUT_MS) }
}
