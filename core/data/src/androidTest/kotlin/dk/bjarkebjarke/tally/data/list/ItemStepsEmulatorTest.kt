package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.StepsOffered
import dk.bjarkebjarke.tally.domain.list.kept
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M3-02 M3-02.1 M3-04 M3-04.1 ITEM-06.1 ITEM-06.4 ITEM-06.5 ITEM-06.7 ITEM-06.8 ITEM-07.1 ITEM-07.2

/**
 * Undo and Redo of one phone's own changes against the Auth and Firestore emulators (`ui` job) with the project's
 * rules (M3-04.1): the reverse of each kind of change is sent as the batch the rules accept, online and offline, and
 * the list's counts equal a recount (#207). On two phones: what follows the denial of a change made offline.
 */
@RunWith(AndroidJUnit4::class)
class ItemStepsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) { YEAR } }
    private var second: SecondPhone? = null
    private val db get() = on.session.firestore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        second?.tearDown()
        on.tearDown()
    }

    private suspend fun MutableStateFlow<OpenList>.until(test: (OpenList.Open) -> Boolean) =
        withTimeout(WAIT_MS) { first { it is OpenList.Open && test(it) } as OpenList.Open }

    private suspend fun MutableStateFlow<OpenList>.item(id: String): ListItem =
        until { it.has(id) }.items.first {
            it.id ==
                id
        }

    private fun OpenList.Open.has(id: String) = items.any { it.id == id }

    /** [block] with Ann's new list open, as the screen holds it ([shown]), and an item "Dune" on the server. */
    private fun withOpen(block: suspend (listId: String, shown: MutableStateFlow<OpenList>, id: String) -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            val listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
            val shown = MutableStateFlow<OpenList>(OpenList.Loading)
            val collector = launch { items.open(listId).collect { shown.value = it } }
            try {
                shown.until { true }
                val id = (items.add(listId, ItemFields("Dune", 1984)) as ItemAdd.Added).id
                shown.item(id)
                db.waitForPendingWrites().await()
                block(listId, shown, id)
            } finally {
                collector.cancel()
            }
        }

    @Test
    fun eachKindOfChangeIsUndoneAndRedoneOnlineAndOffline() =
        withOpen { listId, shown, id ->
            for (offline in listOf(false, true)) {
                if (offline) db.disableNetwork().await()
                val state = {
                    shown.value
                        .let { it as OpenList.Open }
                        .items
                        .associate { it.id to it.values() }
                }
                val states = mutableListOf(state())
                val changed = suspend { shown.until { state() != states.last() }.let { states += state() } }
                val new = (items.add(listId, ItemFields("Alien", 1979), have = true) as ItemAdd.Added).id
                changed()
                items.save(listId, shown.item(id), ItemFields("Arrakis"), have = false)
                changed()
                items.setHave(listId, id, true)
                changed()
                items.delete(listId, id)
                changed()
                val back = suspend { expected: Map<String, ItemValues> -> shown.until { state() == expected } }
                for (expected in states.dropLast(1).reversed()) {
                    assertTrue(items.steps.undo(listId) is ItemStep.Done)
                    back(expected)
                }
                for (expected in states.drop(1)) {
                    assertTrue(items.steps.redo(listId) is ItemStep.Done)
                    back(expected)
                }
                assertEquals(StepsOffered(undo = true), items.steps.offered(listId).first())
                repeat(states.size - 1) { items.steps.undo(listId) } // as fast as they are answered
                back(states.first())
                if (offline) db.enableNetwork().await()
                db.waitForPendingWrites().await()
                val stored = on.read("lists/$listId/items/$id")
                val values = listOf("name", "have", "releaseYear", "createdBy").map { stored[it] }
                assertEquals(listOf("Dune", false, 1984L, on.auth.currentUser?.uid), values)
                assertEquals(shown.item(id).createdAt, ListDocs.instant(stored, "createdAt")) // OQ-37
                assertTrue(!on.read("lists/$listId/items/$new").exists())
                on.assertCountsEqualARecount(listId, 1, 0)
            }
            // Offline throughout: the add's createdAt was this phone's estimate, so its Redo asks for the server's.
            db.disableNetwork().await()
            val late = (items.add(listId, ItemFields("Alien")) as ItemAdd.Added).id
            items.steps.undo(listId)
            assertTrue(items.steps.redo(listId) is ItemStep.Done)
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            val stored = on.read("lists/$listId/items/$late")
            assertEquals(stored.getTimestamp("updatedAt"), stored.getTimestamp("createdAt"))
            on.assertCountsEqualARecount(listId, 2, 0)
        }

    // trace: M3-04.1 LIST-01.8
    @Test
    fun aRemovalStaysOnAFullListAndAReadOnlyListTakesNothingBack() =
        withOpen { listId, shown, id ->
            items.delete(listId, id)
            db.waitForPendingWrites().await()
            EmulatorRest.commitAsAdmin(update("lists/$listId", "itemCount" to int(CountedWrites.MAX_ITEMS)))
            shown.until { it.list.itemCount == CountedWrites.MAX_ITEMS }
            assertEquals(ItemStep.ListFull, items.steps.undo(listId))
            val newer = "schemaVersion" to int(ListSchema.KNOWN_VERSION + 1)
            EmulatorRest.commitAsAdmin(update("lists/$listId", "itemCount" to int(0), newer))
            shown.until { !it.list.editable }
            assertEquals(ItemStep.ReadOnly, items.steps.undo(listId))
            EmulatorRest.commitAsAdmin(update("lists/$listId", "schemaVersion" to int(ListSchema.KNOWN_VERSION)))
            shown.until { it.list.editable }
            assertEquals("Dune", (items.steps.undo(listId) as ItemStep.Done).name)
            shown.item(id)
            db.waitForPendingWrites().await()
            on.assertCountsEqualARecount(listId, 1, 0)
        }

    // trace: M3-04.1 ITEM-03.1
    @Test
    fun theSnackbarsUndoAndUndoTakeOneRemovalBackOnce() =
        withOpen { listId, shown, id ->
            val deleted = (items.delete(listId, id) as ItemDelete.Deleted).item
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            shown.item(id)
            assertEquals(StepsOffered(undo = true, redo = true), items.steps.offered(listId).first())
            assertTrue(items.steps.redo(listId) is ItemStep.Done) // removed again
            assertTrue(items.steps.undo(listId) is ItemStep.Done)
            db.waitForPendingWrites().await()
            val gone = update("lists/$listId", "itemCount" to int(0), "haveCount" to int(0))
            val item = JSONObject().put("delete", EmulatorRest.document("lists/$listId/items/$id"))
            EmulatorRest.commitAsAdmin(item, gone) // another phone
            shown.until { it.items.isEmpty() }
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            db.waitForPendingWrites().await()
            on.assertCountsEqualARecount(listId, 0, 0)
        }

    @Test
    fun aClosedListAndASignOutForgetTheChanges() =
        withOpen { listId, _, id ->
            items.steps.close(listId)
            assertEquals(ItemStep.Nothing, items.steps.undo(listId))
            assertTrue(on.read("lists/$listId/items/$id").exists())
            on.session.histories.begin(checkNotNull(on.auth.currentUser).uid, listId)
            items.setHave(listId, id, true)
            assertEquals(StepsOffered(undo = true), items.steps.offered(listId).first())
            on.session.clear()
            assertEquals(StepsOffered(), items.steps.offered(listId).first())
            assertEquals(ItemStep.Failed, items.steps.undo(listId)) // the new instance's copy is empty
        }

    /**
     * [block] on Ann's list shared with Bob, open on his [SecondPhone] and on hers, with an item "Milk", ticked when
     * [have]. Both phones are offline; [Two.sync] sends what one of them queued.
     */
    private fun onTwoPhones(
        have: Boolean,
        block: suspend (Two) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val code = checkNotNull(on.households.inviteCode(on.member(on.households.create("Home"))))
        on.signIn("Bob")
        on.households.join(code)
        on.signIn("Ann")
        val listId = (lists.create(ListKind.PLAIN, "Groceries") as ListCreation.Created).id
        db.waitForPendingWrites().await()
        assertEquals(ListSharing.Done, lists.share(listId))
        val phone = SecondPhone(on).also { second = it }
        phone.signIn("Bob")
        val two = Two(listId, listOf(items, FirestoreItems(phone.session, phone.auth) { YEAR }))
        val collectors = two.phones.zip(two.shown).map { (at, shown) -> launch { at.open(listId).collect(shown) } }
        try {
            two.shown.forEach { shown -> shown.until { true } }
            two.id = (items.add(listId, ItemFields("Milk"), have) as ItemAdd.Added).id
            two.shown.forEach { shown -> shown.item(two.id) }
            db.waitForPendingWrites().await()
            two.dbs.forEach { it.disableNetwork().await() }
            block(two)
        } finally {
            collectors.forEach { it.cancel() }
        }
    }

    private inner class Two(
        val listId: String,
        val phones: List<FirestoreItems>,
    ) {
        var id = ""
        val shown = phones.map { MutableStateFlow<OpenList>(OpenList.Loading) }
        val dbs get() = listOf(db, checkNotNull(second).session.firestore())

        suspend fun sync(phone: Int) {
            dbs[phone].enableNetwork().await()
            dbs[phone].waitForPendingWrites().await()
        }
    }

    // trace: M3-04.1 ITEM-06.3
    // S1-01 of #1420: Bob's tick is denied, and his copy, which he wrote last, looks as if it was not.
    @Test
    fun twoUndosAfterADeniedTickAndARenameLeaveTheOtherPhonesTick() =
        onTwoPhones(have = false) { two ->
            val (ann, bob) = two.phones
            two.phones.forEach { assertEquals(ItemTick.Queued, it.setHave(two.listId, two.id, true)) }
            val milk =
                two.shown[1]
                    .until { it.items.single().have }
                    .items
                    .single()
            assertEquals(ItemSave.Saved, bob.save(two.listId, milk, ItemFields("Oat milk"), true))
            two.sync(0)
            two.sync(1)
            val phone = checkNotNull(second)
            val history = checkNotNull(phone.session.histories.of(phone.auth.currentUser?.uid, two.listId))
            withTimeout(WAIT_MS) { while (history.stacks().undo.size > 1) delay(POLL_MS) } // the denial is answered
            two.shown[0].until { it.items.single().name == "Oat milk" }
            assertTrue(bob.steps.undo(two.listId) is ItemStep.Done)
            assertEquals(ItemStep.Nothing, bob.steps.undo(two.listId))
            two.shown[0].until { it.items.single().run { name == "Milk" && have } }
            on.assertCountsEqualARecount(two.listId, 1, 1)
            assertTrue(ann.steps.undo(two.listId) is ItemStep.Done) // the tick is hers to undo
        }

    // trace: M3-04.1 ITEM-06.3
    @Test
    fun aDeleteSentAgainOverAnotherPhonesUntickIsNotUndone() =
        onTwoPhones(have = true) { two ->
            val (ann, bob) = two.phones
            assertEquals(ItemDelete.Deleted::class, ann.delete(two.listId, two.id)::class)
            assertEquals(ItemTick.Queued, bob.setHave(two.listId, two.id, false))
            two.sync(1)
            two.sync(0)
            two.shown[1].until { it.items.isEmpty() } // denied, as it counted a tick, and sent again
            // Undo would bring Milk back ticked, over Bob's untick.
            assertEquals(ItemStep.ChangedSince("Milk"), ann.steps.undo(two.listId))
            on.assertCountsEqualARecount(two.listId, 0, 0)
        }

    private companion object {
        const val YEAR = 2026
        const val WAIT_MS = 10_000L
        const val POLL_MS = 50L

        /** Without the estimate of an unsent add's time, which moves. */
        fun ListItem.values() = kept(null)
    }
}
