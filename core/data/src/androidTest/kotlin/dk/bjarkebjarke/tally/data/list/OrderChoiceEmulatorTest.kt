package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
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
    private val here by lazy { OrderPhone(on.session, on.auth) { listId } }
    private val there by lazy { OrderPhone(second.session, second.auth) { listId } }
    private var listId = ""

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
        listId = here.create()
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
            listId = here.create()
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

            there.toldOfNothing {
                there.online(true)
                there.sent()
                there.untilMyOrder("Apples", "Bread", "Eggs", "Milk")
                assertEquals(first, start())
            }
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
