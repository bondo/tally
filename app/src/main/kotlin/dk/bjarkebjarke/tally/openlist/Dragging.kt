package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.list.Drop
import dk.bjarkebjarke.tally.domain.list.movePlan
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A row held by its handle (ITEM-08.4, M2.md K25): [shown] is the list as it was at the lift, its rows in the order
 * the drag has them so far, so that the changes of others wait; [from] is where the row was. Once [dropped], [shown]
 * stays until the new order is read, so the row does not jump back.
 */
internal data class Dragging(
    val itemId: String,
    val shown: OpenListUiState.Loaded,
    val from: Int,
    val dropped: Boolean = false,
) {
    /** The id of the row under a finger; null once dropped. */
    val held: String? get() = itemId.takeUnless { dropped }
}

/** Holds the row of [itemId], if it can be moved and no dropped row is still on its way; false when not. */
fun OpenListViewModel.lift(itemId: String): Boolean {
    val loaded = uiState.value as? OpenListUiState.Loaded ?: return false
    val from = loaded.rows.indexOfFirst { it.id == itemId }
    val free = dragging.value == null && loaded.hand != null && from >= 0
    if (free) dragging.value = Dragging(itemId, loaded, from)
    return free
}

/** Puts the held row at [index] of the rows shown: the others make room. */
fun OpenListViewModel.dragTo(index: Int) {
    dragging.update { drag ->
        if (drag == null || drag.dropped || index !in drag.shown.rows.indices) return@update drag
        val rows = drag.shown.rows.toMutableList()
        val row = rows.removeAt(rows.indexOfFirst { it.id == drag.itemId })
        rows.add(index, row)
        drag.copy(shown = drag.shown.copy(rows = rows))
    }
}

/** Lets go of the held row: one move where it lands, on the newest list; none when it lands where it was. */
fun OpenListViewModel.drop() {
    val drag = dragging.value?.takeUnless { it.dropped } ?: return
    val over = drag.copy(dropped = true)
    dragging.value = over
    val now = uiState.value as? OpenListUiState.Loaded
    val write = now?.let(drag::written)
    if (write == null) {
        dragging.value = null
    } else {
        val before = now.hand?.order
        send(write) { queued ->
            // Queued is not yet shown: each reading of the order is a new one. Not for ever, should none come
            if (queued) {
                withTimeoutOrNull(READ_MS) {
                    uiState.first { (it as? OpenListUiState.Loaded)?.hand?.order !== before }
                }
            }
            dragging.compareAndSet(over, null)
        }
    }
}

/** Gives the drag up without a write; a row already dropped is on its way. */
fun OpenListViewModel.cancelDrag() {
    dragging.update { it?.takeIf { drag -> drag.dropped } }
}

/** Ends the drag, without a write, when [state] has no list in My order to drag in or the held item is gone. */
internal fun OpenListViewModel.endDragIfGone(
    state: OpenListUiState,
    removed: () -> Unit,
) {
    val drag = dragging.value ?: return
    if (state !is OpenListUiState.Loaded) {
        dragging.value = null
    } else if (!drag.dropped) {
        val gone = state.items.none { it.id == drag.itemId }
        if (gone || state.hand == null) dragging.value = null
        if (gone) removed()
    }
}

/**
 * The write that puts the row below the one shown above it, or above the one shown below it (K6), of those [now] still
 * has: a filter may have come to hide one.
 */
private fun Dragging.written(now: OpenListUiState.Loaded): Write? {
    val ids = shown.rows.map { it.id }
    val to = ids.indexOf(itemId)
    val there = now.items.map { it.id }.toSet()
    val anchor =
        ids.take(to).lastOrNull { it in there }?.let(Drop::Below)
            ?: ids.drop(to + 1).firstOrNull { it in there }?.let(Drop::Above)
    return now.hand?.takeIf { to != from }?.let { read ->
        anchor?.let { drop ->
            movePlan(read.order, read.open, itemId, drop)?.let { move ->
                // Said as it lands among the rows shown now, under the name it has now
                val all = read.order.sort(read.open.items, read.open.unconfirmed).map { it.id } - itemId
                val above = all.take(all.indexOf(drop.anchor) + if (drop is Drop.Below) 1 else 0)
                val rows = now.rows.map { it.id }.toSet() - itemId
                val name = now.items.first { it.id == itemId }.name
                Write(read.open.list.id, move, itemId, name, above.count { it in rows } + 1, rows.size + 1)
            }
        }
    }
}

private const val READ_MS = 2_000L
