package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.ShortTokenAuthLink
import dk.bjarkebjarke.tally.data.ShortTokenAuthLink.State
import dk.bjarkebjarke.tally.testing.android.AuthDropReport
import dk.bjarkebjarke.tally.testing.android.AuthEmulator
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.unverifyEmail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M2-342 AUTH-02.1 AUTH-06.2 AUTH-06.6

/**
 * M2-342 (R-01): a start with an expired token, on a phone that knows the email is verified, opens at once and checks
 * the new token behind that. The silent connection is where it used to wait TOKEN_TIMEOUT_MS (5 s).
 */
@RunWith(AndroidJUnit4::class)
class ExpiredTokenStartEmulatorTest {
    private lateinit var link: ShortTokenAuthLink
    private lateinit var auth: FirebaseAuth
    private lateinit var password: FirebasePasswordAuthentication

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        link = ShortTokenAuthLink()
        // Its own app and API key, as in RememberedVerificationEmulatorTest.
        val name = "start-${UUID.randomUUID()}"
        val options = FirebaseOptions.Builder(FirebaseEmulator.app(context).options).setApiKey(name).build()
        val app = FirebaseApp.initializeApp(context, options, name)
        auth = FirebaseAuth.getInstance(app)
        auth.useEmulator("127.0.0.1", link.localPort)
        password = FirebasePasswordAuthentication(auth)
    }

    @After
    fun tearDown() {
        if (::auth.isInitialized) auth.signOut()
        if (::link.isInitialized) link.close()
    }

    @Test
    fun aSilentConnectionDoesNotHoldTheStart() =
        emulatorTest {
            verifiedAndKnownToThePhone()
            link.link = State.SILENT

            assertTrue(withTimeout(AT_ONCE_MS) { password.verified().first() })
        }

    @Test
    fun aRefreshThatIsLostLeavesTheStartOpen() =
        emulatorTest {
            verifiedAndKnownToThePhone()
            link.link = State.CUT
            val answers = mutableListOf<Boolean>()
            val watching = launch { password.verified().collect { answers += it } }
            delay(AT_ONCE_MS)

            assertEquals(listOf(true), answers)
            watching.cancel()
        }

    @Test
    fun aNewTokenThatSaysNotVerifiedBringsTheVerifyStep() =
        emulatorTest {
            verifiedAndKnownToThePhone()
            AuthEmulator.unverifyEmail(checkNotNull(auth.currentUser).uid)

            assertEquals(listOf(true, false), password.verified().take(2).toList())
        }

    /** M1-129: a token that still holds is read as before, whatever the phone knows of the email. */
    @Test
    fun aTokenThatStillHoldsDecidesTheStart() =
        emulatorTest {
            link.runsOut = false
            verifiedAndKnownToThePhone() // the token on the phone is from before the link: it says not verified

            assertEquals(false, password.verified().first())
        }

    private suspend fun verifiedAndKnownToThePhone() {
        val email = "start-${UUID.randomUUID()}@example.com"
        auth.createUserWithEmailAndPassword(email, PASSWORD).await()
        val user = checkNotNull(auth.currentUser)
        user.sendEmailVerification().await()
        AuthEmulator.openVerificationLink(AuthEmulator.oobCodes(email, "VERIFY_EMAIL").single())
        user.reload().await()
        assertTrue(checkNotNull(auth.currentUser).isEmailVerified)
    }

    private fun emulatorTest(block: suspend CoroutineScope.() -> Unit) {
        AuthDropReport.SHARED.around { runBlocking { withTimeout(TEST_TIMEOUT_MS, block) } }
    }

    private companion object {
        const val TEST_TIMEOUT_MS = 60_000L
        const val AT_ONCE_MS = 2_000L // well under the gate's TOKEN_TIMEOUT_MS
        const val PASSWORD = "correct horse battery"
    }
}
