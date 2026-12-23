package dk.bjarkebjarke.tally.testing.android

import java.net.Proxy
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.net.URLStreamHandlerFactory

/**
 * M2-190 (#1209): makes every `http` connection this process opens from now on ask the server to close it, so none is
 * kept for a next request. The Auth emulator announces `Keep-Alive: timeout=5` and closes an idle connection about 6 s
 * after its last answer (Node adds 1 s). Android's HttpURLConnection does not read that header and keeps the connection
 * for 5 minutes. A POST sent on it as the emulator closes it has no answer, and the Auth SDK sends its POSTs with a
 * fixed length, which the platform cannot send again: "unexpected end of stream". The system property `http.keepAlive`
 * cannot do this: the platform reads it when the zygote preloads its connection pool. Firestore is not affected: its
 * gRPC channel does not use HttpURLConnection. A process can call this once.
 */
fun keepNoHttpConnections() {
    // Made before the factory is set, so it keeps the platform's own handler.
    URL.setURLStreamHandlerFactory(closingHttpHandlers(URL("http://localhost/")))
}

/** For `http`, a handler that opens each connection with [platform]'s and adds `Connection: close`; else none. */
fun closingHttpHandlers(platform: URL): URLStreamHandlerFactory =
    URLStreamHandlerFactory { protocol -> if (protocol == platform.protocol) ClosingHandler(platform) else null }

private class ClosingHandler(
    private val platform: URL,
) : URLStreamHandler() {
    override fun openConnection(url: URL): URLConnection = closing(URL(platform, url.toString()).openConnection())

    override fun openConnection(
        url: URL,
        proxy: Proxy,
    ): URLConnection = closing(URL(platform, url.toString()).openConnection(proxy))

    override fun getDefaultPort(): Int = HTTP_PORT

    private fun closing(connection: URLConnection) = connection.apply { setRequestProperty("Connection", "close") }

    private companion object {
        const val HTTP_PORT = 80
    }
}
