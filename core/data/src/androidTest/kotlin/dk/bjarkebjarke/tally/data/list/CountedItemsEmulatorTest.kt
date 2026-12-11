package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.AggregateSource
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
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

/**
 * M2-20 against the Auth and Firestore emulators (`ui` job) with the project's rules: tick, untick, delete and Undo as
 * M2-06's counted batches (PLAN 3.1 Items, 3.2) and the Undo's adder (M2.md L5), on Ann's list shared with the
 * household she and Bob are in. After each write the list's `itemCount` and `haveCount` equal a recount (#207).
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

    /** [block] on Ann's list, shared with the household she and Bob are in, open as the screen holds it ([shown]). */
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

    @Test
    fun aTickAnUntickADeleteAndAnUndoAreCountedAndTheUndoRestoresTheItemAsItWas() =
        shared { listId, shown ->
            shown.until { true } // the sign-in emptied the copy: an add plans on the open list's copy of the list
            val id = (items.add(listId, ItemFields("Dune", 1984)) as ItemAdd.Added).id
            shown.until { it.items.size == 1 }
            assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
            synced()
            val ticked = on.read("lists/$listId/items/$id")
            assertEquals(id, on.read("lists/$listId")["countedItem"])
            assertCountsEqualARecount(listId, 1, 1)
            // A tick the copy holds writes nothing; the delete answers the item as the copy held it, for the Undo.
            assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
            val deleted = (items.delete(listId, id) as ItemDelete.Deleted).item
            assertEquals(listOf("Dune", true, 1984), listOf(deleted.name, deleted.have, deleted.releaseYear))
            shown.until { it.items.isEmpty() }
            assertEquals(ItemTick.Removed, items.setHave(listId, id, false))
            assertEquals(ItemDelete.Removed, items.delete(listId, id))
            synced()
            assertFalse(on.read("lists/$listId/items/$id").exists())
            assertCountsEqualARecount(listId, 0, 0)
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted)) // the copy holds it again: no second create
            synced()
            val restored = on.read("lists/$listId/items/$id")
            val keys = listOf("name", "have", "releaseYear", "createdBy", "createdAt")
            assertEquals(keys.map { ticked[it] }, keys.map { restored[it] })
            assertNotEquals(ticked.getTimestamp("updatedAt"), restored.getTimestamp("updatedAt"))
            assertCountsEqualARecount(listId, 1, 1)
            assertEquals(ItemTick.Queued, items.setHave(listId, id, false))
            synced()
            assertCountsEqualARecount(listId, 1, 0)
        }

    @Test
    fun anUndoRestoresAMembersAdderOnASharedListAndNoneForAnotherAdderOnAPrivateList() =
        shared { listId, shown ->
            val at = JSONObject().put("timestampValue", "2026-01-01T00:00:00Z")
            val fields = arrayOf("name" to str("Dune"), "have" to JSONObject().put("booleanValue", false))
            val item = "lists/$listId/items/$ITEM"
            seed(
                update(item, *fields, "createdBy" to str(bob), "createdAt" to at, "updatedAt" to at),
                update("lists/$listId", "itemCount" to JSONObject().put("integerValue", "1")),
            )
            // A former member: the adder is no longer in the household, and the list is private again.
            val left = { seed(update(item, "createdBy" to str(LEFT)), update("lists/$listId", "sharedWith" to NULL)) }
            for ((adder, restored) in listOf(bob to bob, LEFT to null)) {
                if (adder == LEFT) left()
                shown.until {
                    it.items.singleOrNull()?.createdBy == adder &&
                        (adder == bob) == (it.list.sharedWith != null)
                }
                val deleted = (items.delete(listId, ITEM) as ItemDelete.Deleted).item
                assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
                synced()
                assertEquals(restored, on.read(item)["createdBy"])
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
