package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.OrderPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.Drop
import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OrderMove
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-270.6.2 ITEM-08.4 ITEM-08.7 ITEM-08.8 ITEM-08.9
// trace: M2-270.3
// trace: M2-270.6

/**
 * Moving items (M2-270.6.2), on the Auth and Firestore emulators (`ui` job) with the project's rules, on two phones
 * with the app's own repositories: Ann's, or Ann's and Bob's of one household. My order starts as Bread, Eggs, Milk.
 */
@RunWith(AndroidJUnit4::class)
class ItemMovesEmulatorTest {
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

    /** A new list, sent, in today's order still. */
    private suspend fun food() {
        listId = here.create()
        listOf("Milk", "Bread", "Eggs").forEach { here.add(it) }
        here.sent()
    }

    private suspend fun foodInMyOrder() {
        food()
        here.choose(ItemOrder.HAND)
        here.sent()
        there.untilMyOrder("Bread", "Eggs", "Milk")
    }

    private suspend fun offline() = listOf(here, there).forEach { it.online(false) }

    /** What [phone] queued is sent. */
    private suspend fun send(phone: OrderPhone) {
        phone.online(true)
        phone.sent()
    }

    private suspend fun bothShow(vararg names: String) = listOf(here, there).forEach { it.untilMyOrder(*names) }

    private suspend fun placed() = on.read(orderPath(listId))["placed"] as Map<*, *>

    @Test
    fun offlineMovesShowAtOnceAndAreSentLater() =
        onTwoPhones {
            foodInMyOrder()
            here.online(false)
            here.move("Milk", Drop::Above, "Bread")
            here.untilMyOrder("Milk", "Bread", "Eggs")
            here.add("Apples")
            here.move("Bread", Drop::Below, "Apples") // an add not sent yet, which gets a place in the same write
            here.untilMyOrder("Milk", "Eggs", "Apples", "Bread")
            there.untilMyOrder("Bread", "Eggs", "Milk")

            send(here)
            bothShow("Milk", "Eggs", "Apples", "Bread")
            here.add("Oats")
            bothShow("Milk", "Eggs", "Apples", "Bread", "Oats")
        }

    @Test
    fun aMovedItemKeepsItsPlaceWhenItIsTickedAndRenamed() =
        onTwoPhones {
            foodInMyOrder()
            here.move("Milk", Drop::Above, "Bread")
            val (open) = there.untilMyOrder("Milk", "Bread", "Eggs")
            val milk = open.items.first { it.name == "Milk" }
            assertEquals(ItemTick.Queued, there.items.setHave(listId, milk.id, have = false))
            assertEquals(ItemSave.Saved, there.items.save(listId, milk, ItemFields("Yoghurt"), have = true))
            bothShow("Yoghurt", "Bread", "Eggs")
        }

    @Test
    fun ofTwoPhonesThatStartAndMoveOfflineTheSecondStartIsRefusedAndItsMovesLand() =
        onTwoPhones {
            food()
            listOf(here, there).forEach { phone -> phone.untilToday { it.items.size == 3 } }
            offline()
            listOf(here, there).forEach { it.choose(ItemOrder.HAND) }
            here.move("Milk", Drop::Above, "Bread")
            there.move("Bread", Drop::Below, "Milk")
            there.untilMyOrder("Eggs", "Milk", "Bread")

            send(here)
            there.toldOfNothing {
                send(there)
                bothShow("Milk", "Eggs", "Bread")
            }
            assertEquals(2, placed().size)
        }

    @Test
    fun movesOfTwoItemsBothStayAndOfOneItemTheLastToArriveWins() =
        onTwoPhones {
            foodInMyOrder()
            offline()
            here.move("Milk", Drop::Above, "Bread")
            there.move("Bread", Drop::Below, "Milk")
            send(here)
            send(there)
            bothShow("Milk", "Eggs", "Bread")

            offline()
            there.move("Eggs", Drop::Below, "Bread")
            here.move("Eggs", Drop::Above, "Milk") // made last, but the first to arrive
            send(here)
            send(there)
            bothShow("Milk", "Bread", "Eggs")
        }

