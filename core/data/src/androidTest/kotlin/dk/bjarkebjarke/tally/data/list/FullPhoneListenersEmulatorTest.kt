package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.TestSessions
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.session.ROOM_MS
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-372.3

private const val WAIT_MS = 10_000L

/**
 * M2-372.3 on the emulators: Ann is online, with too little space left by [TestSessions.freeSpace]. Firestore writes
 * when a listener starts or stops, so until there is room none does. That this keeps the app open was shown on a phone
 * that was really full (the PR).
 */
@RunWith(AndroidJUnit4::class)
class FullPhoneListenersEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) }
    private val orders by lazy { FirestoreItemOrders(on.session, on.auth) }
    private val db get() = on.session.firestore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** What a screen collects, and its leaving. */
    private class Screen<T : Any>(
        scope: CoroutineScope,
        flow: Flow<T>,
    ) {
        private val state = MutableStateFlow<T?>(null)
        private val job = scope.launch { flow.collect { state.value = it } }

        suspend fun until(test: (T) -> Boolean) = withTimeout(WAIT_MS) { state.filterNotNull().first(test) }

        /** That [test] does not come true while a listener would have told. */
        suspend fun not(test: (T) -> Boolean) =
            assertNull(withTimeoutOrNull(3 * ROOM_MS) { state.filterNotNull().first(test) })

        suspend fun leave() = job.cancelAndJoin()
    }

    private fun <T : Any> CoroutineScope.shown(flow: Flow<T>) = Screen(this, flow)

    /** Another phone's write, past the rules, of the name of a list, an item, a household or a user. */
    private fun named(
        path: String,
        name: String,
    ) = EmulatorRest.commitAsAdmin(update(path, "name" to str(name)), idempotent = true)

    /** What the phone's copy has as the name of the document. */
    private suspend fun copiedName(path: String) = cached { db.document(path) }?.getString("name")

    private suspend fun untilTrue(test: suspend () -> Boolean) =
        withTimeout(WAIT_MS) { while (!test()) delay(ROOM_MS / 10) }

    /** Whether the server has answered the listener of the item at [path]; true for one that waits for no answer. */
    private fun answered(path: String) = !on.session.unanswered.on(itemsKey(path.split("/")[1]))

    private fun space(bytes: Long) {
        on.sessions.freeSpace = { bytes }
    }

    /** Signs Ann in. A list of hers with Milk, which her phone has read and left. */
    private suspend fun CoroutineScope.listWithMilk(): String {
        on.signIn("Ann")
        val listId = (lists.create(ListKind.PLAIN, "Groceries") as ListCreation.Created).id
        db.waitForPendingWrites().await() // opened before, its listeners can be denied, and then stay for a minute
        val screen = shown(items.open(listId))
        items.add(listId, ItemFields("Milk"))
        screen.until { it is OpenList.Open && it.items.size == 1 }
        db.waitForPendingWrites().await()
        screen.leave()
        return listId
    }

    @Test
    fun theItemsOfAListLeftAndOpenedOnAFullPhoneComeFromTheCopy() =
        on.emulatorTest {
            val listId = listWithMilk()
            val all =
                on.session
                    .items(listId)
                    .get()
                    .await()
            val delete = suspend { assertEquals(ListDeletion.Failed, lists.delete(listId)) } // no room
            leftAndOpened(items.open(listId), "lists/$listId/items/${all.single().id}", leaving = delete) {
                (it as? OpenList.Open)?.items?.singleOrNull()?.name
            }
        }

    @Test
    fun theOrderOfAListOpenedOnAFullPhoneComesFromTheCopyToo() =
        on.emulatorTest {
            val listId = listWithMilk()
            orders.choose(listId, ItemOrder.HAND)
            db.waitForPendingWrites().await()
            space(FreeSpace.LEAST - 1)
            val order = shown(orders.open(listId))
            order.until { it is OpenOrder.ByHand }
            EmulatorRest.commitAsAdmin(update("lists/$listId", "sort" to str("KIND")), idempotent = true)
            on.read("lists/$listId") // the copy has it now, so a listener on that would tell
            order.not { it == OpenOrder.Today }
            space(FreeSpace.LEAST)
            order.until { it == OpenOrder.Today }
            order.leave()
        }

    @Test
    fun aListInMyOrderWhoseOrderIsNotInTheCopyIsShownInTodaysOnAFullPhone() =
        on.emulatorTest {
            val listId = listWithMilk()
            EmulatorRest.commitAsAdmin(update("lists/$listId", "sort" to str("HAND")), idempotent = true)
            on.read("lists/$listId") // the copy has the list now, and no order document
            space(FreeSpace.LEAST - 1)
            val order = shown(orders.open(listId))
            order.until { it == OpenOrder.NoDocument }
            order.leave()
        }

    @Test
    fun theListsLeftAndOpenedOnAFullPhoneComeFromTheCopyAndTheUsersOwnDocIsFollowedToo() =
        on.emulatorTest {
            val listId = listWithMilk()
            val own = "users/${on.auth.uid}"
            leftAndOpened(lists.overview().filterNotNull(), "lists/$listId", own) { it.lists.singleOrNull()?.name }
        }

    @Test
    fun theHouseholdOfAListLeftAndOpenedOnAFullPhoneComesFromTheCopyToo() =
        on.emulatorTest {
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            on.members(home) // in the copy now
            leftAndOpened(on.details.household(home), "households/$home") { (it as? HouseholdState.Live)?.name }
            space(FreeSpace.LEAST - 1)
            val members = shown(on.details.members(home).filterNotNull())
            members.until { all -> all.map { it.displayName } == listOf("Ann") }
            members.leave()
        }

    /**
     * [flow] tells the name of the document at [path]. Left on a full phone, after [leaving], it still fills the copy,
     * as [also]'s does; opened there it tells what the copy holds. With room it follows, and what was left goes.
     */
    private suspend fun <T : Any> CoroutineScope.leftAndOpened(
        flow: Flow<T>,
        path: String,
        also: String = path,
        leaving: suspend () -> Unit = {},
        name: (T) -> String?,
    ) {
        val before = shown(flow)
        before.until { name(it) != null }
        untilTrue { answered(path) } // else it stays for its answer anyway
        space(FreeSpace.LEAST - 1)
        leaving()
        before.leave()
        setOf(path, also).forEach { named(it, "Food") }
        untilTrue { copiedName(path) == "Food" && copiedName(also) == "Food" }
        val again = shown(flow)
        again.until { name(it) == "Food" }
        named(path, "Drinks")
        untilTrue { copiedName(path) == "Drinks" }
        again.not { name(it) == "Drinks" }
        space(FreeSpace.LEAST)
        again.until { name(it) == "Drinks" }
        delay(3 * ROOM_MS)
        untilTrue { answered(path) }
        again.leave()
        setOf(path, also).forEach { named(it, "Bread") }
        delay(3 * ROOM_MS)
        assertNull(setOf(path, also).find { copiedName(it) == "Bread" })
    }
}
