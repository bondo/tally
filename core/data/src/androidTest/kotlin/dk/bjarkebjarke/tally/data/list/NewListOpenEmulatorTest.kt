package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.ListSchema
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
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
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import kotlin.coroutines.CoroutineContext

// trace: M2-128.4.2 SYNC-02.4 SYNC-02.6
// trace: M2-128.4.2.2

/**
 * M2-128.4.2 on the emulators, with the steps of [NewListItemsEmulatorTest]: the new list the server refuses is open,
 * as the app opens a list when it is made. It stays open till its create is answered for good. What it shows ends with
 * a loss, so a list that follows the server afterwards was open all along.
 */
@RunWith(AndroidJUnit4::class)
class NewListOpenEmulatorTest {
    internal val new = NewListItemsEmulatorTest()
    private val screen = OpenListAccessEmulatorTest()
    private val kept get() = new.on.session.keptLists.kept
    internal lateinit var milk: ListItem

    @Before
    fun setUp() = new.setUp()

    @After
    fun tearDown() = new.tearDown()

    @Test
    fun anOpenNewListRefusedOnceStaysOpenShowsItsItemAndFollowsTheServer() =
        madeOffline { id, shown ->
            new.add(id, "Milk")
            shown.untilItems("Milk")
            assertEquals(ListRename.Renamed, new.lists.rename(id, "Films"))
            new.online()
            new.assertThere(id, listOf("Milk"), have = 0)
            with(screen) { shown.assertFollowsTheServer(id) }
            shown.untilItems("Milk", "Another")
        }

    @Test // one message, "4 changes could not be saved": the list and its items
    fun anOpenNewListRefusedTwiceClosesAsNeverSavedWithEachChangeToldOf() =
        madeOffline { id, shown ->
            val added = listOf("Milk", "Eggs", "Bread").map { new.add(id, it) }
            shown.untilItems("Milk", "Eggs", "Bread")
            new.online()
            with(screen) { shown.until("the end") { it !is OpenList.Open } }
            assertEquals(OpenList.NeverSaved, shown.value)
            assertEquals(null, kept.value[id])
            assertEquals((listOf(null) + added).map { ItemDenial(id, it, DeniedWrite.Rejected) }, new.told)
        }

    @Test
    fun anOpenNewListWhoseListensAreDeniedStaysOpenTillItsCreateIsAnswered() = staysOpen(listens = false)

    @Test // the rules let a list that is not there be read: it is gone from the copy, with no denied listen
    fun anOpenNewListGoneFromTheCopyStaysOpenTillItsCreateIsAnswered() = staysOpen(listens = true)

    private fun staysOpen(listens: Boolean) =
        openWhileRefused(listens) { id, shown, answer ->
            answer.setResult(Unit)
            new.settled()
            new.assertThere(id, listOf("Milk"), have = 0)
            with(screen) { shown.assertFollowsTheServer(id) }
            shown.untilItems("Milk", "Another")
        }

    // trace: M2-128.4.2.2.5
    // trace: M2-128.4.2.2.9
    // trace: M2-270.5
    // Neither the list nor Milk is in the phone's copy.
    @Test
    fun anAddAndASaveWhileTheListIsRefusedAreThereOnceItIsSentAgain() =
        openWhileRefused { id, shown, answer ->
            saved(id, milk, "Milk", false)
            val eggs = milk.copy(id = new.add(id, "Eggs"), name = "Eggs")
            assertEquals(setOf(milk.id, eggs.id), kept.value[id]?.unconfirmed)
            saved(id, milk, "Oat milk", true)
            saved(id, eggs, "Brown eggs", false)
            answer.setResult(Unit)
            sent(id, listOf("Oat milk", "Brown eggs"), have = 1)
            shown.untilItems("Oat milk", "Brown eggs")
        }

    // trace: M2-128.4.2.2.9
    // trace: M2-270.5
    @Test // R1-01 of #1929: the copy has no list as it tells of Eggs
    fun anItemAddedToARefusedListThatThePhoneIsWithoutIsKeptAsUnconfirmed() =
        openWhileRefused(listens = true) { id, _, answer ->
            val eggs = new.add(id, "Eggs")
            db.waitForPendingWrites().await()
            assertEquals(setOf(milk.id, eggs), kept.value[id]?.unconfirmed)
            answer.setResult(Unit)
            sent(id, listOf("Milk", "Eggs"), have = 0)
        }

