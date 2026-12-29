package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.account.FirestoreProfileRepository
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.account.NameSaving
import dk.bjarkebjarke.tally.domain.list.Archiving
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import dk.bjarkebjarke.tally.domain.list.OrderMove
import dk.bjarkebjarke.tally.domain.list.Pinning
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-372.1 SYNC-01.6 SYNC-01.7

/**
 * M2-372.1 (RA-03) on the emulators, as [FullPhoneEmulatorTest]: Ann's phone has too little space left, by
 * [dk.bjarkebjarke.tally.data.TestSessions.freeSpace]. Her pins, archive, a list's order and sharing, and her name are
 * refused before Firestore gets the change. Each one of a list is told of once on the denials; the name by its answer.
 */
@RunWith(AndroidJUnit4::class)
class FullPhoneSettingsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) { 0 } }
    private val orders by lazy { FirestoreItemOrders(on.session) }
    private val pins by lazy { FirestorePinnedLists(on.session, on.auth) }
    private val archive by lazy { FirestoreArchivedLists(on.session, on.auth) }
    private val profiles by lazy { FirestoreProfileRepository(on.session, on.auth) }
    private val told = mutableListOf<ItemDenial>()
    private val db get() = on.session.firestore()
    private var ann = ""
    private var listId = ""

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** [block] with Ann signed in and her list with Milk on it, all of it on the server and in the phone's copy. */
    private fun onAList(block: suspend () -> Unit) =
        on.emulatorTest {
            ann = on.signIn("Ann")
            listId = (lists.create(ListKind.PLAIN, "Groceries") as ListCreation.Created).id
            items.add(listId, ItemFields("Milk"))
            db.waitForPendingWrites().await()
            on.read("users/$ann")
            val telling = launch(start = CoroutineStart.UNDISPATCHED) { on.session.told.collect { told += it } }
            block()
            telling.cancel()
        }

    private fun room(enough: Boolean) {
        on.sessions.freeSpace = { if (enough) FreeSpace.LEAST else FreeSpace.LEAST - 1 }
    }

    private suspend fun copy(path: String): DocumentSnapshot = db.document(path).get(Source.CACHE).await()

    /** [change] is refused as [answer], told of once and only as of this list, and leaves [path] as it was. */
    private suspend fun <R> refused(
        answer: R,
        path: String,
        change: suspend () -> R,
    ) {
        val before = copy(path).data
        room(false)
        assertEquals(answer, change())
        yield() // what is told of is collected
        assertEquals(listOf(ItemDenial.noRoom(listId, null)), told)
        told.clear()
        val after = copy(path)
        assertFalse(after.metadata.hasPendingWrites())
        assertEquals(before, after.data)
        room(true)
    }

    @Test
    fun aPinAndAnUnpinAreRefusedAndMadeOnceThereIsRoom() =
        onAList {
            val me = "users/$ann"
            refused(Pinning.Failed, me) { pins.pin(listId) }
            assertEquals(Pinning.Sent, pins.pin(listId))
            db.waitForPendingWrites().await()
            refused(Pinning.Failed, me) { pins.unpin(listId) }
            assertEquals(Pinning.Sent, pins.unpin(listId))
            assertEquals(emptyList<ItemDenial>(), told)
        }

    @Test // the pin stays with a refused archive
    fun anArchiveAndABringBackAreRefusedAndMadeOnceThereIsRoom() =
        onAList {
            val me = "users/$ann"
            assertEquals(Pinning.Sent, pins.pin(listId))
            db.waitForPendingWrites().await()
            refused(Archiving.Failed, me) { archive.archive(listId) }
            assertEquals(listOf(listId), copy(me)["pinned"])
            assertEquals(Archiving.Sent, archive.archive(listId))
            db.waitForPendingWrites().await()
            refused(Archiving.Failed, me) { archive.unarchive(listId) }
            assertEquals(Archiving.Sent, archive.unarchive(listId))
            assertEquals(emptyList<ItemDenial>(), told)
        }

    @Test
    fun anOrderAndAMoveAreRefusedAndMadeOnceThereIsRoom() =
        onAList {
            val list = "lists/$listId"
            val milk =
                db
                    .collection("$list/items")
                    .get(Source.CACHE)
                    .await()
                    .single()
                    .id
            val move = HandMove(mapOf(milk to "5"), emptySet(), null)
            refused(OrderChoice.Failed, list) { orders.choose(listId, ItemOrder.HAND) }
            assertNull(cached { handOrderDoc(db.document(list)) })
            room(false)
            assertEquals(OrderChoice.Queued, orders.choose(listId, ItemOrder.KIND)) // in that order already
            room(true)
            assertEquals(OrderChoice.Queued, orders.choose(listId, ItemOrder.HAND)) // starts My order
            db.waitForPendingWrites().await()
            val hand = handOrderDoc(db.document(list)).path
            refused(OrderMove.Failed, hand) { orders.move(listId, move) }
            assertEquals(OrderMove.Queued, orders.move(listId, move))
            db.waitForPendingWrites().await()
            refused(OrderChoice.Failed, list) { orders.choose(listId, ItemOrder.KIND) } // the sort alone
            assertEquals(OrderChoice.Queued, orders.choose(listId, ItemOrder.KIND))
            assertEquals(emptyList<ItemDenial>(), told)
        }

    @Test // reading the items can take the last of the space, so it is looked at before that and after it
    fun theFirstMyOrderLooksAtTheSpaceBeforeTheServerIsAskedAndBeforeTheWrite() =
        onAList {
            val list = "lists/$listId"
            var looks = 0
            refused(OrderChoice.Failed, list) {
                on.sessions.freeSpace = { if (looks++ == 0) FreeSpace.LEAST else 0 }
                orders.choose(listId, ItemOrder.HAND)
            }
            check(on.session.clear())
            on.read(list) // the copy has the list without its items
            db.disableNetwork().await()
            refused(OrderChoice.Failed, list) { orders.choose(listId, ItemOrder.HAND) }
            assertEquals(OrderChoice.NeedsConnection, orders.choose(listId, ItemOrder.HAND))
            assertEquals(emptyList<ItemDenial>(), told)
        }

    @Test
    fun aShareAndAStopSharingAreRefusedBeforeTheServerIsAsked() =
        onAList {
            val list = "lists/$listId"
            val home = on.member(on.households.create("Home"))
            refused(ListSharing.NoRoom, list) { lists.share(listId) }
            assertNull(on.read(list)["sharedWith"])
            assertEquals(ListSharing.Done, lists.share(listId))
            refused(ListSharing.NoRoom, list) { lists.stopSharing(listId) }
            assertEquals(home, on.read(list)["sharedWith"])
            db.disableNetwork().await()
            refused(ListSharing.NoRoom, list) { lists.stopSharing(listId) }
            assertEquals(ListSharing.Failed, lists.stopSharing(listId)) // the read says that it is offline
            assertEquals(emptyList<ItemDenial>(), told)
        }

    @Test // no list is behind it, so it is not on the denials
    fun aNameIsNotSavedAndAnswersThatThereIsNoRoom() =
        on.emulatorTest {
            ann = on.signIn("Ann", nameSaved = false)
            val me = "users/$ann"
            on.read(me)
            val telling = launch(start = CoroutineStart.UNDISPATCHED) { on.session.told.collect { told += it } }
            room(false)
            assertEquals(NameSaving.NoRoom, profiles.saveName("Ann"))
            assertFalse(copy(me).metadata.hasPendingWrites())
            assertNull(copy(me)["name"])
            check(on.session.clear())
            profiles.saveNameIfNone("Ann")
            assertNull(cached { db.document(me) }) // the server was not asked: its answer would be in the copy
            room(true)
            assertEquals(NameSaving.Queued, profiles.saveName("Ann"))
            db.waitForPendingWrites().await()
            assertEquals("Ann", on.read(me)["name"])
            yield()
            assertEquals(emptyList<ItemDenial>(), told)
            on.auth.signOut()
            room(false)
            assertEquals(NameSaving.Failed, profiles.saveName("Ann"))
            telling.cancel()
        }
}
