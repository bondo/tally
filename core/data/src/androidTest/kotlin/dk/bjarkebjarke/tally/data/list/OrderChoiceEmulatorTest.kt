package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.OrderPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.ItemAdd
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

// trace: M2-270.6.1 ITEM-08.2 ITEM-08.3 ITEM-08.8
// trace: M2-270.3
// trace: M2-270.6

/**
 * Choosing My order and today's order (M2-270.6.1), on the Auth and Firestore emulators (`ui` job) with the project's
 * rules: Ann on two phones, each with the app's own repositories. No refused choice may reach [ItemDenial].
 */
@RunWith(AndroidJUnit4::class)
class OrderChoiceEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val second by lazy { SecondPhone(on) }
    private val here by lazy { Phone(on.session, on.auth) }
    private val there by lazy { Phone(second.session, second.auth) }
    private val told = CopyOnWriteArrayList<ItemDenial>()

    private class Phone(
        val session: FirestoreSession,
        auth: FirebaseAuth,
    ) {
        val lists = FirestoreLists(session, auth, FirestoreCurrentMembership(session, auth))
        val items = FirestoreItems(session, auth) { 2026 }
        val orders = FirestoreItemOrders(session)

        suspend fun offline() {
            session.firestore().disableNetwork().await()
        }

        suspend fun online() {
            session.firestore().enableNetwork().await()
        }

        /** All that is queued here is answered. */
        suspend fun sent() {
            session.firestore().waitForPendingWrites().await()
        }

        suspend fun create(name: String) = (lists.create(ListKind.PLAIN, name) as ListCreation.Created).id

        suspend fun add(
            listId: String,
            name: String,
            have: Boolean = false,
        ) = (items.add(listId, ItemFields(name), have) as ItemAdd.Added).id

        /** Opens [listId] till it shows [names] in My order. */
        suspend fun untilMyOrder(
            listId: String,
            vararg names: String,
        ) = withTimeout(WAIT_MS) {
            combine(items.open(listId), orders.open(listId)) { list, order ->
                if (list !is OpenList.Open || order !is OpenOrder.ByHand) return@combine null
                order.order.sort(list.items, list.unconfirmed).map { it.name }
            }.first { it == names.toList() }
        }

        /** Opens [listId] till it is in today's order and [test] holds. */
        suspend fun untilToday(
            listId: String,
            test: (OpenList.Open) -> Boolean = { true },
        ) = withTimeout(WAIT_MS) {
            items.open(listId).first { it is OpenList.Open && it.list.sort == ItemOrder.KIND && test(it) }
        }

        /** Has [listId] with its [count] in the copy as the Lists screen does, without its items. */
        suspend fun untilListed(
            listId: String,
            count: Int,
        ) = withTimeout(WAIT_MS) {
            lists.overview().first { read -> read?.lists.orEmpty().any { it.id == listId && it.itemCount == count } }
        }

        suspend fun copyOf(path: String): DocumentSnapshot =
            session
                .firestore()
                .document(path)
                .get(Source.CACHE)
                .await()
    }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        second.tearDown()
        on.tearDown()
    }

    /**
     * [block] with Ann signed in on both phones; whatever it does, no phone was told of a lost change, which is
     * collected on [dispatcher], Unconfined for the reason of `collectToldOf` in [CountedRacesEmulatorTest] (#928).
     */
    private fun onTwoPhones(
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        block: suspend CoroutineScope.() -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        second.signIn("Ann")
        for (phone in listOf(here, there)) {
            launch(
                dispatcher,
                CoroutineStart.UNDISPATCHED,
            ) { phone.session.told.collect { told += it } }
        }
        block()
        assertEquals(emptyList<ItemDenial>(), told)
        coroutineContext.cancelChildren()
    }

    /** A list of here, sent, that today's order shows as Bread, Eggs, Milk; Milk and Eggs are what Missing hides. */
    private suspend fun food(): String {
        val listId = here.create("Food")
        here.add(listId, "Milk", have = true)
        here.add(listId, "Bread")
        here.add(listId, "Eggs", have = true)
        here.sent()
        return listId
    }

    private suspend fun startOf(listId: String) = on.read(orderPath(listId)).getString("start")

    @Test
    fun theFirstChoiceGivesTheOtherPhoneEveryItemAlsoTheTickedOnesInTheOrderOfToday() =
        onTwoPhones {
            val listId = food()

            assertEquals(OrderChoice.Queued, here.orders.choose(listId, ItemOrder.HAND))

            there.untilMyOrder(listId, "Bread", "Eggs", "Milk")
            here.add(listId, "Apples")
            there.untilMyOrder(listId, "Bread", "Eggs", "Milk", "Apples")
        }

    @Test
    fun offlineAPhoneThatNeverReadTheItemsChangesNothingAndOnlineItStartsWithAllOfThem() =
        onTwoPhones {
            val listId = food()
            there.untilListed(listId, 3)
            there.offline()

            assertEquals(OrderChoice.NeedsConnection, there.orders.choose(listId, ItemOrder.HAND))
            val copy = there.copyOf("lists/$listId")
            assertFalse(copy.contains("sort") || copy.metadata.hasPendingWrites())

            there.online()
            assertEquals(OrderChoice.Queued, there.orders.choose(listId, ItemOrder.HAND))
            here.untilMyOrder(listId, "Bread", "Eggs", "Milk")
        }

    @Test
    fun anOfflineStartShowsAtOnceAndIsSentLater() =
        onTwoPhones {
            val listId = food()
            here.untilToday(listId) { it.items.size == 3 }
            here.offline()

            assertEquals(OrderChoice.Queued, here.orders.choose(listId, ItemOrder.HAND))
            here.untilMyOrder(listId, "Bread", "Eggs", "Milk")
            there.untilToday(listId)

            here.online()
            there.untilMyOrder(listId, "Bread", "Eggs", "Milk")
        }

    @Test
    fun aNewListMadeFilledAndOrderedOfflineArrivesInMyOrder() =
        onTwoPhones {
            here.offline()
            val listId = here.create("Food")
            listOf("Milk", "Bread", "Eggs").forEach { here.add(listId, it) }

            assertEquals(OrderChoice.Queued, here.orders.choose(listId, ItemOrder.HAND))
            here.untilMyOrder(listId, "Bread", "Eggs", "Milk")

            here.online()
            here.sent()
            there.untilMyOrder(listId, "Bread", "Eggs", "Milk")
            here.untilMyOrder(listId, "Bread", "Eggs", "Milk")
        }

    @Test
    fun anEmptyListTakesMyOrderAndThenShowsItsFirstItem() =
        onTwoPhones {
            val listId = here.create("Food")

            assertEquals(OrderChoice.Queued, here.orders.choose(listId, ItemOrder.HAND))
            here.sent()
            assertEquals("", startOf(listId))

            here.add(listId, "Milk")
            here.untilMyOrder(listId, "Milk")
            there.untilMyOrder(listId, "Milk")
        }

    @Test
    fun backToTodaysOrderAndMyOrderIsAsItWas() =
        onTwoPhones {
            val listId = food()
            val apples = here.add(listId, "Apples")
            assertEquals(OrderChoice.Queued, here.orders.choose(listId, ItemOrder.HAND))
            here.sent()
            val move = OrderPayloads.move(mapOf(apples to "z")).toFirestore() // the app has no move yet
            second.session
                .firestore()
                .document(orderPath(listId))
                .update(move)
                .await()
            here.untilMyOrder(listId, "Bread", "Eggs", "Milk", "Apples")
            there.untilMyOrder(listId, "Bread", "Eggs", "Milk", "Apples")

            here.offline()
            assertEquals(OrderChoice.Queued, here.orders.choose(listId, ItemOrder.KIND))
            here.untilToday(listId)
            here.online()
            there.untilToday(listId)

            assertEquals(OrderChoice.Queued, there.orders.choose(listId, ItemOrder.HAND))
            here.untilMyOrder(listId, "Bread", "Eggs", "Milk", "Apples")
        }

    @Test
    fun theSecondOfTwoOfflineStartsIsRefusedAndShowsTheFirst() =
        onTwoPhones {
            val listId = food()
            there.untilToday(listId) { it.items.size == 3 }
            here.offline()
            there.offline()
            here.add(listId, "Apples") // only the first phone's start has it, so it is last in the other's
            assertEquals(OrderChoice.Queued, here.orders.choose(listId, ItemOrder.HAND))
            assertEquals(OrderChoice.Queued, there.orders.choose(listId, ItemOrder.HAND))
            here.online()
            here.sent()
            val first = startOf(listId)

            there.online()
            there.sent()

            there.untilMyOrder(listId, "Apples", "Bread", "Eggs", "Milk")
            assertEquals(first, startOf(listId))
        }

    @Test
    fun aLateStartOnAListSinceBackInTodaysOrderShowsThatAndCanChooseAgain() =
        onTwoPhones {
            val listId = food()
            there.untilToday(listId) { it.items.size == 3 }
            there.offline()
            assertEquals(OrderChoice.Queued, there.orders.choose(listId, ItemOrder.HAND))
            assertEquals(OrderChoice.Queued, here.orders.choose(listId, ItemOrder.HAND))
            assertEquals(OrderChoice.Queued, here.orders.choose(listId, ItemOrder.KIND))
            here.sent()

            there.online()
            there.sent()
            there.untilToday(listId)

            assertEquals(OrderChoice.Queued, there.orders.choose(listId, ItemOrder.HAND))
            here.untilMyOrder(listId, "Bread", "Eggs", "Milk")
        }

    @Test
    fun theOrderTheListIsInAlreadySendsNothing() =
        onTwoPhones {
            val listId = food()
            here.offline()

            assertEquals(OrderChoice.Queued, here.orders.choose(listId, ItemOrder.KIND))

            assertFalse(here.copyOf("lists/$listId").metadata.hasPendingWrites())
        }

    @Test
    fun aListThisAppCannotChangeKeepsItsOrder() =
        onTwoPhones {
            val listId = food()
            on.schemaVersion(listId, JSONObject().put("integerValue", "99"))
            here.untilToday(listId) { !it.list.editable }

            assertEquals(OrderChoice.ReadOnly, here.orders.choose(listId, ItemOrder.HAND))
            assertEquals(OrderChoice.Failed, here.orders.choose("nowhere", ItemOrder.HAND))

            assertFalse(on.read("lists/$listId").contains("sort"))
            here.session
                .firestore()
                .terminate()
                .await()
            assertEquals(OrderChoice.Failed, here.orders.choose(listId, ItemOrder.HAND))
        }

    private companion object {
        const val WAIT_MS = 20_000L
    }
}
