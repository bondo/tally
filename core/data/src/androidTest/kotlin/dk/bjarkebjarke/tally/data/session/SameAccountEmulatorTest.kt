package dk.bjarkebjarke.tally.data.session

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.TestSessions
import dk.bjarkebjarke.tally.domain.session.GoogleSignInResult
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.testing.android.AuthDropReport
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// trace: M1-48.3 AUTH-10.4

/**
 * M1-48.3 (AUTH-10.4) against the Auth and Firestore emulators: signing in again the way the account was created
 * (email and password, or Google) reaches the same account, and its `users/{uid}` doc (name, householdId) is as it was.
 * The Account screen having no add-method or change-email entry is `AccountScreenTest` in `:app`.
 */
@RunWith(AndroidJUnit4::class)
class SameAccountEmulatorTest {
    private lateinit var auth: FirebaseAuth
    private lateinit var session: FirestoreSession
    private val sessions = TestSessions()
    private lateinit var google: FirebaseAuthentication
    private lateinit var password: FirebasePasswordAuthentication

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        FirebaseEmulator.restoreProjectRules()
        val app = FirebaseEmulator.app(InstrumentationRegistry.getInstrumentation().targetContext)
        auth = FirebaseAuth.getInstance(app)
        google = FirebaseAuthentication(auth)
        password = FirebasePasswordAuthentication(auth)
        google.signOut()
        session = sessions.session(app)
    }

    @After
    fun tearDown() {
        if (::session.isInitialized) emulatorTest { sessions.retire() }
        if (::google.isInitialized) google.signOut()
    }

    @Test
    fun aPasswordAccountSignedInAgainWithItsPasswordIsTheSameAccountWithTheSameUsersDoc() =
        emulatorTest {
            val email = email("password")
            auth.createUserWithEmailAndPassword(email, PASSWORD).await()
            val uid = checkNotNull(auth.currentUser).uid
            seedUser(uid, "Ann Smith", "home-1")

            google.signOut()
            assertEquals(PasswordAnswer.Done, password.signIn(email, PASSWORD))

            assertEquals(uid, checkNotNull(auth.currentUser).uid)
            assertEquals(mapOf("name" to "Ann Smith", "householdId" to "home-1"), readUser(uid))
        }

    @Test
    fun aGoogleAccountSignedInAgainWithGoogleIsTheSameAccountWithTheSameUsersDoc() =
        emulatorTest {
            val token = googleIdToken(email("google"))
            assertEquals(GoogleSignInResult.SignedIn, google.signInWithGoogle(token))
            val uid = checkNotNull(auth.currentUser).uid
            seedUser(uid, "Bo Berg", "home-2")

            google.signOut()
            assertEquals(GoogleSignInResult.SignedIn, google.signInWithGoogle(token))

            assertEquals(uid, checkNotNull(auth.currentUser).uid)
            assertEquals(mapOf("name" to "Bo Berg", "householdId" to "home-2"), readUser(uid))
        }

    /** Negative: two accounts stay two; signing in as one never reaches the other's uid or users doc. */
    @Test
    fun anotherAccountIsAnotherUidWithItsOwnUsersDoc() =
        emulatorTest {
            val ann = email("ann")
            auth.createUserWithEmailAndPassword(ann, PASSWORD).await()
            val annUid = checkNotNull(auth.currentUser).uid
            seedUser(annUid, "Ann Smith", "home-1")
            google.signOut()
            assertEquals(GoogleSignInResult.SignedIn, google.signInWithGoogle(googleIdToken(email("other"))))
            val otherUid = checkNotNull(auth.currentUser).uid
            seedUser(otherUid, "Bo Berg", "home-2")

            assertNotEquals(annUid, otherUid)
            assertEquals(mapOf("name" to "Bo Berg", "householdId" to "home-2"), readUser(otherUid))
            google.signOut()
            assertEquals(PasswordAnswer.Done, password.signIn(ann, PASSWORD))
            assertEquals(annUid, checkNotNull(auth.currentUser).uid)
            assertEquals(mapOf("name" to "Ann Smith", "householdId" to "home-1"), readUser(annUid))
        }

    /** Negative: a wrong password does not sign in, so nobody is signed in as the account. */
    @Test
    fun aWrongPasswordReachesNoAccount() =
        emulatorTest {
            val email = email("wrong")
            auth.createUserWithEmailAndPassword(email, PASSWORD).await()
            google.signOut()
            assertEquals(PasswordAnswer.Refused, password.signIn(email, "not the password"))
            assertNull(auth.currentUser)
        }

    private fun seedUser(
        uid: String,
        name: String,
        householdId: String,
    ) = EmulatorRest.seedDocument("users/$uid", mapOf("name" to name, "householdId" to householdId))

    /** The doc as the signed-in user reads it from the server, under the project's rules. */
    private suspend fun readUser(uid: String): Map<String, Any?>? =
        session
            .firestore()
            .document("users/$uid")
            .get(Source.SERVER)
            .await()
            .data

    private fun email(kind: String) = "$kind-${UUID.randomUUID()}@example.com"

    /** The Auth emulator takes strict JSON claims as a fake Google ID token; `sub` is the Google account id. */
    private fun googleIdToken(email: String) =
        JSONObject()
            .put("sub", "google-$email")
            .put("email", email)
            .put("email_verified", true)
            .toString()

    private fun emulatorTest(block: suspend () -> Unit) {
        AuthDropReport.SHARED.around { runBlocking { withTimeout(TEST_TIMEOUT_MS) { block() } } }
    }

    private companion object {
        const val TEST_TIMEOUT_MS = 60_000L
        const val PASSWORD = "correct horse battery"
    }
}
