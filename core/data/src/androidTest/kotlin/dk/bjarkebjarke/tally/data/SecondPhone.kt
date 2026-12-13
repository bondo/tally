package dk.bjarkebjarke.tally.data

import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import kotlinx.coroutines.tasks.await

/**
 * A second phone on [FirebaseEmulator.secondApp] (M2-21.1): its own Auth user and Firestore instance, signed in to an
 * account [on] made (its `users/{uid}` is there), with [on]'s fake Google tokens, so the same name is the same uid.
 */
internal class SecondPhone(
    private val on: HouseholdsEmulatorTest,
) {
    private val app = FirebaseEmulator.secondApp(InstrumentationRegistry.getInstrumentation().targetContext)
    val auth: FirebaseAuth = FirebaseAuth.getInstance(app)
    val session = FirestoreSession { FirebaseEmulator.firestore(app) }

    /** Signs [name] in on this phone, on a new Firestore instance, as a user switch does (M1-14). */
    suspend fun signIn(name: String): String {
        check(session.clear())
        auth.signInWithCredential(GoogleAuthProvider.getCredential(on.googleToken(name), null)).await()
        return checkNotNull(auth.currentUser).uid
    }

    fun tearDown() {
        on.emulatorTest { session.clear() }
        auth.signOut()
    }
}
