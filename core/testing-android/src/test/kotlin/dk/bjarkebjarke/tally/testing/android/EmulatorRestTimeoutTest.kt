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
import java.util.concurrent.atomic.AtomicInteger

// trace: M2-108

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

    // #1147: the emulator now and then answers 499 (it closed the request) to a seed write that nothing was wrong with.
    @Test
    fun aSeedWriteAnsweredWith499IsRetriedAndSucceedsOnTheNextAnswer() {
        val calls = AtomicInteger()
        val body =
            call(EmulatorRest.Caller("Firestore", retryClientClosed = true)) {
                if (calls.incrementAndGet() < 3) CLIENT_CLOSED else HttpURLConnection.HTTP_OK
            }

        assertEquals("{}", body)
        assertEquals(3, calls.get())
    }

    @Test
    fun a499IsRetriedAtMostAFewTimesThenFailsByItsCode() {
        val calls = AtomicInteger()
        val error =
            assertThrows(IllegalStateException::class.java) {
                call(EmulatorRest.Caller("Firestore", retryClientClosed = true)) {
                    calls.incrementAndGet()
                    CLIENT_CLOSED
                }
            }

        assertTrue(error.message.orEmpty().contains("499"), error.message)
        assertEquals(EmulatorRest.CLIENT_CLOSED_ATTEMPTS, calls.get())
    }

    @Test
    fun a499IsNotRetriedForACallThatDidNotAskForIt() {
        val calls = AtomicInteger()
        assertThrows(IllegalStateException::class.java) {
            call {
                calls.incrementAndGet()
                CLIENT_CLOSED
            }
        }

        assertEquals(1, calls.get())
    }

    @Test
    fun otherErrorsAreNotRetriedEvenForARetryingCall() {
        val calls = AtomicInteger()
        assertThrows(IllegalStateException::class.java) {
            call(EmulatorRest.Caller("Firestore", retryClientClosed = true)) {
                calls.incrementAndGet()
                HttpURLConnection.HTTP_INTERNAL_ERROR
            }
        }

        assertEquals(1, calls.get())
    }

    // R1-01 of #1149: which helpers retry a 499 is part of the safety, so the callers they use are tested.
    private fun callsOn499(caller: EmulatorRest.Caller): Int {
        val calls = AtomicInteger()
        assertThrows(IllegalStateException::class.java) {
            call(caller) {
                calls.incrementAndGet()
                CLIENT_CLOSED
            }
        }
        return calls.get()
    }

    @Test
    fun theSeedHelpersRetryA499() {
        assertEquals(EmulatorRest.CLIENT_CLOSED_ATTEMPTS, callsOn499(EmulatorRest.Caller.SEED))
    }

    @Test
    fun anAdminCommitRetriesA499OnlyWhenTheCallerSaysItsWritesAreIdempotent() {
        assertEquals(1, callsOn499(EmulatorRest.Caller.commit()))
        assertEquals(1, callsOn499(EmulatorRest.Caller.commit(idempotent = false)))
        assertEquals(EmulatorRest.CLIENT_CLOSED_ATTEMPTS, callsOn499(EmulatorRest.Caller.commit(idempotent = true)))
    }

    // trace: M2-142
    @Test
    fun theCallsThatHoldADocumentRetryA499() {
        assertEquals(EmulatorRest.CLIENT_CLOSED_ATTEMPTS, callsOn499(EmulatorRest.Caller.HOLD))
    }

    // trace: M2-260.1
    @Test
    fun theAdministratorReadsRetryA499() {
        assertEquals(EmulatorRest.CLIENT_CLOSED_ATTEMPTS, callsOn499(EmulatorRest.Caller.read()))
        val optional = EmulatorRest.Caller.read(notFoundIsEmpty = true)
        assertTrue(optional.notFoundIsEmpty)
        assertEquals(EmulatorRest.CLIENT_CLOSED_ATTEMPTS, callsOn499(optional))
    }

    private companion object {
        const val CLIENT_CLOSED = 499
    }
}
