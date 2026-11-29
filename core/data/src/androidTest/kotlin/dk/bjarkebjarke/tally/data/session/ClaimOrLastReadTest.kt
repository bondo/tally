package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.FirebaseNetworkException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M1-129: the email gate's answer. The ID token's `email_verified` claim decides, whatever the email as last read
 * says; only when the token cannot be read (offline with an expired token) does the email as last read.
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

    private fun gate(
        claim: suspend () -> Any?,
        lastRead: Boolean,
    ) = runBlocking { claimOrLastRead(claim) { lastRead } }
}
