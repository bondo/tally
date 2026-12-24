package dk.bjarkebjarke.tally.data.household

import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.SlowLink
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.trace.AndroidSectionTracer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue

/** A user's phone behind [link] (M2-156.1); their other device is the fixture's. */
internal class LinkedPhone(
    val link: SlowLink,
    val session: FirestoreSession,
    auth: FirebaseAuth,
) {
    val names = HouseholdsEmulatorFixture.MemoryNameStore()
    val households = FirestoreHouseholds(session, auth, names)
    val start = FirestoreHouseholdStart(session, auth, names, AndroidSectionTracer)

    /**
     * Runs [change] once, on another device, as the phone sends [text] and before the server gets it. Await the answer:
     * it throws what [change] threw, and hangs into the test's timeout when [text] was never sent.
     */
    fun asItSends(
        text: String,
        change: suspend () -> Unit,
    ): CompletableDeferred<Unit> {
        val changed = CompletableDeferred<Unit>()
        link.beforeSending(text) {
            changed.completeWith(runCatching { runBlocking { withTimeout(CHANGE_TIMEOUT_MS) { change() } } })
        }
        return changed
    }

    /** The connection is back, and what the phone had queued was sent. */
    suspend fun reconnected() {
        link.restore()
        while (!online()) delay(RETRY_MS)
        assertTrue(session.awaitPendingWrites())
    }

    private suspend fun online() =
        try {
            val user = checkNotNull(start.signedInUid())
            started { session.firestore().document("users/$user").get(Source.SERVER) }.await().exists()
        } catch (expected: FirebaseFirestoreException) {
            false
        }

    private companion object {
        const val RETRY_MS = 200L
        const val CHANGE_TIMEOUT_MS = 15_000L
    }
}

/** [block] with a [LinkedPhone] signed in as [name], whom the fixture signed in before. */
internal suspend fun HouseholdsEmulatorFixture.withLinkedPhone(
    name: String,
    block: suspend (LinkedPhone) -> Unit,
) = SlowLink(FirebaseEmulator.HOST, FirebaseEmulator.FIRESTORE_PORT, delayMs = 0).use { link ->
    val app = FirebaseEmulator.slowApp(InstrumentationRegistry.getInstrumentation().targetContext, link.localPort)
    val auth = FirebaseAuth.getInstance(app)
    auth.signInWithCredential(GoogleAuthProvider.getCredential(googleToken(name), null)).await()
    val phone = LinkedPhone(link, FirestoreSession { FirebaseFirestore.getInstance(app) }, auth)
    try {
        block(phone)
    } finally {
        phone.session.clear()
        auth.signOut()
    }
}
