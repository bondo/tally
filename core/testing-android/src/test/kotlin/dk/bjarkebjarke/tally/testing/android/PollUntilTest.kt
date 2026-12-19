package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * #1057: `type` sets a field's text and returns before the screen shows it, so a read right after saw an empty
 * password. The helper reads again until the value is the wanted one, with a clock the test controls.
 */
class PollUntilTest {
    private var now = 0L
    private var reads = 0
    private val clock =
        object : PollClock {
            override fun now() = now

            override fun pause() {
                now += POLL_MS
            }
        }

    private fun poll(
        timeoutMs: Long,
        read: () -> String?,
        accept: (String?) -> Boolean,
    ) = pollUntil(timeoutMs, clock, read, accept)

    @Test
    fun aValueThatShowsUpLaterIsReturned() {
        val result = poll(1_000, { if (++reads < 3) "" else "xxx" }) { it == "xxx" }
        assertEquals("xxx", result)
        assertEquals(3, reads)
    }

    @Test
    fun anAcceptedFirstValueIsReturnedWithoutWaiting() {
        assertEquals("xxx", poll(1_000, { "xxx" }) { it == "xxx" })
        assertEquals(0L, now)
    }

    @Test
    fun aValueThatNeverShowsUpGivesNullAfterTheTimeout() {
        assertNull(poll(1_000, { "" }) { it == "xxx" })
        assertEquals(1_000L, now)
    }

    @Test
    fun aValueThatShowsUpAtTheLastPollIsStillReturned() {
        val result = poll(1_000, { if (now >= 1_000) "xxx" else "" }) { it == "xxx" }
        assertEquals("xxx", result)
    }

    private companion object {
        const val POLL_MS = 250L
    }
}
