package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-270.6.1 ITEM-08.2 ITEM-08.3 ITEM-08.8
// trace: M2-270.3
// trace: M2-270.6

/**
 * Choosing My order and today's order (M2-270.6.1), on the Auth and Firestore emulators (`ui` job) with the project's
 * rules: Ann on two phones, each with the app's own repositories.
 */
@RunWith(AndroidJUnit4::class)
class OrderChoiceEmulatorTest {
    private val on = HouseholdsEmulatorTest()
    private val second by lazy { SecondPhone(on) }
    private val here by lazy { Phone(on.session, on.auth) }
    private val there by lazy { Phone(second.session, second.auth) }
    private var listId = ""

    private inner class Phone(
        val session: FirestoreSession,
        auth: FirebaseAuth,
    ) {
        val db get() = session.firestore()
        val lists = FirestoreLists(session, auth, FirestoreCurrentMembership(session, auth))
        val items = FirestoreItems(session, auth) { 2026 }
        val orders = FirestoreItemOrders(session)

        suspend fun online(on: Boolean): Any? = (if (on) db.enableNetwork() else db.disableNetwork()).await()

        /** All that is queued here is answered. */
        suspend fun sent(): Any? = db.waitForPendingWrites().await()

        suspend fun create() {
            listId = (lists.create(ListKind.PLAIN, "Food") as ListCreation.Created).id
        }

        /** Milk and Eggs are ticked: what Missing hides. */
        suspend fun add(name: String) = items.add(listId, ItemFields(name), have = name in setOf("Milk", "Eggs"))

        suspend fun choose(order: ItemOrder) = assertEquals(OrderChoice.Queued, orders.choose(listId, order))

        suspend fun copy(): DocumentSnapshot = db.document("lists/$listId").get(Source.CACHE).await()

        /** Opens the list till it shows [names] in My order. */
        suspend fun untilMyOrder(vararg names: String) =
            withTimeout(WAIT_MS) {
                combine(items.open(listId), orders.open(listId)) { list, order ->
                    if (list !is OpenList.Open || order !is OpenOrder.ByHand) return@combine null
                    order.order.sort(list.items, list.unconfirmed).map { it.name }
                }.first { it == names.toList() }
            }

        /** Opens the list till it is in today's order and [test] holds. */
        suspend fun untilToday(test: (OpenList.Open) -> Boolean = { true }) =
            withTimeout(WAIT_MS) {
                items.open(listId).first { it is OpenList.Open && it.list.sort == ItemOrder.KIND && test(it) }
            }
    }

    @Before
    fun setUp() = on.setUp()

    @After
    fun tearDown() {
        second.tearDown()
        on.tearDown()
    }

    private fun onTwoPhones(block: suspend CoroutineScope.() -> Unit) =
        on.emulatorTest {
            on.signIn("Ann")
            second.signIn("Ann")
            block()
        }

    /** A new list of here that today's order shows as Bread, Eggs, Milk. */
    private suspend fun food() {
        here.create()
        listOf("Milk", "Bread", "Eggs").forEach { here.add(it) }
    }

    private suspend fun start() = on.read(orderPath(listId)).getString("start")

    @Test
    fun bothPhonesShowEveryItemInMyOrderAndTodaysOrderAndMyOrderAgainAsItWas() =
        onTwoPhones {
            food()
            here.sent()
            here.choose(ItemOrder.HAND)
            there.untilMyOrder("Bread", "Eggs", "Milk")
            here.add("Apples")
            there.untilMyOrder("Bread", "Eggs", "Milk", "Apples")

            here.online(false)
            here.choose(ItemOrder.KIND)
            here.untilToday()
            here.online(true)
            there.untilToday()

            there.choose(ItemOrder.HAND)
            here.untilMyOrder("Bread", "Eggs", "Milk", "Apples")
        }

