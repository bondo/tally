package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.testing.android.SlowLink
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-166

/**
 * #1293 through the real listeners: the server's first answer for the users doc comes later than [REREGISTER_MS], with
 * nothing cached, and [FirestoreCurrentMembership] still gives it.
 */
@RunWith(AndroidJUnit4::class)
class UsersDocSlowAnswerEmulatorTest {
    private val on = HouseholdsEmulatorTest()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun aFirstAnswerSlowerThanTheReRegistrationWaitStillArrives() =
        on.emulatorTest {
            val uid = on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            SlowLink(FirebaseEmulator.HOST, FirebaseEmulator.FIRESTORE_PORT, DELAY_MS).use { link ->
                val app =
                    FirebaseEmulator.slowApp(InstrumentationRegistry.getInstrumentation().targetContext, link.localPort)
                val auth = FirebaseAuth.getInstance(app)
                auth.signInWithCredential(GoogleAuthProvider.getCredential(on.googleToken("Ann"), null)).await()
                val slow = FirestoreSession { FirebaseFirestore.getInstance(app) }
                try {
                    assertEquals(CurrentUser(uid, home), FirestoreCurrentMembership(slow, auth).current().first())
                } finally {
                    FirebaseFirestore.getInstance(app).terminate().await()
                    auth.signOut()
                }
            }
        }

    private companion object {
        /**
         * Twice the wait. [SlowLink] holds the server's handshake too, so the answer takes about twice this; the test
         * still passes while it is under the 10 s after which Firestore answers from cache plus [OFFLINE_FIRST_START_MS].
         */
        const val DELAY_MS = 2 * REREGISTER_MS
    }
}
