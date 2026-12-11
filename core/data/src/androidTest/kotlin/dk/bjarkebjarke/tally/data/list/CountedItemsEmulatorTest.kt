package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.AggregateSource
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
 * M2-06's counted batches (PLAN 3.1 Items, 3.2), and two phones racing them offline (#207): after each race the list's
 * `itemCount` and `haveCount` equal a recount. Ann is on the main instance, Bob on a second app with its own copy.
 */
@RunWith(AndroidJUnit4::class)
class CountedItemsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val ann by lazy { Phone(on.session, on.auth) }
    private val bob by lazy {
        val app = FirebaseEmulator.secondApp(InstrumentationRegistry.getInstrumentation().targetContext)
        Phone(FirestoreSession { FirebaseEmulator.firestore(app) }, FirebaseAuth.getInstance(app))
    }
    private val shown = mutableListOf<Job>()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        on.emulatorTest { bob.session.clear() }
        bob.auth.signOut()
        on.tearDown()
    }

    /** A phone: its instance, its [items] and what its open list shows. */
    private class Phone(
        val session: FirestoreSession,
        val auth: FirebaseAuth,
    ) {
        val items = FirestoreItems(session, auth) { YEAR }
        val db get() = session.firestore()
        val open = MutableStateFlow<OpenList>(OpenList.Loading)

        suspend fun offline() {
            db.disableNetwork().await()
        }

        /** Back online, till the server answered every queued write, the denied ones too. */
        suspend fun synced() {
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
        }

        suspend fun shows(test: (List<ListItem>) -> Boolean) =
            withTimeout(WAIT_MS) { open.first { it is OpenList.Open && test(it.items) } as OpenList.Open }.items
    }

    private fun CoroutineScope.open(
        phone: Phone,
        listId: String,
    ) {
        shown += launch { phone.items.open(listId).collect { phone.open.value = it } }
    }

    /** [block] on Ann's list, shared with the household she and Bob are in and open on both phones as [open] says. */
    private fun shared(
        openOnBoth: Boolean = true,
        block: suspend CoroutineScope.(listId: String) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val code = checkNotNull(on.households.inviteCode(home))
        val listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
        ann.synced()
        seed(listOf(JSONObject().put("update", doc("lists/$listId", "sharedWith" to str(home))).mask("sharedWith")))
        on.signIn("Bob")
        on.households.join(code)
        on.signIn("Ann")
        bob.auth.signInWithCredential(GoogleAuthProvider.getCredential(on.googleToken("Bob"), null)).await()
        try {
            if (openOnBoth) listOf(ann, bob).forEach { open(it, listId) }
            block(listId)
        } finally {
            shown.forEach(Job::cancel)
        }
    }

    /** The stored counts are [counts], and so is a recount of the items on the server. */
    private suspend fun assertCountsEqualARecount(
        listId: String,
        vararg counts: Long,
    ) {
        val all = ann.db.collection("lists/$listId/items")
        val recount = listOf(all, all.whereEqualTo("have", true)).map { it.count().get(AggregateSource.SERVER).await() }
        val list = on.read("lists/$listId")
        assertEquals(counts.toList(), recount.map { it.count })
        assertEquals(counts.toList(), listOf(list["itemCount"], list["haveCount"]))
    }

    @Test
    fun aTickAnUntickADeleteAndAnUndoAreCountedAndTheUndoRestoresTheItemAsItWas() =
        shared(openOnBoth = false) { listId ->
            open(ann, listId)
            val id = (ann.items.add(listId, ItemFields("Dune", 1984)) as ItemAdd.Added).id
            ann.shows { it.size == 1 }
            assertEquals(ItemTick.Queued, ann.items.setHave(listId, id, true))
            ann.synced()
            val ticked = on.read("lists/$listId/items/$id")
            assertEquals(id, on.read("lists/$listId")["countedItem"])
            assertCountsEqualARecount(listId, 1, 1)
            // A tick the copy holds writes nothing; the delete answers the item as the copy held it, for the Undo.
            assertEquals(ItemTick.Queued, ann.items.setHave(listId, id, true))
            val deleted = (ann.items.delete(listId, id) as ItemDelete.Deleted).item
            assertEquals(listOf("Dune", true, 1984), listOf(deleted.name, deleted.have, deleted.releaseYear))
            ann.shows { it.isEmpty() }
            assertEquals(ItemTick.Removed, ann.items.setHave(listId, id, false))
            assertEquals(ItemDelete.Removed, ann.items.delete(listId, id))
            ann.synced()
            assertFalse(on.read("lists/$listId/items/$id").exists())
            assertCountsEqualARecount(listId, 0, 0)
            assertEquals(ItemUndo.Queued, ann.items.undo(listId, deleted))
            assertEquals(ItemUndo.Queued, ann.items.undo(listId, deleted)) // the copy holds it again: no second create
            ann.synced()
            val restored = on.read("lists/$listId/items/$id")
            val keys = listOf("name", "have", "releaseYear", "createdBy", "createdAt")
            assertEquals(keys.map { ticked[it] }, keys.map { restored[it] })
            assertCountsEqualARecount(listId, 1, 1)
            assertNotEquals(ticked.getTimestamp("updatedAt"), restored.getTimestamp("updatedAt"))
            assertEquals(ItemTick.Queued, ann.items.setHave(listId, id, false))
            ann.synced()
            assertCountsEqualARecount(listId, 1, 0)
        }

    @Test
    fun anUndoOfAFormerMembersItemOnAListThatIsPrivateAgainHasNoAdder() =
        shared(openOnBoth = false) { listId ->
            open(ann, listId)
            val id = (ann.items.add(listId, ItemFields("Dune")) as ItemAdd.Added).id
            ann.synced()
            val former = "createdBy" to str(LEFT)
            val unshared = JSONObject().put("update", doc("lists/$listId", "sharedWith" to NULL)).mask("sharedWith")
            seed(listOf(JSONObject().put("update", doc("lists/$listId/items/$id", former)).mask("createdBy"), unshared))
            withTimeout(WAIT_MS) {
                ann.open.first {
                    it is OpenList.Open && it.list.sharedWith == null &&
                        it.items.singleOrNull()?.createdBy == LEFT
                }
            }
            val deleted = (ann.items.delete(listId, id) as ItemDelete.Deleted).item
            assertEquals(ItemUndo.Queued, ann.items.undo(listId, deleted))
            ann.synced()
            assertEquals(null, on.read("lists/$listId/items/$id")["createdBy"])
            assertCountsEqualARecount(listId, 1, 0)
        }

    @Test
    fun twoPhonesTickingOneItemOfflineCountItOnce() =
        shared { listId ->
            val id = (ann.items.add(listId, ItemFields("Dune")) as ItemAdd.Added).id
            bob.shows { it.size == 1 }
            listOf(ann, bob).forEach { it.offline() }
            listOf(ann, bob).forEach { assertEquals(ItemTick.Queued, it.items.setHave(listId, id, true)) }
            listOf(ann, bob).forEach { it.synced() } // Bob's batch is denied as a whole (M2.md L2)
            assertCountsEqualARecount(listId, 1, 1)
            bob.shows { it.single().have }
        }

    @Test
    fun anUntickRacingAnUntickAndATickEndsTicked() =
        shared { listId ->
            val id = (ann.items.add(listId, ItemFields("Dune")) as ItemAdd.Added).id
            ann.items.setHave(listId, id, true)
            bob.shows { it.singleOrNull()?.have == true }
            listOf(ann, bob).forEach { it.offline() }
            ann.items.setHave(listId, id, false)
            bob.items.setHave(listId, id, false)
            bob.items.setHave(listId, id, true)
            listOf(ann, bob).forEach { it.synced() } // Bob's untick is denied, his tick lands
            assertCountsEqualARecount(listId, 1, 1)
            ann.shows { it.single().have }
        }

    @Test
    fun twoPhonesDeletingOneItemOfflineCountItOnce() =
        shared { listId ->
            val id = (ann.items.add(listId, ItemFields("Dune")) as ItemAdd.Added).id
            ann.items.setHave(listId, id, true)
            bob.shows { it.singleOrNull()?.have == true }
            listOf(ann, bob).forEach { it.offline() }
            listOf(
                ann,
                bob,
            ).forEach { assertEquals(true, (it.items.delete(listId, id) as ItemDelete.Deleted).item.have) }
            listOf(ann, bob).forEach { it.synced() }
            assertCountsEqualARecount(listId, 0, 0)
            bob.shows { it.isEmpty() }
        }

    @Test
    fun anUndoAfterAnotherPhonesDeleteRestoresTheItemWithItsAdder() =
        shared { listId ->
            val id = (bob.items.add(listId, ItemFields("Dune")) as ItemAdd.Added).id
            ann.shows { it.size == 1 }
            bob.offline()
            ann.items.delete(listId, id)
            ann.synced()
            val deleted = (bob.items.delete(listId, id) as ItemDelete.Deleted).item
            assertEquals(ItemUndo.Queued, bob.items.undo(listId, deleted))
            bob.synced() // Bob's delete is denied, his Undo creates the item again
            ann.shows { it.size == 1 }
            assertCountsEqualARecount(listId, 1, 0)
            // Ann's Undo of Bob's item restores Bob, a member of the list's household, as its adder (M2.md L5).
            val again = (ann.items.delete(listId, id) as ItemDelete.Deleted).item
            assertEquals(ItemUndo.Queued, ann.items.undo(listId, again))
            ann.synced()
            val bobs = checkNotNull(bob.auth.currentUser).uid
            assertEquals(listOf(bobs, bobs), listOf(deleted.createdBy, on.read("lists/$listId/items/$id")["createdBy"]))
            assertCountsEqualARecount(listId, 1, 0)
        }

    @Test
    fun ofTwoPhonesAddingThe2000thItemOfflineOneIsDenied() =
        shared(openOnBoth = false) { listId ->
            val uid = checkNotNull(on.auth.currentUser).uid
            val item = { n: Int ->
                doc("lists/$listId/items/seed$n", "name" to str("Item $n"), "createdBy" to str(uid))
            }
            val count = JSONObject().put("update", doc("lists/$listId", "itemCount" to int(SEEDED))).mask("itemCount")
            ((0 until SEEDED).map { JSONObject().put("update", item(it)) } + count).chunked(PAGE).forEach { seed(it) }
            for (phone in listOf(ann, bob)) {
                phone.db
                    .document("lists/$listId")
                    .get()
                    .await() // the list doc in the copy, for the cap
                phone.offline()
            }
            listOf(
                ann,
                bob,
            ).forEach { assertEquals(ItemAdd.Added::class, it.items.add(listId, ItemFields("Last"))::class) }
            listOf(ann, bob).forEach { it.synced() } // the 2,001st is denied (M2.md L8)
            assertCountsEqualARecount(listId, CAP, 0)
            assertEquals(ItemAdd.ListFull, ann.items.add(listId, ItemFields("One more")))
        }

    private companion object {
        const val YEAR = 2026
        const val WAIT_MS = 10_000L
        const val SEEDED = 1999
        const val CAP = 2000L
        const val PAGE = 400
        const val LEFT = "someoneWhoLeft000000"
        val NULL: JSONObject = JSONObject().put("nullValue", JSONObject.NULL)

        fun str(value: String): JSONObject = JSONObject().put("stringValue", value)

        fun int(value: Int): JSONObject = JSONObject().put("integerValue", "$value")

        /** A REST document at [path] with [fields]; a seeded item gets the keys it needs not given. */
        fun doc(
            path: String,
            vararg fields: Pair<String, JSONObject>,
        ): JSONObject {
            val values = JSONObject()
            if ("/items/" in path) {
                val at = JSONObject().put("timestampValue", "2026-01-01T00:00:00Z")
                listOf("have" to JSONObject().put("booleanValue", false), "createdAt" to at, "updatedAt" to at)
                    .forEach { (key, value) -> values.put(key, value) }
            }
            fields.forEach { (key, value) -> values.put(key, value) }
            return JSONObject().put("name", EmulatorRest.document(path)).put("fields", values)
        }

        /** This write changes only [keys] of its document. */
        fun JSONObject.mask(vararg keys: String): JSONObject =
            put("updateMask", JSONObject().put("fieldPaths", JSONArray(keys.toList())))

        /** Seeds [writes] past the rules, as another flow (M2-21's share, a former member's item, 1,999 adds). */
        fun seed(writes: List<JSONObject>) {
            EmulatorRest.commitAsAdmin(*writes.toTypedArray())
        }
    }
}
