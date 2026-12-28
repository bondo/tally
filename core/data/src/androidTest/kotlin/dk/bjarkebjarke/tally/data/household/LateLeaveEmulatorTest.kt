package dk.bjarkebjarke.tally.data.household

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.list.FirestoreLists
import dk.bjarkebjarke.tally.domain.household.Deletion
import dk.bjarkebjarke.tally.domain.household.Leaving
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.testing.android.HeldDocument
import dk.bjarkebjarke.tally.testing.android.SlowLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.completeWith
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

// trace: M2-156.1.1

/**
 * M2-156.1.1 against the Auth and Firestore emulators (`ui` job) with the project's rules: a Leave and a Delete
 * household on a phone whose connection is lost or hangs ([LinkedPhone]) change nothing once the person left or cleaned
 * up on their other device (the fixture's), is in a household again and shared the list again.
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

    /** What the phone asks before the page is stalled, here and below, so its answer is of after the share. */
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
    fun aDeleteHouseholdThatLosesTheConnectionAtItsClearEndsWhenTheAppIsBackAtTheFront() =
        lostDeleteHousehold { ann -> "/users/$ann" } // the read the clear begins with; no list, so no page before it

    @Test
    fun aDeleteHouseholdThatLosesTheConnectionAtItsPageEndsWhenTheAppIsBackAtTheFront() {
        var list = ""
        lostDeleteHousehold(prepare = { list = on.shared() }, after = {
            assertEquals(listOf(null), on.fields("lists/$list", "sharedWith"))
        }) { "/lists/$list" }
    }

    /** The deletion does not wait for the connection and nothing is queued; the same process finishes it (S1-01). */
    private fun lostDeleteHousehold(
        prepare: suspend () -> Unit = {},
        after: suspend () -> Unit = {},
        text: (ann: String) -> String,
    ) = on.emulatorTest {
        val ann = on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        prepare()
        on.withLinkedPhone("Ann") { phone ->
            var clock = 0L
            val notices = SelfHealNotices(phone.start, phone.names, on.appScope, now = { clock })
            assertNull(notices.startCheck())
            val lost = phone.asItSends(text(ann)) { phone.link.cut() }
            assertEquals(Deletion.Deleted, withTimeout(LEAVE_TIMEOUT_MS) { phone.households.deleteHousehold(home) })
            lost.await()
            phone.reconnected()
            assertEquals(listOf(home), on.fields("users/$ann", "householdId"))

            clock += SelfHealNotices.RECHECK_INTERVAL_MS
            notices.recheck()
            assertEquals(listOf(null), on.fields("users/$ann", "householdId"))
            assertNull(phone.names.copy())
            after()
            on.member(phone.households.create("Next"))
        }
    }

    /** What the phone's next screen reads: a transaction does not write the phone's own copy (R1-05, R1-07). */
    @Test
    fun aDeleteHouseholdEndsInThePhonesOwnCopyToo() =
        on.emulatorTest {
            val ann = on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val shared = on.shared()
            on.withLinkedPhone("Ann") { phone ->
                val (user, list) = listOf("users/$ann", "lists/$shared").map(phone.session.firestore()::document)
                assertEquals(home, user.get(Source.SERVER).await()["householdId"])
                assertEquals(home, list.get(Source.SERVER).await()["sharedWith"])

                assertEquals(Deletion.Deleted, phone.households.deleteHousehold(home))
                val (copy, listCopy) = listOf(user, list).map { it.get(Source.CACHE).await() }
                assertEquals(listOf("Ann", null), listOf(copy["name"], copy["householdId"]))
                assertEquals(listOf("Shared", null), listOf(listCopy["name"], listCopy["sharedWith"]))
            }
        }

    @Test
    fun aLeavesPageLostWithTheConnectionDoesNotLandAfterARejoinAndAShare() =
        lateLeave(SlowLink::cut) { "/lists/${it.list}" }

    @Test
    fun aLeavesPageStalledOnItsWayIsRefusedAfterARejoinAndAShare() = lateLeave(SlowLink::stall) { "/lists/${it.list}" }

    @Test
    fun aReadStalledBeforeTheLeavesPageSendsNoPageAfterARejoinAndAShare() =
        lateLeave(SlowLink::stall, afterTheHouseholdRead = true) { "/users/${it.bob}" }

    @Test
    fun aLeavesBatchLostWithTheConnectionDoesNotLandAfterARejoinAndAShare() =
        lateLeave(SlowLink::cut) { "/invites/${it.bobsInvite}" }

    @Test
    fun aLeavesBatchStalledOnItsWayIsRefusedAfterARejoinAndAShare() =
        lateLeave(SlowLink::stall) { "/invites/${it.bobsInvite}" }

    /** The old household's member doc is gone then, as before a rejoin: only the users doc names the new one. */
    @Test
    fun aReadStalledBeforeTheLeavesPageSendsNoPageAfterAShareWithANewHousehold() =
        lateLeave(SlowLink::stall, afterTheHouseholdRead = true, intoANewOne = true) { "/users/${it.bob}" }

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
            assertEquals(Leaving.Failed, withTimeout(LEAVE_TIMEOUT_MS) { phone.households.leave(home.id) })
            lost.await() // the Leave did not wait for the connection
            phone.reconnected()
            assertEquals(listOf(home.id), on.fields("users/${home.bob}", "householdId")) // nothing queued
            assertTrue(on.read("households/${home.id}/members/${home.bob}").exists())

            assertEquals(Leaving.Left, phone.households.leave(home.id))
            assertEquals(listOf(null), on.fields("users/${home.bob}", "householdId"))
            val user = phone.session.firestore().document("users/${home.bob}")
            assertNull(user.get(Source.CACHE).await()["householdId"]) // what the phone's next screen reads
        }

    /** The Leave's writes go past the phone's queue, and the rules deny a member's change that comes after them. */
    @Test
    fun aLeaveDoesNotOvertakeAChangeToAnothersListThatThisPhoneHasQueued() =
        onBobsPhone { phone, home ->
            val anns = phone.session.firestore().document("lists/${home.anns}")
            HeldDocument("lists/${home.anns}").use {
                anns.update(mapOf("name" to "Renamed", "updatedAt" to FieldValue.serverTimestamp()))
                assertEquals(Leaving.Failed, phone.households.leave(home.id))
            }
            assertEquals(Leaving.Left, phone.households.leave(home.id))
            on.signIn("Ann")
            assertEquals(listOf("Renamed"), on.fields("lists/${home.anns}", "name"))
        }

    private class Home(
        val id: String,
        val bob: String,
        val list: String,
        val anns: String,
        val bobsInvite: String,
        val nextInvite: String,
    )

    /** Bob, a member of Ann's household with one shared list and one invite of his, on his phone and the fixture's. */
    private fun onBobsPhone(block: suspend (LinkedPhone, Home) -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val id = on.member(on.households.create("Home"))
            val anns = on.shared()
            val (toBob, nextInvite) = List(2) { checkNotNull(on.households.inviteCode(id)) }
            val bob = on.signIn("Bob")
            assertEquals(Membership.Member(id), on.households.join(toBob))
            val home = Home(id, bob, on.shared(), anns, checkNotNull(on.households.inviteCode(id)), nextInvite)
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
            val arm = { link.beforeSending(text) { gone.completeWith(runCatching { link.interrupt() }) } }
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
