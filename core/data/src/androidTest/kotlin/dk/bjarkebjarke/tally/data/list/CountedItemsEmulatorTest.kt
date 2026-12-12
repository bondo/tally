package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

// trace: M2-20 ITEM-04.1

/**
 * M2-20 against the Auth and Firestore emulators (`ui` job) with the project's rules: tick, untick, delete and
 * (M2-20.3) Undo as M2-06's counted batches (PLAN 3.1 Items, 3.2), planned on the open list's copy, and the Undo's
 * adder (M2.md L5). After each write the list's `itemCount` and `haveCount` equal a recount of its items on the server
 * (#207).
 */
@RunWith(AndroidJUnit4::class)
class CountedItemsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) { YEAR } }
    private lateinit var bob: String

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private suspend fun synced() {
        on.session
            .firestore()
            .waitForPendingWrites()
            .await()
    }

    private suspend fun MutableStateFlow<OpenList>.until(test: (OpenList.Open) -> Boolean) =
        withTimeout(WAIT_MS) { first { it is OpenList.Open && test(it) } }

    /** The stored counts are [counts], and so is a recount of the items on the server. */
    private suspend fun assertCountsEqualARecount(
        listId: String,
        vararg counts: Long,
    ) {
        val all = on.session.firestore().collection("lists/$listId/items")
        val recount = listOf(all, all.whereEqualTo("have", true)).map { it.count().get(AggregateSource.SERVER).await() }
        val list = on.read("lists/$listId")
        assertEquals(counts.toList(), recount.map { it.count })
        assertEquals(counts.toList(), listOf(list["itemCount"], list["haveCount"]))
    }

    /** [block] with Ann's new list open, as the screen holds it ([shown]), and the items [names] added to it. */
    private fun withOpen(
        vararg names: String,
        block: suspend (listId: String, shown: MutableStateFlow<OpenList>, ids: List<String>) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
        val shown = MutableStateFlow<OpenList>(OpenList.Loading)
        val collector = launch { items.open(listId).collect { shown.value = it } }
        try {
            val ids = names.map { (items.add(listId, ItemFields(it, 1984)) as ItemAdd.Added).id }
            shown.until { it.items.size == names.size }
            block(listId, shown, ids)
        } finally {
            collector.cancel()
        }
    }

    /**
     * [block] on Ann's list, shared with the household she and Bob are in (Bob's uid in [bob]), open as the screen
     * holds it ([shown]).
     */
    private fun shared(block: suspend CoroutineScope.(listId: String, shown: MutableStateFlow<OpenList>) -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val code = checkNotNull(on.households.inviteCode(home))
            val listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
            synced()
            seed(update("lists/$listId", "sharedWith" to str(home))) // M2-21's share
            bob = on.signIn("Bob")
            on.households.join(code)
            on.signIn("Ann")
            val shown = MutableStateFlow<OpenList>(OpenList.Loading)
            val collector = launch { items.open(listId).collect { shown.value = it } }
            try {
                block(listId, shown)
            } finally {
                collector.cancel()
            }
        }

    /** Whether the phone's copy of [path] holds a write not yet acknowledged. */
    private suspend fun unsent(path: String) =
        on.session
            .firestore()
            .document(path)
            .get(Source.CACHE)
            .await()
            .metadata
            .hasPendingWrites()

    @Test
    fun aTickAndAnUntickAreEachCounted() =
        withOpen("Dune") { listId, _, (id) ->
            assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
            synced()
            assertEquals(id, on.read("lists/$listId")["countedItem"])
            assertCountsEqualARecount(listId, 1, 1)
            assertEquals(ItemTick.Queued, items.setHave(listId, id, false))
            synced()
            assertEquals(false, on.read("lists/$listId/items/$id")["have"])
            assertCountsEqualARecount(listId, 1, 0)
            assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
            synced()
            assertCountsEqualARecount(listId, 1, 1)
        }

    @Test
    fun aTickOrUntickTheCopyHoldsAlreadySendsNothing() =
        withOpen("Dune", "Arrakis") { listId, _, (dune, arrakis) ->
            items.setHave(listId, dune, true)
            synced()
            val ticked = on.read("lists/$listId/items/$dune").getTimestamp("updatedAt")
            // Offline, so a batch sent by mistake stays unsent till it is checked: a denial would leave nothing to see.
            on.session
                .firestore()
                .disableNetwork()
                .await()
            assertEquals(ItemTick.Queued, items.setHave(listId, dune, true))
            assertEquals(ItemTick.Queued, items.setHave(listId, arrakis, false))
            assertEquals(
                listOf(false, false, false),
                listOf("", "/items/$dune", "/items/$arrakis").map {
                    unsent("lists/$listId$it")
                },
            )
            on.session
                .firestore()
                .enableNetwork()
                .await()
            synced()
            assertEquals(ticked, on.read("lists/$listId/items/$dune").getTimestamp("updatedAt"))
            assertCountsEqualARecount(listId, 2, 1)
        }

    @Test
    fun aDeleteCountsTheHaveTheCopyHeldAndAnswersTheItem() =
        withOpen("Dune", "Arrakis") { listId, shown, (dune, arrakis) ->
            items.setHave(listId, dune, true)
            synced()
            // The delete answers the item as the copy held it, for the Undo (M2-20.3).
            val notHad = (items.delete(listId, arrakis) as ItemDelete.Deleted).item
            assertEquals(listOf("Arrakis", false, 1984), listOf(notHad.name, notHad.have, notHad.releaseYear))
            synced()
            assertCountsEqualARecount(listId, 1, 1)
            assertEquals(true, (items.delete(listId, dune) as ItemDelete.Deleted).item.have)
            shown.until { it.items.isEmpty() }
            assertEquals(ItemTick.Removed, items.setHave(listId, dune, false))
            assertEquals(ItemDelete.Removed, items.delete(listId, dune))
            synced()
            assertFalse(on.read("lists/$listId/items/$dune").exists())
            assertCountsEqualARecount(listId, 0, 0)
            assertEquals(ItemTick.Failed, items.setHave("noSuchList0000000000", dune, true))
            assertEquals(ItemDelete.Failed, items.delete("noSuchList0000000000", dune))
        }

    // trace: M2-20.3 ITEM-03.1
    @Test
    fun anUndoRestoresTheItemAsItWasCountedAndSendsNothingOnceTheCopyHoldsItAgain() =
        withOpen("Dune") { listId, shown, (id) ->
            items.setHave(listId, id, true)
            synced()
            val ticked = on.read("lists/$listId/items/$id")
            val deleted = (items.delete(listId, id) as ItemDelete.Deleted).item
            shown.until { it.items.isEmpty() }
            synced()
            assertCountsEqualARecount(listId, 0, 0)
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            synced()
            // The copy holds it again: no second create. Offline, so a create sent by mistake stays unsent till it is
            // checked; online the server would deny it (the item exists) and leave nothing to see (R1-01).
            network(false)
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            assertEquals(listOf(false, false), listOf("", "/items/$id").map { unsent("lists/$listId$it") })
            network(true)
            val restored = on.read("lists/$listId/items/$id")
            // createdAt as it was (OQ-37). The emulator stamps whole milliseconds; the microseconds a Date read would
            // drop are checked on the seeded item in the shared-list test.
            val keys = listOf("name", "have", "releaseYear", "createdBy", "createdAt")
            assertEquals(keys.map { ticked[it] }, keys.map { restored[it] })
            assertNotEquals(ticked.getTimestamp("updatedAt"), restored.getTimestamp("updatedAt"))
            assertCountsEqualARecount(listId, 1, 1)
            assertEquals(ItemTick.Queued, items.setHave(listId, id, false))
            synced()
            assertCountsEqualARecount(listId, 1, 0)
            assertEquals(ItemUndo.Failed, items.undo("noSuchList0000000000", deleted))
        }

    @Test
    fun anUndoOfAnItemWhoseAddIsUnsentLetsTheServerStampItsCreatedAt() =
        withOpen { listId, shown, _ ->
            network(false)
            val id = (items.add(listId, ItemFields("Dune", 1984)) as ItemAdd.Added).id
            shown.until { it.items.size == 1 }
            val deleted = (items.delete(listId, id) as ItemDelete.Deleted).item
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            // The copy's createdAt was this phone's estimate: a clock ahead of the server would fail createdAt <=
            // request.time (OQ-37), so the Undo sends the server's time instead.
            val restored =
                on.session
                    .firestore()
                    .document("lists/$listId/items/$id")
                    .get(Source.CACHE)
                    .await()
            assertEquals(null, restored.getTimestamp("createdAt", ServerTimestampBehavior.NONE))
            network(true)
            synced()
            val stamped = on.read("lists/$listId/items/$id").getTimestamp("createdAt")
            assertCountsEqualARecount(listId, 1, 0)
            // Deleted again now that the copy holds the server's createdAt: that Undo restores it (OQ-37, R1-03).
            val again = (items.delete(listId, id) as ItemDelete.Deleted).item
            assertEquals(ItemUndo.Queued, items.undo(listId, again))
            synced()
            assertEquals(stamped, on.read("lists/$listId/items/$id").getTimestamp("createdAt"))
            assertCountsEqualARecount(listId, 1, 0)
        }

    private suspend fun network(connected: Boolean) {
        val firestore = on.session.firestore()
        (if (connected) firestore.enableNetwork() else firestore.disableNetwork()).await()
    }

    @Test
    fun anUndoOnAFullListAnswersListFullAndSendsNothing() =
        withOpen("Dune") { listId, shown, (id) ->
            val deleted = (items.delete(listId, id) as ItemDelete.Deleted).item
            synced()
            seed(update("lists/$listId", "itemCount" to int(CountedWrites.MAX_ITEMS))) // another phone's adds
            shown.until { it.list.itemCount == CountedWrites.MAX_ITEMS }
            assertEquals(ItemUndo.ListFull, items.undo(listId, deleted))
            assertFalse(unsent("lists/$listId"))
            synced()
            assertFalse(on.read("lists/$listId/items/$id").exists())
        }

    @Test
    fun anUndoRestoresAMembersAdderOnASharedListAndNoneForAnotherAdderOnAListThatIsPrivateAgain() =
        shared { listId, shown ->
            val at = JSONObject().put("timestampValue", "2026-01-01T00:00:00.123456Z")
            val fields = arrayOf("name" to str("Dune"), "have" to JSONObject().put("booleanValue", false))
            val item = "lists/$listId/items/$ITEM"
            seed(
                update(item, *fields, "createdBy" to str(bob), "createdAt" to at, "updatedAt" to at),
                update("lists/$listId", "itemCount" to int(1)),
            )
            // A former member: the adder is no longer in the household, and the list is private again.
            val left = { seed(update(item, "createdBy" to str(LEFT)), update("lists/$listId", "sharedWith" to NULL)) }
            for ((adder, restored) in listOf(bob to bob, LEFT to null)) {
                if (adder == LEFT) left()
                shown.until {
                    it.items.singleOrNull()?.createdBy == adder && (adder == bob) == (it.list.sharedWith != null)
                }
                val deleted = (items.delete(listId, ITEM) as ItemDelete.Deleted).item
                shown.until { it.items.isEmpty() }
                assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
                synced()
                val back = on.read(item)
                assertEquals(listOf(restored, on.auth.currentUser?.uid), listOf(back["createdBy"], back["updatedBy"]))
                assertEquals("2026-01-01T00:00:00.123456Z", back.getTimestamp("createdAt")?.let(::iso))
                assertCountsEqualARecount(listId, 1, 0)
            }
        }

    private companion object {
        const val YEAR = 2026
        const val WAIT_MS = 10_000L
        const val ITEM = "bobsItem000000000000"
        const val LEFT = "someoneWhoLeft000000"
        val NULL: JSONObject = JSONObject().put("nullValue", JSONObject.NULL)

        fun str(value: String): JSONObject = JSONObject().put("stringValue", value)

        fun int(value: Int): JSONObject = JSONObject().put("integerValue", "$value")

        /** [timestamp] as RFC 3339 with all its digits, as the REST API writes it. */
        fun iso(timestamp: Timestamp): String =
            Instant.ofEpochSecond(timestamp.seconds, timestamp.nanoseconds.toLong()).toString()

        /** A REST write that sets only [fields] of the document at [path]. */
        fun update(
            path: String,
            vararg fields: Pair<String, JSONObject>,
        ): JSONObject {
            val values = JSONObject()
            fields.forEach { (key, value) -> values.put(key, value) }
            val mask = JSONObject().put("fieldPaths", JSONArray(fields.map { it.first }))
            return JSONObject()
                .put("update", JSONObject().put("name", EmulatorRest.document(path)).put("fields", values))
                .put("updateMask", mask)
        }

        /** Seeds [writes] past the rules, as another flow writes them (M2-21's share, another phone's add). */
        fun seed(vararg writes: JSONObject) {
            EmulatorRest.commitAsAdmin(*writes)
        }
    }
}
