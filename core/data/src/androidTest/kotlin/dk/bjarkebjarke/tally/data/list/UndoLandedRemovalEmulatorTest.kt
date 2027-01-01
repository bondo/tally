package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.LinkedPhone
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.household.withLinkedPhone
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

// trace: M2-379 ITEM-03.1
// trace: M2-379.1 ITEM-06.3
// trace: M2-363 ITEM-03.1
// trace: M2-407 ITEM-03.1

/**
 * The Undo of the snackbar after a removal that landed but was answered as denied, against the Auth and Firestore
 * emulators (`ui` job) with the project's rules (M2-379, comment 8098160752 on #1567): the phone's copy has the item
 * again till its listener hears of the removal, which here it does not till [Phone.isBack]. And the Undo button once
 * that removal was found to have landed (M2-379.1). A removal refused as someone else removed the item first looks the
 * same on the server and here (M2-363). One refused as someone changed the item is sent again once it was checked, also
 * just as Undo reads the phone's copy (M2-407).
 */
@RunWith(AndroidJUnit4::class)
class UndoLandedRemovalEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private var bob = ""

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    @Test
    fun anUndoWhileTheRefusalIsCheckedBringsTheItemBack() =
        refused {
            assertEquals(ItemUndo.Queued, undo())
            stepWaits()
            check.setResult(Unit)
            isBack()
            followed(DeniedWrite.Rejected, DeniedWrite.Superseded) // created once
        }

    @Test
    fun anUndoAfterThatCheckButBeforeTheListenerHearsOfItBringsTheItemBackOnce() =
        refused {
            check.setResult(Unit)
            withTimeout(WAIT_MS) { classified.first { it.isNotEmpty() } }
            until { it.items.size == 1 } // the listener has not heard of it
            assertEquals(ItemUndo.Queued, undo())
            assertEquals(ItemUndo.Queued, undo()) // a second tap
            isBack()
            followed(DeniedWrite.Benign, DeniedWrite.Rejected)
            assertEquals(ItemStep.ChangedSince("Dune"), items.steps.undo(listId))
            assertTrue(stored().exists())
        }

    @Test
    fun theButtonBringsTheItemBackOnceAfterThatCheckButBeforeTheListenerHearsOfIt() =
        refused {
            check.setResult(Unit)
            withTimeout(WAIT_MS) { classified.first { it.isNotEmpty() } }
            until { it.items.size == 1 } // the listener has not heard of it
            stepBack(items.steps.undo(listId))
        }

    @Test
    fun theButtonTappedWhileTheRefusalIsCheckedWaitsAndBringsTheItemBackOnce() =
        refused {
            coroutineScope {
                val tapped = async(start = CoroutineStart.UNDISPATCHED) { items.steps.undo(listId) }
                assertNull(withTimeoutOrNull(STEP_MS) { tapped.await() })
                check.setResult(Unit)
                stepBack(tapped.await())
            }
        }

    @Test
    fun theButtonBringsTheItemBackOnceTheListenerHeardOfTheRemoval() =
        refused {
            heard()
            stepBack(items.steps.undo(listId))
        }

    @Test
    fun theButtonAfterAnUndoMadeOnceTheListenerHeardLeavesTheItem() = leaves { heard() }

    @Test // S1-01 of #1824
    fun theButtonAfterAnUndoMadeOnceTheListenerHeardButBeforeThatCheckLeavesTheItem() = leaves { toldGone() }

    /** After [first] the snackbar's Undo brings "Dune" back, and the button has nothing to do, nor after the check. */
    private fun leaves(first: suspend Phone.() -> Unit) =
        refused {
            first()
            assertEquals(ItemUndo.Queued, undo())
            assertEquals(ItemStep.Nothing, items.steps.undo(listId))
            check.trySetResult(Unit)
            isBack()
            assertEquals(ItemStep.Nothing, items.steps.undo(listId))
        }

    @Test
    fun theButtonAfterAnUndoMadeWhileTheRefusalWasCheckedLeavesTheItem() =
        refused {
            assertEquals(ItemUndo.Queued, undo())
            check.setResult(Unit)
            isBack()
            assertEquals(ItemStep.ChangedSince("Dune"), items.steps.undo(listId))
            assertEquals(ItemStep.Nothing, items.steps.undo(listId))
            isBack()
        }

    @Test
    fun anUndoWithNoConnectionBringsTheItemBackOnceThereIsOne() =
        refused {
            db.disableNetwork().await()
            assertEquals(ItemUndo.Queued, undo())
            val failed = check
            check = TaskCompletionSource()
            failed.setException(FirebaseFirestoreException("lost", FirebaseFirestoreException.Code.UNAVAILABLE)) // both
            assertFalse(stored().exists())
            check.setResult(Unit)
            db.enableNetwork().await()
            isBack()
            followed(DeniedWrite.Rejected, DeniedWrite.Superseded)
        }

    @Test
    fun anUndoWritesNothingWhenAnotherPhonesUndoCameFirst() =
        refused {
            val fields = arrayOf("name" to str("Dune"), "createdBy" to str(bob), "updatedBy" to str(bob))
            EmulatorRest.commitAsAdmin(update(path, *fields, ticked(false)), list(items = 1))
            stays()
        }

    @Test
    fun anUndoWritesNothingWhenTheItemWasNotRemovedAsSomeoneTickedIt() =
        refused(
            { EmulatorRest.commitAsAdmin(update(path, ticked(true), "updatedBy" to str(bob)), list(1, have = 1)) },
        ) {
            stays(have = 1)
        }

    // trace: M2-128.4.2.2.7 SYNC-02.2
    @Test // R1-03 of #1880: the tick was this phone's, and it has not heard of the untick
    fun anUndoWritesNothingWhenTheItemWasNotRemovedAsSomeoneUntickedIt() =
        refused(
            { EmulatorRest.commitAsAdmin(update(path, ticked(false), "updatedBy" to str(bob)), list(items = 1)) },
            ticked = true,
        ) {
            stays()
        }

    // trace: M2-128.4.2.2.7 ITEM-03.1
    @Test // R3-01 and S3-01 of #1880: Bob's tick refused the removal, and he removes the item after the new name
    fun anUndoBringsTheItemBackWithTheNameGivenSinceItsRemovalWasRefused() =
        refused(
            { EmulatorRest.commitAsAdmin(update(path, ticked(true), "updatedBy" to str(bob)), list(1, have = 1)) },
        ) {
            val shown = until { it.items.size == 1 }.items.single()
            assertEquals(ItemSave.Saved, items.save(listId, shown, ItemFields("Dune II", 1984), shown.have))
            db.waitForPendingWrites().await()
            assertEquals("Dune II", stored()["name"])
            EmulatorRest.commitAsAdmin(gone(), list(items = 0))
            assertEquals(ItemUndo.Queued, undo())
            check.setResult(Unit)
            isBack(name = "Dune II")
        }

    @Test
    fun anUndoWhoseItemIsRemovedAgainBeforeTheCheckLeavesItRemoved() =
        refused {
            undo()
            until { it.items.size == 1 }
            assertEquals(ItemDelete.Deleted::class, items.delete(listId, id)::class)
            check.setResult(Unit)
            settled()
            assertFalse(stored().exists())
            on.assertCountsEqualARecount(listId, 0, 0)
        }

    @Test
    fun aTickMadeAfterTheUndoAndBeforeTheCheckIsOnTheItemThatComesBack() =
        refused {
            undo()
            assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
            db.waitForPendingWrites().await() // denied, as the item is not there yet
            check.setResult(Unit)
            isBack(have = 1)
        }

    // trace: M2-363 ITEM-03.1
    @Test
    fun anUndoWhoseCheckFindsTheListFullIsToldOf() = tells(DeniedWrite.ListFull) { list(CountedWrites.MAX_ITEMS) }

    // trace: M2-363 ITEM-03.1 SYNC-02.5
    @Test
    fun anUndoWhoseCheckFindsTheListBeingDeletedIsToldOf() =
        tells(DeniedWrite.AccessLost, removal = DeniedWrite.AccessLost) {
            update("lists/$listId", "deleting" to JSONObject().put("booleanValue", true))
        }

    // trace: M2-363 ITEM-03.1 LIST-01.8
    @Test
    fun anUndoWhoseCheckFindsTheListReadOnlyIsToldOf() =
        tells(DeniedWrite.Rejected) {
            update("lists/$listId", "itemCount" to int(0), "schemaVersion" to int(ListSchema.KNOWN_VERSION + 1))
        }

    @Test // #1899
    fun anUndoThatHasReadTheItemAsItsRemovalIsSentAgainBringsItBack() = sentAgain(DeniedWrite.Stale, read = ITEM)

    @Test
    fun anUndoThatHasReadTheListAsItsRemovalIsSentAgainBringsTheItemBack() = sentAgain(DeniedWrite.Stale, read = LIST)

    @Test // the tick was taken off again, so nothing explains the refusal
    fun anUndoThatHasReadTheItemAsItsUnexplainedRemovalIsSentAgainBringsItBack() =
        sentAgain(DeniedWrite.Rejected, read = ITEM) {
            EmulatorRest.commitAsAdmin(update(path, ticked(false), "updatedBy" to str(bob)), list(items = 1))
        }

    @Test // the copy has Bob's tick by then
    fun anUndoThatHasReadTheTickAsTheRemovalIsSentAgainBringsBackWhatWasRemoved() =
        sentAgain(DeniedWrite.Stale, read = ITEM) { toldTicked() }

    @Test // the removal makes the room for it
    fun anUndoThatHasReadAFullListAsItsRemovalIsSentAgainIsNotToldThatItIsFull() =
        refused({ ticksAsBob(films = CountedWrites.MAX_ITEMS) }) {
            toldTicked()
            until { it.list.itemCount == CountedWrites.MAX_ITEMS }
            assertEquals(ItemUndo.Queued, undoAsRemovalIsSentAgain(LIST))
            settled()
            assertTrue(stored().exists())
        }

    /**
     * Bob's tick refused the removal, and after [first] its check answers [kind] once the Undo has read [read] of the
     * phone's copy, but before it is noted: "Dune" is back, created once and after that removal, as it was removed.
     */
    private fun sentAgain(
        kind: DeniedWrite,
        read: Int,
        first: suspend Phone.() -> Unit = {},
    ) = refused({ ticksAsBob() }) {
        first()
        assertEquals(ItemUndo.Queued, undoAsRemovalIsSentAgain(read))
        isBack()
        followed(kind)
        assertEquals(listOf(ItemChange.Delete(id), ItemChange.Delete(id), ItemChange.Create(id, false)), sent)
    }

    /**
     * Bob removed "Dune" too, and left the list as [films] says: Ann's Undo during the check sends nothing, is found
     * to be [undo] and is told of so. The [removal] is not told of, unless the list is gone, as any change then.
     */
    private fun tells(
        undo: DeniedWrite,
        removal: DeniedWrite = DeniedWrite.Superseded,
        films: Phone.() -> JSONObject,
    ) = refused(
        { EmulatorRest.commitAsAdmin(gone(), films()) },
        listOf(removal, undo).filter { it != DeniedWrite.Superseded },
    ) {
        assertEquals(ItemUndo.Queued, undo())
        check.setResult(Unit)
        settled()
        followed(*listOf(undo, removal).sorted().toTypedArray())
        assertEquals(listOf(ItemChange.Delete(id)), sent)
        assertFalse(stored().exists())
    }

    /** Ann's phone with the shared list "Films" open, Bob's "Dune" in it, whose listener can lag. */
    private inner class Phone(
        private val linked: LinkedPhone,
        val listId: String,
        val id: String,
    ) {
        val path = "lists/$listId/items/$id"
        private val checking = CompletableDeferred<Unit>()

        /** The read of the server after the denial waits for this task. */
        var check = TaskCompletionSource<Unit>()
        val classified = MutableStateFlow<List<DeniedWrite>>(emptyList())
        val db get() = linked.session.firestore()

        /** The changes this phone sent, also those refused. */
        val sent = CopyOnWriteArrayList<ItemChange>()

        /** Notes [batch] and holds nothing. */
        private fun queued(batch: ItemBatch): Task<Unit>? {
            sent += batch.change
            return null
        }

        /** How often the server was read after a denial, or for an Undo. */
        private val checks = AtomicInteger()

        private val readBack: ReadBack = { store, list, item ->
            checks.incrementAndGet()
            checking.complete(Unit)
            check.task.onSuccessTask { _ -> linked.session.serverView(store, list, item) }
        }
        private val formerMembers = FirestoreFormerMembers(linked.session, linked.auth)
        val items =
            FirestoreItems(linked.session, linked.auth, {
                2026
            }, formerMembers, CommitSeams(readBack, ::queued, CHECK_SECONDS)) { kind ->
                classified.update { it + kind }
            }
        val shown = MutableStateFlow<OpenList>(OpenList.Loading)
        val told = MutableStateFlow<List<DeniedWrite>>(emptyList())
        private lateinit var deleted: ListItem

        suspend fun until(test: (OpenList.Open) -> Boolean) =
            withTimeout(WAIT_MS) { shown.first { it is OpenList.Open && test(it) } as OpenList.Open }

        fun hears(denial: ItemDenial) {
            assertEquals(listId to id, denial.listId to denial.itemId)
            told.update { it + denial.kind }
        }

        suspend fun undo() = items.undo(listId, deleted)

        /**
         * [undo], held as the phone's copy has answered its first [reads] reads, till the check of the removal has
         * answered and sent that again, which reaches the server only after any check that the Undo asks for.
         */
        suspend fun undoAsRemovalIsSentAgain(reads: Int): ItemUndo =
            withTimeout(WAIT_MS) {
                val turns = Channel<Runnable>(Channel.UNLIMITED)
                val held =
                    object : CoroutineDispatcher() {
                        override fun dispatch(
                            context: CoroutineContext,
                            block: Runnable,
                        ) {
                            turns.trySend(block)
                        }
                    }
                val tapped = async(held) { undo() }
                repeat(reads) { turns.receive().run() } // its start, and then what follows each read but the last
                val next = turns.receive()
                val removal = linked.link.holdToServer("countedItem") // only a write names that field
                check.setResult(Unit)
                removal.held.await()
                classified.first { it.isNotEmpty() }
                next.run()
                val rest = launch { for (turn in turns) turn.run() }
                val answer = tapped.await()
                rest.cancel()
                classified.first { it.size == checks.get() }
                removal.release()
                answer
            }

        /** A tap on Undo of the steps waits while the server is read, and so does not remove "Dune" again. */
        suspend fun stepWaits() = assertNull(withTimeoutOrNull(STEP_MS) { items.steps.undo(listId) })

        /** The refusal is checked, and then the listener is told that "Dune" is gone. */
        suspend fun heard() {
            check.setResult(Unit)
            settled()
            toldGone()
        }

        suspend fun toldGone() {
            db.disableNetwork().await()
            db.enableNetwork().await()
            until { it.items.isEmpty() && it.list.itemCount == 0 }
        }

        /** [step], the button's, brought "Dune" back, and a second tap does nothing; its adder is not known (H8). */
        suspend fun stepBack(step: ItemStep) {
            assertEquals("Dune", (step as ItemStep.Done).name)
            assertEquals(ItemStep.Nothing, items.steps.undo(listId))
            isBack(adder = null)
            followed(DeniedWrite.Benign) // the Undo was not refused
        }

        /** Bob ticks "Dune", on a list that then has so many [films]. */
        fun ticksAsBob(films: Int = 1) =
            EmulatorRest.commitAsAdmin(update(path, ticked(true), "updatedBy" to str(bob)), list(films, have = 1))

        /** The listener is told of that tick. */
        suspend fun toldTicked() {
            db.disableNetwork().await()
            db.enableNetwork().await()
            until { it.items.singleOrNull()?.have == true && it.list.haveCount == 1 }
        }

        suspend fun stored(): DocumentSnapshot = on.read(path)

        fun gone(): JSONObject = JSONObject().put("delete", EmulatorRest.document(path))

        fun ticked(have: Boolean) = "have" to JSONObject().put("booleanValue", have)

        fun list(
            items: Int,
            have: Int = 0,
        ) = update("lists/$listId", "itemCount" to int(items), "haveCount" to int(have))

        /** This phone ticks "Dune", and gets new streams, so [removesDune] loses no answer to a later write. */
        suspend fun ticksDune() {
            until { it.items.size == 1 }
            assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
            settled()
            db.disableNetwork().await()
            db.enableNetwork().await()
            until { it.items.single().have && it.list.haveCount == 1 }
        }

        /** Another change of "Dune", [theirs], is on the server, unheard here, and this phone's delete is refused. */
        suspend fun removesDune(theirs: Phone.() -> Unit) {
            until { it.items.size == 1 }
            // all that the listener's stream brings: this phone wrote nothing yet, so its writes get a later stream
            linked.link.loseFromServer("")
            theirs()
            deleted = (items.delete(listId, id) as ItemDelete.Deleted).item
            withTimeout(WAIT_MS) { checking.await() }
            until { it.items.size == 1 } // refused: the copy has it again
        }

        /** What follows each refusal is done, as a sign-out waits for it, and all is sent. */
        suspend fun settled() {
            withTimeout(WAIT_MS) { linked.session.awaitRefusedChanges() }
            db.waitForPendingWrites().await()
        }

        /** "Dune" is on the server as it was, but for a tick or [name], and shows once the listener heard of it. */
        suspend fun isBack(
            have: Long = 0,
            adder: String? = bob,
            name: String = "Dune",
        ) {
            settled()
            assertEquals(
                listOf(name, adder, have == 1L),
                stored().run { listOf(get("name"), get("createdBy"), get("have")) },
            )
            on.assertCountsEqualARecount(listId, 1, have)
            db.disableNetwork().await()
            db.enableNetwork().await()
            until { it.items.singleOrNull()?.id == id && it.list.itemCount == 1 && it.list.haveCount == have.toInt() }
        }

        /** What the refused removal and the Undo were found to be, whichever was read first, and nothing more. */
        fun followed(vararg kinds: DeniedWrite) = assertEquals(kinds.toList(), classified.value.sorted())

        /** The Undo is tapped, twice, and neither writes nor is refused anything: "Dune" is as Bob wrote it. */
        suspend fun stays(have: Long = 0) {
            repeat(2) { assertEquals(ItemUndo.Queued, undo()) }
            stepWaits()
            check.setResult(Unit)
            isBack(have)
            assertEquals(bob, stored()["updatedBy"])
            followed(DeniedWrite.Benign, DeniedWrite.Superseded)
        }
    }

    /**
     * [block] once the removal of "Dune", [ticked] here before, was refused after [theirs]: it had landed; only [tells]
     * is told of.
     */
    private fun refused(
        theirs: Phone.() -> Unit = { EmulatorRest.commitAsAdmin(gone(), list(items = 0)) },
        tells: List<DeniedWrite> = emptyList(),
        ticked: Boolean = false,
        block: suspend Phone.() -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val home = on.member(on.households.create("Home"))
        val code = checkNotNull(on.households.inviteCode(home))
        bob = on.signIn("Bob")
        on.households.join(code)
        on.signIn("Ann")
        val lists = FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth))
        val listId = (lists.create(ListKind.COLLECTION, "Films") as ListCreation.Created).id
        val id = (FirestoreItems(on.session, on.auth).add(listId, ItemFields("Dune", 1984)) as ItemAdd.Added).id
        on.session
            .firestore()
            .waitForPendingWrites()
            .await()
        val shared = update("lists/$listId", "sharedWith" to str(home))
        EmulatorRest.commitAsAdmin(shared, update("lists/$listId/items/$id", "createdBy" to str(bob)))
        on.withLinkedPhone("Ann", framed = true) { linked ->
            val phone = Phone(linked, listId, id)
            val collectors =
                listOf(
                    launch { phone.items.open(listId).collect(phone.shown) },
                    launch { phone.items.denials.collect { denial -> phone.hears(denial) } },
                )
            try {
                if (ticked) phone.ticksDune()
                phone.removesDune(theirs)
                phone.block()
                withTimeoutOrNull(WAIT_MS) { phone.told.first { it.size >= tells.size } }
                assertEquals(tells, phone.told.value)
            } finally {
                collectors.forEach { it.cancel() }
            }
        }
    }

    private companion object {
        const val LIST = 1 // the reads of the copy that an Undo has made then
        const val ITEM = 2
        const val WAIT_MS = 10_000L
        const val STEP_MS = 1_000L
        const val CHECK_SECONDS = 20L // longer than any test waits
    }
}
