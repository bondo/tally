package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-145

/**
 * M2-145 (#1258): [ItemAdd.Failed] does not say why, so the failure of a test's add says what the add had to go on:
 * the signed-in user and the phone's copy of the list, or why the copy was not read.
 */
@RunWith(AndroidJUnit4::class)
class AddReportEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy {
        FirestoreLists(
            on.session,
            on.auth,
            FirestoreCurrentMembership(on.session, on.auth),
        ) {}
    }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private val db get() = on.session.firestore()

    private suspend fun list(): String {
        on.signIn("Ann")
        return (lists.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
    }

    private suspend fun report(id: String) = addReport(ItemAdd.Failed, on.session, on.auth, id)

    private fun assertContains(
        message: String,
        vararg parts: String,
    ) = parts.forEach { assertTrue("missing \"$it\" in: $message", message.contains(it)) }

    @Test
    fun aListTheCopyHoldsIsReportedWithItsFields() =
        on.emulatorTest {
            val id = list()
            db.waitForPendingWrites().await()
            db.document("lists/$id").get(Source.SERVER).await()
            assertContains(report(id), "Failed", "signed in: true", "copy: kind=PLAIN, name=Films, deleting=null")
        }

    @Test
    fun aCopyThatShowsTheDeleteFlagIsReportedAsDeleting() =
        on.emulatorTest {
            val id = list()
            db.disableNetwork().await()
            db.document("lists/$id").update(mapOf("deleting" to true))
            assertContains(report(id), "deleting=true", "pending writes: true")
        }

    @Test
    fun aListTheCopyDoesNotHoldIsReportedWithTheReadsError() =
        on.emulatorTest {
            on.signIn("Ann")
            assertContains(report("never-read"), "copy: not read: UNAVAILABLE")
        }

    @Test
    fun aListTheCopyKnowsAsGoneIsReportedAsNoSuchList() =
        on.emulatorTest {
            val id = list()
            db.disableNetwork().await()
            db.document("lists/$id").delete()
            assertContains(report(id), "copy: no such list")
        }

    @Test
    fun aTerminatedInstanceAndNoUserAreReported() =
        on.emulatorTest {
            val id = list()
            db.terminate().await()
            on.auth.signOut()
            assertContains(report(id), "signed in: false", "copy: not read: ABORTED")
        }
}
