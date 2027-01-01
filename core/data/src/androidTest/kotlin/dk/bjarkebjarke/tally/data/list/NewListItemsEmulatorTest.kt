package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.shape.ItemPayloads
import dk.bjarkebjarke.tally.data.shape.NewItem
import dk.bjarkebjarke.tally.data.shape.Sentinel
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListChange
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.QueuedRecord
import dk.bjarkebjarke.tally.domain.list.ServerView
import dk.bjarkebjarke.tally.testing.FakeQueuedChangeStore
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

// trace: M2-128.4.1 SYNC-02.6
// trace: M2-128.4
// trace: M2-128.4.2
// trace: M2-322

/**
 * M2-128.4.1 on the emulators: Ann makes a list offline and adds items to it, and comes back online under rules that
 * refuse the list's name ([FirebaseEmulator.loadShortListNameRules]), so the items are refused behind it. They are sent
 * again once the list is there, told of beside it when it is lost, and neither once she deleted it.
 */
@RunWith(AndroidJUnit4::class)
class NewListItemsEmulatorTest {
    internal val on = HouseholdsEmulatorTest()
    private val db get() = on.session.firestore()
    private val uid get() = checkNotNull(on.auth.currentUser).uid
    private val kinds = Channel<DeniedWrite>(Channel.UNLIMITED)
    internal val told = CopyOnWriteArrayList<ItemDenial>()
    internal val lists by lazy { listsOver(ListCommits(on.session, on.auth, { kinds.trySend(it) })) }