    // trace: M2-128.4.2.2.5 SYNC-01.3
    @Test // the copy has the list again, not yet Milk
    fun aSaveWhileTheListIsSentAgainAndThePhoneIsOfflineIsThereInTheEnd() =
        openWhileRefused { id, _, answer ->
            db.disableNetwork().await()
            answer.setResult(Unit)
            until { new.on.session.cachedList(id) != null }
            saved(id, milk, "Oat milk", true)
            assertNoneTicked(id)
            db.enableNetwork().await()
            sent(id, listOf("Oat milk"), have = 1)
        }

    // trace: M2-128.4.2.2.6 SYNC-01.3
    // Milk landed as it was made; its rename and tick, held, wait for the check of the list as the connection is lost.
    @Test
    fun aSaveOverHeldChangesWhoseCheckIsOfflineWinsOverThem() =
        openWhileRefused { id, _, answer ->
            saved(id, milk, "Oat milk", true)
            val check = TaskCompletionSource<Unit>().also { new.checks = it.task }
            answer.setResult(Unit)
            until { new.readBacks == 1 }
            db.disableNetwork().await()
            until { copied(id)?.name == "Milk" }
            saved(id, milk.copy(name = "Oat milk", have = true), "Soy milk", false)
            check.setException(NewListItemsEmulatorTest.OFFLINE)
            db.enableNetwork().await()
            new.settled()
            new.assertThere(id, listOf("Soy milk"), have = 0)
            assertTrue(new.items.steps.undo(id) is ItemStep.Done) // of the new name: the untick, not sent, is no step
            sent(id, listOf("Oat milk"), have = 0)
        }

    // trace: M2-128.4.2.2.6
    // The untick read Milk's copy before the held tick was given back into it, and goes on after.
    @Test
    fun aSaveThatTakesBackATickGivenBackSinceTheCopyWasReadIsPlannedAgain() =
        openWhileRefused { id, _, answer ->
            saved(id, milk, "Milk", true)
            val check = TaskCompletionSource<Unit>().also { new.checks = it.task }
            answer.setResult(Unit)
            until { new.readBacks == 1 }
            until { copied(id)?.have == false }
            val steps = Channel<Runnable>(Channel.UNLIMITED)
            val byStep =
                object : CoroutineDispatcher() {
                    override fun dispatch(
                        context: CoroutineContext,
                        block: Runnable,
                    ) {
                        steps.trySend(block)
                    }
                }
            coroutineScope {
                val untick = launch(byStep) { saved(id, milk.copy(have = true), "Milk", false) }
                repeat(2) { awaited(steps.receive()) } // its start, and what follows its read of the list
                val afterItsReadOfMilk = steps.receive()
                check.setResult(Unit)
                until { copied(id)?.have == true }
                afterItsReadOfMilk.run()
                while (!untick.isCompleted) steps.tryReceive().getOrNull()?.run() ?: delay(POLL_MS)
            }
            sent(id, listOf("Milk"), have = 0)
        }

    /** [step] run while Firestore answers no read, so one made in it is not answered before it is awaited. */
    private fun awaited(step: Runnable) {
        val after = CountDownLatch(1)
        val holding = db.addSnapshotsInSyncListener(Executor { it.run() }) { after.await() } // on Firestore's own queue
        step.run()
        after.countDown()
        holding.remove()
    }

    // trace: M2-128.4.2.2.5
    // The held tick and rename alone: with no connection for the check they are sent as any change made offline.
    @Test
    fun aHeldSaveWhoseCheckIsOfflineIsSentAllTheSame() =
        openWhileRefused { id, _, answer ->
            saved(id, milk, "Oat milk", true)
            new.checks = Tasks.forException(NewListItemsEmulatorTest.OFFLINE)
            answer.setResult(Unit)
            sent(id, listOf("Oat milk"), have = 1)
        }

