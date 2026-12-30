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

/** A choice of a list's order (ITEM-08.2, .3), queued at once, also offline (M2.md K7, K8). */
enum class OrderChoice {
    /**
     * Queued, or nothing to send: the list is in that order already. Of two phones that start My order at the same time
     * the server refuses the second, which loses nothing: no message, and the first one's order shows.
     */
    Queued,

    /** The first choice of My order needs every item, which neither the phone nor the server gave: nothing written. */
    NeedsConnection,

    /** The list's `schemaVersion` is newer than this app knows (M2-80): nothing written. */
    ReadOnly,

    /**
     * The list is not in the phone's copy (not open, gone or being deleted), or the instance a sign-out terminated; or
     * the phone has too little free space, which [Items.denials] tells of (M2-372.1).
     */
    Failed,
}

/** A move in a list's My order (ITEM-08.4, .8, .9), queued at once, also offline (M2.md K10). */
enum class OrderMove {
    /**
     * Queued. The server refuses it only when the list is being deleted, gone or no longer shared: that has no message
     * of its own, as the open list tells of it (K11).
     */
    Queued,

    /** The list's `schemaVersion` is newer than this app knows (M2-80): nothing written. */
    ReadOnly,

    /**
     * The list is not in the phone's copy (not open, gone or being deleted), or the instance a sign-out terminated; or
     * the phone has too little free space, which [Items.denials] tells of (M2-372.1).
     */
    Failed,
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

    /**
     * Puts [listId] in [order] for everyone who sees it; the first time, My order starts as today's order is now. That
     * start can wait for the server's items and is written after them, so a newer choice must cancel this call.
     */
    suspend fun choose(
        listId: String,
        order: ItemOrder,
    ): OrderChoice

    /**
     * Writes [move], a [movePlan] of what [listId]'s open list shows, whichever order the list is in now; once queued
     * it is a step of [ItemSteps]. Each place by itself, so another phone's move of another item stays, and of two
     * moves of one item the last to arrive wins.
     */
    suspend fun move(
        listId: String,
        move: HandMove,
    ): OrderMove
}
