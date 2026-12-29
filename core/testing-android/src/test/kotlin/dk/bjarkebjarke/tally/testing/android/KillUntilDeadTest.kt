package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// trace: M2-406

/**
 * #1906: `am kill` leaves a process alone while the system does not hold it safe to kill (the activity has not stopped
 * yet), and says nothing. One command sent too early was therefore lost, however long the test then waited.
 */
class KillUntilDeadTest {
    private var now = 0L
    private var kills = 0
    private var pid: String? = OLD
    private val clock =
        object : PollClock {
            override fun now() = now

            override fun pause() {
                now += POLL_MS
            }
        }

    /** A system that takes the kill from [safeAt] on, and ignores one sent before. */
    private fun run(
        safeAt: Long,
        after: String? = null,
    ) = killUntilDead(TIMEOUT_MS, clock, OLD, { pid }) {
        kills++
        if (now >= safeAt) pid = after
    }

    @Test
    fun aKillSentBeforeTheAppIsSafeToKillIsSentAgain() {
        assertTrue(run(safeAt = 3 * POLL_MS))
        assertEquals(4, kills)
    }

    @Test
    fun aKillThatIsTakenAtOnceIsSentOnce() {
        assertTrue(run(safeAt = 0))
        assertEquals(1, kills)
        assertEquals(POLL_MS, now) // the death is seen at the next poll
    }

    @Test
    fun aProcessThatIsNeverSafeToKillIsReportedAliveAfterTheTimeout() {
        assertFalse(run(safeAt = Long.MAX_VALUE))
        assertEquals(TIMEOUT_MS + POLL_MS, now) // one more interval for the last kill
        assertEquals(OLD, pid)
    }

    /** The system may start the app again at once: the old process is gone, and the new one is left alone. */
    @Test
    fun aNewProcessCountsAsDeadAndIsNotKilled() {
        assertTrue(run(safeAt = POLL_MS, after = "200"))
        assertEquals(2, kills)
    }

    @Test
    fun aKillTakenByTheLastSendCounts() {
        assertTrue(run(safeAt = TIMEOUT_MS))
    }

    /** A process takes a moment to go: the last kill gets one interval too. */
    @Test
    fun aProcessThatGoesAMomentAfterTheLastKillCounts() {
        var killedAt: Long? = null
        val died =
            killUntilDead(TIMEOUT_MS, clock, OLD, { if (killedAt?.let { now > it } == true) null else OLD }) {
                if (now >= TIMEOUT_MS) killedAt = now
            }
        assertTrue(died)
    }

    /** A process that survives never got as far as a return, and the first line says which of the two failed. */
    @Test
    fun aFailedKillIsNotHeadedAsAFailedReturn() {
        val state = ReturnState("100", "t", "l", "s")
        val message = killFailureMessage("pkg", "why", state)
        assertEquals("pkg was not killed: why", message.lines().first())
        assertEquals(returnFailureMessage("pkg", "why", state).lines().drop(1), message.lines().drop(1))
    }

    private companion object {
        const val OLD = "100"
        const val POLL_MS = 250L
        const val TIMEOUT_MS = 1_000L
    }
}
