package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Source
import dk.bjarkebjarke.tally.data.household.FirestoreCurrentMembership
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.Drop
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemDenial
import dk.bjarkebjarke.tally.domain.list.ItemFields
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ListCreation
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import dk.bjarkebjarke.tally.domain.list.OrderMove
import dk.bjarkebjarke.tally.domain.list.movePlan
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals

/** A phone with the app's own repositories, on which the list of [listId] is shown and put in order. */
internal class OrderPhone(
    val session: FirestoreSession,
    auth: FirebaseAuth,
    private val listId: () -> String,
) {
    val db get() = session.firestore()
    val lists = FirestoreLists(session, auth, FirestoreCurrentMembership(session, auth))
    val items = FirestoreItems(session, auth) { 2026 }
    val orders = FirestoreItemOrders(session)

    suspend fun online(on: Boolean): Any? = (if (on) db.enableNetwork() else db.disableNetwork()).await()

    /** All that is queued here is answered. */
    suspend fun sent(): Any? = db.waitForPendingWrites().await()

    /** A new list with no items; its id. */
    suspend fun create() = (lists.create(ListKind.PLAIN, "Food") as ListCreation.Created).id

    /** Milk and Eggs are ticked: what Missing hides. */
    suspend fun add(name: String) = items.add(listId(), ItemFields(name), have = name in setOf("Milk", "Eggs"))

    suspend fun choose(order: ItemOrder) = assertEquals(OrderChoice.Queued, orders.choose(listId(), order))

    /** Moves [name] to where [drop] puts it beside [anchor], on what the list shows here. */
    suspend fun move(
        name: String,
        drop: (String) -> Drop,
        anchor: String,
    ) {
        val (open, order) = shown { open, _ -> open.items.map { it.name }.containsAll(listOf(name, anchor)) }
        val ids = open.items.associate { it.name to it.id }
        val move = checkNotNull(movePlan(order, open, ids.getValue(name), drop(ids.getValue(anchor))))
        assertEquals(OrderMove.Queued, orders.move(listId(), move))
    }

    suspend fun copy(): DocumentSnapshot = db.document("lists/${listId()}").get(Source.CACHE).await()

    /** Opens the list till it is in My order and [test] holds. */
    private suspend fun shown(test: (OpenList.Open, HandOrder) -> Boolean) =
        withTimeout(WAIT_MS) {
            combine(items.open(listId()), orders.open(listId())) { list, order ->
                if (list is OpenList.Open && order is OpenOrder.ByHand) list to order.order else null
            }.filterNotNull().first { (list, order) -> test(list, order) }
        }

    /** Opens the list till it shows [names] in My order. */
    suspend fun untilMyOrder(vararg names: String) =
        shown { open, order -> order.sort(open.items, open.unconfirmed).map { it.name } == names.toList() }

    /** Opens the list till it is in today's order and [test] holds. */
    suspend fun untilToday(test: (OpenList.Open) -> Boolean = { true }) =
        withTimeout(WAIT_MS) {
            items.open(listId()).first { it is OpenList.Open && it.list.sort == ItemOrder.KIND && test(it) }
        }

    /** Opens the list till this app may change it, or not. */
    suspend fun untilEditable(editable: Boolean) =
        withTimeout(WAIT_MS) { items.open(listId()).first { it is OpenList.Open && it.list.editable == editable } }

    /** Runs [block] and all that follows a refusal in it: this phone is told of nothing. */
    suspend fun toldOfNothing(block: suspend () -> Unit) =
        coroutineScope {
            val told = mutableListOf<ItemDenial>()
            val telling = launch(start = CoroutineStart.UNDISPATCHED) { session.told.collect { told += it } }
            block()
            session.awaitRefusedChanges()
            yield()
            assertEquals(emptyList<ItemDenial>(), told)
            telling.cancel()
        }

    private companion object {
        const val WAIT_MS = 20_000L
    }
}
