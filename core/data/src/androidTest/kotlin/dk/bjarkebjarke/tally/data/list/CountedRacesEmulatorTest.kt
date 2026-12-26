package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.household.Removal
import dk.bjarkebjarke.tally.domain.list.CountedWrites
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemBatch
import dk.bjarkebjarke.tally.domain.list.ItemChange
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ItemWrite
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.ServerView
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Year
import java.time.ZoneOffset
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

// trace: M2-20.1 SYNC-02.2
// trace: M2-20.2
// trace: M2-20.2.1
// trace: M2-20.4.1
// trace: M2-20.4.2
// trace: M2-79.1
// trace: M2-155
// trace: M2-322 SYNC-02.6

/**
 * M2-20.1 (#207) on the emulators (`ui` job) with the project's rules: two phones race M2-20's counted writes offline,
 * Ann on the test's app and Bob on a [SecondPhone] with its own Auth, copy and write queue, on Ann's list shared with
 * the household both are in. Each phone plans its batch on its own copy; the rules deny a batch whose count the
 * server's item does not make (M2.md L2) as a whole. After each race the list's `itemCount` and `haveCount` equal a
 * recount of its items on the server (`count()` aggregates), and in the races on open lists each phone's copy and
 * open list show them; the 2,001st item's race checks the server and the ListFull answers. M2-20.2: each denied
 * batch is classified (M2-06's DeniedWrite) as the races and the tests after them make each kind, then dropped,
 * or resent; M2-20.2.1: or told of, on the phone's Items.denials (ItemRemoved, ListFull, AccessLost, and Rejected once
 * dropped after its resend: M2-79.1), each once.
 * M2-20.4.1: a tick or edit made after the phone's own denied create of its item is held, not classified, and lands
 * once the item exists again, or is dropped unseen with the create. M2-20.4.2: also one whose denial is answered after
 * the create's read-back found the item there, which a seam holding a commit's answer pins.
 */
