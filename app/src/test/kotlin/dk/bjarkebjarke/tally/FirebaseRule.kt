package dk.bjarkebjarke.tally

import com.google.firebase.FirebaseApp
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment

/**
 * Starts Firebase for a test whose application does not (the Hilt test application), as TallyApplication does, and ends
 * the Firestore instance the test used (#1295). The default FirebaseApp lasts as long as the test JVM and keeps the
 * first test's database file, so a client left running, or one still stopping, meets the next one on that file:
 * "database is locked", thrown as "Internal error in Cloud Firestore" in whichever test then runs. Order it outside a
 * rule that starts the activity, so the activity is gone first.
 */
class FirebaseRule : ExternalResource() {
    override fun before() {
        FirebaseApp.initializeApp(RuntimeEnvironment.getApplication())
    }

    override fun after() = closeFirestore()
}

/** Ends the Firestore instance that [session] answers, and returns once it has stopped and its files are deleted. */
fun closeFirestore(session: FirestoreSession = FirestoreSession()) {
    runBlocking { session.clear() } shouldBe true
}
