package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import dk.bjarkebjarke.tally.data.FirebaseEmulator
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListRename
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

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

    // R1-02 of #1502: neither the list nor its item is in the phone's copy. A Save that changes nothing loses nothing.
    @Test
    fun aSaveOfAnItemOfARefusedListIsToldOfAsNotSaved() =
        openWhileRefused { id, shown, answer ->
            val milk = (shown.value as OpenList.Open).items.single()
            assertEquals(ItemSave.Failed, new.items.save(id, milk, ItemFields("Milk"), false))
            assertEquals(emptyList<ItemDenial>(), new.told)
            assertEquals(ItemSave.Failed, new.items.save(id, milk, ItemFields("Milk"), true))
            new.assertToldOfAsNotSaved(id, milk.id)
            answer.setResult(Unit)
            new.settled()
            new.assertThere(id, listOf("Milk"), have = 0)
        }

    @Test // offline before it is sent again: the copy has the list again, not yet its item
    fun aSaveOfAnItemOfAListSentAgainIsToldOfAsNotSavedNotAsRemoved() =
        openWhileRefused { id, shown, answer ->
            val milk = (shown.value as OpenList.Open).items.single()
            val db = new.on.session.firestore()
            db.disableNetwork().await()
            answer.setResult(Unit)
            withTimeout(WAIT_MS) { while (new.items.add(id, ItemFields("Eggs")) !is ItemAdd.Added) delay(POLL_MS) }
            shown.untilItems("Eggs")
            assertEquals(ItemSave.Failed, new.items.save(id, milk, ItemFields("Oat milk"), false))
            new.assertToldOfAsNotSaved(id, milk.id)
            db.enableNetwork().await()
            new.settled()
            new.assertThere(id, listOf("Milk", "Eggs"), have = 0) // and nothing more told of
            shown.untilItems("Milk", "Eggs")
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

    // trace: M2-128.4.2.2.1 SYNC-01.2 SYNC-02.6
    @Test // the list and its item land, under rules that refuse the item's new name
    fun aRefusedListSentAgainIsNotKeptForARenameOfItsItemThatIsLost() {
        val long = ItemFields("M".repeat(FirebaseEmulator.SHORT_ITEM_NAME + 1))
        val rename: suspend (String, ListItem) -> Unit = { id, milk ->
            assertEquals(ItemSave.Saved, new.items.save(id, milk, long, false))
        }
        openWhileRefused(queued = rename, name = long.name) { id, _, answer ->
            val milk = checkNotNull(new.on.session.keptLists.kept.value[id]).items.single()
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
    @Test
    fun aRefusedListIsNotKeptAfterASignOut() =
        openWhileRefused { id, _, _ ->
            val session = new.on.session
            assertEquals(setOf(id), session.keptLists.kept.value.keys)
            assertEquals(true, session.clear())
            assertEquals(emptySet<String>(), session.keptLists.kept.value.keys)
        }

    @Test // M2-322: as one refused twice, its loss is told of
    fun anOpenNewListWhoseReadBacksAllFailClosesAsNeverSaved() =
        openWhileRefused { id, shown, answer ->
            answer.setException(NewListItemsEmulatorTest.OFFLINE)
            with(screen) { shown.until("never saved") { it == OpenList.NeverSaved } }
            new.settled()
            assertEquals(null, new.on.session.keptLists.kept.value[id])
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
     * A new list with the item Milk, open and refused, for [block]; its read-back waits for the answer. The item shows
     * as [name] after what [queued] did with it, denied too.
     */
    private fun openWhileRefused(
        listens: Boolean = false,
        name: String = "Milk",
        queued: suspend (String, ListItem) -> Unit = { _, _ -> },
        block: suspend (String, MutableStateFlow<OpenList>, TaskCompletionSource<Unit>) -> Unit,
    ) = new.refusedTillReadBack { id, answer ->
        coroutineScope {
            val shown = MutableStateFlow<OpenList>(OpenList.Loading)
            lateinit var opened: Job
            new.refused(id, listens = listens) {
                opened = launch { new.items.open(id).collect { shown.value = it } }
                shown.untilItems("Milk")
                queued(id, (shown.value as OpenList.Open).items.single())
                shown.untilItems(name)
            }
            new.settled() // both denials reached the phone's code
            shown.untilItems(name)
            block(id, shown, answer)
            opened.cancel()
        }
    }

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