@RunWith(AndroidJUnit4::class)
class CountedRacesEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private var second: SecondPhone? = null
    private val phone2 get() = second ?: SecondPhone(on).also { second = it }
    private val ann by lazy { Phone(on.session, on.auth) }
    private val bob by lazy { Phone(phone2.session, phone2.auth) }
    private var home = ""
    private var bobUid = ""

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        second?.tearDown()
        on.tearDown()
    }

    /**
     * A phone: its Firestore instance, its [items], what its open list, the test's [listId], shows, the [kinds] of its
     * denials and the [denials] its items told of.
     */
    private class Phone(
        val session: FirestoreSession,
        auth: FirebaseAuth,
    ) {
        val kinds = Channel<DeniedWrite>(Channel.UNLIMITED)
        val items =
            FirestoreItems(session, auth, { Year.now(ZoneOffset.UTC).value }, FirestoreFormerMembers(session, auth)) {
                kinds.trySend(it)
            }
        val open = MutableStateFlow<OpenList>(OpenList.Loading)
        val denials = MutableStateFlow<List<ItemDenial>>(emptyList())
        val db get() = session.firestore()
        var listId = ""

        /**
         * Once this phone's copy of the list has no unsent write and [test] passes on its list doc and items. Every
         * counted batch writes the list doc, so a copy still showing a batch planned offline cannot pass, nor can one
         * whose denied batch was not taken back: the copy after the sync, which [open] may not show yet. It waits for
         * the open list first, whose listener puts the list doc in the copy: a cache read of a doc not there throws.
         */
        suspend fun copy(test: (DocumentSnapshot, List<ListItem>) -> Boolean) {
            open.first { it is OpenList.Open }
            while (true) {
                val list = db.document("lists/$listId").get(Source.CACHE).await()
                val items = db.collection("lists/$listId/items").get(Source.CACHE).await()
                if (!list.metadata.hasPendingWrites() && test(list, items.documents.mapNotNull(::item))) return
                delay(POLL_MS)
            }
        }

        suspend fun offline() {
            db.disableNetwork().await()
        }

        /** Online, till the server answered every queued write of this phone, the denied ones too. */
        suspend fun synced() {
            db.enableNetwork().await()
            db.waitForPendingWrites().await()
        }

        /**
         * Once its denials were classified as [expected] (any order) and its resends answered, with none more for
         * [QUIET_MS]: long enough for a further denial's read-back, so a resend beyond the bound would show.
         */
        suspend fun classified(vararg expected: DeniedWrite) {
            val got = withTimeout(WAIT_MS) { expected.map { kinds.receive() } }
            assertEquals(expected.sorted(), got.sorted())
            db.waitForPendingWrites().await()
            assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() })
        }

        /** Every denial classified, the first within [WAIT_MS], then each till none comes for [QUIET_MS]. */
        suspend fun drained(): List<DeniedWrite> {
            val got = mutableListOf(withTimeout(WAIT_MS) { kinds.receive() })
            db.waitForPendingWrites().await()
            while (true) got += withTimeoutOrNull(QUIET_MS) { kinds.receive() } ?: return got
        }

        /**
         * The denials this phone's items told of, once there are [count]; with none, those so far, which after a
         * [classified] or a [drained] are all: a denial is told of before it is classified.
         */
        suspend fun toldOf(count: Int = 0) = withTimeout(WAIT_MS) { denials.first { it.size >= count } }

        /** The counts of the [copy] and then the open list once they are [itemCount] and [haveCount]. */
        suspend fun counts(
            itemCount: Int,
            haveCount: Int,
        ) = withTimeout(WAIT_MS) {
            val counts = listOf(itemCount, haveCount)
            copy { list, _ -> listOf("itemCount", "haveCount").map { list.getLong(it)?.toInt() } == counts }
            open.first { it is OpenList.Open && listOf(it.list.itemCount, it.list.haveCount) == counts }
        }

        /** The items of the [copy] and then the open list once they pass [test]. */
        suspend fun shows(test: (List<ListItem>) -> Boolean) =
            withTimeout(WAIT_MS) {
                copy { _, items -> test(items) }
                open.first { it is OpenList.Open && test(it.items) } as OpenList.Open
            }.items
    }

    private val both get() = listOf(ann, bob)

    /**
     * [block] on Ann's new list, shared with Home, the household she and Bob are in, with Ann signed in on her phone
     * and Bob on his; open on both phones when [open] is set. The list is a [kind] list.
     */
    private fun shared(
        open: Boolean = true,
        kind: ListKind = ListKind.PLAIN,
        block: suspend CoroutineScope.(listId: String) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        home = on.member(on.households.create("Home"))
        val code = checkNotNull(on.households.inviteCode(home))
        on.signIn("Bob")
        on.households.join(code)
        on.signIn("Ann")
        val listId = (lists.create(kind, "Groceries") as ListCreation.Created).id
        ann.synced() // share reads the list from the server
        assertEquals(ListSharing.Done, lists.share(listId))
        bobUid = phone2.signIn("Bob")
        both.forEach { it.listId = listId }
        val shown = mutableListOf<Job>()
        both.forEach { phone ->
            shown +=
                launch(start = CoroutineStart.UNDISPATCHED) {
                    phone.items.denials.collect { phone.denials.value += it }
                }
        }
        if (open) {
            both.forEach { phone -> shown += launch { phone.items.open(listId).collect { phone.open.value = it } } }
        }
        try {
            block(listId)
        } finally {
            shown.forEach(Job::cancel)
        }
    }

    /**
     * [by]'s add of an item named [name], on the server and shown on both phones; ticked when [have] is set. The add
     * waits for [by]'s open list: an add plans on the phone's copy of the list, which its listener fills (else Failed).
     */
    private suspend fun added(
        listId: String,
        name: String,
        have: Boolean = false,
        by: Phone = ann,
    ): String {
        withTimeout(WAIT_MS) { by.open.first { it is OpenList.Open } }
        val id =
            when (val add = by.items.add(listId, ItemFields(name))) {
                is ItemAdd.Added -> add.id
                else -> throw AssertionError("the add of $name answered $add")
            }
        if (have) assertEquals(ItemTick.Queued, by.items.setHave(listId, id, true))
        by.synced()
        both.forEach { phone -> phone.shows { it.singleOrNull { item -> item.id == id }?.have == have } }
        return id
    }

    /** The stored counts are [itemCount] and [haveCount], and so are a recount and, when [open], both phones' lists. */
    private suspend fun assertCountsEqualARecount(
        listId: String,
        itemCount: Long,
        haveCount: Long,
        open: Boolean = true,
    ) {
        on.assertCountsEqualARecount(listId, itemCount, haveCount)
        if (open) both.forEach { it.counts(itemCount.toInt(), haveCount.toInt()) }
    }

    @Test
    fun twoPhonesTickingOneItemOfflineCountItOnce() =
        shared { listId ->
            val id = added(listId, "Milk")
            both.forEach { it.offline() }
            both.forEach { assertEquals(ItemTick.Queued, it.items.setHave(listId, id, true)) }
            // Ann's tick lands; Bob's counts a tick the server's item has already: denied as a whole.
            both.forEach { it.synced() }
            bob.classified(DeniedWrite.Benign) // the server holds what Bob wanted: neither resent nor told of
            assertCountsEqualARecount(listId, 1, 1)
            both.forEach { phone -> phone.shows { it.single().have } }
            assertEquals(emptyList<ItemDenial>(), bob.toldOf())
        }

    @Test
    fun anUntickRacingAnUntickAndATickEndsAsThePhoneSyncedLastLeftIt() =
        shared { listId ->
            val id = added(listId, "Milk", have = true)
            // Ann unticks; Bob unticks and ticks again. Whoever syncs last leaves the item as their copy has it.
            for (order in listOf(listOf(ann, bob), listOf(bob, ann))) {
                val ticked = order.last() == bob
                both.forEach { it.offline() }
                assertEquals(ItemTick.Queued, ann.items.setHave(listId, id, false))
                assertEquals(ItemTick.Queued, bob.items.setHave(listId, id, false))
                assertEquals(ItemTick.Queued, bob.items.setHave(listId, id, true))
                // Ann first: Bob's untick is denied (the item is unticked already), his tick lands. Bob first: both of
                // his land, then Ann's untick of the item his tick left ticked.
                order.forEach { it.synced() }
                assertCountsEqualARecount(listId, 1, if (ticked) 1 else 0)
                both.forEach { phone -> phone.shows { it.single().have == ticked } }
            }
        }

    @Test
    fun twoPhonesDeletingOneItemOfflineCountItOnce() =
        shared { listId ->
            val milk = added(listId, "Milk", have = true)
            added(listId, "Bread")
            both.forEach { it.offline() }
            both.forEach { assertEquals(true, (it.items.delete(listId, milk) as ItemDelete.Deleted).item.have) }
            // Ann's delete lands; Bob's counts the delete of an item the server no longer has: denied as a whole.
            both.forEach { it.synced() }
            assertCountsEqualARecount(listId, 1, 0)
            both.forEach { phone -> phone.shows { items -> items.map { it.name } == listOf("Bread") } }
        }

    @Test
    fun anUndoAfterAnotherPhonesDeleteBringsTheItemBackWithItsAdder() =
        shared { listId ->
            val id = added(listId, "Milk", have = true, by = bob)
            val before = on.read("lists/$listId/items/$id")
            ann.offline()
            assertEquals(ItemDelete.Deleted::class, bob.items.delete(listId, id)::class)
            bob.synced()
            bob.shows { it.isEmpty() }
            // Ann, offline, has not seen Bob's delete: she deletes the item too and undoes her delete.
            val deleted = (ann.items.delete(listId, id) as ItemDelete.Deleted).item
            assertEquals(ItemUndo.Queued, ann.items.undo(listId, deleted))
            // Her delete is denied (the item is gone), her Undo creates it again, counted.
            ann.synced()
            // Her delete is superseded by her Undo, a later change: not resent. The SDK sends both on one write stream,
            // so an Undo committed before the delete's denial closes it is sent again and denied, its item there
            // (#1237, as #1200): a Benign answer, neither resent nor told of, that may come, once, on either side.
            val kinds = ann.drained()
            val superseded = listOf(DeniedWrite.Superseded)
            val resentToo = listOf(DeniedWrite.Benign, DeniedWrite.Superseded)
            assertTrue("classified $kinds", kinds == superseded || kinds.sorted() == resentToo)
            assertEquals(emptyList<ItemDenial>(), ann.toldOf())
            both.forEach { phone -> phone.shows { it.singleOrNull()?.id == id } }
            val back = on.read("lists/$listId/items/$id")
            // Bob's item: he, a member of the list's household, is its adder still, not Ann, whose Undo it was (L5).
            val keys = listOf("name", "have", "createdBy", "createdAt")
            assertEquals(keys.map { before[it] }, keys.map { back[it] })
            val uids = listOf(phone2.auth, on.auth).map { it.currentUser?.uid }
            assertEquals(uids, listOf(before["createdBy"], back["updatedBy"]))
            assertCountsEqualARecount(listId, 1, 1)
        }

    // trace: M2-128.1
    @Test
    fun ofTwoPhonesAddingThe2001stItemOfflineOneIsDeniedAndTheNextAddAnswersListFull() =
        shared(open = false) { listId ->
            val uid = checkNotNull(on.auth.currentUser).uid
            val seedItem = { n: Int ->
                val fields = arrayOf("name" to str("Item $n"), "have" to FALSE, "createdBy" to str(uid))
                update("lists/$listId/items/seed$n", *fields)
            }
            val count = update("lists/$listId", "itemCount" to int(SEEDED)) // the counted adds of others
            val writes = (0 until SEEDED).map(seedItem) + count
            writes.chunked(PAGE).forEach { EmulatorRest.commitAsAdmin(*it.toTypedArray()) }
            // The list as the phones' copies hold it, which the cap of M2.md L8 is checked on.
            both.forEach {
                it.db
                    .document("lists/$listId")
                    .get(Source.SERVER)
                    .await()
            }
            both.forEach { it.offline() }
            val adds = both.map { it.items.add(listId, ItemFields("Last")) }
            assertEquals(listOf(ItemAdd.Added::class, ItemAdd.Added::class), adds.map { it::class })
            // Bob ticks his: denied too, as his item is missing, and not "removed" (S1-02 of #667, M2-20.4.1).
            assertEquals(ItemTick.Queued, bob.items.setHave(listId, (adds.last() as ItemAdd.Added).id, true))
            // Ann's add is the 2,000th; Bob's would be the 2,001st: denied, and his phone tells of the full list only.
            // His tick is held, or, answered after the add's read-back, classified quietly: never told of.
            both.forEach { it.synced() }
            assertEquals(listOf(DeniedWrite.ListFull), bob.drained().filter { it != DeniedWrite.ItemRemoved })
            val bobs = (adds.last() as ItemAdd.Added).id
            assertEquals(listOf(ItemDenial(listId, bobs, DeniedWrite.ListFull)), bob.toldOf(1))
            assertEquals(emptyList<ItemDenial>(), ann.toldOf())
            assertCountsEqualARecount(listId, CountedWrites.MAX_ITEMS.toLong(), 0, open = false)
            val last =
                ann.db
                    .collection("lists/$listId/items")
                    .whereEqualTo("name", "Last")
                    .get(Source.SERVER)
                    .await()
            assertEquals(listOf((adds.first() as ItemAdd.Added).id), last.documents.map { it.id })
            // The next add, on a copy of the list as the server has it, answers ListFull and sends nothing.
            both.forEach {
                it.db
                    .document("lists/$listId")
                    .get(Source.SERVER)
                    .await()
            }
            both.forEach { assertEquals(ItemAdd.ListFull, it.items.add(listId, ItemFields("One more"))) }
            assertCountsEqualARecount(listId, CountedWrites.MAX_ITEMS.toLong(), 0, open = false)
        }

    @Test
    fun aDeleteCountingATickAnotherPhoneUndidIsPlannedAgainOnTheServersItemAndResent() =
        shared { listId ->
            val id = added(listId, "Milk", have = true)
            ann.offline()
            assertEquals(true, (ann.items.delete(listId, id) as ItemDelete.Deleted).item.have)
            assertEquals(ItemTick.Queued, bob.items.setHave(listId, id, false))
            bob.synced()
            // Ann's delete counts a have the server's item no longer has: denied, planned on the server's item, resent.
            ann.synced()
            ann.classified(DeniedWrite.Stale)
            assertCountsEqualARecount(listId, 0, 0)
            both.forEach { phone -> phone.shows { it.isEmpty() } }
            assertEquals(emptyList<ItemDenial>(), ann.toldOf())
        }

    @Test
    fun anUndoNamingAMemberRemovedMeanwhileIsResentOnceWithoutAnAdder() =
        shared { listId ->
            val id = added(listId, "Milk", by = bob)
            val deleted = (ann.items.delete(listId, id) as ItemDelete.Deleted).item
            ann.synced()
            assertEquals(Removal.Removed, on.households.removeMember(home, bobUid))
            // Ann's Undo names Bob, a member when her copy read the item (M2.md L5): denied now; the resend names none.
            assertEquals(ItemUndo.Queued, ann.items.undo(listId, deleted))
            ann.synced()
            ann.classified(DeniedWrite.Rejected)
            val back = on.read("lists/$listId/items/$id")
            assertEquals(listOf("Milk", null), listOf(back["name"], back["createdBy"]))
            on.assertCountsEqualARecount(listId, 1, 0)
            assertEquals(emptyList<ItemDenial>(), ann.toldOf())
        }

    // M2-20.4.1 (R3-01, R4-01 of #667): offline, Ann taps Undo, naming Bob, removed since (L5), and saves the item with
    // a new name and "I have it". The Undo is denied, and so are the edit and the tick, as the item is missing: they
    // wait for the Undo's resend, which names no adder, and land on the item it creates, in order. Nothing is told of.
    @Test
    fun aRejectedUndosLaterEditAndTickLandOnceItsResendCreatesTheItem() =
        shared { listId ->
            val id = added(listId, "Milk", by = bob)
            val deleted = (ann.items.delete(listId, id) as ItemDelete.Deleted).item
            ann.synced()
            assertEquals(Removal.Removed, on.households.removeMember(home, bobUid))
            ann.offline()
            assertEquals(ItemUndo.Queued, ann.items.undo(listId, deleted))
            assertEquals(ItemSave.Saved, ann.items.save(listId, deleted, ItemFields("Oat milk"), true))
            ann.synced()
            ann.classified(DeniedWrite.Rejected) // the Undo; its edit and tick are held, not classified
            ann.shows { it.singleOrNull()?.let { item -> item.name == "Oat milk" && item.have } == true }
            val back = on.read("lists/$listId/items/$id")
            assertEquals(listOf("Oat milk", true, null), listOf(back["name"], back["have"], back["createdBy"]))
            on.assertCountsEqualARecount(listId, 1, 1)
            assertEquals(emptyList<ItemDenial>(), ann.toldOf())
        }

    // M2-20.4.1: Ann's Undo and her Save of a new name, a year and "I have it" are denied (rules that deny every
    // write); before her phone reads the server, Bob's Undo restores the item, and Ann renames it again. Ann's Undo
    // finds the item there (Benign); her held edit and tick land on it in order, the edit with the year only: her
    // later name wins.
    @Test
    fun aDeniedUndosLaterEditAndTickLandOnAnotherPhonesRestore() =
        shared(kind = ListKind.COLLECTION) { listId ->
            val id = added(listId, "Milk")
            val deleted = (ann.items.delete(listId, id) as ItemDelete.Deleted).item
            ann.synced()
            bob.shows { it.isEmpty() }
            val kinds = Channel<DeniedWrite>(Channel.UNLIMITED)
            val asked = CompletableDeferred<Unit>()
            val gate = TaskCompletionSource<Unit>()
            val held = { db: FirebaseFirestore, list: String, item: String ->
                asked.complete(Unit)
                gate.task.continueWithTask { on.session.serverView(db, list, item) }
            }
            val former = FirestoreFormerMembers(on.session, on.auth)
            val items = FirestoreItems(on.session, on.auth, { YEAR }, former, CommitSeams(held)) { kinds.trySend(it) }
            val told = MutableStateFlow<List<ItemDenial>>(emptyList())
            val telling = collectToldOf(items, told)
            ann.offline()
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            assertEquals(ItemSave.Saved, items.save(listId, deleted, ItemFields("Oat milk", OLD), true))
            FirebaseEmulator.loadWritesDeniedRules()
            try {
                ann.db.enableNetwork().await()
                withTimeout(WAIT_MS) { asked.await() }
                ann.db.waitForPendingWrites().await() // the edit and the tick were answered too: denied
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            assertEquals(ItemUndo.Queued, bob.items.undo(listId, deleted))
            bob.synced()
            ann.shows { it.singleOrNull()?.name == "Milk" }
            assertEquals(ItemSave.Saved, items.save(listId, deleted, ItemFields("Soy milk"), false))
            ann.db.waitForPendingWrites().await()
            gate.setResult(Unit)
            assertEquals(DeniedWrite.Benign, withTimeout(WAIT_MS) { kinds.receive() })
            ann.db.waitForPendingWrites().await()
            assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() })
            telling.cancel()
            on.assertCountsEqualARecount(listId, 1, 1)
            both.forEach { phone ->
                phone.shows { items -> items.singleOrNull()?.let { listOf(it.name, it.releaseYear, it.have) } == BACK }
            }
            assertEquals(emptyList<ItemDenial>(), told.value)
        }

    // M2-20.4.1 (S1-01, R1-01 of #957): Ann's Undo is denied, Bob's restore having landed first; none of its
    // read-backs is answered (M2-322), so her create is lost and told of. Her tick of Bob's item, denied as Bob deleted
    // the item, is answered after that: classified ItemRemoved, but not told of, as her own create of it was lost.
    @Test
    fun aTickMadeBeforeItsCreateWasLostIsNotToldOfAsRemoved() = tickOfALostCreate(answered = true)

    @Test
    fun aTickMadeBeforeItsCreateWasLostIsNotToldOfWhenItsOwnReadBacksAllFail() = tickOfALostCreate(answered = false)

    /** The two tests above; [answered]: whether the server answers the read-back of the tick. */
    private fun tickOfALostCreate(answered: Boolean) =
        shared { listId ->
            val id = added(listId, "Milk")
            val deleted = (ann.items.delete(listId, id) as ItemDelete.Deleted).item
            ann.synced()
            bob.shows { it.isEmpty() } // else his Undo finds the item in his copy and sends nothing
            val kinds = Channel<DeniedWrite>(Channel.UNLIMITED)
            val asked = CompletableDeferred<Unit>()
            val gate = TaskCompletionSource<ServerView>()
            val lost = TaskCompletionSource<Unit>() // the create; the tick's answer reaches the phone's code then
            val held = { db: FirebaseFirestore, list: String, item: String ->
                asked.complete(Unit)
                if (answered && lost.task.isComplete) on.session.serverView(db, list, item) else gate.task
            }
            val answers = { batch: ItemBatch -> lost.task.takeIf { batch.change is ItemChange.SetHave } }
            val former = FirestoreFormerMembers(on.session, on.auth)
            val items =
                FirestoreItems(on.session, on.auth, { YEAR }, former, CommitSeams(held, answers)) { kinds.trySend(it) }
            val told = MutableStateFlow<List<ItemDenial>>(emptyList())
            val telling = collectToldOf(items, told)
            ann.offline()
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            assertEquals(ItemUndo.Queued, bob.items.undo(listId, deleted))
            bob.synced()
            ann.db.enableNetwork().await()
            withTimeout(WAIT_MS) { asked.await() } // the Undo was denied and its read-back asked for
            ann.shows { it.singleOrNull()?.id == id } // Bob's item
            ann.offline()
            assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
            gate.setException(unavailable())
            assertEquals(ItemDelete.Deleted::class, bob.items.delete(listId, id)::class)
            bob.synced()
            ann.synced()
            assertEquals(DeniedWrite.Rejected, withTimeout(WAIT_MS) { kinds.receive() })
            lost.setResult(Unit)
            assertEquals(DeniedWrite.ItemRemoved, withTimeout(WAIT_MS) { kinds.receive() })
            assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() })
            telling.cancel()
            assertEquals(listOf(ItemDenial(listId, id, DeniedWrite.Rejected)), told.value) // the Undo
            on.assertCountsEqualARecount(listId, 0, 0)
        }

    // M2-20.4.2 (S1-01 of #957, R4-01 of #667): Ann's Undo and her tick are denied (rules that deny every write), and
    // the tick's answer is held till after the Undo's read-back found Bob's restore (Benign) and her later rename
    // landed: a write-stream restart's order. The found Undo holds the tick's denial till it is answered and gives it
    // back then, so it is not Superseded by the rename: both land on the restored item. Nothing is told of.
    @Test
    fun aTickDeniedAfterItsUndosReadBackFoundARestoreLandsWithALaterRename() =
        shared { listId ->
            val (_, writes) = tickHeldPastAFoundUndo(listId)
            assertEquals(listOf(ItemWrite.Create) + List(3) { ItemWrite.Update }, writes) // the tick, given back
            both.forEach { phone ->
                phone.shows { items ->
                    items.singleOrNull()?.let { listOf(it.name, it.have) } ==
                        listOf("Oat milk", true)
                }
            }
            on.assertCountsEqualARecount(listId, 1, 1)
        }

    // S1-02, R1-01 of #973: the same, but Cat signs in on Ann's phone (another user, a cleared instance), or Ann signs
    // out on the same instance (the user check alone), before the tick's answer: nothing is given back.
    @Test
    fun aTickDeniedAfterItsUndoWasFoundIsNotGivenBackAfterASignInAsAnotherUser() =
        shared { listId -> assertNothingGivenBack(listId, tickHeldPastAFoundUndo(listId) { on.signIn("Cat") }) }

    @Test
    fun aTickDeniedAfterItsUndoWasFoundIsNotGivenBackAfterASignOutOnTheSameInstance() =
        shared { listId -> assertNothingGivenBack(listId, tickHeldPastAFoundUndo(listId) { on.auth.signOut() }) }

    /** Only the Undo, the tick and the rename were queued ([raced]), and the server's item is renamed, unticked. */
    private suspend fun assertNothingGivenBack(
        listId: String,
        raced: Pair<String, List<ItemWrite>>,
    ) {
        assertEquals(listOf(ItemWrite.Create, ItemWrite.Update, ItemWrite.Update), raced.second)
        on.signIn("Ann")
        val item = on.read("lists/$listId/items/${raced.first}")
        assertEquals(listOf("Oat milk", false), listOf(item["name"], item["have"]))
        on.assertCountsEqualARecount(listId, 1, 0)
    }

    /**
     * The restore race: Ann's Undo and tick denied, the tick's answer held (its commit's gate) till the Undo's
     * read-back found Bob's restore and her rename landed, then [between], then the tick's answer. Returns the item's
     * id and what was queued, in order; nothing more is classified, nor told of.
     */
    private suspend fun tickHeldPastAFoundUndo(
        listId: String,
        between: suspend () -> Unit = {},
    ): Pair<String, List<ItemWrite>> =
        coroutineScope {
            val id = added(listId, "Milk")
            val deleted = (ann.items.delete(listId, id) as ItemDelete.Deleted).item
            ann.synced()
            bob.shows { it.isEmpty() }
            val kinds = Channel<DeniedWrite>(Channel.UNLIMITED)
            val asked = CompletableDeferred<Unit>()
            val read = TaskCompletionSource<Unit>()
            val held = { db: FirebaseFirestore, list: String, item: String ->
                asked.complete(Unit)
                read.task.continueWithTask { on.session.serverView(db, list, item) }
            }
            val tick = TaskCompletionSource<Unit>()
            val queued = LinkedBlockingQueue<ItemBatch>()
            val answers = { batch: ItemBatch ->
                queued.put(batch)
                val ticks = queued.count { queuedBatch -> queuedBatch.change is ItemChange.SetHave }
                tick.task.takeIf { batch.change is ItemChange.SetHave && ticks == 1 }
            }
            val former = FirestoreFormerMembers(on.session, on.auth)
            val items =
                FirestoreItems(on.session, on.auth, { YEAR }, former, CommitSeams(held, answers)) { kinds.trySend(it) }
            val told = MutableStateFlow<List<ItemDenial>>(emptyList())
            val telling = collectToldOf(items, told)
            ann.offline()
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
            FirebaseEmulator.loadWritesDeniedRules()
            try {
                ann.db.enableNetwork().await()
                withTimeout(WAIT_MS) { asked.await() } // the Undo was denied and its read-back asked for
                ann.db.waitForPendingWrites().await() // the tick was denied too; its answer is held
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            assertEquals(ItemUndo.Queued, bob.items.undo(listId, deleted))
            bob.synced()
            ann.shows { it.singleOrNull()?.name == "Milk" }
            read.setResult(Unit)
            assertEquals(DeniedWrite.Benign, withTimeout(WAIT_MS) { kinds.receive() })
            assertEquals(ItemSave.Saved, items.save(listId, deleted, ItemFields("Oat milk"), false))
            ann.db.waitForPendingWrites().await()
            between()
            tick.setResult(Unit)
            assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() }) // the tick's denial is held, not Superseded
            telling.cancel()
            assertEquals(emptyList<ItemDenial>(), told.value)
            id to queued.map { it.write }
        }

    // M2-20.4.2 (R1-01 of #957), coverage of M2-20.4.1's guard: Ann's refused Undo (it names Bob, removed since: L5)
    // holds her tick; its resend lands, but its answer is held till Cat signed in on her phone. Nothing is given back.
    // (The user check alone, a sign-out on the same instance, is pinned on the found path: giveBack is shared.)
    @Test
    fun aHeldTickIsNotGivenBackAfterASignInAsAnotherUserBeforeItsResendsAnswer() =
        shared { listId ->
            val id = added(listId, "Milk", by = bob)
            val deleted = (ann.items.delete(listId, id) as ItemDelete.Deleted).item
            ann.synced()
            assertEquals(Removal.Removed, on.households.removeMember(home, bobUid))
            val kinds = Channel<DeniedWrite>(Channel.UNLIMITED)
            val queued = LinkedBlockingQueue<ItemBatch>()
            val gate = TaskCompletionSource<Unit>()
            val answers = { batch: ItemBatch ->
                queued.put(batch)
                val creates = queued.count { queuedBatch -> queuedBatch.write == ItemWrite.Create }
                gate.task.takeIf { batch.write == ItemWrite.Create && creates == 2 }
            }
            val former = FirestoreFormerMembers(on.session, on.auth)
            val items =
                FirestoreItems(on.session, on.auth, { YEAR }, former, CommitSeams(gate = answers)) { kinds.trySend(it) }
            ann.offline()
            assertEquals(ItemUndo.Queued, items.undo(listId, deleted))
            assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
            ann.db.enableNetwork().await()
            assertEquals(DeniedWrite.Rejected, withTimeout(WAIT_MS) { kinds.receive() }) // the Undo; the tick is held
            ann.db.waitForPendingWrites().await() // the resend, queued before the Undo was classified, landed; held
            on.signIn("Cat")
            gate.setResult(Unit)
            assertNull(withTimeoutOrNull(QUIET_MS) { kinds.receive() })
            assertEquals(listOf(ItemWrite.Create, ItemWrite.Update, ItemWrite.Create), queued.map { it.write })
            on.signIn("Ann")
            val back = on.read("lists/$listId/items/$id")
            assertEquals(listOf("Milk", false, null), listOf(back["name"], back["have"], back["createdBy"]))
            on.assertCountsEqualARecount(listId, 1, 0)
        }

    @Test
    fun aRejectedTickIsResentOnceThenDropped() =
        shared { listId ->
            val id = added(listId, "Milk")
            ann.offline()
            assertEquals(ItemTick.Queued, ann.items.setHave(listId, id, true))
            FirebaseEmulator.loadWritesDeniedRules()
            try {
                // Nothing on the server explains the denial: resent once, denied again, then dropped.
                ann.synced()
                ann.classified(DeniedWrite.Rejected, DeniedWrite.Rejected)
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            assertCountsEqualARecount(listId, 1, 0)
            // Dropped, and told of once (M2-79, V4): the listener shows the server's state
            assertEquals(listOf(ItemDenial(listId, id, DeniedWrite.Rejected)), ann.toldOf())
        }

    @Test
    fun anEditAndATickOfAnItemAnotherPhoneDeletedTellOfTheRemovedItemOnce() =
        shared { listId ->
            val id = added(listId, "Milk")
            val opened = ann.shows { it.size == 1 }.single()
            ann.offline()
            assertEquals(ItemSave.Saved, ann.items.save(listId, opened, ItemFields("Oat milk"), false))
            assertEquals(ItemTick.Queued, ann.items.setHave(listId, id, true))
            assertEquals(ItemDelete.Deleted::class, bob.items.delete(listId, id)::class)
            bob.synced()
            // Both of Ann's are denied: her tick is a later change of the item than her edit; it alone tells of it.
            ann.synced()
            ann.classified(DeniedWrite.Superseded, DeniedWrite.ItemRemoved)
            assertEquals(listOf(ItemDenial(listId, id, DeniedWrite.ItemRemoved)), ann.toldOf(1))
            assertCountsEqualARecount(listId, 0, 0)
        }

    @Test
    fun aTickQueuedBeforeThePhonesUserWasRemovedTellsOfTheLostList() =
        shared { listId ->
            val id = added(listId, "Milk")
            bob.offline()
            assertEquals(ItemTick.Queued, bob.items.setHave(listId, id, true))
            assertEquals(Removal.Removed, on.households.removeMember(home, bobUid))
            // Bob's tick is denied, and his phone can no longer read the list: SYNC-02's message.
            bob.synced()
            bob.classified(DeniedWrite.AccessLost)
            assertEquals(listOf(ItemDenial(listId, id, DeniedWrite.AccessLost)), bob.toldOf(1))
            on.assertCountsEqualARecount(listId, 1, 0)
            // Hot (R1-02): a collector that comes later, a screen opened again, is not told of it again.
            assertNull(withTimeoutOrNull(QUIET_MS) { bob.items.denials.first() })
        }

    /**
     * What a [heldReadBack] classified in its time, what its items told of, of the item [id], and what they had
     * told of when the denial was classified ([toldWhenClassified], null when nothing was).
     */
    private class Held(
        val id: String,
        val kind: DeniedWrite?,
        val told: List<ItemDenial>,
        val toldWhenClassified: List<ItemDenial>?,
    ) {
        fun nothing() = assertEquals(null to emptyList<ItemDenial>(), kind to told)
    }

    /**
     * Collects what [items] tell of into [told], on [dispatcher]. Unconfined: a denial's emit, on the main thread, runs
     * the collector there, before the denial is classified. On the test's loop the emit only queues the collector's
     * turn, which a cancel right after the classification takes away (#928): a late collector, not a lost denial.
     */
    private fun CoroutineScope.collectToldOf(
        items: FirestoreItems,
        told: MutableStateFlow<List<ItemDenial>>,
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ) = launch(dispatcher, start = CoroutineStart.UNDISPATCHED) { items.denials.collect { told.value += it } }

    /**
     * Bob's tick on [listId] after he was removed from Home, denied, with its read-back held (S1-03): once it is asked
     * for, [between] runs and [answer] answers it. Returns what was classified and told of ([Held]), with the counts
     * as the server had them. The classification is waited for without suspending: the main thread classifies before
     * this coroutine waits, the order of the CI failures in #928, and what was told of is read with no turn between.
     * Deliberately blocking, not a suspending receive: that pins the order on every run (see [collectToldOf]).
     */
    private suspend fun heldReadBack(
        listId: String,
        between: suspend () -> Unit = {},
        waitMs: Long = QUIET_MS,
        failed: Int = 0, // so many reads fail before the one held
        answer: (TaskCompletionSource<ServerView>) -> Unit = { it.setResult(ServerView.Readable(1, false)) },
    ): Held =
        coroutineScope {
            val id = added(listId, "Milk")
            val kinds = LinkedBlockingQueue<DeniedWrite>()
            val asked = CompletableDeferred<Unit>()
            val gate = TaskCompletionSource<ServerView>()
            val fail = AtomicInteger(failed)
            val held = { _: FirebaseFirestore, _: String, _: String ->
                val offline = Tasks.forException<ServerView>(unavailable())
                if (fail.getAndDecrement() > 0) offline else gate.task.also { asked.complete(Unit) }
            }
            val former = FirestoreFormerMembers(phone2.session, phone2.auth)
            val told = MutableStateFlow<List<ItemDenial>>(emptyList())
            // What was told of at the classification: a denial classified before it is told of shows here (R1-01).
            val toldWhenClassified = AtomicReference<List<ItemDenial>?>(null)
            val items =
                FirestoreItems(phone2.session, phone2.auth, { YEAR }, former, CommitSeams(held)) {
                    toldWhenClassified.compareAndSet(null, told.value)
                    kinds.put(it)
                }
            val telling = collectToldOf(items, told)
            bob.offline()
            assertEquals(ItemTick.Queued, items.setHave(listId, id, true))
            assertEquals(Removal.Removed, on.households.removeMember(home, bobUid))
            bob.db.enableNetwork().await()
            withTimeout(WAIT_MS) { asked.await() } // the tick was denied and its read-back asked for (S3-01)
            between()
            answer(gate)
            val kind = kinds.poll(waitMs, TimeUnit.MILLISECONDS) // a denial is told of before it is classified
            telling.cancel()
            on.assertCountsEqualARecount(listId, 1, 0)
            Held(id, kind, told.value, toldWhenClassified.get())
        }

    // Answered with a state a Rejected tick would be resent on: nothing is classified or sent once the user changed.
    @Test
    fun aReadBackAnsweredAfterASignInAsAnotherUserClassifiesNothing() =
        shared { listId -> heldReadBack(listId, { phone2.signIn("Cat") }).nothing() }

    @Test
    fun aReadBackAnsweredAfterASignOutOnTheSameInstanceClassifiesNothing() =
        shared { listId -> heldReadBack(listId, { phone2.auth.signOut() }).nothing() }

    @Test
    fun aReadBackAnsweredOnAClearedInstanceForTheSameUserClassifiesNothing() =
        shared { listId -> heldReadBack(listId, { check(phone2.session.clear()) }).nothing() }

    // R3-01: only a denied read-back is an unreadable list. M2-322: one that fails otherwise (no connection) each time
    // it is made says nothing of the list, so the change is told of as not saved, once.
    @Test
    fun aTickWhoseReadBacksAllFailUnavailableIsToldOfAsNotSaved() =
        shared { listId ->
            val held = heldReadBack(listId, waitMs = WAIT_MS) { it.setException(unavailable()) }
            val dropped = listOf(ItemDenial(listId, held.id, DeniedWrite.Rejected))
            assertEquals(DeniedWrite.Rejected to dropped, held.kind to held.told)
        }

    @Test
    fun aHeldReadBackAnsweredForTheSameUserIsClassified() =
        shared { listId ->
            val held = heldReadBack(listId)
            // R1-02: told of at the first classification; the denied resend is told of after it (M2-79.1)
            assertEquals(DeniedWrite.Rejected to emptyList<ItemDenial>(), held.kind to held.toldWhenClassified)
        }

    // M2-322: also when that read is the second one, as the connection dropped during the first.
    @Test
    fun aReadBackMadeAgainAndDeniedAfterASignOutTellsOfNothing() =
        shared { listId ->
            heldReadBack(listId, { phone2.auth.signOut() }, failed = 1) { it.setException(denied()) }.nothing()
        }

    // S1-01, R1-02: a denied read-back is a lost list, told of for its user only, never for whoever signed in since.
    @Test
    fun aDeniedReadBackAnsweredAfterASignInAsAnotherUserTellsOfNothing() =
        shared { listId -> heldReadBack(listId, { phone2.signIn("Cat") }) { it.setException(denied()) }.nothing() }

    @Test
    fun aDeniedReadBackAnsweredForTheSameUserTellsOfTheLostListOnce() =
        shared { listId ->
            val held = heldReadBack(listId) { it.setException(denied()) }
            val lost = listOf(ItemDenial(listId, held.id, DeniedWrite.AccessLost))
            assertEquals(DeniedWrite.AccessLost, held.kind)
            assertEquals(lost, held.toldWhenClassified) // told of before it is classified
            assertEquals(lost, held.told) // and once
        }

    private fun unavailable() = FirebaseFirestoreException("offline", FirebaseFirestoreException.Code.UNAVAILABLE)

    private fun denied() = FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)

    @Test
    fun aTickOnAListFlaggedForDeleteMeanwhileIsNotResent() =
        shared { listId ->
            val id = added(listId, "Milk")
            bob.offline()
            assertEquals(ItemTick.Queued, bob.items.setHave(listId, id, true))
            EmulatorRest.commitAsAdmin(update("lists/$listId", "deleting" to JSONObject().put("booleanValue", true)))
            // A list being deleted (M2.md L4) is one the phones no longer show: its denial is told of, not resent.
            bob.synced()
            bob.classified(DeniedWrite.AccessLost)
            assertEquals(listOf(ItemDenial(listId, id, DeniedWrite.AccessLost)), bob.toldOf(1))
            on.assertCountsEqualARecount(listId, 1, 0)
        }

    private companion object {
        const val WAIT_MS = 10_000L
        const val POLL_MS = 50L
        const val QUIET_MS = 3_000L
        val YEAR = Year.now(ZoneOffset.UTC).value
        const val OLD = 2000
        val BACK = listOf("Soy milk", OLD, true) // the restore test's item: her later name, the held year and tick
        const val SEEDED = CountedWrites.MAX_ITEMS - 1
        const val PAGE = 400 // a commit takes at most 500 writes
        val FALSE: JSONObject = JSONObject().put("booleanValue", false)
    }
}
