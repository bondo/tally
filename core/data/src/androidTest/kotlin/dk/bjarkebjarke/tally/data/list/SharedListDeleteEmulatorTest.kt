package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import dk.bjarkebjarke.tally.data.household.LinkedPhone
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.household.withLinkedPhone
import dk.bjarkebjarke.tally.domain.household.Membership
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.FinishedDeletes
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-330.1 LIST-04.1 LIST-04.3 SYNC-03.1

/**
 * M2-330.1 on the emulators (`ui` job) with the project's rules: Ann deletes a list she shares with Bob on a phone
 * whose connection is lost or hangs ([LinkedPhone]). What Bob adds meanwhile, on the fixture's device, is not lost.
 */
@RunWith(AndroidJUnit4::class)
class SharedListDeleteEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val told = mutableListOf<ItemDenial>()
    private val steps = mutableListOf<PassStep>()

    /** Ann's phone and the list she shares with Bob ([onAnnsPhone]). */
    private lateinit var phone: LinkedPhone
    private lateinit var id: String

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun onlineASharedListIsDeletedAlsoRightAfterAnAddAndATickOfThisPhone() =
        onAnnsPhone {
            val items = FirestoreItems(phone.session, phone.auth)
            val hers = (items.add(id, ItemFields("Hers")) as ItemAdd.Added).id
            assertEquals(ItemTick.Queued, items.setHave(id, hers, true))
            assertEquals(ListDeletion.Deleted, delete())
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
            assertEquals(emptyList<ItemDenial>(), told)
        }

    @Test
    fun withNoConnectionTheListStaysAndTheDeleteIsNotSentLater() =
        onAnnsPhone {
            phone.link.cut()
            assertEquals(ListDeletion.NeedsConnection, delete())
            assertKeptWithBobsItem()
        }

    @Test
    fun aDeleteWithAChangeOfThisPhoneStillQueuedSendsThatChangeAloneOnceOnline() =
        onAnnsPhone {
            phone.link.cut()
            assertTrue(FirestoreItems(phone.session, phone.auth).add(id, ItemFields("Hers")) is ItemAdd.Added)
            assertEquals(ListDeletion.NeedsConnection, delete())
            assertKeptWithBobsItem(items = 2)
        }

    @Test
    fun aDeleteWhoseConnectionDropsAsItIsSentIsNotSentLater() =
        onAnnsPhone {
            val lost = phone.asItSends(FLAG) { phone.link.cut() }
            assertEquals(ListDeletion.NeedsConnection, delete())
            lost.await()
            assertKeptWithBobsItem()
        }

    @Test
    fun aDeleteStalledOnItsWayIsRefusedAfterAnAddOfBobAndToldOf() = stalled { FLAG }

    /** What the phone asks before the flag is stalled, so its answer is of after the add. */
    @Test
    fun aDeleteStalledAtItsReadIsNotSentAfterAnAddOfBobAndToldOf() = stalled { "/lists/$id" }

    private fun stalled(text: () -> String) =
        onAnnsPhone {
            val stalled = phone.asItSends(text()) { phone.link.stall() }
            val deletion = async { delete() }
            stalled.await()
            bobAdds()
            phone.reconnected()
            assertEquals(ListDeletion.Failed, deletion.await())
            assertRefusedAndTold(items = 1)
        }

    @Test
    fun aDeleteRightAfterAnAddOfThisPhoneIsNotSentWhenBobAddedJustBeforeThat() = afterHerAdd(items = 3) { bobAdds() }

    @Test
    fun aDeleteOnceAnAddOfThisPhoneIsAnsweredIsNotSentWhenBobAddedJustBeforeThat() =
        afterHerAdd(items = 3, answered = true) { bobAdds() }

    @Test
    fun aDeleteRightAfterAnAddOfThisPhoneIsNotSentWhenBobTickedAnItemJustBeforeThat() =
        afterHerAdd(items = 2) {
            val item = EmulatorAdminReads.ids("lists/$id/items").single()
            assertEquals(ItemTick.Queued, FirestoreItems(on.session, on.auth).setHave(id, item, true))
            assertTrue(on.session.awaitPendingWrites())
        }

    /** The answer to her add moves the list, of one item, on her phone past [his] change, which that has not read. */
    private fun afterHerAdd(
        items: Int,
        answered: Boolean = false,
        his: suspend () -> Unit,
    ) = onAnnsPhone {
        bobAdds()
        read()
        val changed = phone.asItSends("Hers", his)
        assertTrue(FirestoreItems(phone.session, phone.auth).add(id, ItemFields("Hers")) is ItemAdd.Added)
        if (answered) assertTrue(phone.session.awaitPendingWrites())
        assertEquals(ListDeletion.Failed, delete())
        changed.await()
        assertRefusedAndTold(items)
    }

    /** The listeners of an open list answer the reads of the server, and hear of her add only after its answer. */
    @Test
    fun aDeleteOfTheOpenListRightAfterAnAddOfThisPhoneIsSentThoughItsListenersLag() =
        onAnnsPhone(framed = true) {
            val items = FirestoreItems(phone.session, phone.auth)
            val shown = MutableStateFlow<OpenList>(OpenList.Loading)
            val open = launch { items.open(id).collect(shown) }
            withTimeout(DELETE_MS) { shown.first { it is OpenList.Open } }
            read() // both listeners were answered
            phone.link.loseFromServer("")
            assertTrue(items.add(id, ItemFields("Hers")) is ItemAdd.Added)
            assertEquals(ListDeletion.Deleted, delete())
            assertEquals(emptyList<ItemDenial>(), told)
            assertEquals(emptyList<String>(), EmulatorAdminReads.ids("lists/$id/items").toList())
            open.cancel()
        }

    /** Someone's change refused the delete, which is told of; the list has its [items]. */
    private suspend fun assertRefusedAndTold(items: Int) {
        yield() // the collector is next on this event loop
        assertEquals(listOf(ItemDenial(id, null, DeniedWrite.Rejected)), told)
        assertEquals(listOf(PassStep.REFUSED), steps)
        assertEquals(listOf(null, items.toLong()), on.fields("lists/$id", "deleting", "itemCount"))
    }

    @Test
    fun aDeleteOfWhichOnlyTheAnswerWasLostIsFinishedAtTheNextStart() =
        onAnnsPhone {
            val sent = phone.asItSends(FLAG) { phone.link.delayMs = LATE_MS }
            val deletion = async { delete() }
            sent.await()
            withTimeout(LATE_MS) { while (on.fields("lists/$id", "deleting") != listOf(true)) delay(POLL_MS) }
            phone.link.cut()
            phone.link.delayMs = 0
            assertEquals(ListDeletion.NeedsConnection, deletion.await())
            phone.reconnected()
            val finished = FinishedDeletes(mapOf(id to ListDeletion.Deleted), answered = true)
            assertEquals(finished, lists.finishDeletes())
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
        }

    /** The phone is online again and has sent what it queued: the list is as it was, with what Bob added meanwhile. */
    private suspend fun assertKeptWithBobsItem(items: Int = 1) {
        bobAdds()
        phone.reconnected()
        assertEquals(listOf(null, items.toLong()), on.fields("lists/$id", "deleting", "itemCount"))
        assertEquals(items, EmulatorAdminReads.ids("lists/$id/items").size)
        assertEquals(emptyList<PassStep>(), steps)
        assertEquals(emptyList<ItemDenial>(), told) // the screen says it (LIST-04.3)
    }

    /** The list and its items as the server holds them, into the copy of her phone. */
    private suspend fun read() {
        val list = phone.session.firestore().document("lists/$id")
        list.get(Source.SERVER).await()
        list.collection("items").get(Source.SERVER).await()
    }

    private suspend fun bobAdds() {
        assertTrue(FirestoreItems(on.session, on.auth).add(id, ItemFields("His")) is ItemAdd.Added)
        assertTrue(on.session.awaitPendingWrites())
    }

    private suspend fun delete() = withTimeout(DELETE_MS) { lists.delete(id) }

    private val lists get() =
        FirestoreLists(phone.session, phone.auth, FirestoreCurrentMembership(phone.session, phone.auth)) { steps += it }

    /** [block] with the list Ann shares with Bob, empty, also in the copy of her phone; Bob is on the fixture's. */
    private fun onAnnsPhone(
        framed: Boolean = false,
        block: suspend CoroutineScope.() -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val toBob = checkNotNull(on.households.inviteCode(home))
        val anns = FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth))
        id = (anns.create(ListKind.PLAIN, "Films") as ListCreation.Created).id
        assertTrue(on.session.awaitPendingWrites())
        assertEquals(ListSharing.Done, anns.share(id))
        on.signIn("Bob")
        assertEquals(Membership.Member(home), on.households.join(toBob))
        on.read("lists/$id") // into Bob's copy, as his overview's listener puts it
        on.withLinkedPhone("Ann", framed) {
            phone = it
            val job = launch(start = CoroutineStart.UNDISPATCHED) { phone.session.told.collect { told += it } }
            read()
            block()
            job.cancel()
        }
    }

    private companion object {
        /** Only the write of the flag names it: neither a query nor the read before it does. */
        const val FLAG = "deleting"
        const val DELETE_MS = 40_000L

        /** Well over what the poll needs to see the flag; the cut drops the late answer. */
        const val LATE_MS = 30_000L
        const val POLL_MS = 50L
    }
}
