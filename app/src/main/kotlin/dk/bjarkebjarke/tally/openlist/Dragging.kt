package dk.bjarkebjarke.tally.openlist

import dk.bjarkebjarke.tally.domain.list.Drop
import dk.bjarkebjarke.tally.domain.list.movePlan
import kotlinx.coroutines.flow.update

/**
 * A row held by its handle (ITEM-08.4, M2.md K25): [shown] is the list as it was at the lift, its rows in the order
 * the drag has them so far, so that the changes of others wait; [from] is where the row was. Once [dropped], [shown]
 * stays until the move is queued, so the row does not jump back.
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

/** Holds the row of [itemId], if it can be moved. */
fun OpenListViewModel.lift(itemId: String) {
    val loaded = uiState.value as? OpenListUiState.Loaded ?: return
    val from = loaded.rows.indexOfFirst { it.id == itemId }
    if (loaded.hand != null && from >= 0) dragging.value = Dragging(itemId, loaded, from)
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
    val write = (uiState.value as? OpenListUiState.Loaded)?.let(drag::written)
    if (write == null) {
        dragging.value = null
    } else {
        send(write) { dragging.compareAndSet(over, null) }
    }
}

/** Gives the drag up without a write; a row already dropped is on its way. */
fun OpenListViewModel.cancelDrag() {
    dragging.update { it?.takeIf { drag -> drag.dropped } }
}

/** Ends the drag, without a write, when the list of [state] is not there to drag in or the held item is gone. */
internal fun OpenListViewModel.endDragIfGone(
    state: OpenListUiState,
    removed: () -> Unit,
) {
    val drag = dragging.value ?: return
    if (state !is OpenListUiState.Loaded) {
        dragging.value = null
    } else if (!drag.dropped && state.items.none { it.id == drag.itemId }) {
        dragging.value = null
        removed()
    }
}

/** [OpenListNotice.ItemRemoved] in place of [said], unless that tells of something lost (SYNC-02). */
internal fun itemRemovedOver(said: OpenListNotice?) =
    if (said == null || said is OpenListNotice.Here) OpenListNotice.ItemRemoved else said

/**
 * The write that puts the row below the one shown above it, or above the one shown below it (K6), of those [now] still
 * shows.
 */
private fun Dragging.written(now: OpenListUiState.Loaded): Write? {
    val ids = shown.rows.map { it.id }
    val to = ids.indexOf(itemId)
    val there = now.rows.map { it.id }.toSet()
    val anchor =
        ids.take(to).lastOrNull { it in there }?.let(Drop::Below)
            ?: ids.drop(to + 1).firstOrNull { it in there }?.let(Drop::Above)
    return now.hand?.takeIf { to != from }?.let { read ->
        anchor
            ?.let { movePlan(read.order, read.open, itemId, it) }
            ?.let { Write(read.open.list.id, it, itemId, shown.rows[to].name, to + 1, ids.size) }
    }
}
