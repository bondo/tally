package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.domain.list.Archiving
import dk.bjarkebjarke.tally.domain.list.Pinning
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-414 SYNC-01.8 AUTH-03.3

/**
 * M2-414 against the Auth and Firestore emulators (`ui` job): a pin or an archive writes only `users/{uid}`, whose
 * listeners report it as unsent, for the sign that changes wait and for the sign-out question.
 */
@RunWith(AndroidJUnit4::class)
class UsersDocUnsentEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val pins by lazy { FirestorePinnedLists(on.session, on.auth) }
    private val archive by lazy { FirestoreArchivedLists(on.session, on.auth) }
    private val db get() = on.session.firestore()
    private val list = "a".repeat(20)

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** Waits for the server and then for the listener to hear of it. */
    private suspend fun sendAll() {
        db.enableNetwork().await()
        db.waitForPendingWrites().await()
        on.session.updates().first { !it }
    }

    @Test
    fun aPinNotSentIsAnUnsentChangeTurnsOverdueAndIsNoLongerOnceSent() =
        on.emulatorTest {
            on.signIn("Ann")
            val following = pins.pinned().launchIn(this)
            try {
                pins.pinned().first()
                db.disableNetwork().await()
                assertEquals(Pinning.Sent, pins.pin(list))
                assertTrue(on.session.updates().first { it })
                assertTrue(on.session.unsentChangesSeen())
                assertTrue(on.session.overdue.first { it })
                sendAll()
                assertFalse(on.session.overdue.first { !it })
                assertFalse(on.session.unsentChangesSeen())
                db.disableNetwork().await()
                assertEquals(Pinning.Sent, pins.unpin(list))
                assertTrue(on.session.updates().first { it })
                sendAll()
            } finally {
                following.cancel()
            }
        }

    @Test
    fun anArchiveNotSentIsAnUnsentChange() =
        on.emulatorTest {
            on.signIn("Ann")
            val following = archive.archived().launchIn(this)
            try {
                archive.archived().first()
                db.disableNetwork().await()
                assertEquals(Archiving.Sent, archive.archive(list))
                assertTrue(on.session.updates().first { it })
                assertTrue(on.session.unsentChangesSeen())
                sendAll()
                assertFalse(on.session.unsentChangesSeen())
                db.disableNetwork().await()
                assertEquals(Archiving.Sent, archive.unarchive(list))
                assertTrue(on.session.updates().first { it })
                sendAll()
            } finally {
                following.cancel()
            }
        }

    @Test
    fun followingMyDocOfflineWithNoWriteReportsNothingUnsent() =
        on.emulatorTest {
            on.signIn("Ann")
            val following = pins.pinned().launchIn(this)
            try {
                pins.pinned().first()
                db.disableNetwork().await()
                pins.pinned().first() // a listener of its own, which reports the cached doc
                assertFalse(on.session.unsentChangesSeen())
            } finally {
                following.cancel()
            }
        }

    @Test
    fun aPinStillNotSentCountsAfterItsListenerHasGone() =
        on.emulatorTest {
            on.signIn("Ann")
            val following = pins.pinned().launchIn(this)
            pins.pinned().first()
            db.disableNetwork().await()
            assertEquals(Pinning.Sent, pins.pin(list))
            on.session.updates().first { it }
            following.cancel()
            following.join()
            assertTrue(on.session.unsentChangesSeen())
            sendAll()
            assertFalse(on.session.unsentChangesSeen())
        }
}
