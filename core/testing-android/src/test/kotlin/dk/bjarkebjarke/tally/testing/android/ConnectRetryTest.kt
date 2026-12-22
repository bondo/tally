package dk.bjarkebjarke.tally.testing.android

import dk.bjarkebjarke.tally.testing.NetworkAccessBlockedException
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.PrintStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler

// trace: M2-120

/**
 * #1207 T-03: a REST call whose connection does not open in time is tried again, as nothing was sent; anything the
 * server answered, or failed to answer, after the connection opened fails at once. The test JVM blocks every socket, so
 * the connections are fake ones that connect as the real ones do: on [HttpURLConnection.connect], or on first use.
 */
class ConnectRetryTest {
    private class Server(
        private val connects: (attempt: Int) -> Unit = {},
        private val answer: () -> Int = { HttpURLConnection.HTTP_OK },
    ) {
        var attempts = 0
        var answers = 0
        var disconnects = 0
        val connectTimeouts = mutableListOf<Int>()
        val sent = ByteArrayOutputStream()
        val logged = mutableListOf<String>()

        private inner class Connection(
            url: URL,
        ) : HttpURLConnection(url) {
            override fun connect() {
                if (connected) return
                connectTimeouts += connectTimeout
                connects(++attempts)
                connected = true
            }

            override fun disconnect() {
                disconnects++
            }

            override fun usingProxy() = false

            override fun getResponseCode(): Int {
                connect()
                answers++
                return answer()
            }

            override fun getOutputStream(): OutputStream {
                connect()
                return sent
            }

            override fun getInputStream() = ByteArrayInputStream("{}".toByteArray())
        }

        fun call(
            retryClientClosed: Boolean = false,
            notFoundIsEmpty: Boolean = false,
            body: JSONObject? = null,
        ): String {
            val handler =
                object : URLStreamHandler() {
                    override fun openConnection(url: URL): URLConnection = Connection(url)
                }
            val caller =
                EmulatorRest.Caller(
                    "Firestore",
                    EmulatorRest.ADMIN,
                    notFoundIsEmpty = notFoundIsEmpty,
                    retryClientClosed = retryClientClosed,
                    log = { logged += it },
                )
            val method = if (body == null) "GET" else "POST"
            val url = URL(null, "http://emulator.test/call", handler)
            return EmulatorRest.send(method, url, body, "Reading x", caller)
        }
    }

    private fun timedOut(): Nothing = throw SocketTimeoutException("failed to connect after 2000ms")

    @Test
    fun aConnectThatTimesOutIsTriedAgainAndTheCallPasses() {
        val server = Server(connects = { if (it < ConnectRetry.ATTEMPTS) timedOut() })

        assertEquals("{}", server.call())
        assertEquals(ConnectRetry.ATTEMPTS, server.attempts)
        assertEquals(1, server.answers, "the request is sent once")
        assertEquals(ConnectRetry.ATTEMPTS, server.disconnects, "every connection is closed")
        // Without it a stuck connect never times out on the phone, and nothing is ever tried again.
        assertEquals(List(ConnectRetry.ATTEMPTS) { EmulatorRest.CONNECT_TIMEOUT_MS }, server.connectTimeouts)
    }

    @Test
    fun eachRetryIsLoggedWithTheCallTheCauseAndTheAttempt() {
        val server = Server(connects = { if (it < ConnectRetry.ATTEMPTS) timedOut() })

        server.call()

        assertEquals(ConnectRetry.ATTEMPTS - 1, server.logged.size, server.logged.toString())
        server.logged.forEachIndexed { i, line ->
            assertTrue(line.contains("Reading x"), line)
            assertTrue(line.contains("Firestore"), line)
            assertTrue(line.contains("failed to connect after 2000ms"), line)
            assertTrue(line.contains("${i + 2} of ${ConnectRetry.ATTEMPTS}"), line)
        }
    }

    // Every real caller takes the default log; M2-120.2 and M2-120.1 look for its prefix.
    @Test
    fun theDefaultLogPrintsEachRetryWithItsPrefix() {
        val printed = ByteArrayOutputStream()
        val console = System.out
        var calls = 0
        System.setOut(PrintStream(printed))
        try {
            ConnectRetry.open("Reading x") { if (++calls < 2) timedOut() }
        } finally {
            System.setOut(console)
        }

        assertTrue(printed.toString().startsWith("EmulatorRetry: Reading x: "), printed.toString())
    }

    @Test
    fun aCallThatConnectsAtOnceLogsNothing() {
        val server = Server()

        server.call()

        assertEquals(1, server.attempts)
        assertEquals(emptyList<String>(), server.logged)
    }

