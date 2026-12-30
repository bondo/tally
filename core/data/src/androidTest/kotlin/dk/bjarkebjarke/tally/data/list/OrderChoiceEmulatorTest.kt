package dk.bjarkebjarke.tally.data.list

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.SecondPhone
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorTest
import dk.bjarkebjarke.tally.data.household.inviteCode
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.data.shape.ListPayloads
import dk.bjarkebjarke.tally.data.shape.OrderPayloads
import dk.bjarkebjarke.tally.data.shape.toFirestore
import dk.bjarkebjarke.tally.domain.list.Drop
import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.HistoryChange
import dk.bjarkebjarke.tally.domain.list.ItemDelete
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemSave
import dk.bjarkebjarke.tally.domain.list.ItemStep
import dk.bjarkebjarke.tally.domain.list.ItemTick
import dk.bjarkebjarke.tally.domain.list.ItemUndo
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListDeletion
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.ListSharing
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import dk.bjarkebjarke.tally.domain.list.OrderMove
import dk.bjarkebjarke.tally.domain.list.movePlan
import dk.bjarkebjarke.tally.domain.list.moved
import dk.bjarkebjarke.tally.testing.android.EmulatorAdminReads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-270.6.1 ITEM-08.2 ITEM-08.3 ITEM-08.8
// trace: M2-270.6.2 ITEM-08.4 ITEM-08.7 ITEM-08.8 ITEM-08.9
// trace: M3-25 ITEM-08.15
// trace: M3-25.3 ITEM-08.15
// trace: M3-25.4 ITEM-08.15
// trace: M2-270.3
// trace: M2-270.6

