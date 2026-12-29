package dk.bjarkebjarke.tally.openlist

import androidx.lifecycle.viewModelScope
import dk.bjarkebjarke.tally.domain.list.HandMove
import dk.bjarkebjarke.tally.domain.list.HandOrder
import dk.bjarkebjarke.tally.domain.list.MoveStep
import dk.bjarkebjarke.tally.domain.list.OpenList
import dk.bjarkebjarke.tally.domain.list.OrderMove
import dk.bjarkebjarke.tally.domain.list.menuMoves
import dk.bjarkebjarke.tally.domain.list.movePlan
import kotlinx.coroutines.launch

/** What a move of an item in My order is worked out from: the order and the list it was read with. */
data class HandRows(
    val order: HandOrder,
    val open: OpenList.Open,
)

/** What a row's controls ask for. */
internal data class RowActions(
    val onSetHave: (String, Boolean) -> Unit,
    val onEditItem: (String) -> Unit,
    val onMove: (String, MoveStep) -> Unit,
)

/** Which way a row can move among those shown, as [menuMoves] has it: a value, so a row is not drawn again for it. */
internal data class Offered(
    val up: Boolean,
    val down: Boolean,
) {
    val steps: List<MoveStep>
        get() =
            listOfNotNull(
                MoveStep.TOP.takeIf { up },
                MoveStep.UP.takeIf { up },
                MoveStep.DOWN.takeIf { down },
                MoveStep.BOTTOM.takeIf { down },
            )
}

/** A move that was written: [name] is row [position] of [total] shown; [n] tells two moves apart. */
data class Moved(
    val itemId: String,
    val name: String,
    val position: Int,
    val total: Int,
    val n: Int,
)

/**
 * Moves [itemId] by [step] among the rows shown (ITEM-08.5, .10): queued at once, also offline. A move that is not
 * possible or changes nothing writes nothing; one that is not written is not said (M2.md K11, K24).
 */
fun OpenListViewModel.move(
    itemId: String,
    step: MoveStep,
) {
    val loaded = uiState.value as? OpenListUiState.Loaded ?: return
    loaded.written(itemId, step)?.let { send(it) }
}

/** Sends [write], and says it once it is queued if the list is still the one it was made on; then [done]. */
internal fun OpenListViewModel.send(
    write: Write,
    done: suspend (queued: Boolean) -> Unit = {},
) {
    val asked = opening
    viewModelScope.launch {
        val queued = orders.move(write.listId, write.move) == OrderMove.Queued
        if (queued && opening == asked) {
            moved.value = Moved(write.itemId, write.name, write.position, write.total, ++moveCount)
        }
        done(queued)
    }
}

/** What a move writes, and the name and new number of its item among the [total] rows shown. */
internal class Write(
    val listId: String,
    val move: HandMove,
    val itemId: String,
    val name: String,
    val position: Int,
    val total: Int,
)

/** The write of [step] on [itemId]; null when there is nothing to write. */
private fun OpenListUiState.Loaded.written(
    itemId: String,
    step: MoveStep,
): Write? {
    val read = hand ?: return null
    val shown = rows.map { it.id }
    return menuMoves(shown, itemId)[step]
        ?.let { movePlan(read.order, read.open, itemId, it) }
        ?.let { move ->
            val from = shown.indexOf(itemId)
            val to =
                when (step) {
                    MoveStep.TOP -> 0
                    MoveStep.UP -> from - 1
                    MoveStep.DOWN -> from + 1
                    MoveStep.BOTTOM -> shown.lastIndex
                }
            Write(read.open.list.id, move, itemId, rows[from].name, to + 1, shown.size)
        }
}
