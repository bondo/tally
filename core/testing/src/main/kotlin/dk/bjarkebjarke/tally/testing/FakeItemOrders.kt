package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ItemOrders
import dk.bjarkebjarke.tally.domain.list.OpenOrder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** [ItemOrders] over memory: a list is in today's order till [seed] gives it another state, Loading too. */
class FakeItemOrders : ItemOrders {
    private val stored = MutableStateFlow<Map<String, OpenOrder>>(emptyMap())

    /** What [listId] shows from now on, as after another phone's choice or move. */
    fun seed(
        listId: String,
        order: OpenOrder,
    ) = stored.update { it + (listId to order) }

    override fun open(listId: String): Flow<OpenOrder> =
        stored.map { it[listId] ?: OpenOrder.Today }.distinctUntilChanged()
}