/**
 * Choosing My order and today's order (M2-270.6.1), moving items (M2-270.6.2) and Undo and Redo of a move (M3-25.4),
 * on the Auth and Firestore emulators (`ui` job) with the project's rules: Ann on two phones, or Ann and Bob of one
 * household, each phone with the app's own repositories.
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
        val orders = FirestoreItemOrders(session, auth)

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
        suspend fun untilMyOrder(vararg names: String) = shown { it == names.toList() }

        /** Opens the list till [test] holds for the names in My order. */
        suspend fun shown(test: (List<String>) -> Boolean) =
            withTimeout(WAIT_MS) {
                combine(items.open(listId), orders.open(listId)) { list, order ->
                    if (list is OpenList.Open && order is OpenOrder.ByHand) list to order.order else null
                }.filterNotNull().first { (list, order) ->
                    test(order.sort(list.items, list.unconfirmed).map { it.name })
                }
            }

        /** The move of [name] to where [drop] puts it beside [anchor], on what the list shows here. */
        suspend fun planned(
            name: String,
            drop: (String) -> Drop,
            anchor: String,
        ): HandMove {
            val (open, order) = shown { name in it && anchor in it }
            val ids = open.items.associate { it.name to it.id }
            return checkNotNull(movePlan(order, open, ids.getValue(name), drop(ids.getValue(anchor))))
        }

        /** Makes the move [planned] and answers the item's new place. */
        suspend fun move(
            name: String,
            drop: (String) -> Drop,
            anchor: String,
        ): String {
            val move = planned(name, drop, anchor)
            assertEquals(OrderMove.Queued, orders.move(listId, move))
            return move.places.getValue(move.item.id)
        }

        suspend fun undo() = items.steps.undo(listId)

        suspend fun redo() = items.steps.redo(listId)

        /** Runs [block] and all that follows a refusal in it: this phone is told of nothing. */
        suspend fun toldOfNothing(block: suspend () -> Unit) =
            coroutineScope {
                val told = mutableListOf<ItemDenial>()
                val telling = launch(start = CoroutineStart.UNDISPATCHED) { session.told.collect { told += it } }
                block()
                session.awaitRefusedChanges() // had anything followed the refusal, it has ended
                yield()
                assertEquals(emptyList<ItemDenial>(), told)
                telling.cancel()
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

    private suspend fun foodInMyOrder() {
        food()
        here.sent()
        here.choose(ItemOrder.HAND)
        here.sent()
        there.untilMyOrder("Bread", "Eggs", "Milk")
    }

    private suspend fun offline() = listOf(here, there).forEach { it.online(false) }

    /** What [phone] queued is sent. */
    private suspend fun send(phone: Phone) {
        phone.online(true)
        phone.sent()
    }

    private suspend fun bothShow(vararg names: String) = listOf(here, there).forEach { it.untilMyOrder(*names) }

    private fun newId() =
        here.db
            .collection("lists")
            .document()
            .id

    private suspend fun placed() = on.read(orderPath(listId))["placed"] as Map<*, *>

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
            val milk = (here.untilToday { !it.list.editable } as OpenList.Open).items.first()
            val move = HandMove(milk, mapOf(milk.id to "V"), emptySet(), before = null)

            assertEquals(OrderChoice.ReadOnly, here.orders.choose(listId, ItemOrder.HAND))
            assertEquals(OrderMove.ReadOnly, here.orders.move(listId, move))
            assertEquals(OrderChoice.Failed, here.orders.choose("nowhere", ItemOrder.HAND))
            assertEquals(OrderMove.Failed, here.orders.move("nowhere", move))
            assertFalse(on.read("lists/$listId").contains("sort"))
            here.db.document("lists/$listId").update(ListPayloads.deleting().toFirestore())
            assertEquals(OrderChoice.Failed, here.orders.choose(listId, ItemOrder.HAND))
            assertEquals(OrderMove.Failed, here.orders.move(listId, move))
            here.db.terminate().await()
            assertEquals(OrderChoice.Failed, here.orders.choose(listId, ItemOrder.HAND))
            assertEquals(OrderMove.Failed, here.orders.move(listId, move))
        }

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
            here.sent()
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
            val entries = OrderPayloads.move(List(501) { newId() }.associateWith { "V" })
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

    /** [block] with Bread, Eggs, Milk in My order, open here all along, as on the screen, so that Undo sees it all. */
    private fun onOpenList(block: suspend CoroutineScope.() -> Unit) =
        onTwoPhones {
            foodInMyOrder()
            val open = launch { here.items.open(listId).collect {} }
            block()
            open.cancel()
        }

    @Test
    fun movesAreTakenBackAndMadeAgainOnline() = twoMoves(offline = false)

    @Test
    fun movesAreTakenBackAndMadeAgainOfflineAndThenSent() = twoMoves(offline = true)

    /** The first move of an item, which had no place, and a second one, each taken back and made again. */
    private fun twoMoves(offline: Boolean) =
        onOpenList {
            val milk = here.item("Milk").id
            if (offline) here.online(false)
            val first = here.move("Milk", Drop::Above, "Bread")
            val second = here.move("Milk", Drop::Below, "Bread")

            assertEquals(moved(second, first, "Milk"), here.undo())
            here.untilMyOrder("Milk", "Bread", "Eggs")
            assertEquals(moved(first, MILK, "Milk"), here.undo())
            here.untilMyOrder("Bread", "Eggs", "Milk")
            assertEquals(ItemStep.Nothing, here.undo())
            if (!offline) {
                here.sent()
                assertEquals(mapOf(milk to MILK), placed())
            }
            assertEquals(moved(MILK, first, "Milk"), here.redo())
            here.untilMyOrder("Milk", "Bread", "Eggs")
            assertEquals(moved(first, second, "Milk"), here.redo())
            here.untilMyOrder("Bread", "Milk", "Eggs")
            assertEquals(ItemStep.Nothing, here.redo())
            assertEquals(moved(second, first, "Milk"), here.undo())
            send(here)
            bothShow("Milk", "Bread", "Eggs")
            assertEquals(mapOf(milk to first), placed())
        }

    /** Else, with a place taken out beside another write of the order, the SDK brings it back in this phone's copy. */
    @Test
    fun movesThatWereSentAreTakenBackAndMadeAgainOfflineInTurn() =
        onOpenList {
            here.move("Milk", Drop::Above, "Bread")
            here.move("Eggs", Drop::Above, "Milk")
            here.sent()
            here.online(false)
            for ((redo, order) in listOf(
                false to arrayOf("Milk", "Bread", "Eggs"),
                false to arrayOf("Bread", "Eggs", "Milk"),
                true to arrayOf("Milk", "Bread", "Eggs"),
                true to arrayOf("Eggs", "Milk", "Bread"),
            )) {
                assertTrue((if (redo) here.redo() else here.undo()) is ItemStep.Done)
                here.untilMyOrder(*order)
            }
            send(here)
            bothShow("Eggs", "Milk", "Bread")
        }

    @Test
    fun aMoveThatWasSentAndTakenBackOfflineStaysSoWhenAnotherItemIsMoved() =
        onOpenList {
            here.move("Milk", Drop::Above, "Bread")
            here.sent()
            here.online(false)
            assertTrue(here.undo() is ItemStep.Done)
            here.move("Eggs", Drop::Above, "Bread")
            here.untilMyOrder("Eggs", "Bread", "Milk")
        }

    private fun history(phone: Phone = here) =
        checkNotNull(phone.session.histories.of(on.auth.currentUser?.uid, listId))

    private fun moved(
        from: String?,
        to: String?,
        name: String,
    ) = ItemStep.Done(HistoryChange.Move(from, to), name)

    private suspend fun Phone.item(name: String) =
        shown { name in it }.let { (open) -> open.items.single { it.name == name } }

    private suspend fun Phone.rename(
        name: String,
        to: String,
    ) = item(name).let { assertEquals(ItemSave.Saved, items.save(listId, it, ItemFields(to), it.have)) }

    private suspend fun Phone.tick(
        name: String,
        have: Boolean,
    ) = assertEquals(ItemTick.Queued, items.setHave(listId, item(name).id, have))

    @Test
    fun aRenameAMoveATickAndAMoveAreTakenBackAndMadeAgainInTurn() =
        onOpenList {
            here.rename("Milk", "Oats")
            val oats = here.move("Oats", Drop::Above, "Bread")
            here.tick("Bread", have = true)
            val eggs = here.move("Eggs", Drop::Above, "Oats")
            val (milk, oat) = ItemFields("Milk") to ItemFields("Oats")

            assertEquals(moved(eggs, EGGS, "Eggs"), here.undo())
            assertEquals(ItemStep.Done(HistoryChange.SetHave(false), "Bread"), here.undo())
            assertEquals(moved(oats, MILK, "Oats"), here.undo())
            assertEquals(ItemStep.Done(HistoryChange.Edit(oat, milk), "Oats"), here.undo())
            bothShow("Bread", "Eggs", "Milk")
            assertEquals(ItemStep.Done(HistoryChange.Edit(milk, oat), "Milk"), here.redo())
            assertEquals(moved(MILK, oats, "Oats"), here.redo())
            assertEquals(ItemStep.Done(HistoryChange.SetHave(true), "Bread"), here.redo())
            assertEquals(moved(EGGS, eggs, "Eggs"), here.redo())
            bothShow("Eggs", "Oats", "Bread")
            assertEquals(setOf(oats, eggs), placed().values.toSet())
        }

    @Test // the move is noted after the tap; a tap that finds a refused change checked leaves what is noted later alone
    fun anUndoTappedRightAfterAMoveTakesTheMoveBackAlsoWhileARefusedTickIsChecked() =
        onOpenList {
            here.tick("Bread", have = true)
            here.sent()
            history().run {
                quiet.first { it }
                val tick = stacks().undo.single().id
                denied(tick)
                waits.checking(tick)
            }
            val move = here.planned("Milk", Drop::Above, "Bread")
            val taps =
                withContext(Dispatchers.Main) {
                    awaitAll(async { here.orders.move(listId, move) }, async { here.undo() })
                }
            assertEquals(listOf(OrderMove.Queued, moved(move.places.values.single(), MILK, "Milk")), taps)
            here.sent()
            assertEquals(listOf(MILK), placed().values.toList())
        }

    @Test // a move of mine is noted between the tap's two reads: the tap is then of that one, and drops neither
    fun aMoveMadeBetweenTheTwoReadsOfATapDoesNotDropTheOlderOne() =
        onOpenList {
            val first = here.move("Milk", Drop::Above, "Bread")
            val move = here.planned("Milk", Drop::Below, "Bread")
            withContext(Dispatchers.Main) {
                val tap = async(start = CoroutineStart.UNDISPATCHED) { here.undo() } // reads the list
                here.copy() // so the move begins while the tap reads the item, and is made while it reads the order
                awaitAll(tap, async(start = CoroutineStart.UNDISPATCHED) { here.orders.move(listId, move) })
            }
            assertEquals(moved(first, MILK, "Milk"), here.undo())
        }

    @Test // both taps leave what is noted later alone, but for what the Undo wrote
    fun aRedoTappedAtOnceWithAnUndoThatPassedOverAMoveMakesTheOlderMoveAgain() =
        onOpenList {
            val eggs = here.move("Eggs", Drop::Above, "Bread")
            here.move("Milk", Drop::Above, "Bread")
            there.untilMyOrder("Eggs", "Milk", "Bread")
            there.move("Milk", Drop::Below, "Bread")
            bothShow("Eggs", "Bread", "Milk")
            val taps = withContext(Dispatchers.Main) { awaitAll(async { here.undo() }, async { here.redo() }) }
            assertEquals(listOf(ItemStep.Skipped(1, moved(eggs, EGGS, "Eggs")), moved(EGGS, eggs, "Eggs")), taps)
        }

    @Test // M3.md H4, M2.md K16
    fun aMoveOfAnItemThatTheOtherPhoneMovedSinceStaysAndTheTapSaysSoOrGoesOnToTheRenameBefore() =
        onOpenList {
            here.rename("Eggs", "Six eggs")
            val back = ItemStep.Done(HistoryChange.Edit(ItemFields("Six eggs"), ItemFields("Eggs")), "Six eggs")
            for ((eggs, answer) in listOf(
                "Six eggs" to ItemStep.Skipped(1, back),
                "Eggs" to ItemStep.MovedSince("Milk"),
            )) {
                here.move("Milk", Drop::Above, "Bread")
                there.untilMyOrder("Milk", "Bread", eggs)
                there.move("Milk", Drop::Below, "Bread")
                bothShow("Bread", "Milk", eggs)
                val before = placed()
                assertEquals(answer, here.undo())
                assertEquals(ItemStep.Nothing, here.undo())
                bothShow("Bread", "Milk", "Eggs")
                assertEquals(before, placed())
            }
        }

    @Test
    fun whatTheOtherPhoneDidToTheItemOrToAnotherOnesPlaceStaysWhenMyMoveGoesBack() =
        onOpenList {
            val mine = here.move("Milk", Drop::Above, "Bread")
            there.untilMyOrder("Milk", "Bread", "Eggs")
            val theirs = there.move("Eggs", Drop::Above, "Bread")
            there.rename("Milk", "Oats")
            there.tick("Oats", have = false)
            bothShow("Oats", "Eggs", "Bread")
            assertEquals(moved(mine, MILK, "Oats"), here.undo())
            bothShow("Eggs", "Bread", "Oats")
            assertEquals(setOf(theirs, MILK), placed().values.toSet())
            assertFalse(there.item("Oats").have)
        }

    @Test
    fun aMoveOfAnItemThatTheOtherPhoneRemovedIsNotTakenBack() =
        onOpenList {
            here.move("Milk", Drop::Above, "Bread")
            there.untilMyOrder("Milk", "Bread", "Eggs")
            there.items.delete(listId, there.item("Milk").id) as ItemDelete.Deleted
            bothShow("Bread", "Eggs")
            assertEquals(ItemStep.ChangedSince("Milk"), here.undo())
            assertEquals(ItemStep.Nothing, here.undo())
        }

    @Test
    fun ofAnUndoAndAnotherPhonesMoveMadeOfflineTheLastToArriveWins() =
        onOpenList {
            for (undoFirst in listOf(false, true)) {
                val mine = here.move("Milk", Drop::Above, "Bread")
                bothShow("Milk", "Bread", "Eggs")
                offline()
                assertEquals(moved(mine, MILK, "Milk"), here.undo())
                there.move("Milk", Drop::Below, "Bread")
                listOf(here, there).let { if (undoFirst) it else it.reversed() }.forEach { send(it) }
                if (undoFirst) bothShow("Bread", "Milk", "Eggs") else bothShow("Bread", "Eggs", "Milk")
            }
        }

    @Test
    fun movesAreForgottenWhenTheListIsClosedAndTakenBackAlsoInTodaysOrder() =
        onOpenList {
            here.move("Milk", Drop::Above, "Bread")
            here.items.steps.close(listId)
            bothShow("Milk", "Bread", "Eggs")
            assertEquals(ItemStep.Nothing, here.undo())

            here.move("Eggs", Drop::Above, "Bread")
            here.choose(ItemOrder.KIND)
            here.untilToday()
            assertTrue(here.undo() is ItemStep.Done)
            here.choose(ItemOrder.HAND)
            bothShow("Milk", "Bread", "Eggs")
        }

    @Test // that phone never listened to the order, but its copy of the list says that there is one
    fun withTheOrderDocumentNotInTheCopyAMoveStaysAStep() =
        onTwoPhones {
            food()
            here.sent()
            here.choose(ItemOrder.HAND)
            here.sent()
            val milk =
                withTimeout(WAIT_MS) {
                    there.items.open(listId).filterIsInstance<OpenList.Open>().first {
                        it.list.sort == ItemOrder.HAND && it.items.size == 3
                    }
                }.items.first()
            history(there).moved(HandMove(milk, mapOf(milk.id to "V"), emptySet(), before = null))
            repeat(2) { assertEquals(ItemStep.Failed, there.undo()) }
        }

    @Test
    fun anUndoneMoveOnAListNoLongerSharedIsRefusedWithoutAMessage() =
        refusedMove(then = { repeat(2) { assertTrue(there.undo() is ItemStep.Done) } }) {
            assertEquals(ListSharing.Done, here.lists.stopSharing(listId))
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

    /** Offline Bob moves an item of Ann's shared list and does [then], while she does [lose]; [gone]: its order too. */
    private fun refusedMove(
        gone: Boolean = false,
        then: suspend () -> Unit = {},
        lose: suspend () -> Unit,
    ) = on.emulatorTest {
        on.signIn("Ann")
        val code = checkNotNull(on.households.inviteCode(on.member(on.households.create("Home"))))
        on.signIn("Bob")
        on.member(on.households.join(code))
        on.signIn("Ann")
        second.signIn("Bob")
        food()
        here.sent()
        assertEquals(ListSharing.Done, here.lists.share(listId))
        here.choose(ItemOrder.HAND)
        there.move("Eggs", Drop::Above, "Bread")
        there.sent()
        val sent = placed()
        assertEquals(1, sent.size)

        there.online(false)
        there.move("Milk", Drop::Above, "Bread")
        then()
        lose()
        there.toldOfNothing { send(there) }
        // Ann cannot read under a list that is gone: past the rules, the move brought no order back (K10, K19)
        if (gone) assertFalse(EmulatorAdminReads.exists(orderPath(listId))) else assertEquals(sent, placed())
    }

    private companion object {
        const val WAIT_MS = 20_000L

        /** The places of Eggs and Milk that nobody moved, second and third in the start (K2). */
        const val EGGS = "G001V"
        const val MILK = "G002V"
    }
}
