package dk.bjarkebjarke.tally.testing.android

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** Whether an emulator listens (#1165). The connect is a seam for the tests: the test JVM blocks every socket. */
internal object Reachability {
    const val ATTEMPTS = 3

    fun require(
        host: String,
        port: Int,
        service: String,
        connect: (String, Int) -> Unit = ::connectOnce,
    ) {
        try {
            connect(host, port)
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
