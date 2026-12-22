package dk.bjarkebjarke.tally.testing.android

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Whether an emulator listens (#1165): a timed-out connect is tried again ([ConnectRetry]), a refused one fails at
 * once. The connect is a seam for the tests: the test JVM blocks every socket.
 */
internal object Reachability {
    fun require(
        host: String,
        port: Int,
        service: String,
        connect: (String, Int) -> Unit = ::connectOnce,
        log: (String) -> Unit = ConnectRetry.LOG,
    ) {
        try {
            ConnectRetry.open("The $service emulator at $host:$port", log) { connect(host, port) }
        } catch (e: IOException) {
            throw AssertionError(
                "The $service emulator is not reachable at $host:$port. Run the tests in `firebase emulators:exec`.",
                e,
            )
        }
    }

    private fun connectOnce(
        host: String,
        port: Int,
    ) = Socket().use { it.connect(InetSocketAddress(host, port), EmulatorRest.CONNECT_TIMEOUT_MS) }
}
