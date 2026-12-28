package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.TestSessions
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.session.ROOM_MS
import dk.bjarkebjarke.tally.domain.household.HouseholdState
import dk.bjarkebjarke.tally.domain.list.FreeSpace
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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

// trace: M2-372.3 SYNC-01.5

/**
 * M2-372.3 on the emulators: Ann is online and her phone has too little space left, by [TestSessions.freeSpace], as in
 * [FullPhoneEmulatorTest]. Firestore writes when a listener starts or stops, so until there is room none does: one that
 * is left goes on filling the phone's copy, and a list opens from that copy. That this keeps the app open was shown on
 * a phone that was really full (the PR).
 */
@RunWith(AndroidJUnit4::class)
class FullPhoneListenersEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val lists by lazy { FirestoreLists(on.session, on.auth, FirestoreCurrentMembership(on.session, on.auth)) }
    private val items by lazy { FirestoreItems(on.session, on.auth) }
    private val orders by lazy { FirestoreItemOrders(on.session) }
    private val db get() = on.session.firestore()

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() = on.tearDown()

    /** What a screen collects, and its leaving. */
    private class Screen<T : Any>(
        private val job: Job,
        private val state: MutableStateFlow<T?>,
    ) {
        suspend fun until(test: (T) -> Boolean) = withTimeout(WAIT_MS) { state.filterNotNull().first(test) }

        /** That [test] does not come true while a listener would have told. */
        suspend fun not(test: (T) -> Boolean) =
            assertNull(withTimeoutOrNull(3 * ROOM_MS) { state.filterNotNull().first(test) })

        suspend fun leave() = job.cancelAndJoin()
    }

    private fun <T : Any> CoroutineScope.shown(flow: Flow<T>): Screen<T> {
        val state = MutableStateFlow<T?>(null)
        return Screen(launch { flow.collect { state.value = it } }, state)
    }

    private suspend fun Screen<OpenList>.items(count: Int) = until { it is OpenList.Open && it.items.size == count }

    /** Another phone's write, past the rules, of an item or of another document with a name. */
    private fun named(
        path: String,
        name: String,
    ) = EmulatorRest.commitAsAdmin(update(path, "name" to str(name)), idempotent = true)

    private suspend fun copied(listId: String) =
        db
            .collection("lists/$listId/items")
            .get(Source.CACHE)
            .await()
            .size()

    private suspend fun untilTrue(test: suspend () -> Boolean) =
        withTimeout(WAIT_MS) { while (!test()) delay(ROOM_MS / 10) }

    private fun space(bytes: Long) {
        on.sessions.freeSpace = { bytes }
    }

    /** A list of Ann's with Milk, which her phone has read and left. */
    private suspend fun CoroutineScope.listWithMilk(): String {
        val listId = (lists.create(ListKind.PLAIN, "Groceries") as ListCreation.Created).id
        val screen = shown(items.open(listId))
        screen.items(0)
        items.add(listId, ItemFields("Milk"))
        screen.items(1)
        db.waitForPendingWrites().await()
        screen.leave()
        return listId
    }

    @Test
    fun aListLeftOnAFullPhoneIsFollowedTillThereIsRoom() =
        on.emulatorTest {
            on.signIn("Ann")
            val listId = listWithMilk()
            val screen = shown(items.open(listId))
            screen.items(1)
            space(FreeSpace.LEAST - 1)
            screen.leave()
            named("lists/$listId/items/eggs", "Eggs")
            untilTrue { copied(listId) == 2 }
            space(FreeSpace.LEAST)
            delay(3 * ROOM_MS)
            named("lists/$listId/items/bread", "Bread")
            delay(3 * ROOM_MS)
            assertEquals(2, copied(listId))
        }

    @Test
    fun aListOpenedOnAFullPhoneIsShownFromTheCopyAndFollowedOnceThereIsRoom() =
        on.emulatorTest {
            on.signIn("Ann")
            val listId = listWithMilk()
            space(FreeSpace.LEAST - 1)
            val screen = shown(items.open(listId))
            screen.items(1)
            named("lists/$listId/items/eggs", "Eggs")
            screen.not { it is OpenList.Open && it.items.size == 2 }
            space(FreeSpace.LEAST)
            screen.items(2)
            screen.leave()
        }

    @Test
    fun theOrderOfAListOpenedOnAFullPhoneComesFromTheCopyToo() =
        on.emulatorTest {
            on.signIn("Ann")
            val listId = listWithMilk()
            orders.choose(listId, ItemOrder.HAND)
            db.waitForPendingWrites().await()
            space(FreeSpace.LEAST - 1)
            val list = shown(items.open(listId)) // its listener is what keeps the sort in the copy
            val order = shown(orders.open(listId))
            order.until { it is OpenOrder.ByHand }
            EmulatorRest.commitAsAdmin(update("lists/$listId", "sort" to str("KIND")), idempotent = true)
            order.not { it == OpenOrder.Today }
            space(FreeSpace.LEAST)
            order.until { it == OpenOrder.Today }
            order.leave()
            list.leave()
        }

    @Test
    fun theListsAndTheHouseholdLeftOnAFullPhoneAreFollowedToo() =
        on.emulatorTest {
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            val listId = listWithMilk()
            val overview = shown(lists.overview().filterNotNull())
            overview.until { all -> all.lists.any { it.id == listId } }
            val household = shown(on.details.household(home))
            household.until { it.name() == "Home" }
            space(FreeSpace.LEAST - 1)
            overview.leave()
            household.leave()
            named("lists/$listId", "Food")
            named("households/$home", "Away")
            untilTrue { copiedName("lists/$listId") == "Food" && copiedName("households/$home") == "Away" }
        }

    @Test
    fun theHouseholdOfAListOpenedOnAFullPhoneComesFromTheCopyToo() =
        on.emulatorTest {
            on.signIn("Ann")
            val home = on.member(on.households.create("Home"))
            on.members(home) // both are in the copy now
            on.read("households/$home")
            space(FreeSpace.LEAST - 1)
            val household = shown(on.details.household(home))
            val members = shown(on.details.members(home).filterNotNull())
            household.until { it.name() == "Home" }
            members.until { all -> all.map { it.displayName } == listOf("Ann") }
            named("households/$home", "Away")
            household.not { it.name() == "Away" }
            space(FreeSpace.LEAST)
            household.until { it.name() == "Away" }
            household.leave()
            members.leave()
        }

    private fun HouseholdState.name() = (this as? HouseholdState.Live)?.name

    private suspend fun copiedName(path: String) =
        db
            .document(path)
            .get(Source.CACHE)
            .await()
            .getString("name")

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
