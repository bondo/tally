package dk.bjarkebjarke.tally

import android.os.Looper
import com.google.firebase.FirebaseApp
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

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

/**
 * Ends the Firestore instance that [session] answers, and returns once it has stopped and its files are deleted.
 * After a panic it never stops, so the wait has a limit: the panic waiting on the main looper is then thrown, with its
 * cause.
 */
fun closeFirestore(
    session: FirestoreSession = FirestoreSession(),
    limitMs: Long = CLOSE_LIMIT_MS,
) {
    // Its own scope: clear() cannot be cancelled, so the limit is on the wait for it.
    val closing = CoroutineScope(SupervisorJob()).async { session.clear() }
    val closed = runBlocking { withTimeoutOrNull(limitMs) { closing.await() } }
    if (closed == null) shadowOf(Looper.getMainLooper()).idle()
    checkNotNull(closed) { "Firestore did not stop within $limitMs ms (#1295)" }
    closed shouldBe true
}

private const val CLOSE_LIMIT_MS = 10_000L
