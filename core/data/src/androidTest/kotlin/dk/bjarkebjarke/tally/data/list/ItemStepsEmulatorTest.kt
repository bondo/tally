package dk.bjarkebjarke.tally.data.list

import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ItemValues
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.RefusedStep
import dk.bjarkebjarke.tally.domain.list.StepsOffered
import dk.bjarkebjarke.tally.domain.list.kept
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

// trace: M2-321 ITEM-06.3
// trace: M2-321.1 ITEM-06.3
// trace: M2-321.1.1 ITEM-06.3
// trace: M3-02
// trace: M3-02.1
// trace: M3-04
// trace: M3-04.1
// trace: M3-04.1.1
// trace: M3-04.2
// trace: M3-04.3
// trace: M3-04.4 ITEM-06.1 ITEM-06.4 ITEM-06.5 ITEM-06.7 ITEM-06.8 ITEM-07.1 ITEM-07.2 ITEM-07.4
// trace: M3-26 ITEM-06.3
// trace: M3-28 ITEM-06.3
// trace: M3-28.1 ITEM-06.3

/**
 * Undo and Redo of one phone's own changes against the Auth and Firestore emulators (`ui` job) with the project's
 * rules (M3-04.4): the reverse of each kind of change is sent as the batch the rules accept, online and offline, and
 * the list's counts equal a recount (#207). What another phone did meanwhile is written past the rules.
 */
