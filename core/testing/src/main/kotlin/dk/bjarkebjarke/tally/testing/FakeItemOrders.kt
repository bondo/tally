package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import dk.bjarkebjarke.tally.domain.list.OrderMove
import dk.bjarkebjarke.tally.domain.list.moved
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * [ItemOrders] over memory: a list is in today's order till [seed] gives it another state, Loading too. With [items]
 * a move that is [OrderMove.Queued] shows in My order, and [FakeItems.steps] takes it back.
 */
class FakeItemOrders(
    private val items: FakeItems? = null,
) : ItemOrders {
    init {
        items?.steps?.orders = this
    }

    private val stored = MutableStateFlow<Map<String, OpenOrder>>(emptyMap())

    /** The order document of each list in My order before, which stays while the list is back in today's order. */
    private val hands = mutableMapOf<String, HandOrder>()

    /** What the next [choose] calls answer. */
    var answer = OrderChoice.Queued

    /** The orders chosen, each with its list, also those not [OrderChoice.Queued]; a test [seed]s what they show. */
    val chosen = mutableListOf<Pair<String, ItemOrder>>()

    /** What the next [move] calls answer. */
    var moveAnswer = OrderMove.Queued

    /** The moves, each with its list, also those not [OrderMove.Queued]; without [items] a test [seed]s what shows. */
    val moved = mutableListOf<Pair<String, HandMove>>()

    /** What [listId] shows from now on, as after another phone's choice or move. */
    fun seed(
        listId: String,
        order: OpenOrder,
    ) {
        if (order is OpenOrder.ByHand) hands[listId] = order.order
        if (order == OpenOrder.NoDocument) hands -= listId
        stored.update { it + (listId to order) }
    }

    override fun open(listId: String): Flow<OpenOrder> =
        stored.map { it[listId] ?: OpenOrder.Today }.distinctUntilChanged()

    override suspend fun choose(
        listId: String,
        order: ItemOrder,
    ): OrderChoice {
        chosen += listId to order
        return answer
    }

    override suspend fun move(
        listId: String,
        move: HandMove,
    ): OrderMove {
        moved += listId to move
        if (items != null && moveAnswer == OrderMove.Queued) {
            write(listId, move)
            items.steps.of(listId)?.moved(move)
        }
        return moveAnswer
    }

    /** The phone's copy lacks the order document, which the list says there is: a step of a move stays. */
    internal fun behind(listId: String) = stored.value[listId] == OpenOrder.NoDocument

    /** The own place of [itemId], null for none; an empty text on a list that never had an order. */
    internal fun place(
        listId: String,
        itemId: String,
    ): String? = hands[listId].let { if (it == null) "" else it.place(itemId) }

    internal fun write(
        listId: String,
        move: HandMove,
    ) {
        val order = hands[listId]?.after(move) ?: return
        hands[listId] = order
        stored.update { if (it[listId] is OpenOrder.ByHand) it + (listId to OpenOrder.ByHand(order)) else it }
    }
}
