package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.domain.household.HouseholdFacts
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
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

// trace: M2-299

/**
 * M2-299 (#1306) against the Auth and Firestore emulators (`ui` job) with the project's rules: Bob's tablet keeps a
 * listener on `users/{uid}` that has not heard of the clear his phone's OK wrote.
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
    fun aDeletionTheTabletHasNotHeardOfIsNoRemovalWhenTheAppComesToTheFront() =
        withBobsTablet { tablet, bob, home ->
            val notices = SelfHealNotices(tablet.start, tablet.names, on.appScope, now = { clock })
            assertNull(notices.startCheck())
            val stale = loseTheClear(tablet, bob, home)
            deleteAndOkOnThePhone(home)

            clock += SelfHealNotices.RECHECK_INTERVAL_MS
            notices.recheck()
            assertNull(notices.pending().first())
            stale.assertStillThere()
            assertEquals(HouseholdFacts.NoHousehold, tablet.start.read(bob)) // an answer, not a failed read
        }

    @Test
    fun aNewHouseholdTheTabletHasNotHeardOfIsNoRemovalWhenTheAppComesToTheFront() =
        withBobsTablet { tablet, bob, home ->
            val notices = SelfHealNotices(tablet.start, tablet.names, on.appScope, now = { clock })
            assertNull(notices.startCheck())
            val stale = loseTheClear(tablet, bob, home)
            deleteAndOkOnThePhone(home)
            on.member(on.households.create("Cabin"))

            clock += SelfHealNotices.RECHECK_INTERVAL_MS
            notices.recheck()
            assertNull(notices.pending().first())
            stale.assertStillThere()
            assertNull(tablet.start.read(bob))
        }

    @Test
    fun okOnADeletionNoticeAfterThePhonesOkEndsItBehindALaggingListener() =
        withBobsTablet { tablet, bob, home ->
            on.signIn("Ann")
            on.softDelete(home)
            on.signIn("Bob")
            val notices = SelfHealNotices(tablet.start, tablet.names, on.appScope)
            tablet.names.save(HouseholdNameCopy(home, "Home")) // as saved while he was a member
            val shown = checkNotNull(notices.startCheck())
            val stale = loseTheClear(tablet, bob, home)
            okOnThePhone()

            notices.acknowledge(shown)
            assertNull(notices.pending().first())
            assertNull(tablet.names.copy())
            stale.assertStillThere()
        }

    @Test
    fun aRealRemovalIsStillToldOnASlowLinkWithAListenerOnTheUsersDoc() =
        withBobsTablet { tablet, bob, home ->
            listen(tablet, bob)
            on.signIn("Ann")
            on.removeMember(home, bob)
            on.signIn("Bob")
            tablet.link.delayMs = ROUND_TRIP_MS

            val notices = SelfHealNotices(tablet.start, tablet.names, on.appScope)
            assertTrue("${notices.startCheck()}", notices.startCheck() is HouseholdNotice.Removed)
        }

    /** Bob a member of Ann's household, on his phone (the fixture's) and on a tablet whose link can lose messages. */
    private fun withBobsTablet(block: suspend (LinkedPhone, String, String) -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val invite = checkNotNull(on.households.inviteCode(home))
            val bob = on.signIn("Bob")
            assertEquals(Membership.Member(home), on.households.join(invite))
            on.withLinkedPhone("Bob", framed = true) { block(it, bob, home) }
        }

    /** The lag: a server read of `users/{uid}` on the tablet is answered by its listener, which still has [home]. */
    private class Stale(
        private val tablet: LinkedPhone,
        private val bob: String,
        private val home: String,
    ) {
        suspend fun assertStillThere() {
            val user = tablet.session.firestore().document("users/$bob")
            assertEquals(home, user.get(Source.SERVER).await().getString("householdId"))
        }
    }

    /** The tablet listens to Bob's `users/{uid}`, and from here on hears no change of it. */
    private suspend fun loseTheClear(
        tablet: LinkedPhone,
        bob: String,
        home: String,
    ): Stale {
        listen(tablet, bob)
        tablet.link.loseFromServer("documents/users/$bob")
        return Stale(tablet, bob, home)
    }

    /** A listener on Bob's `users/{uid}`, as the app keeps one open, once the server has answered it. */
    private suspend fun listen(
        tablet: LinkedPhone,
        bob: String,
    ) {
        val heard = CompletableDeferred<Unit>()
        tablet.session.firestore().document("users/$bob").addSnapshotListener(MetadataChanges.INCLUDE) { doc, _ ->
            if (doc?.metadata?.isFromCache == false) heard.complete(Unit)
        }
        heard.await()
    }

    /** Ann deletes [home] and Bob says OK on his phone. */
    private suspend fun deleteAndOkOnThePhone(home: String) {
        on.signIn("Ann")
        on.softDelete(home)
        on.signIn("Bob")
        okOnThePhone()
    }

    private suspend fun okOnThePhone() {
        val phone = SelfHealNotices(on.start, on.names, on.appScope)
        val deleted = checkNotNull(phone.startCheck())
        assertTrue("$deleted", deleted is HouseholdNotice.HouseholdDeleted)
        phone.acknowledge(deleted)
    }

    private companion object {
        /**
         * The check reads within 5 s: the member doc and the household are two round trips, so a confirm that also
         * commits (two more) does not fit, and one that only reads does, with over a second to spare.
         */
        const val ROUND_TRIP_MS = 1_300L
    }
}
