package dk.bjarkebjarke.tally.domain.list

import kotlinx.coroutines.flow.Flow

/** A list's order as the open list reads it (ITEM-08, M2.md K13). */
sealed interface OpenOrder {
    /** The list is in today's order; its order document is not read. */
    data object Today : OpenOrder

    /** The list is in My order and its document is not read yet: the list waits for it, as for its items. */
    data object Loading : OpenOrder

    /**
     * The list is in My order but there is no document to read: the phone never got it (offline), there is none, or
     * the listen was denied, which the list's own listeners tell of. Today's order, without moves.
     */
    data object NoDocument : OpenOrder

    /** The list is in My order; [order] sorts and moves its items, all of them. */
    data class ByHand(
        val order: HandOrder,
    ) : OpenOrder
}

/** The order documents of lists (M2-270.5.1): a port of its own, beside [Items]. Throws only CancellationException. */
interface ItemOrders {
    /**
     * [listId]'s order with pending local writes, till the collector stops. It follows the list's `sort` in the
     * phone's copy, which [Items.open] keeps, so collect it beside that; nothing is emitted while the copy has no list.
     * The order document is listened to only while the list is in My order. It runs apart from [Items.open]:
     * [OpenOrder.Today] beside a list whose sort is HAND means [OpenOrder.Loading], and a collector that combines the
     * two gives this one a start value.
     */
    fun open(listId: String): Flow<OpenOrder>
}
