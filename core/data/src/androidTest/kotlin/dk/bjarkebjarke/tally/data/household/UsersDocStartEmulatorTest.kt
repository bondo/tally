package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.account.FirestoreNameState
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.CurrentUser
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M1-39.5

/**
 * #609 and the cache after a create or join (R1-02), through the real listeners: [FirestoreCurrentMembership] and
 * [FirestoreNameState] over the users doc.
 */
@RunWith(AndroidJUnit4::class)
class UsersDocStartEmulatorTest {
    private val on = HouseholdsEmulatorTest()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun anOfflineFirstStartWithNothingCachedGivesNoDocAfterTheWaitAndNotNever() =
        on.emulatorTest {
            val uid = on.signIn("Ann")
            val offline =
                FirestoreSession {
                    FirebaseEmulator.unreachableFirestore(InstrumentationRegistry.getInstrumentation().targetContext)
                }
            val started = System.currentTimeMillis()
            assertEquals(CurrentUser(uid, null), FirestoreCurrentMembership(offline, on.auth).current().first())
            val waited = System.currentTimeMillis() - started
            assertTrue("gave the cached absence at once ($waited ms)", waited >= OFFLINE_FIRST_START_MS - MARGIN_MS)
            assertEquals(false, FirestoreNameState(offline, on.auth).saved().first())
        }

    @Test
    fun anOnlineFirstStartWithNothingCachedGivesTheServersDocNeverAnAbsenceFirst() =
        on.emulatorTest {
            val uid = on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            check(on.session.clear()) // nothing cached for the doc
            assertEquals(CurrentUser(uid, home), FirestoreCurrentMembership(on.session, on.auth).current().first())
        }

    @Test
    fun anOnlineFirstStartWhereTheServerHasNoDocGivesNoNameAtOnceNotAfterTheWait() =
        on.emulatorTest {
            val uid = on.signIn("Ann")
            on.session
                .firestore()
                .document("users/$uid")
                .delete()
                .await() // allowed with no household
            check(on.session.clear()) // nothing cached for the doc
            val started = System.currentTimeMillis()
            assertEquals(false, FirestoreNameState(on.session, on.auth).saved().first())
            val waited = System.currentTimeMillis() - started
            assertTrue("waited $waited ms for a server-confirmed absence", waited < OFFLINE_FIRST_START_MS / 2)
        }

    @Test
    fun aCreateAndAJoinLeaveTheCachedUsersDocWithTheHouseholdAtOnce() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            assertEquals(CurrentUser(ann, home), FirestoreCurrentMembership(on.session, on.auth).current().first())
            val code = checkNotNull(on.households.inviteCode(home))
            val bob = on.signIn("Bob")
            on.member(on.households.join(code))
            assertEquals(CurrentUser(bob, home), FirestoreCurrentMembership(on.session, on.auth).current().first())
        }

    private companion object {
        const val MARGIN_MS = 500L
    }
}
