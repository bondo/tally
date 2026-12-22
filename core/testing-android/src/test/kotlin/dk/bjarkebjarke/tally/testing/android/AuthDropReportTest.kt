package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

// trace: M2-139

/**
 * #1209: an Auth request inside the SDK ended with "unexpected end of stream". The report adds the two facts that
 * help tell a reused connection the emulator had closed from a connection that was dropped: how long ago Auth last
 * answered, and whether a new connection opens. It changes the failure's text only: the failed request is not waited
 * for or sent again.
 */
class AuthDropReportTest {
    private var now = 1_000L
    private var probes = 0
    private var reachable = true
    private val report =
        AuthDropReport({ now }) {
            probes++
            if (!reachable) throw AssertionError("not reachable")
        }

    private val dropped =
        IllegalStateException("An internal error has occurred. [ unexpected end of stream on Address@1 ]")

    private fun explained(failure: Throwable = dropped) = report.explain(failure).message.orEmpty()

    @Test
    fun aDroppedRequestSaysHowLongAgoAuthLastAnsweredAndThatANewConnectionOpens() {
        report.answered()
        now += 5_200
        val failure = report.explain(dropped)
        val message = failure.message.orEmpty()
        assertTrue(message.contains("unexpected end of stream"), message)
        assertTrue(message.contains("last Auth token change: 5200 ms ago"), message)
        assertTrue(message.contains("a new connection to the Auth emulator: opens"), message)
        assertSame(dropped, failure.cause)
        assertEquals(1, probes)
    }

    @Test
    fun theLatestAnswerCounts() {
        report.answered()
        now += 9_000
        report.answered()
        now += 10
        assertTrue(explained().contains("last Auth token change: 10 ms ago"))
    }

    @Test
    fun aTokenListenersCallAtRegistrationIsNoAnswerAndNeitherIsASignOut() {
        val onToken = report.tokenListener()
        onToken(true) // at registration: a user kept from an earlier run, and nothing was asked of Auth
        assertTrue(explained().contains("last Auth token change: none seen"))
        onToken(true)
        now += 40
        onToken(false)
        now += 2
        assertTrue(explained().contains("last Auth token change: 42 ms ago"))
    }

    @Test
    fun withNoAnswerSeenItSaysSoAndAnUnreachableEmulatorIsNamed() {
        reachable = false
        val message = explained()
        assertTrue(message.contains("last Auth token change: none seen"), message)
        assertTrue(message.contains("a new connection to the Auth emulator: does not open"), message)
    }

    @Test
    fun aDropDeeperInTheCausesIsReportedToo() {
        val wrapped =
            RuntimeException(
                "sign-in failed",
                IOException("An internal error has occurred. [ unexpected end of stream ]"),
            )
        assertSame(wrapped, report.explain(wrapped).cause)
    }

    @Test
    fun anyOtherFailureIsTheSameObjectAndNothingIsProbed() {
        val others =
            listOf(
                IllegalStateException("failed to connect to 10.0.2.2 after 2000 ms"),
                AssertionError("expected:<1> but was:<2>"),
                RuntimeException(),
                // The SDK's wrapping of an error that is not a drop.
                IllegalStateException("An internal error has occurred. [ CONFIGURATION_NOT_FOUND ]"),
                // The REST helper's own drop, on the Firestore port as well: not a request of the Auth SDK.
                IOException("unexpected end of stream on com.android.okhttp.Address@1"),
            )
        others.forEach { assertSame(it, report.explain(it)) }
        assertEquals(0, probes)
    }

    @Test
    fun aBlockRunsOnceAndAnswersItsValueOrThrowsTheExplainedFailure() {
        var runs = 0
        assertEquals(7, report.around { 7.also { runs++ } })
        val thrown =
            runCatching {
                report.around {
                    runs++
                    throw dropped
                }
            }.exceptionOrNull()
        assertSame(dropped, thrown?.cause)
        assertEquals(2, runs)
    }
}
