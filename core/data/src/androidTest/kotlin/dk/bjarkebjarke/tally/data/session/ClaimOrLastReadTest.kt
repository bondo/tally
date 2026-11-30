package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.FirebaseNetworkException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M1-129: the email gate's answer. The ID token's `email_verified` claim decides, whatever the email as last read
 * says; only when the token cannot be read (offline with an expired token) or its refresh stalls (R1-01) does the
 * email as last read.
 */
@RunWith(AndroidJUnit4::class)
class ClaimOrLastReadTest {
    @Test
    fun theClaimDecidesWhenTheTokenIsRead() {
        for (lastRead in listOf(false, true)) {
            assertEquals(true, gate(claim = { true }, lastRead))
            assertEquals(false, gate(claim = { false }, lastRead))
            assertEquals(false, gate(claim = { null }, lastRead)) // no claim is not verified
            assertEquals(false, gate(claim = { "true" }, lastRead)) // only the JSON boolean counts
        }
    }

    @Test
    fun withoutATokenTheEmailAsLastReadDecides() {
        val offline: suspend () -> Any? = { throw FirebaseNetworkException("offline, expired token") }

        assertEquals(true, gate(offline, lastRead = true))
        assertEquals(false, gate(offline, lastRead = false))
    }

    /** R1-01: a weak connection that is up but stalled holds the start no longer than the timeout. */
    @Test
    fun aStalledTokenRefreshIsTheEmailAsLastReadAfterTheTimeout() {
        val stalled: suspend () -> Any? = { awaitCancellation() }

        assertEquals(true, gate(stalled, lastRead = true, timeoutMs = SHORT_TIMEOUT_MS))
        assertEquals(false, gate(stalled, lastRead = false, timeoutMs = SHORT_TIMEOUT_MS))
    }

    /** Within the timeout the claim still decides; a claim read as null is not a timeout. */
    @Test
    fun aSlowClaimWithinTheTimeoutStillDecides() {
        fun slow(answer: Any?): suspend () -> Any? =
            {
                delay(1)
                answer
            }

        assertEquals(false, gate(slow(null), lastRead = true, timeoutMs = LONG_TIMEOUT_MS))
        assertEquals(true, gate(slow(true), lastRead = false, timeoutMs = LONG_TIMEOUT_MS))
    }

    /** The test's own limit, so a gate that waits for ever fails here instead of hanging the run. */
    private fun gate(
        claim: suspend () -> Any?,
        lastRead: Boolean,
        timeoutMs: Long = TOKEN_TIMEOUT_MS,
    ) = runBlocking { withTimeout(TEST_LIMIT_MS) { claimOrLastRead(claim, timeoutMs) { lastRead } } }

    private companion object {
        const val SHORT_TIMEOUT_MS = 50L
        const val LONG_TIMEOUT_MS = 2_000L
        const val TEST_LIMIT_MS = 4_000L
    }
}
