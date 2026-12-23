package dk.bjarkebjarke.tally.testing.android

import java.net.Proxy
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.net.URLStreamHandlerFactory

/** Not yet: the tests of M2-190 come first, and this adds no header. */
fun closingHttpHandlers(platform: URL): URLStreamHandlerFactory =
    URLStreamHandlerFactory { protocol -> if (protocol == platform.protocol) PlatformHandler(platform) else null }

private class PlatformHandler(
    private val platform: URL,
) : URLStreamHandler() {
    override fun openConnection(url: URL): URLConnection = URL(platform, url.toString()).openConnection()

    override fun openConnection(
        url: URL,
        proxy: Proxy,
    ): URLConnection = URL(platform, url.toString()).openConnection(proxy)
}

fun keepNoHttpConnections() = Unit
