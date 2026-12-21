package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.session.TotpAnswer
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

// trace: M2-49.5.3 AUTH-09.4

/**
 * M2-49.5.3: the answers Account's two-step entry and its turn-off dialog act on, against the Auth emulator. A
 * signed-in password user without a factor is not enrolled, so the entry reads "Turn on" (the negative case). With
 * nobody signed in, turning off answers [TotpAnswer.NotSignedIn], which closes the dialog. The emulator does not
 * exercise TOTP itself (owner decision 7626168106 on #808).
 */
@RunWith(AndroidJUnit4::class)
class TotpTurnOffEntryEmulatorTest {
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
    fun aPasswordUserWithoutAFactorIsNotEnrolledSoTheEntryReadsTurnOn() =
        runBlocking {
            withTimeout(TEST_TIMEOUT_MS) {
                val email = "entry-${UUID.randomUUID()}@example.com"
                Tasks.await(auth.createUserWithEmailAndPassword(email, PASSWORD), AWAIT_S, TimeUnit.SECONDS)
                assertFalse(totp.isEnrolled())
            }
        }

    @Test
    fun withNobodySignedInTurningOffClosesTheDialog() =
        runBlocking {
            withTimeout(TEST_TIMEOUT_MS) { assertEquals(TotpAnswer.NotSignedIn, totp.unenroll()) }
        }

    private companion object {
        const val TEST_TIMEOUT_MS = 60_000L
        const val AWAIT_S = 30L
        const val PASSWORD = "correct-horse-battery"
    }
}
