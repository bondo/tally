package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.household.LinkedPhone
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.household.withLinkedPhone
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-333 SYNC-03.1 VIS-02.1 VIS-04.1

/**
 * M2-333 on the emulators (`ui` job) with the project's rules: Ann shares her list, or stops sharing it, on a phone
 * whose connection is lost or hangs as the change is sent ([LinkedPhone]). The fixture's device is Ann's other one, or
 * Bob's.
 */
@RunWith(AndroidJUnit4::class)
class SharingDropEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private lateinit var home: String
    private lateinit var id: String

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun aShareWhoseConnectionDropsAsItIsSentIsNotSentLater() =
        onAnnsPhone(shared = false) { phone ->
            val lost = phone.asItSends(CHANGE) { phone.link.cut() }
            assertEquals(ListSharing.Failed, ended { phone.lists().share(id) })
            lost.await()
            phone.reconnected()
            assertEquals(null, sharedWith())
        }

    @Test
    fun aStopSharingWhoseConnectionDropsAsItIsSentIsNotSentLater() =
        onAnnsPhone(shared = true) { phone ->
            val lost = phone.asItSends(CHANGE) { phone.link.cut() }
            assertEquals(ListSharing.Failed, ended { phone.lists().stopSharing(id) })
            lost.await()
            phone.reconnected()
            assertEquals(home, sharedWith())
        }

    /** A share that hangs on its way must not undo the Stop sharing that came after it. */
    @Test
    fun aShareStalledOnItsWayIsRefusedOnceAnotherDeviceSharedAndStoppedSharing() =
        onAnnsPhone(shared = false) { phone ->
            val stalled = phone.asItSends(CHANGE) { phone.link.stall() }
            val sharing = async { ended { phone.lists().share(id) } }
            stalled.await()
            assertEquals(ListSharing.Done, lists().share(id))
            assertEquals(ListSharing.Done, lists().stopSharing(id))
            phone.reconnected()
            assertEquals(ListSharing.Failed, sharing.await())
            assertEquals(null, sharedWith())
        }

    @Test
    fun aStopSharingIsNotRefusedByAnAddOfAMemberMeanwhile() =
        onAnnsPhone(shared = true, other = "Bob") { phone ->
            val stalled = phone.asItSends(CHANGE) { phone.link.stall() }
            val stopping = async { ended { phone.lists().stopSharing(id) } }
            stalled.await()
            assertTrue(FirestoreItems(on.session, on.auth).add(id, ItemFields("His")) is ItemAdd.Added)
            assertTrue(on.session.awaitPendingWrites())
            phone.reconnected()
            assertEquals(ListSharing.Done, stopping.await())
            val list = phone.server()
            assertEquals(listOf(null, 1L), listOf(list["sharedWith"], list["itemCount"]))
        }

    /** What was queued is sent first, so the changes of this phone on their way do not refuse its share. */
    @Test
    fun aShareRightAfterAddsOfThisPhoneSharesTheListWithTheItems() =
        onAnnsPhone(shared = false) { phone ->
            val items = FirestoreItems(phone.session, phone.auth)
            repeat(ADDS) { assertTrue(items.add(id, ItemFields("Hers $it")) is ItemAdd.Added) }
            assertEquals(ListSharing.Done, ended { phone.lists().share(id) })
            assertEquals(listOf(home, ADDS.toLong()), on.fields("lists/$id", "sharedWith", "itemCount"))
        }

    /** A delete right after it reads there whether the list is shared (LIST-04.3). */
    @Test
    fun aListSharedAndNoLongerSharedIsSoInThePhonesCopyToo() =
        onAnnsPhone(shared = false) { phone ->
            assertEquals(ListSharing.Done, ended { phone.lists().share(id) })
            assertEquals(home, phone.copy())
            assertEquals(ListSharing.Done, ended { phone.lists().stopSharing(id) })
            assertEquals(null, phone.copy())
        }

    private suspend fun sharedWith() = on.fields("lists/$id", "sharedWith").single()

    private val LinkedPhone.list get() = session.firestore().document("lists/$id")

    private suspend fun LinkedPhone.server() = list.get(Source.SERVER).await()

    /** `sharedWith` in the phone's own copy. */
    private suspend fun LinkedPhone.copy() = list.get(Source.CACHE).await().getString("sharedWith")

    /** Null when [change] still waits for the connection. */
    private suspend fun ended(change: suspend () -> ListSharing) = withTimeoutOrNull(ENDED_MS) { change() }

    private fun LinkedPhone.lists() = FirestoreLists(session, auth, FirestoreCurrentMembership(session, auth))

    private fun lists() = FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth))

    /** [block] with Ann's empty list in her household, [shared] or not, and [other] on the fixture's device. */
    private fun onAnnsPhone(
        shared: Boolean,
        other: String = "Ann",
        block: suspend CoroutineScope.(LinkedPhone) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        home = on.member(on.households.create("Home"))
        id = (lists().create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        assertTrue(on.session.awaitPendingWrites())
        if (shared) assertEquals(ListSharing.Done, lists().share(id))
        if (other != "Ann") {
            val invite = checkNotNull(on.households.inviteCode(home))
            on.signIn(other)
            assertEquals(Membership.Member(home), on.households.join(invite))
            on.read("lists/$id") // into their copy, as the overview's listener puts it
        }
        on.withLinkedPhone("Ann") {
            it.server() // into her phone's copy
            block(it)
        }
    }

    private companion object {
        /** Only the write of the change names it: the reads of the list before it do not. */
        const val CHANGE = "sharedWith"
        const val ADDS = 10
        const val ENDED_MS = 20_000L
    }
}