    // trace: M2-128.4.2.2.5
    // #1518: the list landed, its answer was lost; found, its items wait for read-backs of their own.
    @Test
    fun aSaveWhileTheItemOfAListFoundOnTheServerIsReadBackIsThereInTheEnd() =
        openWhileRefused(listens = true, landed = true) { id, _, answer ->
            val read = TaskCompletionSource<Unit>().also { new.checks = it.task }
            answer.setResult(Unit)
            until { new.readBacks == 1 }
            saved(id, milk, "Oat milk", true)
            assertNoneTicked(id)
            read.setResult(Unit)
            sent(id, listOf("Oat milk"), have = 1)
        }

    // trace: M2-128.4.2.2.6 SYNC-01.3
    // Offline once the list was found: Milk is queued again, and in the copy without its tick, which is held.
    @Test
    fun aSaveThatTakesAHeldTickBackWhileTheItemIsQueuedAgainLeavesItUnticked() =
        openWhileRefused(listens = true, landed = true) { id, _, answer ->
            saved(id, milk, "Milk", true)
            val read = TaskCompletionSource<Unit>().also { new.checks = it.task }
            answer.setResult(Unit)
            until { new.readBacks == 1 }
            db.disableNetwork().await() // the read-back is a transaction, which still reaches the emulator
            read.setResult(Unit)
            until { copied(id) != null }
            saved(id, milk.copy(have = true), "Milk", false)
            db.enableNetwork().await()
            sent(id, listOf("Milk"), have = 0)
        }

    // trace: M2-128.4.2.2.6 SYNC-01.3
    // trace: M2-128.4.2.2
    // trace: M2-389
    // R1-02 of #1754: with no connection, the check of the untick reads Milk before the older tick lands.
    @Test
    fun anUntickHeldHereIsNotLostWhenItsCheckReadsTheItemBeforeAnOlderTickLands() =
        withAnOlderTickOnItsWay { id, shown, undone ->
            undone.setResult(Unit)
            until { new.readBacks == CHECK }
            delay(QUIET_MS) // the check is answered
            db.enableNetwork().await()
            sent(id, listOf("Milk"), have = 0)
            with(screen) { shown.until("Milk unticked") { it.haves() == listOf(false) } }
        }

