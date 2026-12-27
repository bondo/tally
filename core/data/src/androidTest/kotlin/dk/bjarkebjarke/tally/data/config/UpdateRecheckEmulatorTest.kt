package dk.bjarkebjarke.tally.data.config

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.TestSessions
import dk.bjarkebjarke.tally.domain.config.MinVersionGate
import dk.bjarkebjarke.tally.domain.config.MinVersionStore
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-79.2 SYNC-02.6

/**
 * M2-79.2 (V4 of docs/TESTING.md section 10) against the Firestore emulator (`ui` job) with the project's own rules:
 * the update gate, rechecked, reads `config/app` on the server again at an ask and not otherwise. The minimum is
 * raised through the emulator's admin REST after the first read, not through this client, so its cache still holds the
 * old minimum: only a read that reaches the server can give the second answer.
 */
@RunWith(AndroidJUnit4::class)
class UpdateRecheckEmulatorTest {
    private lateinit var app: FirebaseApp
    private val sessions = TestSessions()
    private lateinit var rechecks: UpdateRechecks
    private lateinit var answers: Channel<Boolean>

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        app = FirebaseEmulator.app(InstrumentationRegistry.getInstrumentation().targetContext)
        FirebaseAuth.getInstance(app).signOut()
        FirebaseEmulator.restoreProjectRules()
        setConfig(INSTALLED)
        rechecks = UpdateRechecks()
        answers = Channel(Channel.UNLIMITED)
    }

    @After
    fun tearDown() {
        runBlocking { withTimeout(WAIT_MS) { sessions.retire() } }
        if (::app.isInitialized) deleteConfig()
        FirebaseEmulator.restoreProjectRules()
    }

    /** Written by the emulator's admin REST, past this client's cache, as the owner raises it elsewhere. */
    private fun setConfig(minVersionCode: Long) =
        EmulatorRest.seedFields("config/app", mapOf("minVersionCode" to minVersionCode))

    private fun deleteConfig() =
        runBlocking {
            FirebaseEmulator.loadAllowAllRules()
            FirebaseEmulator
                .firestore(app)
                .document("config/app")
                .delete()
                .await()
            FirebaseEmulator.restoreProjectRules()
        }

    /** Collects the rechecked gate (real remote, in-memory store) into [answers] while [body] runs. */
    private fun whileCollecting(body: suspend (MemoryStore) -> Unit) =
        runBlocking {
            val store = MemoryStore()
            val gate =
                rechecks.rechecked(
                    MinVersionGate(
                        FirestoreMinVersionRemote(sessions.session(app)),
                        store,
                        INSTALLED,
                    ),
                )
            val collecting = launch { gate.updateRequired().collect { answers.send(it) } }
            try {
                body(store)
            } finally {
                collecting.cancel()
            }
        }

    @Test
    fun anAskReadsTheRaisedMinimumFromTheServer() {
        whileCollecting { store ->
            assertEquals(false, withTimeout(WAIT_MS) { answers.receive() })
            // M2-45: that answer is the stored minimum's; raise the live one only once the server read is saved.
            withTimeout(WAIT_MS) { store.saved.await() }

            setConfig(INSTALLED + 1)
            rechecks.ask()

            assertEquals(true, withTimeout(WAIT_MS) { answers.receive() })
        }
    }

    @Test
    fun withNoAskTheRaisedMinimumIsNotRead() {
        whileCollecting { store ->
            assertEquals(false, withTimeout(WAIT_MS) { answers.receive() })
            withTimeout(WAIT_MS) { store.saved.await() }

            setConfig(INSTALLED + 1)

            assertNull(withTimeoutOrNull(QUIET_MS) { answers.receive() })
        }
    }
}

private class MemoryStore : MinVersionStore {
    private var kept: Long? = null

    /** Completes at the first save: a successful read of the live minimum has ended. */
    val saved = CompletableDeferred<Unit>()

    override suspend fun last(): Long? = kept

    override suspend fun save(minVersionCode: Long?) {
        kept = minVersionCode
        saved.complete(Unit)
    }
}

private const val INSTALLED = 10L
private const val WAIT_MS = 10_000L
private const val QUIET_MS = 1_500L
