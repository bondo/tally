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

// trace: M2-49.4.1 AUTH-09.1 AUTH-09.2

/**
 * M2-49.4.1: the answers the enrol view model's screens rely on, against the Auth emulator: with nobody signed in
 * the start and the finish answer [TotpAnswer.NotSignedIn] (the view model sends the user back to the start), and a
 * password user with no factor is not enrolled and cannot finish without a start. The emulator does not exercise
 * TOTP itself (owner decision 7626168106 on #808).
 */
@RunWith(AndroidJUnit4::class)
class TotpEnrolPathsEmulatorTest {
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
    fun withNobodySignedInStartingAndFinishingSendTheUserBackToTheStart() =
        runBlocking {
            withTimeout(TEST_TIMEOUT_MS) {
                val start = totp.startEnrollment()
                assertEquals(TotpAnswer.NotSignedIn, start.answer)
                assertNull(start.setup)
                assertEquals(TotpAnswer.NotSignedIn, totp.finishEnrollment(CODE))
            }
        }

    @Test
    fun aPasswordUserWithoutAFactorIsNotEnrolledAndCannotFinishWithoutAKey() =
        runBlocking {
            withTimeout(TEST_TIMEOUT_MS) {
                auth.createUserWithEmailAndPassword("totp-${UUID.randomUUID()}@example.com", PASSWORD).await()

                assertFalse(totp.isEnrolled())
                assertEquals(TotpAnswer.Failed, totp.finishEnrollment(CODE))
                assertFalse(totp.isEnrolled())
            }
        }

    private companion object {
        const val TEST_TIMEOUT_MS = 60_000L
        const val PASSWORD = "correct horse battery"
        val CODE = checkNotNull(TotpCode.parse("123456"))
    }
}