    @Test
    fun offlineAPhoneThatNeverReadTheItemsChangesNothingAndOnlineItStartsWithAllOfThem() =
        onTwoPhones {
            food()
            here.sent()
            // as the Lists screen has it, without its items
            withTimeout(WAIT_MS) { there.lists.overview().first { it?.lists?.singleOrNull()?.itemCount == 3 } }
            there.online(false)

            assertEquals(OrderChoice.NeedsConnection, there.orders.choose(listId, ItemOrder.HAND))
            val copy = there.copy()
            assertFalse(copy.contains("sort") || copy.metadata.hasPendingWrites())

            there.online(true)
            there.choose(ItemOrder.HAND)
            here.untilMyOrder("Bread", "Eggs", "Milk")
        }

    @Test
    fun anOfflineStartShowsAtOnceAndIsSentLater() =
        onTwoPhones {
            food()
            here.sent()
            here.untilToday { it.items.size == 3 }
            here.online(false)
            here.choose(ItemOrder.KIND)
            assertFalse(here.copy().metadata.hasPendingWrites()) // it is in that order already

            here.choose(ItemOrder.HAND)
            here.untilMyOrder("Bread", "Eggs", "Milk")
            there.untilToday()

            here.online(true)
            there.untilMyOrder("Bread", "Eggs", "Milk")
        }

    @Test
    fun aNewListMadeFilledAndOrderedOfflineArrivesInMyOrder() =
        onTwoPhones {
            here.online(false)
            food()
            here.choose(ItemOrder.HAND)
            here.untilMyOrder("Bread", "Eggs", "Milk")

            here.online(true)
            here.sent()
            there.untilMyOrder("Bread", "Eggs", "Milk")
        }

    @Test
    fun anEmptyListTakesMyOrderAndThenShowsItsFirstItem() =
        onTwoPhones {
            here.create()
            here.choose(ItemOrder.HAND)
            here.sent()
            assertEquals("", start())
            here.add("Milk")
            here.untilMyOrder("Milk")
            there.untilMyOrder("Milk")
        }

    @Test
    fun theSecondOfTwoOfflineStartsIsRefusedWithoutAMessageAndShowsTheFirst() =
        onTwoPhones {
            val told = mutableListOf<ItemDenial>()
            val telling = launch(start = CoroutineStart.UNDISPATCHED) { there.session.told.collect { told += it } }
            food()
            here.sent()
            there.untilToday { it.items.size == 3 }
            here.online(false)
            there.online(false)
            here.add("Apples") // only the first phone's start has it, so it is last in the other's
            here.choose(ItemOrder.HAND)
            there.choose(ItemOrder.HAND)
            there.untilMyOrder("Bread", "Eggs", "Milk") // a start of its own waits here
            here.online(true)
            here.sent()
            val first = start()

            there.online(true)
            there.sent()
            there.untilMyOrder("Apples", "Bread", "Eggs", "Milk")
            assertEquals(first, start())
            there.session.awaitRefusedChanges() // had anything followed the refusal, it has ended
            yield()
            assertEquals(emptyList<ItemDenial>(), told)
            telling.cancel()
        }

    @Test
    fun aListThisAppCannotChangeKeepsItsOrder() =
        onTwoPhones {
            food()
            here.sent()
            on.schemaVersion(listId, JSONObject().put("integerValue", "99"))
            here.untilToday { !it.list.editable }

            assertEquals(OrderChoice.ReadOnly, here.orders.choose(listId, ItemOrder.HAND))
            assertEquals(OrderChoice.Failed, here.orders.choose("nowhere", ItemOrder.HAND))
            assertFalse(on.read("lists/$listId").contains("sort"))
            here.db.document("lists/$listId").update(ListPayloads.deleting().toFirestore())
            assertEquals(OrderChoice.Failed, here.orders.choose(listId, ItemOrder.HAND))
            here.db.terminate().await()
            assertEquals(OrderChoice.Failed, here.orders.choose(listId, ItemOrder.HAND))
        }

    private companion object {
        const val WAIT_MS = 20_000L
    }
}
