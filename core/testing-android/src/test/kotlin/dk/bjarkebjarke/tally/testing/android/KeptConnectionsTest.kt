package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.net.Proxy
import java.net.URL

// trace: M2-190

class KeptConnectionsTest {
    private val factory = closingHttpHandlers(URL("http://localhost/"))

    @Test
    fun `an http connection asks the server to close it`() {
        val url = URL(null, "http://10.0.2.2:9099/path?key=k", factory.createURLStreamHandler("http"))

        val connection = url.openConnection()

        assertEquals("close", connection.getRequestProperty("Connection"))
        assertEquals("http://10.0.2.2:9099/path?key=k", connection.url.toString())
    }

    @Test
    fun `so does one opened through a proxy`() {
        val url = URL(null, "http://10.0.2.2:9099/", factory.createURLStreamHandler("http"))

        val connection = url.openConnection(Proxy.NO_PROXY)

        assertEquals("close", connection.getRequestProperty("Connection"))
    }

    @Test
    fun `other protocols are left to the platform`() {
        assertNull(factory.createURLStreamHandler("https"))
    }
}
