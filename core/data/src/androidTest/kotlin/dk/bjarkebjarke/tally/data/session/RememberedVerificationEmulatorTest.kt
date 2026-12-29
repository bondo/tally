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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M2-366 M2-400 AUTH-02.1 AUTH-06.7

/**
 * M2-366 (SI-01, comment 8087842351 on #1207): an email verified by its link, with Continue never tapped, is
 * remembered on the phone once a token says so, so a later start that cannot read a token still shows the lists. The
 * later start is the same Auth in memory: that the SDK saves the reloaded user is not tested here.
 */
@RunWith(AndroidJUnit4::class)
class RememberedVerificationEmulatorTest {
    private lateinit var link: ShortTokenAuthLink
    private lateinit var auth: FirebaseAuth
    private lateinit var password: FirebasePasswordAuthentication

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        link = ShortTokenAuthLink()
        // Its own app and API key: the SDK keeps the emulator's address by API key, so with the shared key every other
        // test app's Auth would go to this link too. The emulator takes any key. Never deleted, as [FirebaseEmulator.app].
        val name = "short-${UUID.randomUUID()}"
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
    fun aLinkOpenedWithoutContinueShowsTheListsOfflineAfterOneStartOnline() = listsAfterOneStartOnline(State.CUT)

    @Test
    fun aLinkOpenedWithoutContinueShowsTheListsOnASilentConnectionAfterOneStartOnline() =
        listsAfterOneStartOnline(State.SILENT)

    @Test
    fun anEmailThatIsNotVerifiedStaysAtCheckYourEmail() =
        emulatorTest {
            signUp()

            assertFalse(password.verified().first())

            for (state in listOf(State.CUT, State.SILENT)) {
                link.link = state
                assertFalse(state.name, password.verified().first())
            }
        }

    /** The reload is beside the gate: the start has its answer while the lookup is still unanswered. */
    @Test
    fun aLookupThatIsNeverAnsweredDoesNotHoldTheStart() =
        emulatorTest {
            verifyByTheLink(signUp())
            link.lookups = State.SILENT

            assertTrue(withTimeout(NO_WAIT_MS) { password.verified().first() })
        }

    @Test
    fun aFailedReloadChangesNoAnswerAndIsTriedAgainAtTheNextToken() =
        emulatorTest {
            verifyByTheLink(signUp())
            link.lookups = State.CUT
            val gate = Channel<Boolean>(Channel.UNLIMITED)
            val watching = launch { password.verified().collect { gate.send(it) } }
            assertTrue(gate.receive())
            withTimeout(NO_WAIT_MS) { while (link.cutLookups == 0) delay(POLL_MS) } // the reload has failed
            assertFalse(remembered())

            link.lookups = State.UP
            delay(NEXT_SECOND_MS) // a token made in the same second is the same string, which calls no listener
            checkNotNull(auth.currentUser).getIdToken(true).await()

            assertTrue(rememberedSoon())
            assertNull("a second answer", gate.tryReceive().getOrNull())
            watching.cancel()
        }

    /** M2-400 (#1883): a token that cannot be read does not take back what an earlier one said, saved or not. */
    @Test
    fun aTokenThatCannotBeReadDoesNotSendAVerifiedUserBack() =
        emulatorTest {
            verifyByTheLink(signUp())
            link.lookups = State.CUT
            val gate = Channel<Boolean>(Channel.UNLIMITED)
            val watching = launch { password.verified().collect { gate.send(it) } }
            assertTrue(gate.receive())
            withTimeout(NO_WAIT_MS) { while (link.cutLookups == 0) delay(POLL_MS) } // the reload has failed

            delay(NEXT_SECOND_MS)
            link.cutAfterNextToken = true
            checkNotNull(auth.currentUser).getIdToken(true).await()
            withTimeout(NO_WAIT_MS) { while (link.cutTokens == 0) delay(POLL_MS) } // the gate's own read is lost

            assertNull("a second answer", withTimeoutOrNull(ANSWER_MS) { gate.receive() })
            assertFalse(remembered()) // nothing saved it: the answer held without the phone's copy
            watching.cancel()
        }

    private fun listsAfterOneStartOnline(later: State) =
        emulatorTest {
            verifyByTheLink(signUp())
            assertFalse(remembered()) // the link alone changes nothing on the phone

            assertTrue(password.verified().first()) // online once
            assertTrue(rememberedSoon())
            link.link = later

            assertTrue(password.verified().first())
        }

    private suspend fun signUp(): String {
        val email = "remembered-${UUID.randomUUID()}@example.com"
        auth.createUserWithEmailAndPassword(email, PASSWORD).await()
        checkNotNull(auth.currentUser).sendEmailVerification().await()
        return email
    }

    private fun verifyByTheLink(email: String) =
        AuthEmulator.openVerificationLink(AuthEmulator.oobCodes(email, "VERIFY_EMAIL").single())

    private fun remembered() = checkNotNull(auth.currentUser).isEmailVerified

    private suspend fun rememberedSoon(): Boolean =
        withTimeoutOrNull(NO_WAIT_MS) {
            while (!remembered()) delay(POLL_MS)
        } != null

    private fun emulatorTest(block: suspend CoroutineScope.() -> Unit) {
        AuthDropReport.SHARED.around { runBlocking { withTimeout(TEST_TIMEOUT_MS, block) } }
    }

    private companion object {
        const val TEST_TIMEOUT_MS = 60_000L
        const val NO_WAIT_MS = 4_000L // under the gate's TOKEN_TIMEOUT_MS
        const val POLL_MS = 50L
        const val NEXT_SECOND_MS = 1_100L
        const val ANSWER_MS = 6_000L // over the gate's TOKEN_TIMEOUT_MS, so a stalled read has answered too
        const val PASSWORD = "correct horse battery"
    }
}
