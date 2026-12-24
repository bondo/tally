package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.DocumentSnapshot
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.StepsOffered
import dk.bjarkebjarke.tally.domain.list.kept
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M3-02
// trace: M3-02.1
// trace: M3-04
// trace: M3-04.3
// trace: M3-04.4 ITEM-06.1 ITEM-06.4 ITEM-06.5 ITEM-06.7 ITEM-06.8 ITEM-07.1 ITEM-07.2 ITEM-07.4

/**
 * Undo and Redo of one phone's own changes against the Auth and Firestore emulators (`ui` job) with the project's
 * rules (M3-04.4): the reverse of each kind of change is sent as the batch the rules accept, online and offline, and
 * the list's counts equal a recount (#207). What another phone did meanwhile is written past the rules.
 */
@RunWith(AndroidJUnit4::class)
class ItemStepsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) { 2026 } }
    private val db get() = on.session.firestore()
    private val uid get() = checkNotNull(on.auth.currentUser).uid

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** Ann's new list "Films", open as the screen holds it, and its item "Dune", which the server has. */
    private inner class Screen(
        val listId: String,
    ) {
        val shown = MutableStateFlow<OpenList>(OpenList.Loading)
        var id = ""

        /** What it shows, by id, without the time of an add, which is an estimate until that is sent. */
        val state get() = (shown.value as OpenList.Open).items.associate { it.id to it.kept(null) }

        suspend fun until(test: (OpenList.Open) -> Boolean) =
            withTimeout(WAIT_MS) { shown.first { it is OpenList.Open && test(it) } as OpenList.Open }

        suspend fun item(id: String = this.id) =
            until { open -> open.items.any { it.id == id } }.items.first { it.id == id }

        suspend fun undo() = items.steps.undo(listId)

        suspend fun redo() = items.steps.redo(listId)

        suspend fun offered() = items.steps.offered(listId).first()

        suspend fun add(name: String) = (items.add(listId, ItemFields(name, 1979), true) as ItemAdd.Added).id

        suspend fun online() {
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
        }

        suspend fun stored(id: String = this.id): DocumentSnapshot = on.read("lists/$listId/items/$id")

        /** "Dune"'s have as another phone counts it. */
        fun elsewhere(have: Boolean) {
            val ticked = "have" to JSONObject().put("booleanValue", have)
            EmulatorRest.commitAsAdmin(
                update("lists/$listId/items/$id", ticked, "updatedBy" to str("bob")),
                update("lists/$listId", "haveCount" to int(if (have) 1 else 0)),
            )
        }

        fun list(vararg fields: Pair<String, JSONObject>) = EmulatorRest.commitAsAdmin(update("lists/$listId", *fields))
    }

    private fun withOpen(block: suspend Screen.() -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val screen = Screen((lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id)
            val collector = launch { items.open(screen.listId).collect(screen.shown) }
            try {
                screen.until { true }
                screen.id = (items.add(screen.listId, ItemFields("Dune", 1984)) as ItemAdd.Added).id
                screen.item()
                db.waitForPendingWrites().await()
                screen.block()
            } finally {
                collector.cancel()
            }
        }

    @Test
    fun eachKindOfChangeIsUndoneAndRedoneOnline() = eachKind(offline = false)

    @Test
    fun eachKindOfChangeIsUndoneAndRedoneOffline() = eachKind(offline = true)

    private fun eachKind(offline: Boolean) =
        withOpen {
            val added = stored()["createdAt"]
            if (offline) db.disableNetwork().await()
            val states = mutableListOf(state)
            val changed = suspend { until { state != states.last() }.let { states += state } }
            val back = suspend { expected: Map<String, ItemValues> -> until { state == expected } }
            val new = add("Alien")
            changed()
            val fields = ItemFields("Aliens", null, 2003)
            assertEquals(ItemSave.Saved, items.save(listId, item(new), fields, have = false))
            until { state[new] == ItemValues(fields, false, null) }
            states += state + (new to ItemValues(fields, true, null)) // two steps (H6), the edit first
            states += state
            assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
            changed()
            items.delete(listId, id) as ItemDelete.Deleted
            changed()
            for (expected in states.dropLast(1).reversed()) {
                assertTrue(undo() is ItemStep.Done)
                back(expected)
            }
            for (expected in states.drop(1)) {
                assertTrue(redo() is ItemStep.Done)
                back(expected)
            }
            assertEquals(StepsOffered(undo = true), offered())
            val taps = coroutineScope { List(states.size - 1) { async { undo() } }.awaitAll() } // all at once
            assertTrue("$taps", taps.all { it is ItemStep.Done })
            back(states.first())
            online()
            val stored = stored()
            val values = listOf("name", "have", "releaseYear", "createdBy", "createdAt").map { stored[it] }
            assertEquals(listOf("Dune", false, 1984L, uid, added), values) // OQ-37
            assertFalse(stored(new).exists())
            on.assertCountsEqualARecount(listId, 1, 0)
        }

    @Test // the time it was added was this phone's estimate, so its Redo asks for the server's
    fun anAddUndoneAndRedoneBeforeItWasSentGetsTheServersTime() =
        withOpen {
            db.disableNetwork().await()
            val new = add("Alien")
            assertTrue(undo() is ItemStep.Done)
            assertTrue(redo() is ItemStep.Done)
            online()
            val stored = stored(new)
            assertEquals(stored.getTimestamp("updatedAt"), stored.getTimestamp("createdAt"))
            on.assertCountsEqualARecount(listId, 2, 1)
        }

    // trace: M3-04.4 LIST-01.8
    @Test
    fun aRemovalStaysOnAFullListAndAReadOnlyListTakesNothingBack() =
        withOpen {
            EmulatorRest.commitAsAdmin(update("lists/$listId/items/$id", "createdBy" to str("bob")))
            until { it.items.single().createdBy == "bob" }
            items.delete(listId, id)
            db.waitForPendingWrites().await()
            list("itemCount" to int(CountedWrites.MAX_ITEMS))
            until { it.list.itemCount == CountedWrites.MAX_ITEMS }
            assertEquals(ItemStep.ListFull, undo())
            list("itemCount" to int(0), "schemaVersion" to int(ListSchema.KNOWN_VERSION + 1))
            until { !it.list.editable }
            assertEquals(ItemStep.ReadOnly, undo())
            list("schemaVersion" to int(ListSchema.KNOWN_VERSION))
            until { it.list.editable }
            assertEquals("Dune", (undo() as ItemStep.Done).name)
            db.waitForPendingWrites().await()
            assertEquals(listOf("Dune", null), stored().let { listOf(it["name"], it["createdBy"]) }) // H8: not by me
            on.assertCountsEqualARecount(listId, 1, 0)
        }

    // trace: M3-04.4 ITEM-06.3
    @Test // M3.md H4 (b)
    fun anUndoLeavesACheckAnotherPhoneTookOffAndPutOnSince() =
        withOpen {
            items.setHave(listId, id, true)
            db.waitForPendingWrites().await()
            for (have in listOf(false, true)) {
                elsewhere(have)
                until { it.items.single().have == have }
            }
            assertEquals(ItemSave.Saved, items.save(listId, item(), ItemFields("Arrakis", 1984), have = true))
            assertEquals("Arrakis", (undo() as ItemStep.Done).name)
            assertEquals(ItemStep.ChangedSince("Dune"), undo())
            db.waitForPendingWrites().await()
            assertEquals(listOf("Dune", true), stored().let { listOf(it["name"], it["have"]) })
            on.assertCountsEqualARecount(listId, 1, 1)
        }

    @Test
    fun aClosedListAndASignOutForgetTheChanges() =
        withOpen {
            items.steps.close(listId)
            assertEquals(StepsOffered(), offered())
            assertEquals(ItemStep.Nothing, undo())
            on.session.histories.begin(uid, listId) // opened again
            items.setHave(listId, id, true)
            assertEquals(StepsOffered(undo = true), offered())
            on.session.clear()
            assertEquals(StepsOffered(), offered())
            assertEquals(ItemStep.Failed, undo()) // the new instance's copy is empty
        }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
