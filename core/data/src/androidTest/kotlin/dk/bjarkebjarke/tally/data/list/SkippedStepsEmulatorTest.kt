package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.StepsOffered
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M3-28 ITEM-06.3 ITEM-07.1 ITEM-07.2
// trace: M3-28.1 ITEM-06.3 ITEM-07.1 ITEM-07.2

/**
 * One tap on Undo or Redo passes over all changes with nothing left to take back (M3-28.1; M3.md H4), against the Auth
 * and Firestore emulators (`ui` job) with the project's rules: the contract that `ItemStepsTest` has on the fake. Not
 * past a change refused while the tap waits: `ItemStepsEmulatorTest`.
 */
@RunWith(AndroidJUnit4::class)
class SkippedStepsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) { 2026 } }
    private val shown = MutableStateFlow<OpenList>(OpenList.Loading)
    private val db get() = on.session.firestore()
    private val uid get() = on.auth.currentUser?.uid
    private var listId = ""
    private var dune = ""
    private var films = listOf<String>()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    private suspend fun until(test: (OpenList.Open) -> Boolean) =
        withTimeout(WAIT_MS) { shown.first { it is OpenList.Open && test(it) } as OpenList.Open }

    private suspend fun add(name: String) = (items.add(listId, ItemFields(name)) as ItemAdd.Added).id

    /** Ann's list with "Dune" and [FILMS] more items on it, none of them a step, opened. */
    private fun withFilms(block: suspend () -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
            dune = add("Dune")
            films = List(FILMS) { add("Film $it") }
            db.waitForPendingWrites().await()
            val collector = launch { items.open(listId).collect(shown) }
            try {
                until { it.items.size == FILMS + 1 }
                block()
            } finally {
                collector.cancel()
            }
        }

    private suspend fun undo() = items.steps.undo(listId)

    private suspend fun redo() = items.steps.redo(listId)

    private suspend fun tick(id: String) = assertEquals(ItemTick.Queued, items.setHave(listId, id, true))

    private suspend fun rename() {
        val opened = until { true }.items.single { it.id == dune }
        assertEquals(ItemSave.Saved, items.save(listId, opened, ItemFields("Arrakis"), opened.have))
        until { open -> open.items.any { it.name == "Arrakis" } }
    }

    /** Another phone gives each of [films] this [have], as it counts them, and this phone sees that. */
    private suspend fun elsewhere(
        have: Boolean,
        vararg list: Pair<String, JSONObject>,
    ) {
        db.waitForPendingWrites().await()
        val value = "have" to JSONObject().put("booleanValue", have)
        val writes = films.map { update("lists/$listId/items/$it", value, "updatedBy" to str("bob")) }
        val counts = arrayOf("haveCount" to int(if (have) FILMS else 0), *list)
        EmulatorRest.commitAsAdmin(*writes.toTypedArray(), update("lists/$listId", *counts))
        until { open -> open.items.filter { it.id in films }.all { it.have == have && it.updatedBy != uid } }
    }

    private suspend fun ticksTakenOff() {
        films.forEach { tick(it) }
        elsewhere(have = false)
    }

    /** The server has "Dune" with this [name], and each of [films] as the other phone left it. */
    private suspend fun assertStored(
        name: String,
        have: Int = 0,
    ) {
        db.waitForPendingWrites().await()
        assertEquals(name, on.read("lists/$listId/items/$dune")["name"])
        assertTrue(films.none { on.read("lists/$listId/items/$it")["updatedBy"] == uid }) // M2-25 clears "bob"
        on.assertCountsEqualARecount(listId, FILMS + 1L, have.toLong())
    }

    @Test
    fun oneTapPassesOverThirtyTicksTakenOffToMyOlderRename() =
        withFilms {
            rename()
            ticksTakenOff()
            val (count, end) = undo() as ItemStep.Skipped
            assertEquals(FILMS to "Arrakis", count to (end as ItemStep.Done).name)
            assertEquals(StepsOffered(redo = true), items.steps.offered(listId).first())
            assertEquals(ItemStep.Nothing, undo())
            assertStored("Dune")
        }

    @Test
    fun oneTapPassesOverThirtyTicksTakenOffWithNothingOlder() =
        withFilms {
            ticksTakenOff()
            assertEquals(ItemStep.Skipped(FILMS, ItemStep.Nothing), undo())
            assertEquals(StepsOffered(), items.steps.offered(listId).first())
            assertStored("Dune")
        }

    @Test
    fun aTapThatPassesOverChangesEndsAtARemovalWhileTheListIsFull() =
        withFilms {
            items.delete(listId, dune)
            films.forEach { tick(it) }
            elsewhere(have = false, "itemCount" to int(CountedWrites.MAX_ITEMS))
            until { it.list.itemCount == CountedWrites.MAX_ITEMS }
            assertEquals(ItemStep.Skipped(FILMS, ItemStep.ListFull), undo())
            assertEquals(ItemStep.ListFull, undo()) // it stays, and the others are not said again
            EmulatorRest.commitAsAdmin(update("lists/$listId", "itemCount" to int(FILMS)))
            until { it.list.itemCount == FILMS }
            assertEquals("Dune", (undo() as ItemStep.Done).name)
            assertStored("Dune")
        }

    @Test
    fun ofTwoQuickTapsTheFirstPassesOverAllAndTheSecondIsOfTheChangeBefore() =
        withFilms {
            tick(dune)
            rename()
            ticksTakenOff()
            EmulatorRest.commitAsAdmin(update("lists/$listId", "haveCount" to int(1))) // "Dune" is ticked too
            until { it.list.haveCount == 1 }
            // where the screen taps: elsewhere the second tap can overtake
            val taps = withContext(Dispatchers.Main.immediate) { List(2) { async { undo() } }.awaitAll() }
            val (count, end) = taps.first() as ItemStep.Skipped
            assertEquals(FILMS to "Arrakis", count to (end as ItemStep.Done).name)
            assertEquals("Dune", (taps.last() as ItemStep.Done).name)
            assertStored("Dune")
        }

    @Test
    fun aChangeMadeWhileTwoTapsPassOverOthersIsLeftAlone() =
        withFilms {
            ticksTakenOff()
            val history = checkNotNull(on.session.histories.of(uid, listId))
            withContext(Dispatchers.Main.immediate) {
                val taps = List(2) { async { undo() } }
                while (history.stacks().undo.size > FILMS - 3) yield()
                tick(dune)
                assertTrue(
                    taps.awaitAll().none { it is ItemStep.Done || (it as? ItemStep.Skipped)?.end is ItemStep.Done },
                )
            }
            db.waitForPendingWrites().await()
            assertEquals(true, on.read("lists/$listId/items/$dune")["have"])
        }

    @Test
    fun oneTapOnRedoPassesOverThirtyTicksPutOnSinceToMyRename() =
        withFilms {
            films.forEach { tick(it) }
            rename()
            tick(dune)
            repeat(2) { assertTrue(undo() is ItemStep.Done) }
            films.forEach { _ -> assertTrue(undo() is ItemStep.Done) }
            elsewhere(have = true)
            val (count, end) = redo() as ItemStep.Skipped
            assertEquals(FILMS to "Dune", count to (end as ItemStep.Done).name)
            assertTrue(redo() is ItemStep.Done) // the tick after it
            assertEquals(StepsOffered(undo = true), items.steps.offered(listId).first())
            assertStored("Arrakis", have = FILMS + 1)
        }

    private companion object {
        const val FILMS = 30
        const val WAIT_MS = 10_000L
    }
}
