package dk.bjarkebjarke.tally.data.list

import android.os.SystemClock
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
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-333 SYNC-03.1 VIS-02.1 VIS-04.1
// trace: M2-335 SYNC-03.1 VIS-02.1 VIS-04.1

/**
 * M2-333 on the emulators (`ui` job) with the project's rules: Ann shares her list, or stops sharing it, on a phone
 * whose connection is lost or hangs as the change is sent ([LinkedPhone]). The fixture's device is Ann's other one, or
 * Bob's. M2-335: a second try finds that the first was made, and a phone whose open list lags still shares it.
 */
@RunWith(AndroidJUnit4::class)
class SharingDropEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private lateinit var home: String
    private lateinit var id: String

    /** The phone's clock in the tests of a share that hangs. */
    @Volatile private var clock = 0L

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
        stalledShare { phone, stall -> phone.asItSends(CHANGE, stall) }

    @Test
    fun aShareStalledAtItsTransactionsReadIsNotSentOnceAnotherDeviceSharedAndStoppedSharing() =
        stalledShare(::stalledAtItsRead)

    /** Its first request that names the list is the read at the confirm, the second the transaction's own. */
    private fun stalledAtItsRead(
        phone: LinkedPhone,
        stall: suspend () -> Unit,
    ): Deferred<Unit> {
        val stalled = CompletableDeferred<Unit>()
        phone.asItSends("/lists/$id") {
            phone.asItSends("/lists/$id") {
                stall()
                stalled.complete(Unit)
            }
        }
        return stalled
    }

    /** M2-335: a list that nobody changed is still the one that was confirmed. */
    @Test
    fun aShareStalledAtItsTransactionsReadIsSentWhenTheListDidNotChange() =
        onAnnsPhone(shared = false) { phone ->
            val stalled = stalledAtItsRead(phone) { phone.link.stall() }
            val sharing = async { ended { phone.lists { clock }.share(id) } }
            stalled.await()
            clock += LATE_MS
            phone.reconnected()
            assertEquals(ListSharing.Done, sharing.await())
            assertEquals(home, sharedWith())
        }

    private fun stalledShare(at: (LinkedPhone, suspend () -> Unit) -> Deferred<Unit>) =
        onAnnsPhone(shared = false) { phone ->
            val stalled = at(phone) { phone.link.stall() }
            val sharing = async { ended { phone.lists { clock }.share(id) } }
            stalled.await()
            assertEquals(ListSharing.Done, lists().share(id))
            assertEquals(ListSharing.Done, lists().stopSharing(id))
            clock += LATE_MS
            phone.reconnected()
            assertEquals(ListSharing.Failed, sharing.await())
            assertEquals(null, sharedWith())
        }

    @Test
    fun aSignOutWaitsForAShareOnItsWay() = signOutWaits(shared = false) { share(id) }

    @Test
    fun aSignOutWaitsForAStopSharingOnItsWay() = signOutWaits(shared = true) { stopSharing(id) }

    /** Firestore has nothing pending then, so the sign-out would not know of the change (M2-323). */
    private fun signOutWaits(
        shared: Boolean,
        change: suspend FirestoreLists.() -> ListSharing,
    ) = onAnnsPhone(shared) { phone ->
        val stalled = phone.asItSends(CHANGE) { phone.link.stall() }
        val changing = async { ended { phone.lists().change() } }
        stalled.await()
        val signOut = async { phone.session.awaitRefusedChanges() }
        assertEquals(null, withTimeoutOrNull(QUIET_MS) { signOut.await() })
        phone.reconnected()
        signOut.await()
        assertEquals(ListSharing.Done, changing.await())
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

    /** What was queued is sent first, so a change of this phone on its way does not refuse its share. */
    @Test
    fun aShareWaitsForAnAddOfThisPhoneOnItsWay() =
        onAnnsPhone(shared = false, framed = true) { phone ->
            val add = phone.link.holdToServer("Hers")
            assertTrue(FirestoreItems(phone.session, phone.auth).add(id, ItemFields("Hers")) is ItemAdd.Added)
            val sharing = async { ended { phone.lists().share(id) } }
            add.held.await()
            delay(QUIET_MS)
            assertEquals(null, sharedWith())
            add.release()
            assertEquals(ListSharing.Done, sharing.await())
            assertEquals(listOf(home, 1L), on.fields("lists/$id", "sharedWith", "itemCount"))
        }

    /** It fails when that takes too long (5 s), and is not sent later. */
    @Test
    fun aShareIsNotSentWhenAnAddOfThisPhoneStaysOnItsWay() =
        onAnnsPhone(shared = false, framed = true) { phone ->
            val add = phone.link.holdToServer("Hers")
            assertTrue(FirestoreItems(phone.session, phone.auth).add(id, ItemFields("Hers")) is ItemAdd.Added)
            assertEquals(ListSharing.Failed, ended { phone.lists().share(id) })
            add.held.await()
            add.release()
            assertTrue(phone.session.awaitPendingWrites())
            assertEquals(listOf(null, 1L), on.fields("lists/$id", "sharedWith", "itemCount"))
        }

    /** The server is asked then too: a first try can have landed. */
    @Test
    fun aListSharedAlreadyIsDoneAlsoWhenAnAddOfThisPhoneStaysOnItsWay() =
        onAnnsPhone(shared = true, framed = true) { phone ->
            val add = phone.link.holdToServer("Hers")
            assertTrue(FirestoreItems(phone.session, phone.auth).add(id, ItemFields("Hers")) is ItemAdd.Added)
            assertEquals(ListSharing.Done, ended { phone.lists().share(id) })
            add.release()
        }

    /** The read that asks whether it is private already gets no answer; the stop sharing is then sent (5 s). */
    @Test
    fun aStopSharingOfAPrivateListDoesNotWaitForACheckThatHangs() =
        onAnnsPhone(shared = false, framed = true) { phone ->
            phone.opened()
            val check = phone.link.holdToServer("/lists/$id")
            assertEquals(ListSharing.Done, ended { phone.lists().stopSharing(id) })
            check.held.await()
            check.release()
        }

    @Test
    fun aSecondShareAfterOneThatLandedWhoseAnswerWasLostIsDone() = secondTry(shared = false) { share(id) }

    @Test
    fun aSecondStopSharingAfterOneThatLandedWhoseAnswerWasLostIsDone() = secondTry(shared = true) { stopSharing(id) }

    /** The library sends a call that was cut once more by itself, so that one is cut too. */
    @Test
    fun aStopSharingWhoseAnswerIsLostIsDoneWhenTheConnectionIsBackAtOnce() =
        onAnnsPhone(shared = true) { phone ->
            val stopping = answerLost(phone) { stopSharing(id) }
            val again =
                phone.asItSends(CHANGE) {
                    phone.link.cut()
                    phone.link.restore()
                }
            phone.link.restore()
            again.await()
            assertEquals(ListSharing.Done, stopping.await())
            assertEquals(null, sharedWith())
        }

    private fun secondTry(
        shared: Boolean,
        change: suspend FirestoreLists.() -> ListSharing,
    ) = onAnnsPhone(shared) { phone ->
        assertEquals(ListSharing.Failed, answerLost(phone, change).await())
        phone.reconnected()
        val made = on.fields("lists/$id", "sharedWith", "updatedAt")
        assertEquals(ListSharing.Done, ended { phone.lists().change() })
        assertEquals(made, on.fields("lists/$id", "sharedWith", "updatedAt"))
        assertEquals(made.first(), phone.copy())
    }

    /** [change], landed, and the connection lost while its answer is on its way back to the phone. */
    private suspend fun CoroutineScope.answerLost(
        phone: LinkedPhone,
        change: suspend FirestoreLists.() -> ListSharing,
    ): Deferred<ListSharing?> {
        val before = sharedWith()
        val sent = phone.asItSends(CHANGE) { phone.link.delayMs = ANSWER_MS }
        val first = async { ended { phone.lists().change() } }
        sent.await()
        while (sharedWith() == before) delay(POLL_MS)
        phone.link.cut()
        phone.link.delayMs = 0
        return first
    }

    /** The open list's listener answers the phone's reads of the list, and still has it as it was (M2-299). */
    @Test
    fun aListSharedOnAnotherDeviceThatTheOpenListHasNotHeardOfIsSharedAlready() =
        lagging({ share(id) }) { phone ->
            val updated = on.fields("lists/$id", "updatedAt")
            assertEquals(ListSharing.Done, ended { phone.lists { clock }.share(id) })
            assertEquals(listOf(home) + updated, on.fields("lists/$id", "sharedWith", "updatedAt"))
        }

    /** The copy on the phone says private, and the others still have the list. */
    @Test
    fun aStopSharingOfAListTheOpenListStillHasAsPrivateIsMade() =
        lagging({ share(id) }) { phone ->
            assertEquals(ListSharing.Done, ended { phone.lists { clock }.stopSharing(id) })
            assertEquals(null, sharedWith())
        }

    @Test
    fun aListChangedOnAnotherDeviceThatTheOpenListHasNotHeardOfIsShared() =
        lagging({ rename(id, "Movies") }) { phone ->
            assertEquals(ListSharing.Done, ended { phone.lists { clock }.share(id) })
            assertEquals(listOf(home, "Movies"), on.fields("lists/$id", "sharedWith", "name"))
        }

    /** Ann has the list open on her phone, which does not hear of the [change] she made on her other device. */
    private fun lagging(
        change: suspend FirestoreLists.() -> Any,
        then: suspend (LinkedPhone) -> Unit,
    ) = onAnnsPhone(shared = false, framed = true) { phone ->
        phone.opened()
        phone.link.loseFromServer("documents/lists/$id")
        lists().change()
        assertTrue(on.session.awaitPendingWrites())
        assertEquals(listOf(null, "Films"), phone.server().let { listOf(it["sharedWith"], it["name"]) })
        then(phone)
    }

    @Test
    fun aListSharedWithAnotherHouseholdIsNotSharedAlready() =
        onAnnsPhone(shared = false) { phone ->
            // past the rules, which let nobody share with a household they are not in
            EmulatorRest.commitAsAdmin(update("lists/$id", CHANGE to str(OTHER_HOME)))
            assertEquals(ListSharing.Failed, ended { phone.lists { clock }.share(id) })
            assertEquals(OTHER_HOME, sharedWith())
        }

    /** The phone's own add right after the confirm lands before the server reads the list for the share. */
    @Test
    fun anAddRightAfterTheConfirmDoesNotRefuseTheShareWhenItLandsBeforeItsRead() =
        onAnnsPhone(shared = false, framed = true) { phone ->
            phone.opened()
            val read = phone.link.holdToServer("/lists/$id")
            val sharing = async { ended { phone.lists { clock }.share(id) } }
            read.held.await()
            phone.adds("Hers")
            read.release()
            assertEquals(ListSharing.Done, sharing.await())
            assertEquals(listOf(home, 1L), on.fields("lists/$id", "sharedWith", "itemCount"))
        }

    /** One that lands between the read and the share refuses it; [SharingChange] says why it stays refused. */
    @Test
    fun aShareRefusedByAnAddOfThisPhoneIsNotSentAgain() =
        onAnnsPhone(shared = false, framed = true) { phone ->
            val share = phone.link.holdToServer(CHANGE)
            val sharing = async { ended { phone.lists().share(id) } }
            share.held.await()
            phone.adds("Hers")
            share.release()
            assertEquals(ListSharing.Failed, sharing.await())
            assertEquals(listOf(null, 1L), on.fields("lists/$id", "sharedWith", "itemCount"))
        }

    private suspend fun LinkedPhone.adds(name: String) {
        assertTrue(FirestoreItems(session, auth).add(id, ItemFields(name)) is ItemAdd.Added)
        while (on.fields("lists/$id", "itemCount") != listOf(1L)) delay(POLL_MS)
    }

    /** A listener on the list, as the open list has, once the server has answered it. */
    private suspend fun LinkedPhone.opened() {
        list.addSnapshotListener { _, _ -> }
        server() // through that listener, once it is up to date
    }

    /** A delete right after it reads there whether the list is shared (LIST-04.3): with no listener, and with some. */
    @Test
    fun aListSharedAndNoLongerSharedIsSoInThePhonesCopyToo() =
        onAnnsPhone(shared = false) { phone ->
            assertSharedAndStoppedInTheCopy(phone)
            val open = launch { FirestoreItems(phone.session, phone.auth).open(id).collect {} }
            repeat(ROUNDS) { assertSharedAndStoppedInTheCopy(phone) }
            open.cancel()
        }

    private suspend fun assertSharedAndStoppedInTheCopy(phone: LinkedPhone) {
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

    private fun LinkedPhone.lists(now: () -> Long = SystemClock::elapsedRealtime) =
        FirestoreLists(session, auth, FirestoreCurrentMembership(session, auth), now = now, afterStep = {})

    private fun lists() = FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth))

    /** [block] with Ann's empty list in her household, [shared] or not, and [other] on the fixture's device. */
    private fun onAnnsPhone(
        shared: Boolean,
        other: String = "Ann",
        framed: Boolean = false,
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
        on.withLinkedPhone("Ann", framed) {
            it.server() // into her phone's copy
            block(it)
        }
    }

    private companion object {
        /** Only the write of the change names it: the reads of the list before it do not. */
        const val CHANGE = "sharedWith"
        const val OTHER_HOME = "anotherHousehold0000"
        const val ANSWER_MS = 30_000L
        const val POLL_MS = 50L

        /** Longer than a share's read of the list may take. */
        const val LATE_MS = SharingChange.IN_TIME_MS + 1
        const val ROUNDS = 3
        const val QUIET_MS = 1_000L
        const val ENDED_MS = 20_000L
    }
}