    /** The app's lists, whose creates, renames and deletes go through [commits]. */
    internal fun listsOver(commits: ListCommits) =
        FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth), commits) {}

    /** The answers of the item writes made while [holding] reach the phone's code once [late] is set. */
    private val late = TaskCompletionSource<Unit>()
    private var holding = false

    /**
     * How often the server was read for an item change; each such read waits for what [check] says of its number, from
     * 1, [checks] when not set, and fails with it.
     */
    @Volatile internal var readBacks = 0
        private set
    internal var checks: Task<Unit> = Tasks.forResult(Unit)
    internal var check: (Int) -> Task<Unit> = { checks }
    internal val items by lazy {
        val readBack: ReadBack = { db, list, item ->
            check(++readBacks).onSuccessTask { on.session.serverView(db, list, item) }
        }
        val seams = CommitSeams(readBack, gate = { late.task.takeIf { holding } }, checkSeconds = CHECK_S)
        FirestoreItems(on.session, on.auth, { YEAR }, FirestoreFormerMembers(on.session, on.auth), seams) {
            kinds.trySend(it)
        }
    }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    // Milk is ticked, Eggs deleted, Bread deleted and brought back by an Undo, and Beer renamed.
    @Test
    fun aNewListRefusedOnceAndLetInUnderItsLastNameKeepsWhatWasDoneOnIt() =
        offline {
            val id = create()
            assertEquals(ItemTick.Queued, items.setHave(id, add(id, "Milk"), true))
            val deleted = listOf("Eggs", "Bread").map { (items.delete(id, add(id, it)) as ItemDelete.Deleted).item }
            assertEquals(ItemUndo.Queued, items.undo(id, deleted.last()))
            val opened = deleted.last().copy(id = add(id, "Beer"), name = "Beer")
            assertEquals(ItemSave.Saved, items.save(id, opened, ItemFields("Ale"), false))
            assertEquals(ListRename.Renamed, lists.rename(id, "Films"))
            online()
            assertThere(id, listOf("Milk", "Bread", "Ale"), have = 1)
        }

    // R1-03 of #1393: with a read-back for each item some of them are lost, unseen, in some runs.
    @Test
    fun aLongNewListRefusedOnceKeepsEveryItem() =
        offline {
            val id = create()
            val names = List(MANY) { "Film $it" }
            names.forEach { add(id, it) }
            assertEquals(ListRename.Renamed, lists.rename(id, "Films"))
            online()
            assertThere(id, names, have = 0)
            assertEquals(0, readBacks)
        }

    @Test // one message, "4 changes could not be saved": the list and its items, not the tick
    fun aNewListRefusedTwiceIsToldOfWithEachOfItsItems() =
        offline {
            val id = create()
            val added = listOf("Milk", "Eggs", "Bread").map { add(id, it) }
            assertEquals(ItemTick.Queued, items.setHave(id, added.first(), true))
            online()
            assertEquals((listOf(null) + added).map { ItemDenial(id, it, DeniedWrite.Rejected) }, told)
        }

    // Milk is deleted, Eggs too but brought back by an Undo, and the answer of Bread comes once the list is lost.
    @Test
    fun ofALostNewListEachItemStillWantedIsToldOfOnce() =
        offline {
            val id = create()
            val eggs = listOf("Milk", "Eggs").map { (items.delete(id, add(id, it)) as ItemDelete.Deleted).item }.last()
            assertEquals(ItemUndo.Queued, items.undo(id, eggs))
            holding = true
            val bread = add(id, "Bread")
            online()
            assertEquals(listOf(null, eggs.id).map { ItemDenial(id, it, DeniedWrite.Rejected) }, told)
            late.setResult(Unit)
            settled()
            assertEquals(listOf(null, eggs.id, bread).map { ItemDenial(id, it, DeniedWrite.Rejected) }, told)
        }

    @Test
    fun theItemsOfARefusedNewListDeletedBeforeItsFirstAnswerAreNotToldOf() =
        offline {
            val id = create()
            add(id, "Milk")
            coroutineScope {
                launch(start = CoroutineStart.UNDISPATCHED) { lists.delete(id) } // it waits for the answer to its flag
                withTimeout(WAIT_MS) { lists.overview().filterNotNull().first { (all) -> all.none { it.id == id } } }
                online()
            }
            assertEquals(emptyList<ItemDenial>(), told)
        }

    // Deleted right after it was sent again, so the list lands (its flag is left out here): it stays empty.
    @Test
    fun theItemsOfANewListDeletedWhileItIsSentAgainAreNeitherSentAgainNorToldOf() =
        offline {
            val id = newId()
            lateinit var commits: ListCommits
            commits =
                ListCommits(on.session, on.auth, {
                    if (it == DeniedWrite.Rejected) commits.deleted(id)
                    kinds.trySend(it)
                })
            commits.commit(id, ListChange(LONG, ListKind.PLAIN), uid)
            add(id, "Milk")
            commits.commit(id, ListChange("Films"), uid)
            holding = true
            add(id, "Eggs")
            online()
            late.setResult(Unit)
            settled()
            assertThere(id, emptyList(), have = 0)
        }

    // The new list landed, its answer was lost and the SDK sent it again: denied, as is the item, but found.
    @Test
    fun theItemOfANewListFoundByItsReadBackIsSentAgain() =
        refusedTillReadBack { id, answer ->
            ListCommits(on.session, on.auth, {}).commit(id, FILMS, uid) // the send whose answer was lost
            db.waitForPendingWrites().await()
            refused(id)
            answer.setResult(Unit)
            settled()
            assertThere(id, listOf("Milk"), have = 0)
            assertEquals(1, readBacks) // the list may hold it already
        }

    // trace: M2-128.4.2.2.6
    // R1-04 of #1590: the tick made after Milk's add lands once its read-back found Milk, but before the untick, held
    // here, is given back. The phone hears of the tick last, or before it hears of the read-back.
    @Test
    fun anUntickHeldHereIsNotLostWhenAnOlderTickIsAnsweredAfterTheItemWasFound() = untickedPastATick(first = false)

    @Test
    fun anUntickHeldHereIsNotLostWhenAnOlderTickIsAnsweredBeforeTheItemWasFound() = untickedPastATick(first = true)

    private fun untickedPastATick(first: Boolean) =
        landedAndAddedAgain { flip, found ->
            flip(true, Planned.Copy)
            deniedAndReadBack()
            flip(false, Planned.Kept)
            if (first) late.setResult(Unit).also { settled() }
            found.setResult(ServerView.Readable(1, false))
            assertEquals(DeniedWrite.Benign, withTimeout(WAIT_MS) { kinds.receive() })
            late.trySetResult(Unit)
        }

    // trace: M2-128.4.2.2.6 SYNC-02.7
    @Test // else the next start would tell of the tick as lost
    fun aHeldTickTakenBackByAnUntickThatIsNotSentLeavesTheRecord() =
        landedAndAddedAgain { flip, found ->
            deniedAndReadBack()
            flip(true, Planned.Kept)
            flip(false, Planned.Copied)
            found.setResult(ServerView.Readable(1, false))
        }

    // trace: M2-128.4.2.2.6 SYNC-02.7
    @Test // R1-01 of #1817: it leaves only once what it held is followed, but it leaves
    fun anAddFoundOnTheServerThatHeldNothingLeavesTheRecord() =
        landedAndAddedAgain { _, found ->
            deniedAndReadBack()
            found.setResult(ServerView.Readable(1, false))
        }

    private suspend fun deniedAndReadBack() {
        db.enableNetwork().await()
        db.waitForPendingWrites().await()
        withTimeout(WAIT_MS) { while (readBacks == 0) delay(POLL_MS) }
    }

    /**
     * Milk landed on a new list, but the answer was lost, so its add is queued again, offline; it is denied, and its
     * read-back waits for the answer that [changes] gets, with a flip of Milk whose answer waits for [late]. In the end
     * Milk is there and not ticked, nothing is told of and nothing is left for the next start to check.
     */
    private fun landedAndAddedAgain(
        changes: suspend (flip: (Boolean, Planned) -> Unit, found: TaskCompletionSource<ServerView>) -> Unit,
    ) {
        val store = FakeQueuedChangeStore()
        val record = QueuedRecord(store, on.appScope)
        on.session = on.sessions.session(on.auth.app, record)
        offline {
            val (id, milk) = newId() to newId()
            db.enableNetwork().await()
            ListCommits(on.session, on.auth, {}).commit(id, FILMS, uid)
            val add = ItemPayloads.item(NewItem("Milk", false, uid, Sentinel.ServerTimestamp, null, null))
            val made = checkNotNull(CountedWrites.batch(ItemChange.Create(milk, false), null))
            ItemCommits(on.session, on.auth, {}).commit(id, made, add, uid, Noted(null))
            db.waitForPendingWrites().await()
            val found = TaskCompletionSource<ServerView>()
            val readBack: ReadBack = { db, list, item ->
                if (readBacks++ == 0) found.task else on.session.serverView(db, list, item)
            }
            val seams = CommitSeams(readBack, gate = { late.task.takeIf { holding } })
            val commits = ItemCommits(on.session, on.auth, { kinds.trySend(it) }, seams)
            db.disableNetwork().await()
            commits.commit(id, made, add, uid, Noted(null))
            holding = true
            val flip = { have: Boolean, planned: Planned ->
                val batch = checkNotNull(CountedWrites.batch(ItemChange.SetHave(milk, have), !have))
                commits.commit(id, batch, ItemPayloads.have(have), uid, Noted(null, planned = planned))
                holding = false
            }
            changes(flip, found)
            settled()
            assertThere(id, listOf("Milk"), have = 0)
            withTimeout(WAIT_MS) { while ((record.left() + store.changes).isNotEmpty()) delay(POLL_MS) }
        }
    }

    // M2-322, finding 1 of the second code review (#1207): the connection drops while the server is read.
    @Test
    fun aNewListWhoseReadBackLosesTheConnectionLandsWithItsItemsOnceItIsBack() =
        refusedTillReadBack { id, answer ->
            back = true
            refused(id) { listOf("Eggs", "Bread").forEach { add(id, it) } }
            answer.setException(OFFLINE)
            assertEquals(DeniedWrite.Rejected, withTimeout(WAIT_MS) { kinds.receive() }) // and sent again
            settled()
            assertThere(id, listOf("Milk", "Eggs", "Bread"), have = 0)
        }

    @Test // M2-322: told of beside its item, as a new list refused twice
    fun aNewListWhoseReadBacksAllFailIsToldOfWithItsItem() =
        refusedTillReadBack { id, answer ->
            val milk = refused(id)
            answer.setException(OFFLINE)
            assertEquals(DeniedWrite.Rejected, withTimeout(WAIT_MS) { kinds.receive() })
            settled()
            assertEquals(listOf(null, milk).map { ItemDenial(id, it, DeniedWrite.Rejected) }, told)
        }

    // S1-02 of #1393: the delete came before the first denial, so only the list's changes know of it.
    @Test
    fun theItemOfADeletedNewListWhoseReadBackFailsIsNotToldOf() =
        refusedTillReadBack { id, answer ->
            refused(id, deleted = true)
            answer.setException(OFFLINE)
            assertEquals(DeniedWrite.Superseded, withTimeout(WAIT_MS) { kinds.receive() })
            settled()
            assertEquals(emptyList<ItemDenial>(), told)
        }

    // R1-01 of #1502: the list landed, the phone was not told and has no list in its copy to delete.
    @Test
    fun aRefusedNewListThatIsOnTheServerAllTheSameIsDeletedThere() =
        refusedTillReadBack { id, answer ->
            val made = listOf("kind" to str("PLAIN"), "name" to str("Films"), "createdBy" to str(uid))
            val rest = listOf("schemaVersion" to int(1), "itemCount" to int(0), "haveCount" to int(0))
            EmulatorRest.commitAsAdmin(update("lists/$id", *(made + rest).toTypedArray()))
            refused(id)
            settled()
            assertEquals(ListDeletion.Deleted, listsOver(refusing).delete(id))
            answer.setResult(Unit)
            settled()
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
            assertEquals(emptyList<ItemDenial>(), told)
        }

    @Test
    fun aHeldItemIsNeitherSentAgainNorToldOfOnceItsUserSignedOut() =
        refusedTillReadBack { id, _ ->
            refused(id)
            settled() // its denial reached the phone's code: held
            val milk =
                on.session.deniedLists
                    .back(id)
                    .single()
            on.auth.signOut()
            milk.back(landed = true)
            milk.lost()
            assertEquals(null, kinds.tryReceive().getOrNull())
            assertEquals(emptyList<ItemDenial>(), told)
        }

    internal lateinit var refusing: ListCommits

    /** The connection is back once the first read-back failed: those that follow read the server. */
    private var back = false

    /** [block] with a new list's id; the read-back of [refusing] waits for the answer it is given. */
    internal fun refusedTillReadBack(block: suspend (String, TaskCompletionSource<Unit>) -> Unit) =
        signedIn {
            val answer = TaskCompletionSource<Unit>()
            refusing =
                ListCommits(on.session, on.auth, { kinds.trySend(it) }) { db, id ->
                    val first = answer.task.takeUnless { back && it.isComplete } ?: Tasks.forResult(Unit)
                    first.onSuccessTask { on.session.serverList(db, id) }
                }
            block(newId(), answer)
        }

    /**
     * The new list [id] and its item Milk, whose id it is, both denied once [queued], the list [deleted] before. With
     * [listens] a list that is not there can be read; without, only the list's name is refused, as in [online].
     */
    internal suspend fun refused(
        id: String,
        deleted: Boolean = false,
        listens: Boolean = true,
        queued: suspend () -> Unit = {},
    ): String {
        if (listens) FirebaseEmulator.loadWritesDeniedRules() else FirebaseEmulator.loadShortListNameRules()
        try {
            db.disableNetwork().await()
            refusing.commit(id, if (listens) FILMS else FILMS.copy(name = LONG), uid)
            if (!listens) refusing.commit(id, ListChange("Films"), uid)
            val milk = add(id, "Milk")
            if (deleted) refusing.deleted(id)
            queued()
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
            return milk
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    internal suspend fun create() = (lists.create(ListKind.PLAIN, LONG) as ListCreation.Created).id

    internal suspend fun add(
        id: String,
        name: String,
    ) = (items.add(id, ItemFields(name)) as ItemAdd.Added).id

    /** The list [id] holds the items [names] on the server, [have] of them ticked, and nothing was told of. */
    internal suspend fun assertThere(
        id: String,
        names: List<String>,
        have: Long,
    ) {
        val held = db.collection("lists/$id/items").get(Source.SERVER).await()
        assertEquals(names.sorted(), held.map { it.getString("name") }.sortedBy { it })
        on.assertCountsEqualARecount(id, names.size.toLong(), have)
        assertEquals("Films", on.read("lists/$id").getString("name"))
        assertEquals(emptyList<ItemDenial>(), told)
    }

    /** The one thing told of is that a change of [itemId] on [id] was not saved; forgotten then. */
    internal fun assertToldOfAsNotSaved(
        id: String,
        itemId: String,
    ) {
        assertEquals(listOf(ItemDenial(id, itemId, DeniedWrite.Rejected)), told)
        told.clear()
    }

    /**
     * [block] with Ann signed in and what is told of collected into [told], on [dispatcher], Unconfined for the reason
     * of `collectToldOf` in [CountedRacesEmulatorTest] (#928).
     */
    private fun signedIn(
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        block: suspend () -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val telling = launch(dispatcher, CoroutineStart.UNDISPATCHED) { on.session.told.collect { told += it } }
        block() // a failure cancels the collector too
        telling.cancel()
    }

    internal fun offline(block: suspend () -> Unit) =
        signedIn {
            db.disableNetwork().await()
            block()
        }

    /** Back online under the stricter rules, till all is [settled]. */
    internal suspend fun online() {
        FirebaseEmulator.loadShortListNameRules()
        try {
            db.enableNetwork().await()
            withTimeout(WAIT_MS) { kinds.receive() }
            settled()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    /** Every write is answered and no denial was classified for [QUIET_MS], long enough for another read-back. */
    internal suspend fun settled() {
        do {
            db.waitForPendingWrites().await()
        } while (withTimeoutOrNull(QUIET_MS) { kinds.receive() } != null)
    }

    private fun newId() = db.collection("lists").document().id

    internal companion object {
        private const val WAIT_MS = 10_000L
        private const val POLL_MS = 20L
        private const val QUIET_MS = 3_000L
        private const val CHECK_S = 20L // longer than a test holds one
        private const val YEAR = 2026
        private const val MANY = 80
        private val LONG = "M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1) // a name only the stricter rules deny
        internal val FILMS = ListChange("Films", ListKind.PLAIN)
        val OFFLINE = FirebaseFirestoreException("offline", Code.UNAVAILABLE)
    }
}
