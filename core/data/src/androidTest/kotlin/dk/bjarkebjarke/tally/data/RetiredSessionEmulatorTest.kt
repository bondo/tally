package dk.bjarkebjarke.tally.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.firestore.FirebaseFirestore
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.QueuedChange
import dk.bjarkebjarke.tally.domain.list.QueuedChangeStore
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-391

/**
 * M2-391 (#1772): the tests' sessions share the files of their app. A session of a test that has ended must not get an
 * instance on them: it would open them while a later test's clear deletes them (`SQLITE_READONLY_DBMOVED`).
 */
@RunWith(AndroidJUnit4::class)
class RetiredSessionEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun aSessionOfARunningTestGetsItsSharedAppAlsoAfterAClear() {
        on.setUp()
        try {
            val phone2 = SecondPhone(on)
            on.emulatorTest {
                for ((session, app) in listOf(on.session to shared(), phone2.session to second())) {
                    assertEquals(app, session.firestore().app.name)
                    check(session.clear())
                    assertEquals(app, session.firestore().app.name)
                }
            }
        } finally {
            on.tearDown()
        }
    }

    @Test
    fun afterTheTearDownTheFixturesSessionGetsNoInstanceOnTheSharedFiles() {
        on.setUp()
        val session = on.session
        on.tearDown()

        assertNotEquals(shared(), session.firestore().app.name)
        assertFalse("a leftover coroutine can still start", session.settling.isActive)
    }

    @Test
    fun afterTheTearDownASecondPhonesSessionGetsNoInstanceOnTheSharedFiles() {
        on.setUp()
        val session = SecondPhone(on).session
        session.firestore() // it holds the shared instance: the tear-down has to take it away too
        on.tearDown()

        assertNotEquals(second(), session.firestore().app.name)
        assertFalse("a leftover coroutine can still start", session.settling.isActive)
    }

    /** The record's clear runs at the end of the first session's clear, its files just deleted. */
    @Test
    fun whileTheTearDownClearsNoSessionGetsANewInstanceOnTheSharedFiles() {
        val sessions = TestSessions()
        val app = FirebaseEmulator.app(context)
        lateinit var other: FirestoreSession
        var seen: FirebaseFirestore? = null
        val store =
            object : QueuedChangeStore by FakeQueuedChangeStore() {
                override suspend fun update(change: (List<QueuedChange>) -> List<QueuedChange>): Boolean {
                    seen = other.firestore()
                    return true
                }
            }
        val first = sessions.session(app, QueuedRecord(store, CoroutineScope(SupervisorJob())))
        other = sessions.session(app)
        val held = first.firestore()

        runBlocking { withTimeout(WAIT_MS) { sessions.retire() } }

        assertSame(held, seen)
    }

    /**
     * A session holding an older, terminated instance while another holds the live one: its clear deletes the files
     * of both, so the live one has to be terminated before it.
     */
    @Test
    fun theTearDownTerminatesEveryHeldInstanceBeforeItDeletesFiles() {
        val sessions = TestSessions()
        val app = FirebaseEmulator.app(context)
        lateinit var live: FirebaseFirestore
        var stopped: Boolean? = null
        val store =
            object : QueuedChangeStore by FakeQueuedChangeStore() {
                override suspend fun update(change: (List<QueuedChange>) -> List<QueuedChange>): Boolean {
                    stopped = runCatching { live.waitForPendingWrites() }.exceptionOrNull() is IllegalStateException
                    return true
                }
            }
        val first = sessions.session(app, QueuedRecord(store, CoroutineScope(SupervisorJob())))
        val other = sessions.session(app)

        runBlocking {
            withTimeout(WAIT_MS) {
                first.firestore().terminate().await()
                live = other.firestore()
                live.disableNetwork().await() // its client runs, with the files open
                sessions.retire()
            }
        }

        assertEquals("the live client still ran when the first session's files were deleted", true, stopped)
    }

    private fun shared() = FirebaseEmulator.app(context).name

    private fun second() = FirebaseEmulator.secondApp(context).name

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
