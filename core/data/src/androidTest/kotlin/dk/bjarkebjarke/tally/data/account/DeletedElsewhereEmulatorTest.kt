package dk.bjarkebjarke.tally.data.account

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseUser
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-315.1 AUTH-04.1

/**
 * M2-315.1 (review H-04 on #1207) against the Auth and Firestore emulators (`ui` job): an account deleted on the phone
 * while a tablet is signed in to it. The name gate must not ask the tablet's user for a name, which would store a new
 * users doc for an account nobody can sign in to: the tablet is signed out instead.
 */
@RunWith(AndroidJUnit4::class)
class DeletedElsewhereEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val tablet by lazy { SecondPhone(on) }
    private val deletion by lazy { FirebaseAccountDeletion(on.auth, on.session) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        tablet.tearDown()
        on.tearDown()
    }

    @Test
    fun anAccountDeletedOnThePhoneSignsTheTabletOutBeforeTheNameStep() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            tablet.signIn("Ann")
            val gate = FirestoreNameState(tablet.session, tablet.auth)
            assertEquals(true, gate.saved().first())

            assertTrue(deletion.deleteUserDoc(ann))
            assertEquals(DeletionAnswer.Done, deletion.deleteAuthUser())

            assertEquals(false, gate.saved().first { !it })
            assertNull(tablet.auth.currentUser)
        }

    /** The deletion takes the users doc first: a tablet in use can ask before the account itself is gone. */
    @Test
    fun aTabletInUseThatAskedBetweenTheTwoDeletesIsSignedOutToo() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            tablet.signIn("Ann")
            val followed = MutableStateFlow<Boolean?>(null)
            val following = launch { FirestoreNameState(tablet.session, tablet.auth).saved().collect(followed) }
            assertTrue(deletion.deleteUserDoc(ann))
            followed.first { it == false } // it has asked once, and the account was there
            assertEquals(false, FirestoreNameState(tablet.session, tablet.auth).saved().first { !it })
            assertEquals(ann, tablet.auth.currentUser?.uid) // the account is there still

            assertEquals(DeletionAnswer.Done, deletion.deleteAuthUser())

            // Into the test's timeout when it is never asked again.
            while (tablet.auth.currentUser != null) delay(POLL_MS)
            following.cancel()
        }

    /** The name step can still be open when the account goes: a save then must not put a users doc back. */
    @Test
    fun aNameSavedAfterTheAccountWasDeletedElsewhereStoresNoUsersDoc() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            tablet.signIn("Ann")
            assertTrue(deletion.deleteUserDoc(ann))
            assertEquals(DeletionAnswer.Done, deletion.deleteAuthUser())

            FirestoreProfileRepository(tablet.session, tablet.auth).saveName("Ann")

            assertNull(tablet.auth.currentUser)
            assertFalse(EmulatorAdminReads.exists("users/$ann"))
        }

    @Test
    fun anAccountThatIsThereGetsTheNameStepAndStaysSignedIn() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            assertTrue(deletion.deleteUserDoc(ann))
            val gate = FirestoreNameState(on.session, on.auth)
            assertEquals(false, gate.saved().first { !it })
            assertEquals(ann, on.auth.currentUser?.uid)
        }

    /** With no answer about the account, or none in time, the gate goes on as before: the name step. */
    @Test
    fun withNoAnswerAboutTheAccountTheNameStepComesAndTheUserStaysSignedIn() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            assertTrue(deletion.deleteUserDoc(ann))
            val answers =
                listOf<suspend (FirebaseUser) -> Unit>(
                    { throw FirebaseNetworkException("offline") },
                    { awaitCancellation() },
                )
            for (answer in answers) {
                var asked = 0
                val gate =
                    FirestoreNameState(on.session, on.auth) { user ->
                        asked++
                        answer(user)
                    }
                assertEquals(false, gate.saved().first { !it })
                assertEquals(1, asked)
                assertEquals(ann, on.auth.currentUser?.uid)
            }
        }

    @Test
    fun aSavedNameAsksNothingAboutTheAccount() =
        on.emulatorTest {
            on.signIn("Ann")
            val gate = FirestoreNameState(on.session, on.auth) { error("asked") }
            assertEquals(true, gate.saved().first())
        }

    private companion object {
        const val POLL_MS = 100L
    }
}
