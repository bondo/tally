package dk.bjarkebjarke.tally.data.household

import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.core.Transaction
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.testing.android.SlowLink
import dk.bjarkebjarke.tally.trace.AndroidSectionTracer
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertTrue
import java.util.concurrent.ThreadPoolExecutor

/** A user's phone behind [link] (M2-156.1); their other device is the fixture's. */
internal class LinkedPhone(
    val link: SlowLink,
    val session: FirestoreSession,
    val auth: FirebaseAuth,
) {
    val names = HouseholdsEmulatorFixture.MemoryNameStore()
    val households = FirestoreHouseholds(session, auth, names)
    val start = FirestoreHouseholdStart(session, auth, names, AndroidSectionTracer)

    /**
     * Runs [change] once, on another device, as the phone sends [text] and before the server gets it. Await the answer:
     * it throws what [change] threw, and hangs into the test's timeout when [text] was never sent.
     * One at a time: a second call replaces one that still waits, so register the next one inside [change].
     */
    fun asItSends(
        text: String,
        change: suspend () -> Unit,
    ) = link.beforeSending(text) { runBlocking { withTimeout(CHANGE_TIMEOUT_MS) { change() } } }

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

/**
 * [block] with a [LinkedPhone] signed in as [name], whom the fixture signed in before; [framed] as [SlowLink]'s.
 * At the end the connection is lost first, so a transaction of the phone that still reads fails and leaves its thread
 * while the phone's instance is there to hear of it; only then is the instance terminated (M2-405, #1895).
 */
internal suspend fun HouseholdsEmulatorFixture.withLinkedPhone(
    name: String,
    framed: Boolean = false,
    block: suspend (LinkedPhone) -> Unit,
) = SlowLink(FirebaseEmulator.HOST, FirebaseEmulator.FIRESTORE_PORT, delayMs = 0, framed).use { link ->
    val app = FirebaseEmulator.slowApp(InstrumentationRegistry.getInstrumentation().targetContext, link.localPort)
    val auth = FirebaseAuth.getInstance(app)
    auth.signInWithCredential(GoogleAuthProvider.getCredential(googleToken(name), null)).await()
    val phone = LinkedPhone(link, FirestoreSession { FirebaseFirestore.getInstance(app) }, auth)
    val before = transactionsTaken()
    val run = runCatching { block(phone) }
    // also after the test's time limit, which cancels the block
    withContext(NonCancellable) {
        link.cut()
        val freed = runCatching { awaitTransactions(before) }
        phone.session.clear()
        auth.signOut()
        run.exceptionOrNull()?.let { failure -> freed.exceptionOrNull()?.let(failure::addSuppressed) }
        run.getOrThrow()
        freed.getOrThrow()
    }
}

/** The library's one pool (27.3.0), on which the transaction functions of all instances of the process run. */
internal fun transactionPool() = Transaction.getDefaultExecutor() as ThreadPoolExecutor

/**
 * The transactions that have a thread of [transactionPool] or wait for one. One between two of its attempts has neither
 * and is not counted. The count is of the whole process: one of another device that ends meanwhile can hide one.
 */
private fun transactionsTaken() = transactionPool().run { activeCount + queue.size }

/** Waits till no more are taken than [before]; a failure here names the test whose phone holds one. */
private suspend fun awaitTransactions(before: Int) {
    val free =
        withTimeoutOrNull(TRANSACTIONS_END_MS) {
            while (transactionsTaken() > before) delay(TRANSACTIONS_POLL_MS)
        }
    checkNotNull(free) { "${transactionsTaken()} transactions on the pool, $before before the phone" }
}

private const val TRANSACTIONS_END_MS = 15_000L
private const val TRANSACTIONS_POLL_MS = 20L
