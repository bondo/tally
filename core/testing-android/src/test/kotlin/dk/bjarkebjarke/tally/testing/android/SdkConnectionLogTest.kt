package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

// trace: M2-158

/**
 * #1279: the job log could not show whether the Firestore SDK had given up on a connect in the slow round. The failure
 * message now carries the SDK's own connection lines of that round, and never reads a missing line as "no reset".
 */
class SdkConnectionLogTest {
    private val mark = "round 1 begins"

    private fun marked(text: String) = "12-21 03:00:00.000 I/TallySteps( 9): $text"

    private fun sdk(text: String) = "12-21 03:00:01.000 I/Firestore( 9): (27.2.0) [GrpcCallProvider]: $text"

    private val connecting = sdk("Current gRPC connectivity state: CONNECTING")
    private val reset = sdk("connectivityAttemptTimer elapsed. Resetting the channel.")
    private val ready = sdk("Current gRPC connectivity state: READY")

    @Test
    fun aResetSinceTheMarkIsSaidAndItsLinesFollow() {
        val report = SdkConnectionLog.describe(mark, listOf(marked(mark), connecting, reset, ready))
        assertEquals(
            listOf("SDK connection: it gave up on a connect and reset its channel", connecting, reset, ready),
            report.lines(),
        )
    }

    @Test
    fun withoutAResetItSaysSo() {
        val report = SdkConnectionLog.describe(mark, listOf(marked(mark), connecting, ready))
        assertEquals("SDK connection: no channel reset logged", report.lines().first())
    }

    @Test
    fun onlyTheLinesAfterTheLastMarkCountAndRoundElevenIsNotRoundOne() {
        val logcat =
            listOf(reset, marked(mark), reset, marked(mark), ready, marked("round 11 begins"))
        val report = SdkConnectionLog.describe(mark, logcat)
        assertEquals(listOf("SDK connection: no channel reset logged", ready), report.lines())
    }

    @Test
    fun linesOfOtherPartsOfTheSdkAreLeftOut() {
        val stream = "12-21 03:00:01.000 I/Firestore( 9): (27.2.0) [WriteStream]: (1) Stream sending: x"
        val report = SdkConnectionLog.describe(mark, listOf(marked(mark), stream, ready))
        assertFalse(report.contains("WriteStream"), report)
        assertTrue(report.contains(ready), report)
    }

    @Test
    fun noConnectionLineShowsNothingEitherWay() {
        assertEquals(
            "SDK connection: no connection line in logcat, which shows nothing either way",
            SdkConnectionLog.describe(mark, listOf(marked(mark))),
        )
    }

    @Test
    fun aMarkNoLongerInLogcatIsSaidSoTheLinesMayBeOlder() {
        val report = SdkConnectionLog.describe(mark, listOf(reset))
        assertEquals(
            "SDK connection: it gave up on a connect and reset its channel (mark not found: the lines may be older)",
            report.lines().first(),
        )
    }

    @Test
    fun onlyTheNewestThirtyLinesAreKept() {
        val many = (1..40).map { sdk("state $it") }
        val report = SdkConnectionLog.describe(mark, listOf(marked(mark)) + many).lines()
        assertEquals(31, report.size)
        assertTrue(report[1].endsWith("state 11") && report.last().endsWith("state 40"), "$report")
    }

    @Test
    fun aResetOlderThanTheThirtyPrintedLinesIsStillSaid() {
        val later = (1..30).map { sdk("state $it") }
        val report = SdkConnectionLog.describe(mark, listOf(marked(mark), reset) + later).lines()
        assertEquals("SDK connection: it gave up on a connect and reset its channel", report.first())
        assertEquals(31, report.size)
    }

    @Test
    fun aLogcatThatCannotBeReadIsSaidAndNeverHidesTheFailure() {
        assertEquals(
            "SDK connection: logcat not read (no logcat here)",
            SdkConnectionLog.since(mark) { throw IOException("no logcat here") },
        )
    }

    @Test
    fun theLogcatReadIsDescribed() {
        val report = SdkConnectionLog.since(mark) { listOf(marked(mark), ready) }
        assertEquals(listOf("SDK connection: no channel reset logged", ready), report.lines())
    }
}