@RunWith(AndroidJUnit4::class)
class ItemStepsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val noConnection = FirebaseFirestoreException("lost", FirebaseFirestoreException.Code.UNAVAILABLE)
    private var onCommit = {}
    private var checkSeconds = 20L // longer than any test waits

    /** The read of the server after a denial waits for this task. */
    private var onCheck: () -> Task<Unit> = { Tasks.forResult(Unit) }
    private val items by lazy {
        val readBack: ReadBack = { store, list, item ->
            onCheck().onSuccessTask { _ -> on.session.serverView(store, list, item) }
        }
        val seams = CommitSeams(readBack, { onCommit().let { null } }, checkSeconds)
        FirestoreItems(on.session, on.auth, { 2026 }, FirestoreFormerMembers(on.session, on.auth), seams)
    }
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

        suspend fun add(name: String) = (items.add(listId, ItemFields(" $name", 1979), true) as ItemAdd.Added).id

        suspend fun online() {
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
        }

        suspend fun stored(id: String = this.id): DocumentSnapshot = on.read("lists/$listId/items/$id")

        /** The have of "Dune", or of [item], as another phone counts it, with no other item ticked. */
        fun elsewhere(
            have: Boolean,
            item: String = id,
        ) {
            val ticked = "have" to JSONObject().put("booleanValue", have)
            EmulatorRest.commitAsAdmin(
                update("lists/$listId/items/$item", ticked, "updatedBy" to str("bob")),
                update("lists/$listId", "haveCount" to int(if (have) 1 else 0)),
            )
        }

        /** "Dune" removed as another phone counts it, with [left] items after it. */
        fun goneElsewhere(left: Int = 0) {
            val gone = JSONObject().put("delete", EmulatorRest.document("lists/$listId/items/$id"))
            EmulatorRest.commitAsAdmin(gone, update("lists/$listId", "itemCount" to int(left)))
        }

        /** The denial of a write of this phone is answered: [count] steps are left to undo. */
        suspend fun steps(count: Int) {
            val history = checkNotNull(on.session.histories.of(uid, listId))
            withTimeout(WAIT_MS) {
                while (history.stacks().undo.size != count) delay(POLL_MS)
                history.waits.checks.first { it.isEmpty() }
            }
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
            assertEquals(ItemSave.Saved, items.save(listId, item(new), fields.copy(name = "Aliens "), have = false))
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
            undo()
            val main = Dispatchers.Main.immediate // where the screen taps: elsewhere a later tap can overtake
            val both = withContext(main) { awaitAll(async { undo() }, async { redo() }) }
            assertTrue("$both", both.all { it is ItemStep.Done }) // the Redo is of what the Undo before it wrote
            val taps = withContext(main) { List(states.size - 2) { async { undo() } }.awaitAll() } // all at once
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
            items.delete(listId, new) as ItemDelete.Deleted
            assertTrue(undo() is ItemStep.Done)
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
    @Test
    fun anUndoLeavesACheckAnotherPhoneTookOffAndPutOnSince() = takenOffAndPutOn(busy = false)

    // trace: M3-04.4 ITEM-06.3
    @Test // R1-01 of #1516
    fun anUndoLeavesACheckTakenOffAndPutOnWhileTheMainThreadWasBusy() = takenOffAndPutOn(busy = true)

    /** M3.md H4 (b), with the main thread [busy] from this phone's check until both changes of the other are here. */
    private fun takenOffAndPutOn(busy: Boolean) =
        withOpen {
            val free = CountDownLatch(if (busy) 1 else 0)
            onCommit = { Handler(Looper.getMainLooper()).post { free.await(WAIT_MS, TimeUnit.MILLISECONDS) } }
            val copy = MutableStateFlow<DocumentSnapshot?>(null) // as it comes, not on the main thread
            db.document("lists/$listId/items/$id").addSnapshotListener({ it.run() }) { doc, _ -> copy.value = doc }
            val here: suspend (Boolean) -> Unit = { have ->
                copy.first { it?.get("have") == have && !it.metadata.hasPendingWrites() }
            }
            items.setHave(listId, id, true)
            withTimeout(WAIT_MS) {
                here(true)
                for (have in listOf(false, true)) {
                    elsewhere(have)
                    here(have)
                }
            }
            onCommit = {}
            free.countDown()
            assertEquals(ItemSave.Saved, items.save(listId, item(), ItemFields("Arrakis", 1984), have = true))
            assertEquals("Arrakis", (undo() as ItemStep.Done).name)
            assertEquals(ItemStep.Skipped(2, ItemStep.Nothing), undo()) // my check, and my add of what she changed
            db.waitForPendingWrites().await()
            assertEquals(listOf("Dune", true), stored().let { listOf(it["name"], it["have"]) })
            on.assertCountsEqualARecount(listId, 1, 1)
        }

    // trace: M3-04.2 ITEM-03.1
    @Test
    fun theSnackbarsUndoAndUndoTakeOneRemovalBackOnce() =
        withOpen {
            val deleted = (items.delete(listId, id) as ItemDelete.Deleted).item
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            item()
            assertEquals(StepsOffered(undo = true, redo = true), offered())
            assertTrue(redo() is ItemStep.Done) // removed again
            assertTrue(undo() is ItemStep.Done)
            db.waitForPendingWrites().await()
            goneElsewhere()
            until { it.items.isEmpty() }
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted)) // taken back already: nothing is sent
            db.waitForPendingWrites().await()
            on.assertCountsEqualARecount(listId, 0, 0)
        }

    // trace: M3-04.2 ITEM-03.1
    @Test // the first removal, taken back already, is not the one this Undo is of
    fun theSnackbarsUndoBringsTheItemBackAfterASecondRemovalWasRefused() =
        withOpen {
            items.delete(listId, id) as ItemDelete.Deleted
            assertTrue(undo() is ItemStep.Done)
            db.waitForPendingWrites().await()
            db.disableNetwork().await()
            val deleted = (items.delete(listId, id) as ItemDelete.Deleted).item
            goneElsewhere()
            online() // denied: the item is gone
            withTimeout(WAIT_MS) { on.session.awaitRefusedChanges() }
            steps(2) // the add, and the removal, as it may have landed (M2-379.1)
            list("name" to str("Movies")) // the copy, which has Dune again till it sees that it is gone, is that far
            until { it.list.name == "Movies" && it.items.isEmpty() }
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            item()
            db.waitForPendingWrites().await()
            on.assertCountsEqualARecount(listId, 1, 0)
        }

    // trace: M3-04.2 ITEM-06.3
    @Test // S1-01 of #1420: the copy, which this phone wrote last, looks as if its tick was not denied
    fun twoUndosAfterADeniedTickAndARenameLeaveTheOtherPhonesTick() =
        withOpen {
            db.disableNetwork().await()
            assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
            assertEquals(ItemSave.Saved, items.save(listId, item(), ItemFields("Arrakis", 1984), true))
            elsewhere(have = true)
            online()
            steps(2) // the add and the rename
            assertTrue(undo() is ItemStep.Done)
            assertEquals(ItemStep.ChangedSince("Dune"), undo()) // her tick changed the item I added
            assertEquals(ItemStep.Nothing, undo())
            db.waitForPendingWrites().await()
            assertEquals(listOf("Dune", true), stored().let { listOf(it["name"], it["have"]) })
            on.assertCountsEqualARecount(listId, 1, 1)
        }

    // trace: M3-04.2 ITEM-06.3
    @Test
    fun aDeleteSentAgainOverAnotherPhonesTickIsNotUndone() =
        withOpen {
            db.disableNetwork().await()
            items.delete(listId, id) as ItemDelete.Deleted
            elsewhere(have = true)
            online() // denied, as it counted no tick, and sent again
            withTimeout(WAIT_MS) { while (stored().exists()) delay(POLL_MS) }
            steps(2)
            // it would bring Dune back without her tick; nor is there an item left for the add
            assertEquals(ItemStep.Skipped(2, ItemStep.Nothing), undo())
            db.waitForPendingWrites().await()
            on.assertCountsEqualARecount(listId, 0, 0)
        }

    @Test // finding 4 of the code review on #1207
    fun anUndoWhileARefusedRemovalIsCheckedLeavesTheStepBeforeItWhenThatIsSentAgain() =
        whileChecked { alien, check ->
            assertEquals(ItemStep.ChangedSince("Dune"), waits(check) { undo() })
            db.waitForPendingWrites().await()
            assertEquals(false, stored(alien)["have"])
            on.assertCountsEqualARecount(listId, 1, 0)
        }

    // trace: M2-379.1 ITEM-06.3
    @Test // gone as if it had landed and its answer was lost, which looks the same: the tap is of it
    fun anUndoWhileARefusedRemovalIsCheckedBringsTheItemBackWhenItWasGone() =
        whileChecked(theirs = { goneElsewhere(left = 1) }) { _, check ->
            assertEquals("Dune", (waits(check) { undo() } as ItemStep.Done).name)
            assertEquals("Alien", (undo() as ItemStep.Done).name) // the next tap goes on
            db.waitForPendingWrites().await()
            assertTrue(stored().exists())
            on.assertCountsEqualARecount(listId, 2, 1)
        }

    @Test
    fun anUndoWhileARefusedRemovalIsCheckedLeavesTheStepBeforeItWhenTheCheckFails() =
        whileChecked { _, check ->
            assertEquals(ItemStep.ChangedSince("Dune"), waits(check, { setException(noConnection) }) { undo() })
            db.waitForPendingWrites().await()
            on.assertCountsEqualARecount(listId, 2, 1) // the removal is given up
        }

    @Test // R1-01 and S1-01 of #1620: it removed Alien once more
    fun aRedoWhileARefusedUndoIsCheckedLeavesTheStepBeforeIt() =
        whileChecked({ alien ->
            items.setHave(listId, id, true)
            items.delete(listId, alien)
            undo()
            db.waitForPendingWrites().await()
            db.disableNetwork().await()
            undo()
        }, { goneElsewhere(left = 1) }) { alien, check ->
            assertEquals(ItemStep.ChangedSince("Dune"), waits(check) { redo() })
            assertTrue(stored(alien).exists())
        }

    @Test // R1-02 and S1-02 of #1620; it goes on at once, with no answer of the check
    fun anUndoThatWaitsLeavesAChangeMadeAfterTheTap() =
        whileChecked { alien, check ->
            val tapped = waits(check, {}, { items.setHave(listId, alien, true) }) { undo() }
            assertEquals(ItemStep.Nothing, tapped)
            check.setResult(Unit)
            steps(count = 5) // sent again
            db.waitForPendingWrites().await()
            assertEquals(true, stored(alien)["have"])
            on.assertCountsEqualARecount(listId, 1, 1)
        }

    @Test
    fun anUndoWhileARefusedUndoIsCheckedGoesToTheChangeBefore() =
        whileUndoChecked({}) { ItemDenial(listId, it, DeniedWrite.Stale, RefusedStep("Alien", redo = false)) }

    @Test // the read shows nothing of the other phone's untick any more
    fun anUndoGoesToTheChangeBeforeAlsoWhenTheOtherPhoneTookItsChangeBack() =
        whileUndoChecked({ elsewhere(have = true, it) }) { ItemDenial(listId, it, DeniedWrite.Rejected) }

    /** My Undo removes "Alien", unticked unseen. I tap again while that is checked, and [then] it is answered. */
    private fun whileUndoChecked(
        then: Screen.(alien: String) -> Unit,
        told: Screen.(alien: String) -> ItemDenial,
    ) = whileChecked({
        undo() // the untick
        db.waitForPendingWrites().await()
        db.disableNetwork().await()
        undo() // the add
    }, { elsewhere(have = false, it) }) { alien, check ->
        coroutineScope {
            val denial = async(start = CoroutineStart.UNDISPATCHED) { items.denials.first() }
            val tapped = waits(check, meanwhile = { then(alien) }) { undo() }
            assertEquals("Dune", (tapped as ItemStep.Done).name)
            assertEquals(told(alien), withTimeout(WAIT_MS) { denial.await() })
        }
        db.waitForPendingWrites().await()
        val ticked = stored(alien)["have"] as Boolean // null, were it removed
        on.assertCountsEqualARecount(listId, 1, if (ticked) 1 else 0)
    }

    @Test
    fun aRefusedUndoIsNotToldOfWhenTheItemWasGoneAlready() = silent({}, left = 0) { goneElsewhere() }

    @Test
    fun aRefusedUndoIsNotToldOfWhenIPutTheItemBackSince() = silent({ redo() }, left = 1) { elsewhere(have = true) }

    /** Offline my Undo removes "Dune", then I do [since]; refused after [theirs]: untold, [left] ticked items. */
    private fun silent(
        since: suspend Screen.() -> Unit,
        left: Long,
        theirs: Screen.() -> Unit,
    ) = withOpen {
        db.disableNetwork().await()
        assertTrue(undo() is ItemStep.Done)
        since()
        theirs()
        coroutineScope {
            val told = async(start = CoroutineStart.UNDISPATCHED) { items.denials.first() }
            online()
            withTimeout(WAIT_MS) { on.session.awaitRefusedChanges() }
            assertNull(withTimeoutOrNull(TAP_MS) { told.await() })
            told.cancel()
        }
        on.assertCountsEqualARecount(listId, left, left)
    }

    @Test // S3-01 of #1620: the tick is noted once it has read the phone's copy, so after the tap
    fun anUndoTappedRightAfterATickTakesTheTickBack() =
        withOpen {
            val tick = suspend { items.setHave(listId, id, true) }
            val taps = withContext(Dispatchers.Main) { awaitAll(async { tick() }, async { undo() }) }
            assertEquals(ItemStep.Done(HistoryChange.SetHave(false), "Dune"), taps.last())
            db.waitForPendingWrites().await()
            on.assertCountsEqualARecount(listId, 1, 0)
        }

    @Test // R1-01 of #1791: the tick is noted while the second tap waits for its turn
    fun twoUndosTappedRightAfterATickTakeItAndTheChangeBeforeBack() =
        withOpen {
            val tick = suspend { items.setHave(listId, id, true) }
            val taps = withContext(Dispatchers.Main) { awaitAll(async { tick() }, async { undo() }, async { undo() }) }
            assertEquals(ItemStep.Done(HistoryChange.SetHave(false), "Dune"), taps[1])
            assertTrue("${taps[2]}", taps[2] is ItemStep.Done) // the add
            db.waitForPendingWrites().await()
            on.assertCountsEqualARecount(listId, 0, 0)
        }

    @Test // S1-01 of #1861: the snackbar's Undo is noted after the tap, which so had nothing to put on again
    fun aRedoTappedRightAfterTheSnackbarsUndoRemovesTheItemAgain() =
        withOpen {
            val deleted = (items.delete(listId, id) as ItemDelete.Deleted).item
            until { it.items.isEmpty() }
            val taps =
                withContext(Dispatchers.Main) { awaitAll(async { items.undo(listId, deleted) }, async { redo() }) }
            assertTrue("$taps", (taps.last() as? ItemStep.Done)?.change is HistoryChange.Remove)
            db.waitForPendingWrites().await()
            on.assertCountsEqualARecount(listId, 0, 0)
        }

    @Test // M2-321.1.1: the tick is noted after the tap, which so left it alone and answered Nothing
    fun anUndoWhileARefusedRemovalIsCheckedTakesATickMadeJustBeforeItBack() =
        justBefore({ it == HistoryChange.SetHave(false) }) { items.setHave(listId, it, true) }

    @Test
    fun anUndoWhileARefusedRemovalIsCheckedTakesASaveMadeJustBeforeItBack() {
        val (old, new) = ItemFields("Alien", 1979) to ItemFields("Aliens", 1979)
        justBefore({ it == HistoryChange.Edit(new, old) }) { items.save(listId, item(it), new, have = false) }
    }

    @Test
    fun anUndoWhileARefusedRemovalIsCheckedTakesARemovalMadeJustBeforeItBack() =
        justBefore({ it is HistoryChange.Add && it.item.fields.name == "Alien" }) { items.delete(listId, it) }

    @Test
    fun anUndoWhileARefusedRemovalIsCheckedTakesAnAddMadeJustBeforeItBack() =
        justBefore({ it is HistoryChange.Remove && it.item.fields.name == "Heat" }) { add("Heat") }

    /** I do [change] and tap Undo at once: it writes an [undone] while my refused removal of "Dune" is checked. */
    private fun justBefore(
        undone: (HistoryChange?) -> Boolean,
        change: suspend Screen.(alien: String) -> Unit,
    ) = whileChecked { alien, check ->
        val tapped = withContext(Dispatchers.Main) { awaitAll(async { change(alien) }, async { undo() }).last() }
        assertTrue("$tapped", undone((tapped as? ItemStep.Done)?.change))
        check.setResult(Unit)
        withTimeout(WAIT_MS) { on.session.awaitRefusedChanges() } // its read ends before the test does (R1-03 of #1861)
        assertEquals(listOf("Alien", false), listOf(stored(alien)["name"], stored(alien)["have"]))
        on.assertCountsEqualARecount(listId, 1, 0)
    }

    @Test
    fun aTapThatWaitsEndsWhenTheListIsClosedAlsoWhenItIsOpenedAgain() =
        whileChecked { _, check ->
            val again = suspend { items.steps.close(listId).also { on.session.histories.begin(uid, listId) } }
            assertEquals(ItemStep.Nothing, waits(check, {}, again) { undo() })
        }

    @Test
    fun anUndoThatPassedOverAChangeWaitsForTheRefusedOneBelowIt() =
        whileCheckedBelow { check ->
            assertEquals(ItemStep.Skipped(2, ItemStep.Nothing), waits(check) { undo() })
            db.waitForPendingWrites().await()
            on.assertCountsEqualARecount(listId, 1, 0)
        }

    @Test
    fun anUndoThatPassedOverAChangeAndWaitsEndsWhenTheListIsClosed() =
        whileCheckedBelow { check ->
            assertEquals(ItemStep.ChangedSince("Alien"), waits(check, {}, { items.steps.close(listId) }) { undo() })
        }

    @Test // R1-02 of #1791: it does not keep the turn of the taps
    fun anUndoThatPassedOverAChangeAndWaitsDoesNotHoldUpARedo() =
        whileCheckedBelow { check ->
            val alien = until { true }.items.single { it.name == "Alien" }
            assertEquals(ItemSave.Saved, items.save(listId, alien, ItemFields("Aliens", 1979), alien.have))
            assertTrue(undo() is ItemStep.Done)
            val redone = suspend { assertTrue(withTimeout(WAIT_MS) { redo() } is ItemStep.Done) }
            assertEquals(ItemStep.ChangedSince("Alien"), waits(check, meanwhile = redone) { undo() })
        }

    /** As [whileChecked], and since the refused removal I ticked "Alien", which another phone took off. */
    private fun whileCheckedBelow(block: suspend Screen.(check: TaskCompletionSource<Unit>) -> Unit) =
        whileChecked { alien, check ->
            items.setHave(listId, alien, true)
            db.waitForPendingWrites().await()
            elsewhere(have = false, alien)
            list("haveCount" to int(1)) // "Dune" is ticked
            until { open -> open.items.any { it.id == alien && !it.have && it.updatedBy == "bob" } }
            block(check)
        }

    @Test // R1-04 of #1620: a check that is not answered, as with no connection
    fun aStepAfterTheRefusedChangeIsUndoneAtOnceAndTheWaitForThatChangeHasAnEnd() {
        checkSeconds = 1
        whileChecked { alien, check ->
            items.setHave(listId, alien, true)
            assertEquals("Alien", (undo() as ItemStep.Done).name)
            assertEquals(ItemStep.Failed, withTimeout(WAIT_MS) { undo() })
            db.disableNetwork().await() // M2-322: the check goes on once the connection is back
            onCheck = { Tasks.forResult(Unit) }
            check.setException(noConnection)
            assertEquals(ItemStep.Failed, withTimeout(WAIT_MS) { undo() })
            db.enableNetwork().await()
            steps(count = 4) // sent again, before this tap, which so passes over it to my untick
            assertEquals(ItemStep.Skipped(1, ItemStep.Done(HistoryChange.SetHave(true), "Alien")), undo())
            db.waitForPendingWrites().await()
            on.assertCountsEqualARecount(listId, 1, 1)
        }
    }

    @Test
    fun anUndoWhileATickIsHeldBehindItsRefusedAddLeavesTheStepBeforeIt() =
        whileHeld { alien, new, check ->
            assertEquals(ItemStep.ChangedSince(LONG), waits(check) { undo() })
            db.waitForPendingWrites().await()
            assertEquals(listOf(LATER, false), listOf(stored(alien)["releaseYear"], stored(new)["have"]))
            on.assertCountsEqualARecount(listId, 3, 0)
        }

    @Test // the add landed, and the list is read once more before the tick is sent again
    fun anUndoWhileAHeldTickIsGivenBackLeavesTheStepBeforeIt() =
        whileHeld { alien, new, check ->
            val (reading, read) = CompletableDeferred<Unit>() to TaskCompletionSource<Unit>()
            onCheck = { read.task.also { reading.complete(Unit) } }
            check.setResult(Unit)
            withTimeout(WAIT_MS) { reading.await() }
            assertEquals(ItemStep.ChangedSince(LONG), waits(read) { undo() })
            db.waitForPendingWrites().await()
            assertEquals(listOf(LATER, false), listOf(stored(alien)["releaseYear"], stored(new)["have"]))
            on.assertCountsEqualARecount(listId, 3, 0)
        }

    @Test // the add had landed, so its check gives the tick back
    fun anUndoWhileATickIsHeldBehindAnAddThatIsFoundLeavesTheStepBeforeIt() =
        whileHeld { alien, new, check ->
            val ticked = "have" to JSONObject().put("booleanValue", true)
            EmulatorRest.commitAsAdmin(
                update("lists/$listId/items/$new", "name" to str(LONG), ticked, "createdBy" to str(uid)),
                update("lists/$listId", "itemCount" to int(3), "haveCount" to int(1)),
            )
            assertEquals(ItemStep.ChangedSince(LONG), waits(check) { undo() })
            steps(count = 4) // nothing is waited for any more
            db.waitForPendingWrites().await()
            assertEquals(listOf(LATER, false), listOf(stored(alien)["releaseYear"], stored(new)["have"]))
            on.assertCountsEqualARecount(listId, 3, 0)
        }

    @Test
    fun anUndoWhileATickIsHeldBehindAnAddThatIsLostLeavesTheStepBeforeIt() =
        whileHeld { alien, new, check ->
            list("itemCount" to int(CountedWrites.MAX_ITEMS)) // full: neither is sent again
            assertEquals(ItemStep.ChangedSince(LONG), waits(check) { undo() })
            assertEquals("Alien", (undo() as ItemStep.Done).name) // the next tap goes on
            db.waitForPendingWrites().await()
            assertEquals(1979L, stored(alien)["releaseYear"])
            assertFalse(stored(new).exists())
        }

    @Test // the add is sent again with no connection, so nothing tells when the tick will be
    fun aStepAfterAHeldTickIsUndoneAtOnceAndOneThatReplacesItEndsTheWait() {
        checkSeconds = 1
        whileHeld { _, new, check ->
            db.disableNetwork().await()
            check.setResult(Unit)
            item(new)
            items.setHave(listId, id, true)
            assertEquals("Dune", (undo() as ItemStep.Done).name)
            assertEquals(ItemStep.Failed, withTimeout(WAIT_MS) { undo() })
            items.setHave(listId, new, false) // as the held one, which is not sent again then
            db.enableNetwork().await()
            steps(count = 6)
            assertEquals(LONG, (undo() as ItemStep.Done).name)
            assertEquals("Alien", (undo() as ItemStep.Done).name)
            db.waitForPendingWrites().await()
            assertEquals(true, stored(new)["have"])
            on.assertCountsEqualARecount(listId, 3, 1)
        }
    }

    /**
     * I add [LONG], refused, change the year of "Alien", and untick the new item, held; [block] runs while the add is
     * checked. The year lands, now and then with its answer lost as the stream ends with the refusal: the rules take it
     * again then, as they would not a tick (R1-01 of #1693).
     */
    private fun whileHeld(
        block: suspend Screen.(alien: String, new: String, check: TaskCompletionSource<Unit>) -> Unit,
    ) {
        var new = ""
        whileChecked({ alien ->
            db.disableNetwork().await()
            new = add(LONG)
            val opened = until { open -> open.items.any { it.id == alien && !it.have } }.items.first { it.id == alien }
            assertEquals(ItemSave.Saved, items.save(listId, opened, ItemFields("Alien", LATER.toInt()), have = false))
            items.setHave(listId, new, false)
        }, { FirebaseEmulator.loadShortItemNameRules() }) { alien, check ->
            db.waitForPendingWrites().await() // the last one is refused too
            FirebaseEmulator.restoreProjectRules()
            block(alien, new, check)
        }
    }

    /** I untick "Alien", then change "Dune" ([mine]), refused after [theirs]; [block] runs while that is checked. */
    private fun whileChecked(
        mine: suspend Screen.(alien: String) -> Unit = {
            db.disableNetwork().await()
            items.delete(listId, id)
        },
        theirs: Screen.(alien: String) -> Unit = { elsewhere(have = true) },
        block: suspend Screen.(alien: String, check: TaskCompletionSource<Unit>) -> Unit,
    ) = withOpen {
        val alien = add("Alien")
        items.setHave(listId, alien, false)
        db.waitForPendingWrites().await()
        mine(alien)
        theirs(alien)
        val checking = CompletableDeferred<Unit>()
        val check = TaskCompletionSource<Unit>()
        onCheck = { check.task.also { checking.complete(Unit) } }
        db.enableNetwork().await()
        withTimeout(WAIT_MS) { checking.await() }
        block(alien, check)
    }

    /** What [tap] answers, which waits, also through [meanwhile], till [answer] ends the [check]. */
    private suspend fun waits(
        check: TaskCompletionSource<Unit>,
        answer: TaskCompletionSource<Unit>.() -> Unit = { setResult(Unit) },
        meanwhile: suspend () -> Unit = {},
        tap: suspend () -> ItemStep,
    ): ItemStep =
        coroutineScope {
            val tapped = async(start = CoroutineStart.UNDISPATCHED) { tap() }
            assertNull(withTimeoutOrNull(TAP_MS) { tapped.await() })
            meanwhile()
            check.answer()
            withTimeout(WAIT_MS) { tapped.await() }
        }

    // trace: M3-04.2 ITEM-06.8
    @Test
    fun anUndoTheServerRefusedAsTheListIsFullCanBeTakenOnceThereIsRoom() =
        withOpen {
            items.delete(listId, id) as ItemDelete.Deleted
            db.waitForPendingWrites().await()
            db.disableNetwork().await()
            assertTrue(undo() is ItemStep.Done)
            list("itemCount" to int(CountedWrites.MAX_ITEMS))
            coroutineScope {
                val told = async(start = CoroutineStart.UNDISPATCHED) { items.denials.first() }
                online()
                assertEquals(DeniedWrite.ListFull, withTimeout(WAIT_MS) { told.await() }.kind)
            }
            until { it.items.isEmpty() && it.list.itemCount == CountedWrites.MAX_ITEMS }
            assertEquals(ItemStep.ListFull, undo())
            list("itemCount" to int(0))
            until { it.list.itemCount == 0 }
            assertEquals("Dune", (undo() as ItemStep.Done).name)
            db.waitForPendingWrites().await()
            on.assertCountsEqualARecount(listId, 1, 0)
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

    @Test // R1-05 of #1516: between its two reads of the copy
    fun aTapThatASignOutOvertakesFails() =
        withOpen {
            var resumed = 0
            val signsOut =
                object : CoroutineDispatcher() {
                    override fun dispatch(
                        context: CoroutineContext,
                        block: Runnable,
                    ) {
                        if (++resumed == 2) db.terminate()
                        block.run()
                    }
                }
            assertEquals(ItemStep.Failed, withContext(signsOut) { undo() })
        }

    private companion object {
        const val LONG = "Aliens, the director's cut" // a name only the stricter rules refuse
        const val LATER = 1980L // the year I give "Alien", added with 1979
        const val WAIT_MS = 10_000L
        const val POLL_MS = 50L
        const val TAP_MS = 1_000L // a tap that does not wait is answered before
    }
}
