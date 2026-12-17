package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler

/**
 * #1009 R1-01: a REST call to a stalled emulator fails with an error naming the call and the service, and the
 * connection gets the read timeout. The test JVM blocks every socket, so the connection is a fake one: no network.
 */
class EmulatorRestTimeoutTest {
    private class FakeConnection(
        url: URL,
        private val answer: () -> Int,
    ) : HttpURLConnection(url) {
        var readTimeoutSeen = -1

        override fun connect() = Unit

        override fun disconnect() = Unit

        override fun usingProxy() = false

        override fun getResponseCode(): Int {
            readTimeoutSeen = readTimeout
            return answer()
        }

        override fun getInputStream() = ByteArrayInputStream("{}".toByteArray())
    }

    private var connection: FakeConnection? = null

    private fun call(
        caller: EmulatorRest.Caller = EmulatorRest.Caller("Firestore"),
        answer: () -> Int,
    ): String {
        val handler =
            object : URLStreamHandler() {
                override fun openConnection(url: URL): URLConnection =
                    FakeConnection(url, answer).also {
                        connection =
                            it
                    }
            }
        return EmulatorRest.send("GET", URL(null, "http://emulator.test/call", handler), null, "Reading x", caller)
    }

    @Test
    fun aReadThatDoesNotAnswerFailsNamingTheCallAndTheServiceAndKeepsTheCause() {
        val error =
            assertThrows(AssertionError::class.java) { call { throw SocketTimeoutException("Read timed out") } }

        assertTrue(error.message.orEmpty().contains("Reading x"), error.message)
        assertTrue(error.message.orEmpty().contains("Firestore"), error.message)
        assertTrue(error.message.orEmpty().contains("Read timed out"), error.message)
        assertTrue(error.cause is SocketTimeoutException)
    }

    @Test
    fun theConnectionGetsTheCallersReadTimeoutAndTheDefaultIsAFewSeconds() {
        call(EmulatorRest.Caller("Firestore", readTimeoutMs = 123)) { HttpURLConnection.HTTP_OK }
        assertEquals(123, connection?.readTimeoutSeen)

        call { HttpURLConnection.HTTP_OK }
        assertTrue(connection?.readTimeoutSeen in 1..60_000, "${connection?.readTimeoutSeen}")
    }

    @Test
    fun anAnsweredCallReturnsTheBodyAndAnErrorStatusStillFailsByItsCode() {
        assertEquals("{}", call { HttpURLConnection.HTTP_OK })

        val error = assertThrows(IllegalStateException::class.java) { call { HttpURLConnection.HTTP_INTERNAL_ERROR } }
        assertTrue(error.message.orEmpty().contains("500"), error.message)
    }
}
