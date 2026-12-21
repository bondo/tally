package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger

// trace: M2-109

/**
 * #1165: the first connect to the Auth emulator timed out once after 2 s and failed the whole test, though the
 * emulator was up. A connect timeout is tried again a few times; a refused connection (nothing listens) is not.
 */
class EmulatorRestReachableTest {
    private fun reach(connect: (String, Int) -> Unit) = Reachability.require("h", 1, "Auth", connect)

    @Test
    fun aConnectThatTimesOutIsTriedAgainAndPassesOnTheNextAnswer() {
        val calls = AtomicInteger()
        reach { _, _ -> if (calls.incrementAndGet() < 3) throw SocketTimeoutException("after 2000ms") }

        assertEquals(3, calls.get())
    }

    @Test
    fun aConnectThatAlwaysTimesOutFailsNamingTheServiceAfterAFewTriesAndKeepsTheCause() {
        val calls = AtomicInteger()
        val error =
            assertThrows(AssertionError::class.java) {
                reach { _, _ ->
                    calls.incrementAndGet()
                    throw SocketTimeoutException("after 2000ms")
                }
            }

        assertEquals(Reachability.ATTEMPTS, calls.get())
        assertTrue(error.message.orEmpty().contains("Auth"), error.message)
        assertTrue(error.cause is SocketTimeoutException)
    }

    @Test
    fun aRefusedConnectionFailsAtOnceWithoutATryAgain() {
        val calls = AtomicInteger()
        val error =
            assertThrows(AssertionError::class.java) {
                reach { _, _ ->
                    calls.incrementAndGet()
                    throw ConnectException("refused")
                }
            }

        assertEquals(1, calls.get())
        assertTrue(error.cause is ConnectException)
    }

    @Test
    fun aReachableEmulatorIsAskedOnce() {
        val calls = AtomicInteger()
        reach { _, _ -> calls.incrementAndGet() }

        assertEquals(1, calls.get())
    }
}