    @Test
    fun aConnectThatAlwaysTimesOutFailsAfterAFewTriesAndKeepsTheCause() {
        val server = Server(connects = { timedOut() })

        val error = assertThrows(AssertionError::class.java) { server.call() }

        assertEquals(ConnectRetry.ATTEMPTS, server.attempts)
        assertEquals(0, server.answers, "nothing was sent")
        assertTrue(error.message.orEmpty().contains("could not connect"), error.message)
        assertTrue(error.message.orEmpty().contains("${ConnectRetry.ATTEMPTS} attempts"), error.message)
        assertTrue(error.message.orEmpty().contains("Reading x"), error.message)
        assertTrue(error.message.orEmpty().contains("Firestore"), error.message)
        assertTrue(error.cause is SocketTimeoutException)
    }

    @Test
    fun aRefusedConnectionIsNotTriedAgain() {
        val server = Server(connects = { throw ConnectException("refused") })

        // The reachability check follows, to say that the emulator does not run; the test JVM blocks its socket.
        assertThrows(NetworkAccessBlockedException::class.java) { server.call() }

        assertEquals(1, server.attempts)
        assertEquals(emptyList<String>(), server.logged)
    }

    private fun failsAtOnce(server: Server): Throwable {
        val error = assertThrows(Throwable::class.java) { server.call() }
        assertEquals(1, server.attempts, "connects")
        assertEquals(1, server.answers, "requests")
        assertEquals(emptyList<String>(), server.logged)
        return error
    }

    @Test
    fun aWrongAnswerIsNotTriedAgain() {
        listOf(
            HttpURLConnection.HTTP_FORBIDDEN,
            HttpURLConnection.HTTP_NOT_FOUND,
            HttpURLConnection.HTTP_INTERNAL_ERROR,
            HttpURLConnection.HTTP_UNAVAILABLE,
        ).forEach { code ->
            val error = failsAtOnce(Server(answer = { code }))

            assertTrue(error.message.orEmpty().contains("$code"), error.message)
        }
    }

    @Test
    fun anAnswerThatTimesOutIsNotTriedAgain() {
        val error = failsAtOnce(Server(answer = { throw SocketTimeoutException("Read timed out") }))

        assertTrue(error.message.orEmpty().contains("no answer"), error.message)
    }

    @Test
    fun aConnectionThatBreaksAfterItOpenedIsNotTriedAgain() {
        val error = failsAtOnce(Server(answer = { throw IOException("unexpected end of stream") }))

        assertTrue(error.message.orEmpty().contains("unexpected end of stream"), error.message)
    }

    // Android's JSONObject is a stub on the JVM: only its text is needed here.
    private val body =
        object : JSONObject() {
            override fun toString() = BODY
        }

    @Test
    fun aBodyIsWrittenOnceAfterTheConnectionOpened() {
        val server = Server(connects = { if (it < ConnectRetry.ATTEMPTS) timedOut() })

        server.call(body = body)

        assertEquals(BODY, server.sent.toString())
    }

    @Test
    fun aBodyIsNotSentAgainWhenTheAnswerTimesOut() {
        val server = Server(answer = { throw SocketTimeoutException("Read timed out") })

        assertThrows(AssertionError::class.java) { server.call(body = body) }

        assertEquals(BODY, server.sent.toString())
        assertEquals(1, server.attempts)
    }

    @Test
    fun aMissingDocumentIsEmptyOnlyForACallThatSaysSoAndOtherErrorsStillFail() {
        assertEquals("", Server(answer = { HttpURLConnection.HTTP_NOT_FOUND }).call(notFoundIsEmpty = true))
        listOf(HttpURLConnection.HTTP_FORBIDDEN, HttpURLConnection.HTTP_INTERNAL_ERROR).forEach { code ->
            val server = Server(answer = { code })

            assertThrows(IllegalStateException::class.java) { server.call(notFoundIsEmpty = true) }
        }
    }

    @Test
    fun theRetryOfA499IsLoggedToo() {
        var calls = 0
        val server = Server(answer = { if (++calls == 1) CLIENT_CLOSED else HttpURLConnection.HTTP_OK })

        server.call(retryClientClosed = true)

        assertEquals(1, server.logged.size, server.logged.toString())
        assertTrue(server.logged.single().contains("$CLIENT_CLOSED"), server.logged.single())
    }

    @Test
    fun theReachabilityCheckUsesTheSameRetryAndLogsIt() {
        val logged = mutableListOf<String>()
        var calls = 0
        Reachability.require("h", 1, "Auth", { _, _ -> if (++calls < 2) timedOut() }, { logged += it })

        assertEquals(2, calls)
        assertTrue(logged.single().contains("Auth"), logged.toString())
    }

    private companion object {
        const val CLIENT_CLOSED = 499
        const val BODY = "{\"a\":1}"
    }
}
