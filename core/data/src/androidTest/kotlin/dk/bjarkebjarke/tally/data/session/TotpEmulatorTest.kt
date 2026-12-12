package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.domain.session.TotpCode
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M2-49.2 AUTH-09.2

/**
 * M2-49.2: the adapter's own branches against the Auth emulator: signed out, and a password user with no TOTP factor.
 * The emulator does not exercise TOTP itself (owner decision 7626168106 on #808), so enrolling is checked on a device
 * with the real project (M2-O4) and the exception mapping in [TotpAnswerTest].
 */
@RunWith(AndroidJUnit4::class)
class TotpEmulatorTest {
    private lateinit var auth: FirebaseAuth
    private lateinit var totp: FirebaseTotpMultiFactor

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        auth =
            FirebaseAuth.getInstance(FirebaseEmulator.app(InstrumentationRegistry.getInstrumentation().targetContext))
        auth.signOut()
        totp = FirebaseTotpMultiFactor(auth)
    }

    @After
    fun tearDown() {
        if (::auth.isInitialized) auth.signOut()
    }

    @Test
    fun signedOutNothingStartsFinishesOrTurnsOff() =
        runBlocking {
            withTimeout(TEST_TIMEOUT_MS) {
                val start = totp.startEnrollment()
                assertEquals(TotpAnswer.NotSignedIn, start.answer)
                assertNull(start.setup)
                assertEquals(TotpAnswer.NotSignedIn, totp.finishEnrollment(CODE))
                assertFalse(totp.isEnrolled())
                assertEquals(TotpAnswer.NotSignedIn, totp.unenroll())
            }
        }

    @Test
    fun aPasswordUserWithoutAFactorCannotFinishAndTurningOffIsDone() =
        runBlocking {
            withTimeout(TEST_TIMEOUT_MS) {
                auth.createUserWithEmailAndPassword("totp-${UUID.randomUUID()}@example.com", PASSWORD).await()

                assertEquals(TotpAnswer.Failed, totp.finishEnrollment(CODE))
                assertFalse(totp.isEnrolled())
                assertEquals(TotpAnswer.Done, totp.unenroll())
            }
        }

    @Test
    fun withNoSignInWaitingForACodeResolvingAnswersNotSignedIn() =
        runBlocking {
            withTimeout(TEST_TIMEOUT_MS) {
                assertEquals(TotpAnswer.NotSignedIn, FirebasePasswordAuthentication(auth).resolve(CODE))
            }
        }

    private companion object {
        const val TEST_TIMEOUT_MS = 60_000L
        const val PASSWORD = "correct horse battery"
        val CODE = checkNotNull(TotpCode.parse("123456"))
    }
}