    // trace: M2-128.4.2.2.6 SYNC-01.3
    // trace: M2-128.4.2.2
    // trace: M2-389
    // R1-03 of #1754: the copy has Milk ticked, but only by the older tick, which the server then refuses. The untick
    // between them waits for its check, so nothing holds the new tick.
    @Test
    fun aTickMadeAgainWhileAnOlderOneIsOnItsWayIsNotLostWhenTheServerRefusesThatOne() =
        withAnOlderTickOnItsWay { id, shown, undone ->
            val restored = TaskCompletionSource<Unit>()
            new.check = { restored.task }
            undone.setResult(Unit)
            until { new.readBacks == CHECK }
            milkRead(id)
            assertEquals(true, copied(id)?.have)
            saved(id, milk, "Milk", true)
            FirebaseEmulator.loadWritesDeniedRules()
            try {
                db.enableNetwork().await()
                db.waitForPendingWrites().await()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            restored.setResult(Unit)
            sent(id, listOf("Milk"), have = 1)
            with(screen) { shown.until("Milk ticked") { it.haves() == listOf(true) } }
        }

    /**
     * The list and Milk landed, the answers were lost. Milk was ticked by [tick], and is [name] then, removed and
     * brought back, all refused with the list. For [block] the phone is offline and has no Milk in its copy; the tick,
     * held till Milk's add was found, is queued again, and an [untick] since is held behind the Undo, whose read-back
     * waits for the task [block] gets.
     */
    internal fun withAnOlderTickOnItsWay(
        untick: Boolean = true,
        name: String = "Milk",
        tick: suspend (String, ListItem) -> Unit = { id, milk ->
            assertEquals(ItemTick.Queued, new.items.setHave(id, milk.id, true))
        },
        block: suspend (String, MutableStateFlow<OpenList>, TaskCompletionSource<Unit>) -> Unit,
    ) = openWhileRefused(listens = true, landed = true, name = name, queued = { id, milk ->
        tick(id, milk)
        val deleted = new.items.delete(id, milk.id) as ItemDelete.Deleted
        assertEquals(ItemUndo.Queued, new.items.undo(id, deleted.item))
    }) { id, shown, answer ->
        db.disableNetwork().await() // a read-back is a transaction, which still reaches the emulator
        EmulatorRest.commitAsAdmin(milkOnTheServer(id), update("lists/$id", "itemCount" to int(1)))
        val undone = TaskCompletionSource<Unit>()
        new.check = { if (it == UNDONE) undone.task else Tasks.forResult(Unit) }
        answer.setResult(Unit)
        until { new.readBacks == UNDONE }
        delay(QUIET_MS) // the add's is answered
        if (untick) saved(id, milk.copy(have = true), "Milk", false)
        block(id, shown, undone)
    }

    /** Milk in the phone's copy. */
    internal suspend fun copied(id: String) = new.on.session.cachedItem(id, milk.id)

    internal fun milkOnTheServer(id: String) =
        update(
            "lists/$id/items/${milk.id}",
            "name" to str("Milk"),
            "have" to JSONObject().put("booleanValue", false),
        )

    /** The phone's copy gets Milk as the server has it, and what is queued stays so: a bundle needs no network. */
    internal suspend fun milkRead(id: String) {
        val doc = milkOnTheServer(id).getJSONObject("update").put("updateTime", LONG_AGO)
        val meta = JSONObject(mapOf("name" to doc["name"], "readTime" to LONG_AGO, "exists" to true))
        val body = bundled("documentMetadata", meta) + bundled("document", doc)
        val sizes = mapOf("version" to 1, "totalDocuments" to 1, "totalBytes" to body.length)
        val head = JSONObject(sizes).put("id", "milk").put("createTime", LONG_AGO)
        db.loadBundle((bundled("metadata", head) + body).toByteArray()).await()
    }

    private fun bundled(
        key: String,
        value: JSONObject,
    ) = JSONObject().put(key, value).toString().let { "${it.length}$it" }

    // trace: M2-128.4.2.2.5 SYNC-02.6
    @Test // one message, "3 changes could not be saved": the list, Milk and Eggs, not the Saves
    fun ofAListRefusedForGoodAnAddMadeMeanwhileIsToldOfAndASaveIsNot() =
        openWhileRefused(listens = true) { id, shown, answer ->
            val eggs = new.add(id, "Eggs")
            saved(id, milk, "Oat milk", true)
            FirebaseEmulator.loadWritesDeniedRules()
            try {
                answer.setResult(Unit)
                new.settled()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            with(screen) { shown.until("never saved") { it == OpenList.NeverSaved } }
            assertEquals(listOf(null, milk.id, eggs).map { ItemDenial(id, it, DeniedWrite.Rejected) }, new.told)
        }

    // trace: M2-128.4.2.2.5 SYNC-02.3
    @Test
    fun aSaveOfAnItemSomeoneRemovedFromAListRefusedBeforeStillSaysSo() =
        openWhileRefused { id, shown, answer ->
            new.add(id, "Eggs")
            answer.setResult(Unit)
            sent(id, listOf("Milk", "Eggs"), have = 0)
            milkRemoved(id, left = 1)
            shown.untilItems("Eggs")
            assertEquals(ItemSave.Removed, new.items.save(id, milk, ItemFields("Oat milk"), true))
            assertEquals(listOf(ItemDenial.gone(id, milk)), new.told)
        }

    // trace: M2-128.4.2.2.5 SYNC-01.3
    @Test
    fun aSaveOfAnItemFoundOnTheServerButNotYetInTheCopyIsThereInTheEnd() =
        savedOnceFound {
            db.enableNetwork().await()
            sent(it, listOf("Oat milk"), have = 1)
        }

    // trace: M2-128.4.2.2.5 SYNC-02.3
    @Test
    fun aSaveOfAnItemFoundOnTheServerAndRemovedSinceIsToldOf() =
        savedOnceFound {
            milkRemoved(it, left = 0)
            db.enableNetwork().await()
            new.settled()
            assertEquals(setOf(ItemDenial(it, milk.id, DeniedWrite.ItemRemoved)), new.told.toSet())
        }

    /** The list and Milk landed, both answers lost: a rename is held till they are found, a tick then is not. */
    private fun savedOnceFound(end: suspend (String) -> Unit) =
        openWhileRefused(listens = true, landed = true) { id, _, answer ->
            db.disableNetwork().await()
            EmulatorRest.commitAsAdmin(milkOnTheServer(id), update("lists/$id", "itemCount" to int(1)))
            saved(id, milk, "Oat milk", false)
            answer.setResult(Unit)
            until { new.readBacks == 1 }
            delay(QUIET_MS) // the read-back is answered
            saved(id, milk, "Milk", true)
            end(id)
        }

    private fun milkRemoved(
        id: String,
        left: Int,
    ) = EmulatorRest.commitAsAdmin(
        JSONObject().put("delete", EmulatorRest.document("lists/$id/items/${milk.id}")),
        update("lists/$id", "itemCount" to int(left)),
    )

    // trace: M2-270.6.1 ITEM-08.2
    @Test // offline before it is sent again: the copy has the list, which counts no item that is still to be sent
    fun myOrderOfAListSentAgainStartsWithItsItemsStillToBeSent() =
        openWhileRefused { id, _, answer ->
            val db = new.on.session.firestore()
            db.disableNetwork().await()
            answer.setResult(Unit)
            until { FirestoreItemOrders(new.on.session, new.on.auth).choose(id, ItemOrder.HAND) == OrderChoice.Queued }
            val milk = checkNotNull(kept.value[id]).items.single()
            db.enableNetwork().await()
            new.settled()
            assertEquals(milk.id, new.on.read(orderPath(id)).getString("start"))
        }

    // trace: M2-270.6.1 ITEM-08.2
    @Test // closed before it was refused, so it stays kept when sent: the copy's list counts another phone's Eggs too
    fun myOrderOfAListStillKeptNeedsTheItemsAddedElsewhere() =
        new.refusedTillReadBack { id, answer ->
            new.refused(id, listens = false) {
                coroutineScope { with(screen) { opened(id, new.items) { it.untilItems("Milk") } } }
            }
            new.settled()
            answer.setResult(Unit)
            new.settled()
            val eggs = update("lists/$id/items/eggs", "name" to str("Eggs"))
            EmulatorRest.commitAsAdmin(eggs, update("lists/$id", "itemCount" to int(2)))
            withTimeout(WAIT_MS) { new.lists.overview().first { it?.lists?.singleOrNull()?.itemCount == 2 } }
            assertEquals(listOf("Milk"), kept.value[id]?.items?.map { it.name })
            val db = new.on.session.firestore()
            db.disableNetwork().await()
            val orders = FirestoreItemOrders(new.on.session, new.on.auth)
            assertEquals(OrderChoice.NeedsConnection, orders.choose(id, ItemOrder.HAND))
        }

    // trace: M2-128.4.2.2.1 SYNC-01.2
    // trace: M2-128.4.2.2.9
    // trace: M2-270.5
    @Test // Milk left the phone's copy with its list, and is kept as it was shown
    fun aRefusedListIsKeptWithItsItemTillAllOfItIsSentAgain() =
        openWhileRefused { id, _, answer ->
            val kept = checkNotNull(kept.value[id])
            assertEquals(1, kept.list.itemCount)
            assertEquals(listOf("Milk"), kept.items.map { it.name })
            assertEquals(setOf(milk.id), kept.unconfirmed)
            answer.setResult(Unit)
            sent(id, listOf("Milk"), have = 0)
        }

    // trace: M2-128.4.2.2.1 SYNC-01.2
    @Test // denied with the list, and left out as the item is so already
    fun aTickAndItsUntickOfARefusedListAreNotKeptOnceItIsSentAgain() =
        madeOffline { id, shown ->
            val milk = new.add(id, "Milk")
            listOf(true, false).forEach { have ->
                assertEquals(ItemTick.Queued, new.items.setHave(id, milk, have))
                with(screen) { shown.until("Milk $have") { have in it.haves() } }
            }
            assertEquals(ListRename.Renamed, new.lists.rename(id, "Films"))
            new.online()
            sent(id, listOf("Milk"), have = 0)
        }

    // trace: M2-128.4.2.2.1 SYNC-01.2 SYNC-02.6
    @Test // the list and its item land, under rules that refuse the item's new name
    fun aRefusedListSentAgainIsNotKeptForARenameOfItsItemThatIsLost() {
        val long = ItemFields("M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1))
        val rename: suspend (String, ListItem) -> Unit = { id, milk ->
            assertEquals(ItemSave.Saved, new.items.save(id, milk, long, false))
        }
        openWhileRefused(queued = rename, name = long.name) { id, _, answer ->
            val milk = checkNotNull(kept.value[id]).items.single()
            assertEquals(long.name, milk.name)
            FirebaseEmulator.loadShortItemNameRules()
            try {
                answer.setResult(Unit)
                new.settled()
            } finally {
                FirebaseEmulator.restoreProjectRules()
            }
            new.assertToldOfAsNotSaved(id, milk.id)
            sent(id, listOf("Milk"), have = 0)
        }
    }

    // trace: M2-128.4.2.2.1
    @Test // open before they are made, as in the app: what is kept has each change all along, and no Eggs
    fun whatIsDoneOnAnOpenListIsKeptFromItsRefusalTillAllOfItIsSent() =
        madeOffline { id, shown ->
            with(screen) { shown.until("the list") { it is OpenList.Open } }
            val milk = new.add(id, "Milk")
            assertEquals(ItemTick.Queued, new.items.setHave(id, milk, true))
            with(screen) { shown.until("Milk ticked") { true in it.haves() } }
            val opened = (shown.value as OpenList.Open).items.single()
            assertEquals(ItemSave.Saved, new.items.save(id, opened, ItemFields("Oat milk"), true))
            new.items.delete(id, new.add(id, "Eggs"))
            assertEquals(ListRename.Renamed, new.lists.rename(id, "Films"))
            val seen =
                keptOf(id) {
                    new.online()
                    sent(id, listOf("Oat milk"), have = 1)
                }
            assertEquals(setOf(listOf("Oat milk" to true)), seen)
        }

    /** Each state of what is kept of the list [id] during [block]: its items' names, and whether they are ticked. */
    internal suspend fun keptOf(
        id: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined, // every state, as each comes
        block: suspend () -> Unit,
    ): Set<List<Pair<String, Boolean>>> =
        coroutineScope {
            val seen = CopyOnWriteArraySet<List<Pair<String, Boolean>>>()
            val seeing =
                launch(dispatcher) {
                    kept.collect { all -> all[id]?.let { list -> seen += list.items.map { it.name to it.have } } }
                }
            block()
            seeing.cancel()
            seen
        }

    // trace: M2-128.4.2.2.1
    @Test // as when the app is in the background: only the list's own denial and end tell of it
    fun aListRefusedWhileItsScreenIsClosedIsKeptTillItIsLost() =
        refusedWhileClosed { _, answer -> answer.setException(NewListItemsEmulatorTest.OFFLINE) }

    // trace: M2-128.4.2.2.1
    @Test
    fun aListRefusedWhileItsScreenIsClosedIsKeptTillItIsDeletedHere() =
        refusedWhileClosed { id, _ -> new.listsOver(new.refusing).delete(id) }

    private fun refusedWhileClosed(end: suspend (String, TaskCompletionSource<Unit>) -> Unit) =
        new.refusedTillReadBack { id, answer ->
            new.refused(id, listens = false) {
                coroutineScope { with(screen) { opened(id, new.items) { it.untilItems("Milk") } } }
            }
            new.settled()
            assertEquals(listOf("Milk"), kept.value[id]?.items?.map { it.name })
            end(id, answer)
            until { kept.value[id] == null }
        }

    // trace: M2-128.4.2.2.1
    @Test // the check of the held tick finds that another phone ticked Milk: it is not sent
    fun aRefusedListIsNotKeptForATickThatItsCheckFindsMade() =
        tickChecked({ id, milk ->
            val ticked = update("lists/$id/items/$milk", "have" to JSONObject().put("booleanValue", true))
            EmulatorRest.commitAsAdmin(ticked, update("lists/$id", "haveCount" to int(1)))
        }) { id, _ -> sent(id, listOf("Milk"), have = 1) }

    // trace: M2-128.4.2.2.1
    @Test // LIST-01.8: the held tick is not sent, but told of
    fun aRefusedListIsNotKeptForATickDroppedAsANewerAppWroteTheList() =
        tickChecked({ id, _ ->
            EmulatorRest.commitAsAdmin(update("lists/$id", "schemaVersion" to int(ListSchema.KNOWN_VERSION + 1)))
        }) { id, milk ->
            new.settled()
            new.assertToldOfAsNotSaved(id, milk)
            sent(id, listOf("Milk"), have = 0)
        }

    // trace: M2-377 LIST-01.8
    @Test // its tick waits for its check, so it is still kept when the screen opens it as a newer app left it
    fun aRefusedListStillKeptThatOpensReadOnlyIsNotWrittenToAndIsKeptNoLonger() =
        new.refusedTillReadBack { id, answer ->
            new.refused(id, listens = false) {
                coroutineScope {
                    with(screen) {
                        opened(id, new.items) { shown ->
                            shown.untilItems("Milk")
                            val milk = (shown.value as OpenList.Open).items.single().id
                            assertEquals(ItemTick.Queued, new.items.setHave(id, milk, true))
                        }
                    }
                }
            }
            new.settled()
            val milk = checkNotNull(kept.value[id]).items.single().id
            val check = TaskCompletionSource<Unit>()
            new.checks = check.task
            answer.setResult(Unit)
            until { new.readBacks == 1 }
            EmulatorRest.commitAsAdmin(
                update("lists/$id", "schemaVersion" to int(ListSchema.KNOWN_VERSION + 1)),
                update("lists/$id/items/$milk", "updatedBy" to str("a former member")), // which an open would remove
            )
            val before = stored(id, milk)
            coroutineScope {
                with(screen) {
                    opened(id, new.items) { shown ->
                        shown.until("the list read-only") { (it as? OpenList.Open)?.list?.editable == false }
                        delay(QUIET_MS)
                        assertEquals(setOf(id), kept.value.keys)
                        check.setResult(Unit)
                        new.settled()
                        assertEquals(before, stored(id, milk))
                        new.assertToldOfAsNotSaved(id, milk)
                        sent(id, listOf("Milk"), have = 0)
                    }
                }
            }
        }

    /** The list [id] and its item [milk] as the server holds them. */
    private suspend fun stored(
        id: String,
        milk: String,
    ) = listOf("lists/$id", "lists/$id/items/$milk").map { new.on.read(it).data }

    // trace: M2-128.4.2.2.1
    @Test
    fun aRefusedListIsNotKeptOnceItsListensAreDenied() =
        tickChecked({ id, _ ->
            EmulatorRest.commitAsAdmin(update("lists/$id", "createdBy" to str("someone else")))
            until { kept.value[id] == null }
        }) { _, _ -> }

    /**
     * Milk is ticked on a refused list, which then lands with it; [meanwhile] runs, with their ids, while that tick is
     * held for its check, and so the list still kept; [then] once the check may be answered.
     */
    private fun tickChecked(
        meanwhile: suspend (String, String) -> Unit,
        then: suspend (String, String) -> Unit,
    ) = openWhileRefused(queued = { id, milk ->
        assertEquals(ItemTick.Queued, new.items.setHave(id, milk.id, true))
    }) { id, _, answer ->
        val milk = checkNotNull(kept.value[id]).items.single().id
        val check = TaskCompletionSource<Unit>()
        new.checks = check.task
        answer.setResult(Unit)
        until { new.readBacks == 1 }
        assertEquals(setOf(id), kept.value.keys)
        meanwhile(id, milk)
        check.setResult(Unit)
        then(id, milk)
    }

    // trace: M2-128.4.2.2.1
    @Test
    fun aRefusedListIsNotKeptAfterASignOut() =
        openWhileRefused { id, _, _ ->
            assertEquals(setOf(id), kept.value.keys)
            assertEquals(true, new.on.session.clear())
            assertEquals(emptySet<String>(), kept.value.keys)
        }

    @Test // M2-322: as one refused twice, its loss is told of
    fun anOpenNewListWhoseReadBacksAllFailClosesAsNeverSaved() =
        openWhileRefused { id, shown, answer ->
            answer.setException(NewListItemsEmulatorTest.OFFLINE)
            with(screen) { shown.until("never saved") { it == OpenList.NeverSaved } }
            new.settled()
            assertEquals(null, kept.value[id])
            assertEquals(listOf(id, id), new.told.map { it.listId }) // the list and Milk
        }

    @Test // R1-01 of #1502: the phone's copy has no list to delete then
    fun anOpenNewListDeletedHereWhileItIsRefusedIsAccessLostAndNeitherSentAgainNorToldOf() =
        openWhileRefused { id, shown, answer ->
            new.listsOver(new.refusing).delete(id)
            with(screen) { shown.until("access lost") { it == OpenList.AccessLost } }
            answer.setResult(Unit)
            new.settled()
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
            assertEquals(null, kept.value[id])
            assertEquals(emptyList<ItemDenial>(), new.told)
        }

    /** A new list made offline and opened, for [block]. */
    private fun madeOffline(block: suspend (String, MutableStateFlow<OpenList>) -> Unit) =
        new.offline {
            val id = new.create()
            coroutineScope { with(screen) { opened(id, new.items) { block(id, it) } } }
        }

    /**
     * A new list with the item Milk, open and refused, for [block]; its read-back waits for the answer. The item shows
     * as [name] after what [queued] did with it, denied too. When [landed] an earlier send of the list did, whose
     * answer was lost.
     */
    internal fun openWhileRefused(
        listens: Boolean = false,
        landed: Boolean = false,
        name: String = "Milk",
        queued: suspend (String, ListItem) -> Unit = { _, _ -> },
        block: suspend (String, MutableStateFlow<OpenList>, TaskCompletionSource<Unit>) -> Unit,
    ) = new.refusedTillReadBack { id, answer ->
        if (landed) {
            val uid = checkNotNull(new.on.auth.currentUser).uid
            ListCommits(new.on.session, new.on.auth, {}).commit(id, NewListItemsEmulatorTest.FILMS, uid)
            db.waitForPendingWrites().await()
        }
        coroutineScope {
            val shown = MutableStateFlow<OpenList>(OpenList.Loading)
            lateinit var opened: Job
            new.refused(id, listens = listens) {
                opened = launch { new.items.open(id).collect { shown.value = it } }
                shown.untilItems("Milk")
                milk = (shown.value as OpenList.Open).items.single()
                queued(id, milk)
                shown.untilItems(name)
            }
            new.settled() // both denials reached the phone's code
            if (!landed) shown.untilItems(name) // else the copy has the list, and not Milk
            block(id, shown, answer)
            opened.cancel()
        }
    }

    private val db get() = new.on.session.firestore()

    internal suspend fun saved(
        id: String,
        opened: ListItem,
        name: String,
        have: Boolean,
    ) = assertEquals(ItemSave.Saved, new.items.save(id, opened, ItemFields(name), have))

    /** The phone's copy of the list [id], as the home shows it, counts no tick while it has no item. */
    private suspend fun assertNoneTicked(id: String) =
        with(new.on.session) { assertEquals(0, cachedList(id)?.haveCount) }

    /**
     * Every change was sent, or found not needed: [names] are there, nothing is told of, and nothing is kept once the
     * server tells of the list again.
     */
    internal suspend fun sent(
        id: String,
        names: List<String>,
        have: Long,
    ) {
        new.settled()
        new.assertThere(id, names, have)
        EmulatorRest.commitAsAdmin(update("lists/$id", "name" to str("Renamed")), idempotent = true)
        until { kept.value.isEmpty() }
    }

    private fun OpenList.haves() = (this as? OpenList.Open)?.items.orEmpty().map { it.have }

    internal suspend fun until(test: suspend () -> Boolean) = withTimeout(WAIT_MS) { while (!test()) delay(POLL_MS) }

    private suspend fun MutableStateFlow<OpenList>.untilItems(vararg names: String) =
        with(screen) { untilItems(*names) }

    private companion object {
        const val WAIT_MS = 10_000L
        const val POLL_MS = 20L
        const val UNDONE = 3 // the read-back of the Undo, after those of the add and the removal
        const val CHECK = 4 // the check of the untick, once the Undo gives it back
        const val LONG_AGO = "2020-01-01T00:00:00Z"
        const val QUIET_MS = 1_000L // time for a write to be queued, had the open sent one
    }
}
