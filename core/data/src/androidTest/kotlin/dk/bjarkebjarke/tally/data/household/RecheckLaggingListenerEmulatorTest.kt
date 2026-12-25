package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-299 HH-06.8

/**
 * M2-299 (#1306) against the Auth and Firestore emulators (`ui` job) with the project's rules: Bob's tablet keeps a
 * listener on `users/{uid}` that has not heard of the clear his phone's OK wrote, when the app comes to the front.
 */
@RunWith(AndroidJUnit4::class)
class RecheckLaggingListenerEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private var clock = 0L

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun aDeletionTheTabletHasNotHeardOfIsNoRemovalWhenTheAppComesToTheFront() = frontAfterThePhonesOk(then = {})

    @Test
    fun aNewHouseholdTheTabletHasNotHeardOfIsNoRemovalWhenTheAppComesToTheFront() =
        frontAfterThePhonesOk(then = { member(households.create("Cabin")) })

    /**
     * Ann deletes the household, Bob's phone says OK and does [then], none of which the tablet's listener hears; the
     * tablet then comes to the front.
     */
    private fun frontAfterThePhonesOk(then: suspend HouseholdsEmulatorFixture.() -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val invite = checkNotNull(on.households.inviteCode(home))
            val bob = on.signIn("Bob")
            assertEquals(Membership.Member(home), on.households.join(invite))
            on.withLinkedPhone("Bob", framed = true) { tablet ->
                val notices = SelfHealNotices(tablet.start, tablet.names, on.appScope, now = { clock })
                assertNull(notices.startCheck())
                val user = tablet.session.firestore().document("users/$bob")
                val heard = CompletableDeferred<Unit>()
                val listening =
                    user.addSnapshotListener(MetadataChanges.INCLUDE) { doc, _ ->
                        if (doc?.metadata?.isFromCache == false) heard.complete(Unit)
                    }
                heard.await()
                tablet.link.loseFromServer("documents/users/$bob")

                on.signIn("Ann")
                on.softDelete(home)
                on.signIn("Bob")
                val phone = SelfHealNotices(on.start, on.names, on.appScope)
                val deleted = checkNotNull(phone.startCheck())
                assertTrue("$deleted", deleted is HouseholdNotice.HouseholdDeleted)
                phone.acknowledge(deleted)
                on.then()
                // the lag: a server read is answered by the listener, which still has the deleted household
                assertEquals(home, user.get(Source.SERVER).await().getString("householdId"))

                clock += SelfHealNotices.RECHECK_INTERVAL_MS
                notices.recheck()
                assertNull(notices.pending().first())
                listening.remove()
            }
        }
}
