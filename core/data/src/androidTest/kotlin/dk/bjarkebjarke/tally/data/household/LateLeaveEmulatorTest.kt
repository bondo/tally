package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.SlowLink
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-156.1.1 HH-05.2 HH-06.5

/**
 * M2-156.1.1 against the Auth and Firestore emulators (`ui` job) with the project's rules: a Leave and a Delete
 * household on a phone whose connection is lost or hangs ([LinkedPhone]), while the person leaves or cleans up on
 * their other device (the fixture's), is in a household again and shares the list again. The phone then
 * changes nothing.
 */
@RunWith(AndroidJUnit4::class)
class LateLeaveEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun aDeleteHouseholdsPageLostWithTheConnectionDoesNotLandAfterAShareWithANewHousehold() =
        lateDeleteHousehold(SlowLink::cut) { _, list -> "/lists/$list" }

    @Test
    fun aDeleteHouseholdsPageStalledOnItsWayIsRefusedAfterAShareWithANewHousehold() =
        lateDeleteHousehold(SlowLink::stall) { _, list -> "/lists/$list" }

    /** What the phone asks before the page is stalled, so its answer is of the new household. */
    @Test
    fun aReadStalledBeforeDeleteHouseholdsPageSendsNoPageAfterAShareWithANewHousehold() =
        lateDeleteHousehold(SlowLink::stall) { ann, _ -> "/users/$ann" }

    private fun lateDeleteHousehold(
        interrupt: SlowLink.() -> Unit,
        text: (ann: String, list: String) -> String,
    ) = on.emulatorTest {
        val ann = on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val list = on.shared()
        on.withLinkedPhone("Ann") { phone ->
            var next = ""
            val deletion =
                phone.interrupted(interrupt, text(ann, list), { households.deleteHousehold(home) }) {
                    assertNull(SelfHealNotices(on.start, on.names, on.appScope).startCheck()) // resumes the deletion
                    next = on.member(on.households.create("Next"))
                    assertEquals(ListSharing.Done, lists.share(list))
                }
            assertEquals(listOf(next), on.fields("lists/$list", "sharedWith")) // still shared
            assertEquals(listOf(next), on.fields("users/$ann", "householdId"))
            assertEquals(Deletion.Deleted, deletion)
        }
    }

    @Test
    fun aLeavesPageLostWithTheConnectionDoesNotLandAfterARejoinAndAShare() =
        lateLeave(SlowLink::cut) { "/lists/${it.list}" }

    @Test
    fun aLeavesPageStalledOnItsWayIsRefusedAfterARejoinAndAShare() = lateLeave(SlowLink::stall) { "/lists/${it.list}" }

    /** What the phone asks before the page is stalled, so its answer is of after the rejoin. */
    @Test
    fun aReadStalledBeforeTheLeavesPageSendsNoPageAfterARejoinAndAShare() =
        lateLeave(SlowLink::stall, afterTheHouseholdRead = true) { "/members/${it.bob}" }

    @Test
    fun aLeavesBatchLostWithTheConnectionDoesNotLandAfterARejoinAndAShare() =
        lateLeave(SlowLink::cut) { "/invites/${it.bobsInvite}" }

    @Test
    fun aLeavesBatchStalledOnItsWayIsRefusedAfterARejoinAndAShare() =
        lateLeave(SlowLink::stall) { "/invites/${it.bobsInvite}" }

    /** The old household's member doc is gone then, as before a rejoin. */
    @Test
    fun aReadStalledBeforeTheLeavesPageSendsNoPageAfterAShareWithANewHousehold() =
        lateLeave(SlowLink::stall, afterTheHouseholdRead = true, intoANewOne = true) { "/members/${it.bob}" }

    private fun lateLeave(
        interrupt: SlowLink.() -> Unit,
        afterTheHouseholdRead: Boolean = false,
        intoANewOne: Boolean = false,
        text: (Home) -> String,
    ) = onBobsPhone { phone, home ->
        var next = home.id
        val leaving =
            phone.interrupted(interrupt, text(home), { households.leave(home.id) }, afterTheHouseholdRead) {
                assertEquals(Leaving.Left, on.households.leave(home.id))
                if (intoANewOne) next = on.member(on.households.create("Next")) else rejoin(home)
                assertEquals(ListSharing.Done, lists.share(home.list))
            }
        assertStillIn(next, home)
        assertEquals(Leaving.Failed, leaving)
    }

    @Test
    fun aRejoinAndAShareRightAfterTheLeavesBatchOutliveItsLastUnshare() =
        onBobsPhone { phone, home ->
            phone.names.onDelete = {
                // after the batch, before the last unshare's query
                rejoin(home)
                assertEquals(ListSharing.Done, lists.share(home.list))
            }
            assertEquals(Leaving.Left, phone.households.leave(home.id))
            assertStillIn(home.id, home)
        }

    @Test
    fun aLeaveThatLosesTheConnectionEndsFailedAndCanBeDoneAgain() =
        onBobsPhone { phone, home ->
            val lost = phone.asItSends("/invites/${home.bobsInvite}") { phone.link.cut() }
            // it does not wait for the connection
            assertEquals(Leaving.Failed, withTimeout(LEAVE_TIMEOUT_MS) { phone.households.leave(home.id) })
            lost.await()
            phone.reconnected()
            assertEquals(listOf(home.id), on.fields("users/${home.bob}", "householdId")) // nothing queued
            assertTrue(on.read("households/${home.id}/members/${home.bob}").exists())

            assertEquals(Leaving.Left, phone.households.leave(home.id))
            assertEquals(listOf(null), on.fields("users/${home.bob}", "householdId"))
            val cached =
                phone.session
                    .firestore()
                    .document("users/${home.bob}")
                    .get(Source.CACHE)
                    .await()
            assertNull(cached["householdId"]) // what the phone's next screen reads
        }

    private class Home(
        val id: String,
        val bob: String,
        val list: String,
        val bobsInvite: String,
        val nextInvite: String,
    )

    /** Bob, a member of Ann's household with one shared list and one invite of his, on his phone and the fixture's. */
    private fun onBobsPhone(block: suspend (LinkedPhone, Home) -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val id = on.member(on.households.create("Home"))
            val (toBob, nextInvite) = List(2) { checkNotNull(on.households.inviteCode(id)) }
            val bob = on.signIn("Bob")
            assertEquals(Membership.Member(id), on.households.join(toBob))
            val home = Home(id, bob, on.shared(), checkNotNull(on.households.inviteCode(id)), nextInvite)
            on.withLinkedPhone("Bob") { block(it, home) }
        }

    /** What [write] ends with when [text], as it leaves the phone, meets [interrupt] until [meanwhile] is over. */
    private suspend fun <T> LinkedPhone.interrupted(
        interrupt: SlowLink.() -> Unit,
        text: String,
        write: suspend LinkedPhone.() -> T,
        afterTheHouseholdRead: Boolean = false,
        meanwhile: suspend () -> Unit,
    ): T =
        coroutineScope {
            val gone = CompletableDeferred<Unit>()
            val arm = {
                link.beforeSending(text) {
                    link.interrupt()
                    gone.complete(Unit)
                }
            }
            if (afterTheHouseholdRead) names.onSave = { arm() } else arm()
            val written = async { write() }
            gone.await()
            meanwhile()
            reconnected()
            written.await()
        }

    private suspend fun rejoin(home: Home) =
        assertEquals(Membership.Member(home.id), on.households.join(home.nextInvite))

    private suspend fun assertStillIn(
        householdId: String,
        home: Home,
    ) {
        assertEquals(listOf(householdId), on.fields("lists/${home.list}", "sharedWith"))
        assertEquals(listOf(householdId), on.fields("users/${home.bob}", "householdId"))
        assertTrue(on.read("households/$householdId/members/${home.bob}").exists())
    }

    /** A new list of the signed-in user, shared with their household. */
    private suspend fun HouseholdsEmulatorFixture.shared(): String {
        val id = (lists.create(ListKind.PLAIN, "Shared") as ListCreation.Created).id
        session.firestore().waitForPendingWrites().await()
        assertEquals(ListSharing.Done, lists.share(id))
        return id
    }

    private companion object {
        const val LEAVE_TIMEOUT_MS = 20_000L
    }
}
