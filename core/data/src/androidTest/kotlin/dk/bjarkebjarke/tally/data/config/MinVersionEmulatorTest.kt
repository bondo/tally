package dk.bjarkebjarke.tally.data.config

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.TestSessions
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M1-82 START-01.1
// trace: M2-372.3.1

/**
 * M1-82 against the Firestore emulator (`ui` job) with the project's own rules: `config/app` is readable signed out
 * (START-01). Documents are written with the allow-all rules, then read back under the project's rules.
 */
@RunWith(AndroidJUnit4::class)
class MinVersionEmulatorTest {
    private lateinit var app: FirebaseApp
    private lateinit var session: FirestoreSession
    private val sessions = TestSessions()
    private lateinit var remote: FirestoreMinVersionRemote

    @Before
    fun setUp() {
        EmulatorRest.requireRunning()
        app = FirebaseEmulator.app(InstrumentationRegistry.getInstrumentation().targetContext)
        FirebaseAuth.getInstance(app).signOut()
        session = sessions.session(app)
        remote = FirestoreMinVersionRemote(session)
        FirebaseEmulator.restoreProjectRules()
        setConfig(null)
    }

    @After
    fun tearDown() {
        if (::app.isInitialized) setConfig(null)
        FirebaseEmulator.restoreProjectRules()
        runBlocking { withTimeout(WAIT_MS) { sessions.retire() } }
    }

    /** Writes (or, with null, deletes) `config/app` under allow-all rules, then puts the project's rules back. */
    private fun setConfig(fields: Map<String, Any>?) =
        runBlocking {
            FirebaseEmulator.loadAllowAllRules()
            val doc = FirebaseEmulator.firestore(app).document("config/app")
            if (fields == null) doc.delete().await() else doc.set(fields).await()
            FirebaseEmulator.restoreProjectRules()
        }

    private fun fetch() = runBlocking { remote.fetch() }

    @Test
    fun theMinimumIsReadSignedOutUnderTheProjectRules() {
        setConfig(mapOf("minVersionCode" to 42L))

        assertEquals(Result.success(42L), fetch())
    }

    @Test
    fun aMissingDocumentIsSuccessOfNull() {
        val result = fetch()

        assertTrue(result.isSuccess)
        assertNull(result.getOrNull())
    }

    @Test
    fun aMissingFieldIsSuccessOfNull() {
        setConfig(mapOf("schemaVersion" to 1L))

        val result = fetch()

        assertTrue(result.isSuccess)
        assertNull(result.getOrNull())
    }

    @Test
    fun aFieldThatIsNotANumberIsAFailureNotAThrow() {
        setConfig(mapOf("minVersionCode" to "high"))

        assertTrue(fetch().isFailure)
    }

    @Test
    fun aReadOnTheInstanceAClearTerminatesAnswersFromTheNewInstance() {
        setConfig(mapOf("minVersionCode" to 42L))

        val result =
            runBlocking {
                // The instance the session holds, terminated as while a clear runs and firestore() still answers it.
                session.firestore().terminate().await()
                val fetching = async { remote.fetch() }
                yield() // the read starts on the terminated instance
                session.clear() // the clear ends: the session drops the instance (#407)
                withTimeout(WAIT_MS) { fetching.await() }
            }

        assertEquals(Result.success(42L), result)
    }

    @Test
    fun theMinimumIsReadOnceThereIsRoomOnAFullPhone() {
        setConfig(mapOf("minVersionCode" to 42L))
        sessions.freeSpace = { FreeSpace.LEAST - 1 }
        assertTrue(fetch().isFailure)

        sessions.freeSpace = { FreeSpace.LEAST }
        assertEquals(Result.success(42L), fetch())
    }
}

private const val WAIT_MS = 4_000L
