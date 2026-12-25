package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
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
    private val new = NewListItemsEmulatorTest()
    private val screen = OpenListAccessEmulatorTest()
    private lateinit var milk: ListItem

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
            assertEquals(null, new.on.session.keptLists.kept.value[id])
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

    // trace: M2-128.4.2.2.5 SYNC-01.2
    // Neither the list nor Milk is in the phone's copy. A Save that changes nothing sends nothing.
    @Test
    fun anAddAndASaveWhileTheListIsRefusedAreThereOnceItIsSentAgain() =
        openWhileRefused { id, shown, answer ->
            saved(id, milk, "Milk", false)
            val eggs = milk.copy(id = new.add(id, "Eggs"), name = "Eggs")
            saved(id, milk, "Oat milk", true)
            saved(id, eggs, "Brown eggs", false)
            answer.setResult(Unit)
            sent(id, listOf("Oat milk", "Brown eggs"), have = 1)
            shown.untilItems("Oat milk", "Brown eggs")
        }

    // trace: M2-128.4.2.2.5 SYNC-01.2
    @Test // the copy has the list again, not yet Milk
    fun aSaveWhileTheListIsSentAgainAndThePhoneIsOfflineIsThereInTheEnd() =
        openWhileRefused { id, _, answer ->
            db.disableNetwork().await()
            answer.setResult(Unit)
            until { new.on.session.cachedList(id) != null }
            saved(id, milk, "Oat milk", true)
            assertEquals(
                0,
                new.on.session
                    .cachedList(id)
                    ?.haveCount,
            ) // as the home shows it, with no item
            db.enableNetwork().await()
            sent(id, listOf("Oat milk"), have = 1)
        }

    // trace: M2-128.4.2.2.6 SYNC-01.2
    // Milk landed as it was made; its rename and tick, held, wait for the check of the list as the connection is lost.
    @Test
    fun aSaveOverHeldChangesWhoseCheckIsOfflineWinsOverThem() =
        openWhileRefused { id, _, answer ->
            saved(id, milk, "Oat milk", true)
            val check = TaskCompletionSource<Unit>().also { new.read = it }
            answer.setResult(Unit)
            until { new.readBacks == 1 }
            db.disableNetwork().await()
            until {
                new.on.session
                    .cachedItem(id, milk.id)
                    ?.name == "Milk"
            }
            saved(id, milk.copy(name = "Oat milk", have = true), "Soy milk", false)
            check.setException(NewListItemsEmulatorTest.OFFLINE)
            db.enableNetwork().await()
            sent(id, listOf("Soy milk"), have = 0)
        }

    // trace: M2-128.4.2.2.6 SYNC-01.2
    // The untick read Milk's copy before the held tick was given back into it, and goes on after.
    @Test
    fun aSaveThatTakesBackATickGivenBackSinceTheCopyWasReadIsPlannedAgain() =
        openWhileRefused { id, _, answer ->
            saved(id, milk, "Milk", true)
            val check = TaskCompletionSource<Unit>().also { new.read = it }
            answer.setResult(Unit)
            until { new.readBacks == 1 }
            until {
                new.on.session
                    .cachedItem(id, milk.id)
                    ?.have == false
            }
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
                repeat(2) { steps.receive().run() } // its start, and what follows its read of the list
                val afterItsReadOfMilk = steps.receive()
                check.setResult(Unit)
                until {
                    new.on.session
                        .cachedItem(id, milk.id)
                        ?.have == true
                }
                afterItsReadOfMilk.run()
                while (!untick.isCompleted) steps.tryReceive().getOrNull()?.run() ?: delay(POLL_MS)
            }
            sent(id, listOf("Milk"), have = 0)
        }

    // trace: M2-128.4.2.2.5 SYNC-01.2
    // The held tick and rename alone: with no connection for the check they are sent as any change made offline.
    @Test
    fun aHeldSaveWhoseCheckIsOfflineIsSentAllTheSame() =
        openWhileRefused { id, _, answer ->
            saved(id, milk, "Oat milk", true)
            new.read = TaskCompletionSource<Unit>().also { it.setException(NewListItemsEmulatorTest.OFFLINE) }
            answer.setResult(Unit)
            sent(id, listOf("Oat milk"), have = 1)
        }

    // trace: M2-128.4.2.2.5 SYNC-01.2
    // #1518: the list landed, its answer was lost; found, its items wait for read-backs of their own.
    @Test
    fun aSaveWhileTheItemOfAListFoundOnTheServerIsReadBackIsThereInTheEnd() =
        openWhileRefused(listens = true, landed = true) { id, _, answer ->
            val read = TaskCompletionSource<Unit>().also { new.read = it }
            answer.setResult(Unit)
            until { new.readBacks == 1 }
            saved(id, milk, "Oat milk", true)
            read.setResult(Unit)
            sent(id, listOf("Oat milk"), have = 1)
        }

    // trace: M2-128.4.2.2.6 SYNC-01.2
    // Offline once the list was found: Milk is queued again, and in the copy without its tick, which is held.
    @Test
    fun aSaveThatTakesAHeldTickBackWhileTheItemIsQueuedAgainLeavesItUnticked() =
        openWhileRefused(listens = true, landed = true) { id, _, answer ->
            saved(id, milk, "Milk", true)
            val read = TaskCompletionSource<Unit>().also { new.read = it }
            answer.setResult(Unit)
            until { new.readBacks == 1 }
            db.disableNetwork().await() // the read-back is a transaction, which still reaches the emulator
            read.setResult(Unit)
            until { new.on.session.cachedItem(id, milk.id) != null }
            saved(id, milk.copy(have = true), "Milk", false)
            db.enableNetwork().await()
            sent(id, listOf("Milk"), have = 0)
        }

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
            EmulatorRest.commitAsAdmin(
                JSONObject().put("delete", EmulatorRest.document("lists/$id/items/${milk.id}")),
                update("lists/$id", "itemCount" to int(1)),
            )
            shown.untilItems("Eggs")
            assertEquals(ItemSave.Removed, new.items.save(id, milk, ItemFields("Oat milk"), true))
            assertEquals(listOf(ItemDenial.gone(id, milk)), new.told)
        }

    // trace: M2-128.4.2.2.1 SYNC-01.2
    @Test // Milk left the phone's copy with its list, and is kept as it was shown
    fun aRefusedListIsKeptWithItsItemTillAllOfItIsSentAgain() =
        openWhileRefused { id, _, answer ->
            val kept = checkNotNull(new.on.session.keptLists.kept.value[id])
            assertEquals(1, kept.list.itemCount)
            assertEquals(listOf("Milk"), kept.items.map { it.name })
            answer.setResult(Unit)
            sent(id, listOf("Milk"), have = 0)
        }

    // trace: M2-128.4.2.2.1 SYNC-01.2
    @Test // denied with the list, and left out as the item is so already
    fun aTickAndItsUntickOfARefusedListAreNotKeptOnceItIsSentAgain() =
        madeOffline { id, _ ->
            val milk = new.add(id, "Milk")
            listOf(true, false).forEach { assertEquals(ItemTick.Queued, new.items.setHave(id, milk, it)) }
            assertEquals(ListRename.Renamed, new.lists.rename(id, "Films"))
            new.online()
            sent(id, listOf("Milk"), have = 0)
        }

    @Test
    fun anOpenNewListWhoseReadBackFailsIsAccessLost() =
        openWhileRefused { _, shown, answer ->
            answer.setException(NewListItemsEmulatorTest.OFFLINE)
            with(screen) { shown.until("access lost") { it == OpenList.AccessLost } }
        }

    @Test // R1-01 of #1502: the phone's copy has no list to delete then
    fun anOpenNewListDeletedHereWhileItIsRefusedIsAccessLostAndNeitherSentAgainNorToldOf() =
        openWhileRefused { id, shown, answer ->
            new.listsOver(new.refusing).delete(id)
            with(screen) { shown.until("access lost") { it == OpenList.AccessLost } }
            answer.setResult(Unit)
            new.settled()
            assertEquals(false, EmulatorAdminReads.exists("lists/$id"))
            assertEquals(null, new.on.session.keptLists.kept.value[id])
            assertEquals(emptyList<ItemDenial>(), new.told)
        }

    /** A new list made offline and opened, for [block]. */
    private fun madeOffline(block: suspend (String, MutableStateFlow<OpenList>) -> Unit) =
        new.offline {
            val id = new.create()
            coroutineScope { with(screen) { opened(id, new.items) { block(id, it) } } }
        }

    /**
     * A new list with the item Milk, open and refused, for [block]; its read-back waits for the answer. When [landed]
     * an earlier send of the list did, whose answer was lost.
     */
    private fun openWhileRefused(
        listens: Boolean = false,
        landed: Boolean = false,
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
            }
            new.settled() // both denials reached the phone's code
            if (!landed) shown.untilItems("Milk") // else the copy has the list, and not Milk
            block(id, shown, answer)
            opened.cancel()
        }
    }

    private val db get() = new.on.session.firestore()

    private suspend fun saved(
        id: String,
        opened: ListItem,
        name: String,
        have: Boolean,
    ) = assertEquals(ItemSave.Saved, new.items.save(id, opened, ItemFields(name), have))

    /**
     * Every change was sent, or found not needed: [names] are there, nothing is told of, and nothing is kept once the
     * server tells of the list again.
     */
    private suspend fun sent(
        id: String,
        names: List<String>,
        have: Long,
    ) {
        new.settled()
        new.assertThere(id, names, have)
        EmulatorRest.commitAsAdmin(update("lists/$id", "name" to str("Renamed")), idempotent = true)
        until {
            new.on.session.keptLists.kept.value
                .isEmpty()
        }
    }

    private suspend fun until(test: suspend () -> Boolean) = withTimeout(WAIT_MS) { while (!test()) delay(POLL_MS) }

    private suspend fun MutableStateFlow<OpenList>.untilItems(vararg names: String) =
        with(screen) { untilItems(*names) }

    private companion object {
        const val WAIT_MS = 10_000L
        const val POLL_MS = 20L
    }
}