    @Test
    fun anItemMovedWhileTheOtherPhoneRemovedItComesBackWhereItWasMovedTo() =
        onTwoPhones {
            foodInMyOrder()
            there.online(false)
            there.move("Milk", Drop::Above, "Bread")
            val (open) = here.untilMyOrder("Bread", "Eggs", "Milk")
            val milk = open.items.first { it.name == "Milk" }
            val removed = here.items.delete(listId, milk.id) as ItemDelete.Deleted
            here.sent()

            there.toldOfNothing {
                send(there)
                bothShow("Bread", "Eggs")
            }
            assertEquals(setOf(milk.id), placed().keys)
            assertEquals(ItemUndo.Queued, here.items.undo(listId, removed.item))
            bothShow("Milk", "Bread", "Eggs")
        }

    @Test
    fun aMoveTakesOutTheEntriesOfMoreThan500RemovedItems() =
        onTwoPhones {
            foodInMyOrder()
            val removed =
                List(501) {
                    here.db
                        .collection("lists")
                        .document()
                        .id
                }
            val entries = OrderPayloads.move(removed.associateWith { "V" })
            here.db
                .document(orderPath(listId))
                .update(entries.toFirestore())
                .await()
            assertEquals(501, placed().size)

            here.move("Milk", Drop::Above, "Bread")
            here.sent()
            bothShow("Milk", "Bread", "Eggs")
            assertEquals(1, placed().size)
        }

    @Test
    fun aMoveOnAListNoLongerSharedIsRefusedWithoutAMessage() =
        refusedMove { assertEquals(ListSharing.Done, here.lists.stopSharing(listId)) }

    @Test
    fun aMoveOnAListBeingDeletedIsRefusedWithoutAMessage() =
        refusedMove {
            here.db
                .document("lists/$listId")
                .update(ListPayloads.deleting().toFirestore())
                .await()
        }

    @Test
    fun aMoveOnAListThatIsGoneIsRefusedWithoutAMessage() =
        refusedMove(gone = true) { assertEquals(ListDeletion.Deleted, here.lists.delete(listId)) }

    /** Bob moves an item of Ann's shared list offline, while she does [lose] to it; [gone]: its order with it. */
    private fun refusedMove(
        gone: Boolean = false,
        lose: suspend () -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val code = checkNotNull(on.households.inviteCode(on.member(on.households.create("Home"))))
        on.signIn("Bob")
        on.member(on.households.join(code))
        on.signIn("Ann")
        second.signIn("Bob")
        food()
        assertEquals(ListSharing.Done, here.lists.share(listId))
        here.choose(ItemOrder.HAND)
        there.move("Eggs", Drop::Above, "Bread")
        there.sent()
        val sent = placed()
        assertEquals(1, sent.size)

        there.online(false)
        there.move("Milk", Drop::Above, "Bread")
        lose()
        there.toldOfNothing { send(there) }
        if (!gone) assertEquals(sent, placed())
    }

    @Test
    fun aListThisAppCannotChangeKeepsItsPlaces() =
        onTwoPhones {
            foodInMyOrder()
            val (open) = here.untilMyOrder("Bread", "Eggs", "Milk")
            val move = HandMove(mapOf(open.items.first().id to "V"), emptySet(), before = null)
            on.schemaVersion(listId, JSONObject().put("integerValue", "99"))
            here.untilEditable(false)
            assertEquals(OrderMove.ReadOnly, here.orders.move(listId, move))
            on.schemaVersion(listId, JSONObject().put("integerValue", "1"))
            here.untilEditable(true)

            assertEquals(OrderMove.Failed, here.orders.move("nowhere", move))
            here.db.document("lists/$listId").update(ListPayloads.deleting().toFirestore())
            assertEquals(OrderMove.Failed, here.orders.move(listId, move))
            here.sent()
            assertEquals(emptyMap<Any, Any>(), placed())
            here.db.terminate().await()
            assertEquals(OrderMove.Failed, here.orders.move(listId, move))
        }
}
