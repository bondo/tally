package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// trace: M2-158

/**
 * #1279: a failed round read "listed(+15544ms)", taken as a list reaching its listener late; the 15.5 s were the wait
 * for the server before that mark. A time stands beside the step that took it.
 */
class StepTimesTest {
    private var now = 7_000L
    private val times = StepTimes(SLOW_MS) { now }

    private fun step(
        name: String,
        ms: Long,
    ) {
        times.start(name)
        now += ms
    }

    @Test
    fun aTimeBelongsToTheStepThatTookIt() {
        step("add", 66)
        step("waitForPendingWrites", 15_544)
        times.start("delete")
        assertEquals("add 66 ms, waitForPendingWrites 15544 ms, delete running for 0 ms", times.toString())
        assertEquals("waitForPendingWrites took 15544 ms", times.slow())
    }

    @Test
    fun aStepOfExactlyTheLimitIsNotSlowAndOneMillisecondMoreIs() {
        step("create", SLOW_MS)
        step("add", SLOW_MS + 1)
        times.start("done")
        assertEquals("add took 5001 ms", times.slow())
    }

    @Test
    fun everySlowStepIsNamed() {
        step("signIn", 6_000)
        step("create", 1)
        step("delete", 7_000)
        times.start("done")
        assertEquals("signIn took 6000 ms, delete took 7000 ms", times.slow())
    }

    @Test
    fun theStepStillRunningIsShownWithItsTimeSoAHangNamesIt() {
        step("signIn", 29)
        step("waitForPendingWrites", 45_000)
        assertEquals("signIn 29 ms, waitForPendingWrites running for 45000 ms", times.toString())
        assertEquals("", times.slow()) // not finished: the time limit's failure shows it, not the slow-step check
    }

    @Test
    fun clearForgetsTheStepsAndTheOneRunning() {
        step("done", 9_000)
        times.clear()
        now += 9_000
        step("round 2", 3)
        times.start("signIn")
        assertEquals("round 2 3 ms, signIn running for 0 ms", times.toString())
        assertEquals("", times.slow())
    }

    private companion object {
        const val SLOW_MS = 5_000L
    }
}
