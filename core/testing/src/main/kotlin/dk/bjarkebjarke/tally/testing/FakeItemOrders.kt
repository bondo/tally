package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ItemOrder
import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import dk.bjarkebjarke.tally.domain.list.OrderChoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** [ItemOrders] over memory: a list is in today's order till [seed] gives it another state, Loading too. */
class FakeItemOrders : ItemOrders {
    private val stored = MutableStateFlow<Map<String, OpenOrder>>(emptyMap())

    /** What the next [choose] calls answer. */
    var answer = OrderChoice.Queued

    /** The orders chosen, each with its list, also those not [OrderChoice.Queued]; a test [seed]s what they show. */
    val chosen = mutableListOf<Pair<String, ItemOrder>>()

    /** What [listId] shows from now on, as after another phone's choice or move. */
    fun seed(
        listId: String,
        order: OpenOrder,
    ) = stored.update { it + (listId to order) }

    override fun open(listId: String): Flow<OpenOrder> =
        stored.map { it[listId] ?: OpenOrder.Today }.distinctUntilChanged()

    override suspend fun choose(
        listId: String,
        order: ItemOrder,
    ): OrderChoice {
        chosen += listId to order
        return answer
    }
}
