package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.household.CurrentUser
import dk.bjarkebjarke.tally.domain.list.DeniedWrite
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ListItem
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.TallyList
import dk.bjarkebjarke.tally.openlist.OpenListNotice.ItemRemovedFrom
import dk.bjarkebjarke.tally.openlist.OpenListNotice.MoreItemsRemoved
import dk.bjarkebjarke.tally.testing.FakeCurrentMembership
import dk.bjarkebjarke.tally.testing.FakeHouseholdDetails
import dk.bjarkebjarke.tally.testing.FakeItems
import dk.bjarkebjarke.tally.testing.FakeLastOpenedStore
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.Instant

// trace: M2-370 SYNC-02.3 SYNC-02.4

private val NAMES = listOf("Milk", "Eggs", "Rice", "Salt", "Oats", "Jam")

/**
 * M2-370 (#1494, owner decision 8087343121): of the items removed elsewhere from one list, the home names the first
 * three and counts the rest in one message.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeNoticeCountTest {
    private val items = FakeItems("sam")
    private val me = FakeCurrentMembership().apply { user = CurrentUser("sam", "h1") }
    private val model by lazy { OpenListViewModel(items, FakeLastOpenedStore(), me, FakeHouseholdDetails()) { 5_000L } }
    private val forgotten = mutableListOf<String>()

    @Before
    fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetDispatcher() = Dispatchers.resetMain()

    private fun TestScope.collecting() {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.uiState.collect {} }
    }

    /** The list [id] with [names] as items "1", "2" and so on. */
    private fun seed(
        id: String,
        name: String,
        names: List<String> = NAMES,
    ) = items.seed(
        TallyList(id, ListKind.PLAIN, name, "sam", null, Instant.EPOCH, Instant.EPOCH, 0, 0),
        names.mapIndexed { at, item ->
            ListItem("${at + 1}", item, false, null, null, "sam", Instant.ofEpochSecond(1), Instant.EPOCH, "sam")
        },
    )

    /** The list was opened here, showed its items, and was left. */
    private fun visit(
        id: String = "l1",
        name: String = "Groceries",
        names: List<String> = NAMES,
    ) {
        seed(id, name, names)
        model.open(id)
        model.close()
    }

    /** The items [ids] of [listId] were removed elsewhere; each is [forgotten] once it was told of. */
    private fun removed(
        vararg ids: Int,
        listId: String = "l1",
    ) = ids.forEach { id ->
        val denial = ItemDenial(listId, "$id", DeniedWrite.ItemRemoved) { forgotten += "$listId/$id" }
        items.denials.tryEmit(denial) shouldBe true
    }

    private fun home() = model.homeNotice.value?.notice

    /** The home has shown its message to the end; the next one. */
    private fun next(): OpenListNotice? {
        model.homeNotice.value
            ?.onOver
            ?.invoke()
        return home()
    }

    /** All the home says, in order, each shown to its end. */
    private fun told() = generateSequence(home()) { next() }.toList()

    private fun named(
        vararg names: String,
        list: String = "Groceries",
    ) = names.map { ItemRemovedFrom(it, list) }

    @Test
    fun threeRemovedItemsAreAllNamedAndNoneCounted() =
        runTest {
            collecting()
            visit()
            removed(1, 2, 3)
            told() shouldBe named("Milk", "Eggs", "Rice")
        }

    @Test
    fun theFourthAndLaterAreCountedInOneMessage() =
        runTest {
            collecting()
            visit()
            removed(1, 2, 3, 4)
            told() shouldBe named("Milk", "Eggs", "Rice") + MoreItemsRemoved(1, "Groceries")
            removed(1, 2, 3, 4, 5, 6)
            told() shouldBe named("Milk", "Eggs", "Rice") + MoreItemsRemoved(3, "Groceries")
        }

    @Test
    fun eachListNamesItsOwnThreeAndCountsItsOwnRest() =
        runTest {
            collecting()
            visit()
            visit("l2", "Hardware")
            removed(1, 2, 3)
            removed(1, 2, listId = "l2")
            removed(4)
            removed(3, 4, 5, listId = "l2")
            removed(5)
            told() shouldBe
                named("Milk", "Eggs", "Rice") + named("Milk", "Eggs", list = "Hardware") +
                MoreItemsRemoved(2, "Groceries") + named("Rice", list = "Hardware") + MoreItemsRemoved(2, "Hardware")
        }

    @Test
    fun twoListsOfOneNameAreStillCountedApart() =
        runTest {
            collecting()
            visit(names = listOf("Milk", "Eggs", "Rice", "Salt"))
            visit("l2", "Groceries", listOf("Nails", "Glue", "Tape", "Rope", "Wire"))
            removed(1, 2, 3, 4)
            removed(1, 2, 3, 4, 5, listId = "l2")
            told() shouldBe
                named("Milk", "Eggs", "Rice") + MoreItemsRemoved(1, "Groceries") +
                named("Nails", "Glue", "Tape") + MoreItemsRemoved(2, "Groceries")
        }

    /** The second list's "Milk" joins the message of the first one's, which comes after the second one's count. */
    @Test
    fun aRemovalAfterTheCountWasShownIsNotLostThoughAMessageSharedWithAnotherListStillWaits() =
        runTest {
            collecting()
            visit(names = listOf("Milk"))
            visit("l2", "Groceries", listOf("Nails", "Glue", "Tape", "Rope", "Milk", "Wire"))
            removed(1, 2, 3, 4, listId = "l2")
            removed(1)
            removed(5, listId = "l2")
            repeat(3) { next() }
            next() shouldBe ItemRemovedFrom("Milk", "Groceries")
            removed(6, listId = "l2")
            told() shouldBe named("Milk", "Wire")
        }

    @Test
    fun anItemDeniedAgainIsNotCountedAgainAndIsForgottenWithTheMessageThatToldOfIt() =
        runTest {
            collecting()
            visit()
            removed(1, 2, 3, 4, 4, 1)
            next() // Milk was told of
            removed(1) // its next change: said already
            forgotten shouldBe listOf("l1/1", "l1/1", "l1/1")
            removed(4, 5)
            next()
            next() shouldBe MoreItemsRemoved(2, "Groceries")
            forgotten.drop(3) shouldBe listOf("l1/2", "l1/3")
            next() shouldBe null
            forgotten.drop(5) shouldBe listOf("l1/4", "l1/4", "l1/4", "l1/5")
        }

    @Test
    fun itemsOfOneNameAreOneNamedMessageAndOneEachInTheCount() =
        runTest {
            collecting()
            visit(names = listOf("Milk", "Milk", "Eggs", "Rice", "Salt", "Salt"))
            removed(1, 2, 3, 4, 5, 6)
            told() shouldBe named("Milk", "Eggs", "Rice") + MoreItemsRemoved(2, "Groceries")
        }

    @Test
    fun aRemovalAfterSomeNamesWereShownIsStillCounted() =
        runTest {
            collecting()
            visit()
            removed(1, 2, 3)
            next()
            removed(4)
            told() shouldBe named("Eggs", "Rice") + MoreItemsRemoved(1, "Groceries")
        }

    @Test
    fun aRemovalThatArrivesWhileTheCountShowsIsAddedToIt() =
        runTest {
            collecting()
            visit()
            removed(1, 2, 3, 4)
            repeat(3) { next() }
            val showing = model.homeNotice.value
            showing?.notice shouldBe MoreItemsRemoved(1, "Groceries")
            removed(5)
            home() shouldBe MoreItemsRemoved(2, "Groceries")
            forgotten.clear()
            showing?.onOver?.invoke() // it ran out in the background, where the newer one was not shown
            home() shouldBe MoreItemsRemoved(2, "Groceries")
            forgotten shouldBe listOf("l1/4")
            next() shouldBe null
            forgotten shouldBe listOf("l1/4", "l1/4", "l1/5")
        }

    @Test
    fun onceTheCountWasShownTheNextRemovalIsNamedAgain() =
        runTest {
            collecting()
            visit()
            removed(1, 2, 3, 4)
            told()
            removed(5)
            told() shouldBe named("Oats")
        }

    @Test
    fun aLostListAndDroppedChangesDoNotWaitBehindTheRemovedItemsOrTheirCount() =
        runTest {
            collecting()
            visit()
            removed(1, 2, 3, 4, 5, 6)
            items.denials.tryEmit(ItemDenial("l2", "1", DeniedWrite.AccessLost)) shouldBe true
            home() shouldBe ItemRemovedFrom("Milk", "Groceries") // it may be showing: it is not cut off
            next() shouldBe OpenListNotice.ListGone
            next()
            next() shouldBe ItemRemovedFrom("Rice", "Groceries")
            items.denials.tryEmit(ItemDenial("l3", "1", DeniedWrite.Rejected)) shouldBe true
            next() shouldBe OpenListNotice.ChangesDropped(1) // ahead of the count
            next() shouldBe MoreItemsRemoved(3, "Groceries")
        }

    @Test
    fun whatWasNotOverOnTheOpenListIsCappedOnTheHomeToo() =
        runTest {
            collecting()
            seed("l1", "Groceries")
            model.open("l1")
            removed(1, 2, 3, 4, 5, 4)
            model.notice.value shouldBe OpenListNotice.ItemRemoved
            model.close()
            told() shouldBe named("Milk", "Eggs", "Rice") + MoreItemsRemoved(2, "Groceries")
            forgotten.size shouldBe 6
        }

    @Test
    fun aRemovedItemWithoutAKnownNameIsNotCounted() =
        runTest {
            collecting()
            visit()
            removed(1, 2, 3, 4, 9)
            told() shouldBe
                named("Milk", "Eggs", "Rice") + MoreItemsRemoved(1, "Groceries") + OpenListNotice.ItemRemoved
        }

    @Test
    fun theNextUserIsCountedAfresh() =
        runTest {
            collecting()
            visit()
            removed(1, 2, 3, 4)
            me.user = null
            me.user = CurrentUser("eva", "h1")
            home() shouldBe null
            removed(5)
            told() shouldBe named("Oats")
        }
}
