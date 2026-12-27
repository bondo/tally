package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearsError
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.MILLISECONDS

// trace: M2-19 ITEM-01.1 SYNC-01.2
// trace: M2-80.4 LIST-01.8

/**
 * M2-19 and M2-19.1 against the Auth and Firestore emulators (`ui` job) with the project's rules: [FirestoreItems]'
 * open list, counted add and split save (PLAN 3.1 Items), an offline edit racing another phone's delete (PLAN 3.2),
 * access lost and unsent changes (M2.md L19), with the users of [HouseholdsEmulatorTest].
 */
@RunWith(AndroidJUnit4::class)
class ItemsEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) { YEAR } }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** [block] with [listId] open, as the screen holds it, [shown] what it shows; [offline]: the create is queued. */
    private fun withOpen(
        kind: ListKind = ListKind.COLLECTION,
        offline: Boolean = false,
        block: suspend CoroutineScope.(listId: String, shown: MutableStateFlow<OpenList>) -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        if (offline) {
            on.session
                .firestore()
                .disableNetwork()
                .await()
        }
        val listId = (lists.create(kind, "Films") as ListCreation.Created).id
        if (!offline) synced()
        val shown = MutableStateFlow<OpenList>(OpenList.Loading)
        val collector = launch { items.open(listId).collect { shown.value = it } }
        try {
            block(listId, shown)
        } finally {
            collector.cancel()
        }
    }

    /**
     * The first state of this list that passes [test]. A timeout fails with what the list showed meanwhile, each state
     * with the ms since the wait began, so a flake in a `ui` run names the state it stuck in (M2-85).
     */
    private suspend fun MutableStateFlow<OpenList>.until(
        what: String = "the awaited state",
        test: (OpenList) -> Boolean,
    ): OpenList {
        val began = System.nanoTime()
        val seen = mutableListOf<String>()
        try {
            return withTimeout(WAIT_MS) {
                first { state ->
                    seen += "${(System.nanoTime() - began) / NANOS_PER_MS} ms ${describe(state)}"
                    test(state)
                }
            }
        } catch (expected: TimeoutCancellationException) {
            throw AssertionError("Timed out after $WAIT_MS ms waiting for $what; the list showed $seen", expected)
        }
    }

    /**
     * Till the items listen holds the server's copy of its items: a write's ack can come before the watch's event for
     * it. A phone that goes offline in between resumes its listen from a point before the item existed, and a delete
     * made meanwhile never reaches it: the item stays in its copy (M2-85).
     */
    private suspend fun confirmed(listId: String) {
        val done = CompletableDeferred<Unit>()
        val probe =
            on.session.firestore().collection("lists/$listId/items").addSnapshotListener(INCLUDE) { snap, _ ->
                val metadata = snap?.metadata
                if (snap?.isEmpty == false && metadata?.hasPendingWrites() == false && !metadata.isFromCache) {
                    done.complete(Unit)
                }
            }
        try {
            withTimeout(WAIT_MS) { done.await() }
        } finally {
            probe.remove()
        }
    }

    private fun describe(state: OpenList) =
        when (state) {
            is OpenList.Open -> {
                "Open(items=${state.items.map { it.name }}, itemCount=${state.list.itemCount}, " +
                    "haveCount=${state.list.haveCount})"
            }

            else -> {
                state.toString()
            }
        }

    private suspend fun synced() =
        on.session
            .firestore()
            .waitForPendingWrites()
            .await()

    // trace: M2-76
    @Test
    fun anAddIsACountedCreateWithItsYearsAndTheOpenListShowsIt() =
        withOpen { listId, shown ->
            val ann = checkNotNull(on.auth.currentUser).uid
            val id = (items.add(listId, ItemFields(" Dune ", releaseYear = 1984)) as ItemAdd.Added).id
            shown.until { (it as? OpenList.Open)?.items?.any { item -> item.id == id } == true }
            synced()
            val item = on.read("lists/$listId/items/$id")
            assertEquals(
                listOf("Dune", false, 1984L, ann, ann, false),
                listOf("name", "have", "releaseYear", "createdBy", "updatedBy").map { item[it] } +
                    item.contains("reReleaseYear"),
            )
            val list = on.read("lists/$listId")
            assertEquals(listOf(1L, 0L, id), listOf(list["itemCount"], list["haveCount"], list["countedItem"]))
        }

    // trace: M2-344 ITEM-04.1
    @Test
    fun anItemThatDidNotChangeStaysTheSameObjectOverLaterReports() =
        withOpen { listId, shown ->
            val kept = (items.add(listId, ItemFields("Dune")) as ItemAdd.Added).id
            val ticked = (items.add(listId, ItemFields("Heat")) as ItemAdd.Added).id
            synced()
            confirmed(listId)
            val read = shown.until { (it as? OpenList.Open)?.run { items.size == 2 && unconfirmed.isEmpty() } == true }
            val before = (read as OpenList.Open).items.single { it.id == kept }
            items.setHave(listId, ticked, true)
            val after = shown.until { (it as? OpenList.Open)?.items?.any { item -> item.have } == true }
            assertSame(before, (after as OpenList.Open).items.single { it.id == kept })
            lists.rename(listId, "Movies")
            val renamed = shown.until { (it as? OpenList.Open)?.list?.name == "Movies" }
            assertSame(before, (renamed as OpenList.Open).items.single { it.id == kept })
        }

    // trace: M2-95 ITEM-01.10
    @Test
    fun anAddWithHaveIsACountedHadCreateAndHaveCountCountsIt() =
        withOpen { listId, shown ->
            val id = (items.add(listId, ItemFields("Milk"), have = true) as ItemAdd.Added).id
            shown.until { (it as? OpenList.Open)?.items?.any { item -> item.id == id && item.have } == true }
            synced()
            assertEquals(true, on.read("lists/$listId/items/$id")["have"])
            val list = on.read("lists/$listId")
            assertEquals(listOf(1L, 1L, id), listOf(list["itemCount"], list["haveCount"], list["countedItem"]))
        }

    /** Seeds what another flow writes (M2-21's delete flag, 2,000 adds) with the rules off. */
    private suspend fun seed(
        listId: String,
        field: String,
        value: Any,
    ) {
        FirebaseEmulator.loadAllowAllRules()
        try {
            on.session
                .firestore()
                .document("lists/$listId")
                .update(field, value)
                .await()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    @Test
    fun anInvalidAddOneToAFullListOrOneToAListNotInTheCopyWritesNothing() =
        withOpen(ListKind.PLAIN) { listId, shown ->
            shown.until { it is OpenList.Open }
            assertEquals(ItemAdd.InvalidName(NameError.Empty), items.add(listId, ItemFields(" ")))
            assertEquals(
                ItemAdd.InvalidYears(YearsError.NotOnPlainList),
                items.add(listId, ItemFields("Milk", releaseYear = 2000)),
            )
            assertEquals(ItemAdd.Failed, items.add("noSuchList0000000000", ItemFields("Milk")))
            assertEquals(ItemAdd.InvalidName(NameError.Empty), items.add("noSuchList0000000000", ItemFields(" ")))
            assertEquals(ItemSave.InvalidName(NameError.Empty), items.save(listId, PHANTOM, ItemFields(" "), true))
            assertEquals(
                ItemSave.InvalidYears(YearsError.NotOnPlainList),
                items.save(listId, PHANTOM, ItemFields("M", 2000), true),
            )
            assertEquals(ItemSave.Failed, items.save("noSuchList0000000000", PHANTOM, ItemFields("Milk"), true))
            synced()
            assertEquals(0L, on.read("lists/$listId")["itemCount"])
            seed(listId, "itemCount", 2000) // the counts the 2,000th counted add leaves (M2.md L8)
            shown.until { (it as? OpenList.Open)?.list?.itemCount == 2000 }
            assertEquals(ItemAdd.ListFull, items.add(listId, ItemFields("Milk")))
        }

    @Test
    fun aListBeingDeletedIsAccessLostForGoodAndAnAddToItFails() =
        withOpen { listId, shown ->
            val states = async { items.open(listId).toList() }
            shown.until { it is OpenList.Open }
            seed(listId, "deleting", true)
            shown.until { it == OpenList.AccessLost }
            assertEquals(ItemAdd.Failed, items.add(listId, ItemFields("Milk")))
            assertEquals(ItemSave.Failed, items.save(listId, PHANTOM, ItemFields("Milk"), true))
            seed(listId, "deleting", false) // no Open follows: the flow ended at access lost
            assertEquals(OpenList.AccessLost, withTimeout(WAIT_MS) { states.await() }.last())
        }

    @Test
    fun aListWithItemsNotYetInTheCopyIsLoadingNotEmpty() =
        on.emulatorTest {
            on.signIn("Ann")
            val listId = (lists.create(ListKind.PLAIN, "Home") as ListCreation.Created).id
            items.add(listId, ItemFields("Milk"))
            synced()
            on.signIn("Ann") // a new instance with an empty copy
            // the list doc, not its items
            withTimeout(WAIT_MS) { lists.overview().first { !it?.lists.isNullOrEmpty() } }
            on.session
                .firestore()
                .disableNetwork()
                .await()
            assertEquals(OpenList.Loading, withTimeout(WAIT_MS) { items.open(listId).first() })
        }

    @Test
    fun aListCreatedOfflineStaysOpenWithItsItemWhenTheConnectionReturns() =
        withOpen(offline = true) { listId, shown ->
            shown.until { it is OpenList.Open }
            val id = (items.add(listId, ItemFields("Milk")) as ItemAdd.Added).id
            val db = on.session.firestore()
            db.enableNetwork() // the listens reach the server before the create
            Tasks.await(db.waitForPendingWrites()) // the collector waits on this thread till the create is acknowledged
            val bread = (items.add(listId, ItemFields("Bread")) as ItemAdd.Added).id // only a live listener shows it
            shown.until { it == OpenList.AccessLost || (it as? OpenList.Open)?.items?.size == 2 }
            assertEquals(setOf(id, bread), (shown.value as? OpenList.Open)?.items?.map { it.id }?.toSet())
        }

    @Test
    fun aListWhoseItemsListenIsDeniedBeforeItsCreateLandsStaysOpen() =
        withOpen(offline = true) { listId, shown ->
            shown.until { it is OpenList.Open } // the list listener saw the create unsent
            FirebaseEmulator.loadItemsUnreadableRules() // the items listen is denied, the list listen is not (S3-01)
            // Probes on the same queries, called on the main thread after the open list's listeners: the collector
            // waits on this thread till the items listen is denied and the list's server snapshot has nothing unsent.
            val (synced, denied) = CountDownLatch(1) to CountDownLatch(1)
            val db = on.session.firestore()
            val probes =
                listOf(
                    db.document("lists/$listId").addSnapshotListener(MetadataChanges.INCLUDE) { snap, _ ->
                        if (snap?.metadata?.hasPendingWrites() == false) synced.countDown()
                    },
                    db.collection("lists/$listId/items").addSnapshotListener { _, e -> e?.let { denied.countDown() } },
                )
            db.enableNetwork()
            assertTrue(synced.await(WAIT_MS, MILLISECONDS) && denied.await(WAIT_MS, MILLISECONDS))
            probes.forEach(ListenerRegistration::remove)
            FirebaseEmulator.restoreProjectRules()
            val bread = (items.add(listId, ItemFields("Bread")) as ItemAdd.Added).id // only a live listener shows it
            shown.until { it == OpenList.AccessLost || (it as? OpenList.Open)?.items?.size == 1 }
            assertEquals(listOf(bread), (shown.value as? OpenList.Open)?.items?.map { it.id })
        }

    @Test
    fun aDenialAfterAnAddOnTheOpenListIsAccessLostAfterOneRetry() =
        withOpen { listId, shown ->
            shown.until { it is OpenList.Open }
            FirebaseEmulator.loadItemsUnreadableRules() // the add's commit has the server check the items listen again
            items.add(listId, ItemFields("Milk")) // unsent in this registration, so the retry flag is set
            shown.until { it == OpenList.AccessLost } // one retry, then final; without the reset it never ends
        }

    @Test
    fun aSlowScreenStillGetsTheLatestItemsAfterManyChanges() =
        withOpen(offline = true) { listId, shown ->
            val slow = MutableStateFlow<OpenList>(OpenList.Loading)
            val added = CompletableDeferred<Unit>() // the slow screen takes nothing till every snapshot is delivered
            val collector = launch { items.open(listId).onEach { added.await() }.collect { slow.value = it } }
            try {
                repeat(MANY) { items.add(listId, ItemFields("Item $it")) }
                shown.until { (it as? OpenList.Open)?.items?.size == MANY }
                delay(POLL_MS) // the slow screen's listeners are called after the screen's
                added.complete(Unit)
                slow.until { (it as? OpenList.Open)?.items?.size == MANY }
            } finally {
                collector.cancel()
            }
        }

    @Test
    fun onTheInstanceASignOutTerminatedAnAddFailsAndTheOpenListIsAccessLostWithoutThrowing() =
        withOpen { listId, shown ->
            shown.until { it is OpenList.Open }
            on.session
                .firestore()
                .terminate()
                .await()
            assertEquals(ItemAdd.Failed, items.add(listId, ItemFields("Milk")))
            assertEquals(ItemSave.Failed, items.save(listId, PHANTOM, ItemFields("Milk"), true))
            assertEquals(OpenList.AccessLost, withTimeout(WAIT_MS) { items.open(listId).first() })
        }

    @Test
    fun aListThatIsNotReadableOrDoesNotExistIsAccessLost() =
        on.emulatorTest {
            on.signIn("Ann")
            val annsList = (lists.create(ListKind.PLAIN, "Ann's") as ListCreation.Created).id
            synced()
            on.signIn("Bob")
            for (id in listOf(annsList, "noSuchList0000000000")) {
                val read = withTimeout(WAIT_MS) { items.open(id).first { it != OpenList.Loading } }
                assertEquals(OpenList.AccessLost, read)
            }
        }

    @Test
    fun anAddOfflineShowsAtOnceIsAnUnsentChangeWhileTheListIsOpenAndIsSentOnReconnect() =
        withOpen { listId, shown ->
            shown.until { it is OpenList.Open }
            synced() // the list's create is sent: only the add below is unsent
            withTimeout(WAIT_MS) { while (on.session.unsentChangesSeen()) delay(POLL_MS) }
            val db = on.session.firestore()
            db.disableNetwork().await()
            val id = (items.add(listId, ItemFields("Offline")) as ItemAdd.Added).id
            shown.until { (it as? OpenList.Open)?.items?.any { item -> item.id == id } == true }
            assertTrue(on.session.unsentChangesSeen())
            db.enableNetwork().await()
            synced()
            withTimeout(WAIT_MS) { while (on.session.unsentChangesSeen()) delay(POLL_MS) }
            assertEquals("Offline", on.read("lists/$listId/items/$id")["name"])
        }

    // The teardown is wired; a callback racing it cannot be forced here (ListenerGateTest has that).
    // trace: M2-129
    @Test
    fun anOpenListClosedWithAnUnsentAddKeepsItUnsentOnlyUntilItIsSent() =
        withOpen { listId, shown ->
            shown.until { it is OpenList.Open }
            synced()
            val db = on.session.firestore()
            db.disableNetwork().await()
            items.add(listId, ItemFields("Offline"))
            shown.until { (it as? OpenList.Open)?.items?.isNotEmpty() == true }
            coroutineContext.job.children
                .toList()
                .forEach { it.cancelAndJoin() } // the screen leaves the list
            assertTrue(on.session.unsentChangesSeen())
            db.enableNetwork().await()
            withTimeout(WAIT_MS) { while (on.session.unsentChangesSeen()) delay(POLL_MS) }
        }

    /** The one item of the open list, once [shown] holds it. */
    private suspend fun MutableStateFlow<OpenList>.item() =
        (
            until("the list's one item") {
                (it as? OpenList.Open)?.items?.size == 1
            } as OpenList.Open
        ).items.single()

    // trace: M2-76
    @Test
    fun aSaveUpdatesOnlyTheChangedFieldsAndSendsTheFlipAsACountedBatchOfItsOwn() =
        withOpen { listId, shown ->
            val id = (items.add(listId, ItemFields("Dune", 1984)) as ItemAdd.Added).id
            val opened = shown.item()
            synced()
            val listUpdated = on.read("lists/$listId").getTimestamp("updatedAt")
            assertEquals(
                ItemSave.Saved,
                items.save(listId, opened, ItemFields("Dune Part One", reReleaseYear = 2021), false),
            )
            synced()
            // The cleared year is removed; a name or year edit does not write the list (M2.md L2).
            val edited = on.read("lists/$listId/items/$id")
            assertEquals(
                listOf("Dune Part One", false, 2021L, false),
                listOf(edited["name"], edited["have"], edited["reReleaseYear"], edited.contains("releaseYear")),
            )
            assertEquals(listUpdated, on.read("lists/$listId").getTimestamp("updatedAt"))
            // A rename and a tick in one Save: the rules deny a flip with a name change, so both landing shows the
            // split into an uncounted edit and a counted flip.
            val renamed = shown.until { (it as? OpenList.Open)?.items?.single()?.name == "Dune Part One" }
            val fields = ItemFields("Dune", reReleaseYear = 2021)
            assertEquals(ItemSave.Saved, items.save(listId, (renamed as OpenList.Open).items.single(), fields, true))
            // A sheet opened before both Saves changes only the re-release year: the tick and the name stay.
            assertEquals(ItemSave.Saved, items.save(listId, opened, ItemFields("Dune", 1984, 2001), false))
            synced()
            val item = on.read("lists/$listId/items/$id")
            assertEquals(listOf("Dune", true, 2001L), listOf(item["name"], item["have"], item["reReleaseYear"]))
            val list = on.read("lists/$listId")
            assertEquals(listOf(1L, 1L, id), listOf(list["itemCount"], list["haveCount"], list["countedItem"]))
            // The same stale sheet ticked offline: the copy holds the tick already, so no counted batch is queued.
            val db = on.session.firestore()
            db.disableNetwork().await()
            assertEquals(ItemSave.Saved, items.save(listId, opened, ItemFields("Dune", 1984, 2001), true))
            assertEquals(1L, db.document("lists/$listId").get(Source.CACHE).await()["haveCount"])
            db.enableNetwork().await()
            synced()
            // A Save that changes nothing writes nothing: no update() of the stamps alone.
            val saved = on.read("lists/$listId/items/$id").getTimestamp("updatedAt")
            val current = shown.item()
            val same = ItemFields(current.name, current.releaseYear, current.reReleaseYear)
            assertEquals(ItemSave.Saved, items.save(listId, current, same, current.have))
            synced()
            assertEquals(saved, on.read("lists/$listId/items/$id").getTimestamp("updatedAt"))
            val counted = on.read("lists/$listId")
            assertEquals(listOf(1L, 1L), listOf(counted["itemCount"], counted["haveCount"]))
            assertEquals(ItemSave.Removed, items.save(listId, opened.copy(id = "noSuchItem0000000000"), fields, false))
        }

    // trace: M2-128.3 SYNC-02.3
    @Test
    fun anOfflineEditAndTickOfAnItemAnotherPhoneDeletedDoNotBringItBack() =
        withOpen { listId, shown ->
            val id = (items.add(listId, ItemFields("Dune")) as ItemAdd.Added).id
            val opened = shown.item()
            synced()
            confirmed(listId)
            val db = on.session.firestore()
            db.disableNetwork().await()
            assertEquals(ItemSave.Saved, items.save(listId, opened, ItemFields("Dune Part One", 1984), true))
            // Another phone's counted delete (M2.md L2), sent while this one is offline.
            val minusOne =
                JSONObject().put("fieldPath", "itemCount").put("increment", JSONObject().put("integerValue", "-1"))
            val count = JSONObject().put("document", EmulatorRest.document("lists/$listId"))
            EmulatorRest.commitAsAdmin(
                JSONObject().put("delete", EmulatorRest.document("lists/$listId/items/$id")),
                JSONObject().put("transform", count.put("fieldTransforms", JSONArray().put(minusOne))),
            )
            // With the rules off, only update()'s precondition fails the edit and the flip's batch on the missing
            // item: a set(merge) would create it again.
            FirebaseEmulator.loadAllowAllRules()
            try {
                db.enableNetwork().await()
                synced()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            shown.until("the list without the deleted item") { (it as? OpenList.Open)?.items?.isEmpty() == true }
            assertFalse(on.read("lists/$listId/items/$id").exists())
            val list = on.read("lists/$listId")
            assertEquals(listOf(0L, 0L), listOf(list["itemCount"], list["haveCount"]))
            // A Save now sends nothing and is told of, also by another repository on this session (M2-128.3).
            val other = FirestoreItems(on.session, on.auth)
            val told = async(start = CoroutineStart.UNDISPATCHED) { other.denials.first() }
            assertEquals(ItemSave.Removed, items.save(listId, opened, ItemFields("Dune again"), false))
            assertEquals(ItemDenial(listId, id, DeniedWrite.ItemRemoved), withTimeout(WAIT_MS) { told.await() })
        }

    // trace: M2-128.3 SYNC-02.3
    @Test
    fun aSaveWhoseInstanceASignOutTerminatesBeforeItReadsTheItemFailsAndTellsOfNoRemovedItem() =
        withOpen { listId, shown ->
            items.add(listId, ItemFields("Dune"))
            val opened = shown.item()
            synced()
            // Save asks for the year between its read of the list and its read of the item.
            val leaving =
                FirestoreItems(on.session, on.auth) {
                    Tasks.await(on.session.firestore().terminate(), WAIT_MS, MILLISECONDS)
                    YEAR
                }
            val told = async(start = CoroutineStart.UNDISPATCHED) { leaving.denials.first() }
            assertEquals(ItemSave.Failed, leaving.save(listId, opened, ItemFields("Dune Part One"), false))
            assertNull(withTimeoutOrNull(QUIET_MS) { told.await() })
            told.cancel()
        }

    // trace: M2-80.4 LIST-01.8
    @Test
    fun aListWithANewerSchemaVersionRefusesEveryItemWriteBeforeAnyIsSentAndTheKnownVersionKeepsThem() =
        withOpen { listId, shown ->
            val kept = (items.add(listId, ItemFields("Dune")) as ItemAdd.Added).id
            val gone = (items.add(listId, ItemFields("Milk")) as ItemAdd.Added).id
            shown.until { (it as? OpenList.Open)?.items?.size == 2 }
            synced()
            confirmed(listId)
            val removed = (items.delete(listId, gone) as ItemDelete.Deleted).item
            synced()
            shown.until("the list without the removed item") { (it as? OpenList.Open)?.items?.size == 1 }
            val opened = (shown.value as OpenList.Open).items.single()
            setSchemaVersion(listId, ListSchema.KNOWN_VERSION + 1L) // a newer app's write: seeded past the rules
            shown.until("the list read-only") { (it as? OpenList.Open)?.list?.editable == false }
            val listBefore = on.read("lists/$listId").data
            val itemBefore = on.read("lists/$listId/items/$kept").data

            assertEquals(ItemAdd.ReadOnly, items.add(listId, ItemFields("Eggs")))
            assertEquals(ItemSave.ReadOnly, items.save(listId, opened, ItemFields("Dune 2"), false))
            assertEquals(ItemTick.ReadOnly, items.setHave(listId, kept, true))
            assertEquals(ItemDelete.ReadOnly, items.delete(listId, kept))
            assertEquals(ItemUndo.ReadOnly, items.undo(listId, removed))

            synced() // a queued write would reach the server now
            assertEquals(listBefore, on.read("lists/$listId").data)
            assertEquals(itemBefore, on.read("lists/$listId/items/$kept").data)
            assertFalse(on.read("lists/$listId/items/$gone").exists())

            setSchemaVersion(listId, ListSchema.KNOWN_VERSION.toLong())
            shown.until("the list editable again") { (it as? OpenList.Open)?.list?.editable == true }
            assertEquals(ItemTick.Queued, items.setHave(listId, kept, true)) // the known version keeps its writes
            synced()
            assertEquals(true, on.read("lists/$listId/items/$kept")["have"])
        }

    private suspend fun setSchemaVersion(
        listId: String,
        version: Long,
    ) {
        FirebaseEmulator.loadAllowAllRules()
        try {
            on.session
                .firestore()
                .document("lists/$listId")
                .update("schemaVersion", version)
                .await()
            synced()
        } finally {
            FirebaseEmulator.restoreProjectRules()
        }
    }

    private companion object {
        val INCLUDE = MetadataChanges.INCLUDE
        const val YEAR = 2026
        val PHANTOM = ListItem("noSuchItem0000000000", "X", false, null, null, null, Instant.EPOCH, Instant.EPOCH, null)
        const val WAIT_MS = 10_000L
        const val POLL_MS = 50L
        const val QUIET_MS = 1_000L // time for the denials to reach their collector
        const val NANOS_PER_MS = 1_000_000L
        const val MANY = 70 // more snapshots than a callbackFlow's buffer of 64
    }
}
