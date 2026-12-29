package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.TestSessions
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.OpenList
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-372 SYNC-01.2 SYNC-01.5
// trace: M2-372.2 SYNC-01.2 SYNC-01.5

/**
 * M2-372 (RA-03) on the emulators: Ann is offline and her phone has too little space left, by
 * [TestSessions.freeSpace]. Each change is refused before Firestore gets it, so nothing is queued or shown,
 * and it is told of once on the denials, as is a change the server refused that there is no room to send again. That
 * Firestore ends the app without this was shown on a phone that was really full (#1764).
 */
@RunWith(AndroidJUnit4::class)
class FullPhoneEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val kinds = Channel<DeniedWrite>(Channel.UNLIMITED)
    private val lists by lazy {
        val commits = ListCommits(on.session, on.auth, { kinds.trySend(it) })
        FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth), commits) {}
    }
    private val items by lazy {
        FirestoreItems(on.session, on.auth, { 0 }, FirestoreFormerMembers(on.session, on.auth)) { kinds.trySend(it) }
    }
    private val open = MutableStateFlow<OpenList>(OpenList.Loading)
    private val told = MutableStateFlow<List<ItemDenial>>(emptyList())
    private val db get() = on.session.firestore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun noChangeOfAnItemIsQueuedAndEachIsToldOfOnce() =
        offline { listId, milk ->
            on.sessions.freeSpace = { FreeSpace.LEAST - 1 }
            assertEquals(ItemTick.Failed, items.setHave(listId, milk.id, true))
            assertEquals(ItemAdd.NoRoom, items.add(listId, ItemFields("Eggs")))
            // the name and the tick are two writes, but one change to the user
            assertEquals(ItemSave.Failed, items.save(listId, milk, ItemFields("Oat milk"), true))
            assertEquals(ItemDelete.Failed, items.delete(listId, milk.id))
            assertEquals(ItemUndo.Failed, items.undo(listId, milk.copy(id = "gone")))
            val all = toldOf(5)
            assertEquals(setOf(listId to true), all.map { it.listId to it.noRoom }.toSet())
            assertEquals(3, all.count { it.itemId == milk.id })
            assertNothingUnsent(listId)
            until { items -> items.map { it.name to it.have } == listOf("Milk" to false) }
        }

    @Test
    fun aStepBackIsToldOfAndCanBeTakenOnceThereIsRoom() =
        offline { listId, milk ->
            assertEquals(ItemTick.Queued, items.setHave(listId, milk.id, true))
            on.sessions.freeSpace = { 0 }
            assertEquals(ItemStep.Failed, items.steps.undo(listId))
            assertEquals(refused(listId, milk.id), toldOf(1))
            until { it.single().have }
            on.sessions.freeSpace = { FreeSpace.LEAST }
            assertTrue(items.steps.undo(listId) is ItemStep.Done)
            until { !it.single().have }
        }

    @Test
    fun twoQuickTapsKeepTheirOrderAlsoWhenTheFirstIsRefused() =
        offline { listId, milk ->
            assertEquals(ItemTick.Queued, items.setHave(listId, milk.id, true))
            assertEquals(ItemTick.Queued, items.setHave(listId, milk.id, false))
            until { !it.single().have }
            assertEquals(emptyList<ItemDenial>(), told.value)
            var reads = 0
            on.sessions.freeSpace = { if (reads++ == 0) 0 else FreeSpace.LEAST }
            assertEquals(ItemDelete.Failed, items.delete(listId, milk.id))
            assertEquals(ItemTick.Queued, items.setHave(listId, milk.id, true))
            assertEquals(refused(listId, milk.id), toldOf(1))
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            assertEquals(true, on.read("lists/$listId/items/${milk.id}").getBoolean("have"))
            on.assertCountsEqualARecount(listId, 1, 1)
        }

    @Test
    fun aRefusedChangeOfAnItemIsNotSentAgainButToldOf() =
        offline { listId, milk ->
            assertEquals(ItemSave.Saved, items.save(listId, milk, ItemFields(LONG), false))
            val add = (items.add(listId, ItemFields(LONG)) as ItemAdd.Added).id
            on.sessions.freeSpace = { 0 }
            online(FirebaseEmulator::loadShortItemNameRules, 2) // one answer each: neither was sent again
            assertEquals((refused(listId, milk.id) + refused(listId, add)).toSet(), toldOf(2).toSet())
            assertTrue(kinds.tryReceive().isFailure)
            until { all -> all.map { it.name } == listOf("Milk") }
            assertNothingUnsent(listId)
        }

    @Test
    fun noChangeOfAListIsQueuedAndEachIsToldOfOnce() =
        offline { listId, milk ->
            on.sessions.freeSpace = { FreeSpace.LEAST - 1 }
            assertEquals(ListCreation.NoRoom, lists.create(ListKind.PLAIN, "Films"))
            assertEquals(ListRename.NoRoom, lists.rename(listId, "Food"))
            assertEquals(ListDeletion.Failed, withTimeout(WAIT_MS) { lists.delete(listId) })
            val all = toldOf(3)
            assertEquals(refused(listId, null) + refused(listId, null), all.drop(1))
            assertEquals(null to true, all.first().run { itemId to noRoom })
            assertNothingUnsent(listId)
            assertEquals(listOf("Groceries"), overview())
            on.sessions.freeSpace = { FreeSpace.LEAST }
            assertEquals(ItemTick.Queued, items.setHave(listId, milk.id, true))
            assertEquals(ListRename.Renamed, lists.rename(listId, "Food"))
            assertEquals(listOf("Food"), overview { "Food" in it })
        }

    @Test // the rename is refused later: it is told of, as the list is still there, and not sent again
    fun aDeleteRefusedForWantOfRoomLeavesWhatWasChangedOnTheListBefore() =
        offline { listId, _ ->
            assertEquals(ListRename.Renamed, lists.rename(listId, LONG))
            on.sessions.freeSpace = { 0 }
            assertEquals(ListDeletion.Failed, withTimeout(WAIT_MS) { lists.delete(listId) })
            assertEquals(refused(listId, null), toldOf(1))
            online(FirebaseEmulator::loadShortListNameRules, 1)
            assertEquals(refused(listId, null) + refused(listId, null), toldOf(2))
            assertTrue(kinds.tryReceive().isFailure)
            assertEquals(listOf("Groceries"), overview { LONG !in it })
        }

    @Test
    fun aRefusedNewListIsNotSentAgainButToldOfWithItsItem() =
        offline { _, _ ->
            val new = (lists.create(ListKind.PLAIN, LONG) as ListCreation.Created).id
            overview { LONG in it } // in the copy, for the add
            val add = (items.add(new, ItemFields("Eggs")) as ItemAdd.Added).id
            on.sessions.freeSpace = { 0 }
            online(FirebaseEmulator::loadShortListNameRules, 1)
            assertEquals((refused(new, null) + refused(new, add)).toSet(), toldOf(2).toSet())
            assertTrue(kinds.tryReceive().isFailure)
            assertEquals(listOf("Groceries"), overview { LONG !in it })
        }

    private fun refused(
        listId: String,
        itemId: String?,
    ) = listOf(ItemDenial.noRoom(listId, itemId))

    /** What was told of, once it is [count] denials, and no more. */
    private suspend fun toldOf(count: Int): List<ItemDenial> {
        withTimeout(WAIT_MS) { told.first { it.size >= count } }
        yield() // what else was told of by now is collected too
        return told.value.also { assertEquals(count, it.size) }
    }

    private suspend fun until(test: (List<ListItem>) -> Boolean) =
        withTimeout(WAIT_MS) { open.first { it is OpenList.Open && test(it.items) } }

    /** The names of the lists on the Lists screen, once [until] holds. */
    private suspend fun overview(until: (List<String>) -> Boolean = { true }): List<String> =
        withTimeout(WAIT_MS) {
            val names = lists.overview().filterNotNull().map { read -> read.lists.map { it.name } }
            names.first(until)
        }

    private suspend fun assertNothingUnsent(listId: String) {
        val list = db.document("lists/$listId")
        assertFalse(
            list
                .get(Source.CACHE)
                .await()
                .metadata
                .hasPendingWrites(),
        )
        assertFalse(
            list
                .collection("items")
                .get(Source.CACHE)
                .await()
                .metadata
                .hasPendingWrites(),
        )
    }

    /** [block] with Ann offline on her open list Groceries with Milk, which the server holds. */
    private fun offline(block: suspend (listId: String, milk: ListItem) -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val listId = (lists.create(ListKind.PLAIN, "Groceries") as ListCreation.Created).id
            val jobs =
                listOf(
                    launch(start = CoroutineStart.UNDISPATCHED) { items.denials.collect { told.value += it } },
                    launch { items.open(listId).collect { open.value = it } },
                    launch { lists.overview().collect {} }, // keeps the lists in the phone's copy
                )
            try {
                until { true } // an add plans on the open list's copy
                items.add(listId, ItemFields("Milk"))
                db.waitForPendingWrites().await()
                val here = until { it.size == 1 }
                db.disableNetwork().await()
                block(listId, (here as OpenList.Open).items.single())
            } finally {
                jobs.forEach(Job::cancel)
            }
        }

    /** Back online under the stricter [rules], till [count] denials were classified as Rejected. */
    private suspend fun online(
        rules: () -> Unit,
        count: Int,
    ) {
        rules()
        try {
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            withTimeout(WAIT_MS) { repeat(count) { assertEquals(DeniedWrite.Rejected, kinds.receive()) } }
            db.waitForPendingWrites().await()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    private companion object {
        const val WAIT_MS = 10_000L
        val LONG = "M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1) // a name only the stricter rules deny
    }
}
