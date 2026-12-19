package dk.bjarkebjarke.tally.data.config

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.config.MinVersionGate
import dk.bjarkebjarke.tally.domain.config.MinVersionStore
import dk.bjarkebjarke.tally.domain.start.UpdateRechecks
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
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
 * raised on the server after the first read, so an answer from an earlier read or a cache cannot pass for the second.
 */
@RunWith(AndroidJUnit4::class)
class UpdateRecheckEmulatorTest {
    private lateinit var app: FirebaseApp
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
        if (::app.isInitialized) setConfig(null)
        FirebaseEmulator.restoreProjectRules()
    }

    private fun setConfig(minVersionCode: Long?) = runBlocking { writeConfig(minVersionCode) }

    /** Writes (or, with null, deletes) the minimum in `config/app` under allow-all rules, then the project's again. */
    private suspend fun writeConfig(minVersionCode: Long?) {
        FirebaseEmulator.loadAllowAllRules()
        val doc = FirebaseEmulator.firestore(app).document("config/app")
        if (minVersionCode == null) {
            doc.delete().await()
        } else {
            doc.set(mapOf("minVersionCode" to minVersionCode)).await()
        }
        FirebaseEmulator.restoreProjectRules()
    }

    /** Collects the rechecked gate (real remote, in-memory store) into [answers] while [body] runs. */
    private fun whileCollecting(body: suspend () -> Unit) =
        runBlocking {
            val gate =
                rechecks.rechecked(
                    MinVersionGate(
                        FirestoreMinVersionRemote(FirestoreSession { FirebaseEmulator.firestore(app) }),
                        MemoryStore(),
                        INSTALLED,
                    ),
                )
            val collecting = launch { gate.updateRequired().collect { answers.send(it) } }
            try {
                body()
            } finally {
                collecting.cancel()
            }
        }

    @Test
    fun anAskReadsTheRaisedMinimumFromTheServer() {
        whileCollecting {
            assertEquals(false, withTimeout(WAIT_MS) { answers.receive() })

            writeConfig(INSTALLED + 1)
            rechecks.ask()

            assertEquals(true, withTimeout(WAIT_MS) { answers.receive() })
        }
    }

    @Test
    fun withNoAskTheRaisedMinimumIsNotRead() {
        whileCollecting {
            assertEquals(false, withTimeout(WAIT_MS) { answers.receive() })

            writeConfig(INSTALLED + 1)

            assertNull(withTimeoutOrNull(QUIET_MS) { answers.receive() })
        }
    }
}

private class MemoryStore : MinVersionStore {
    private var kept: Long? = null

    override suspend fun last(): Long? = kept

    override suspend fun save(minVersionCode: Long?) {
        kept = minVersionCode
    }
}

private const val INSTALLED = 10L
private const val WAIT_MS = 10_000L
private const val QUIET_MS = 1_500L
