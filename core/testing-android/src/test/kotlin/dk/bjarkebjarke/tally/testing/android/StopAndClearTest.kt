package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// trace: M2-302.1

/**
 * #1567: `pm clear` while the system still holds an activity of the stopped app makes the system kill the app's
 * processes a second later, the one of the next launch too. So the data is cleared only when no activity is left.
 */
class StopAndClearTest {
    private var now = 0L
    private val done = mutableListOf<String>()
    private val clock =
        object : PollClock {
            override fun now() = now

            override fun pause() {
                now += POLL_MS
            }
        }

    /** A system that holds the stopped app's activity until [goneAt]. */
    private fun run(goneAt: Long) =
        stopAndClear(
            TIMEOUT_MS,
            clock,
            stop = { done += "stop" },
            activities = { if (now >= goneAt) emptySet() else setOf(RECORD) },
            clear = { done += "clear at $now" },
        )

    @Test
    fun theDataIsClearedOnlyWhenTheActivityIsGone() {
        assertEquals(emptySet<String>(), run(goneAt = 3 * POLL_MS))
        assertEquals(listOf("stop", "clear at ${3 * POLL_MS}"), done)
    }

    @Test
    fun anAppWithNoActivityIsClearedAtOnce() {
        assertEquals(emptySet<String>(), run(goneAt = 0))
        assertEquals(listOf("stop", "clear at 0"), done)
    }

    @Test
    fun anActivityThatStaysIsAnsweredAndNothingIsCleared() {
        assertEquals(setOf(RECORD), run(goneAt = Long.MAX_VALUE))
        assertEquals(listOf("stop"), done)
        assertEquals(TIMEOUT_MS, now)
    }

    @Test
    fun anActivityThatGoesAtTheTimeoutIsNotAFailure() {
        assertEquals(emptySet<String>(), run(goneAt = TIMEOUT_MS))
        assertEquals(listOf("stop", "clear at $TIMEOUT_MS"), done)
    }

    /** An empty answer says the data was cleared, so it never comes from a read made after the wait gave up. */
    @Test
    fun anActivityThatGoesJustAfterTheTimeoutIsStillAnswered() {
        var reads = 0
        val left =
            stopAndClear(
                TIMEOUT_MS,
                clock,
                stop = { done += "stop" },
                activities = { if (++reads <= READS_IN_TIME) setOf(RECORD) else emptySet() },
                clear = { done += "clear" },
            )
        assertEquals(setOf(RECORD), left)
        assertEquals(listOf("stop"), done)
    }

    private companion object {
        const val RECORD = "a1b2 t7"
        const val POLL_MS = 250L
        const val TIMEOUT_MS = 1_000L
        const val READS_IN_TIME = 5 // at 0 ms and after each pause until the timeout
    }
}
