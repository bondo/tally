package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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

// trace: M2-49.4.2 AUTH-09.4

/**
 * M2-49.4.2: the answers the turn-off view model relies on, against the Auth emulator: with nobody signed in the
 * user has no factor and turning it off answers [TotpAnswer.NotSignedIn] (the view model sends the user back to the
 * start). The emulator does not exercise TOTP itself (owner decision 7626168106 on #808).
 */
@RunWith(AndroidJUnit4::class)
class TotpTurnOffEmulatorTest {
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
    fun withNobodySignedInThereIsNoFactorAndTurningOffSendsTheUserBackToTheStart() =
        runBlocking {
            withTimeout(TEST_TIMEOUT_MS) {
                assertFalse(totp.isEnrolled())
                assertEquals(TotpAnswer.NotSignedIn, totp.unenroll())
            }
        }

    private companion object {
        const val TEST_TIMEOUT_MS = 60_000L
    }
}
