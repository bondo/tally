package dk.bjarkebjarke.tally.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dk.bjarkebjarke.tally.domain.motion.OrderHold
import dk.bjarkebjarke.tally.domain.motion.OrderHoldEvent
import dk.bjarkebjarke.tally.transition.isTransitioning

/**
 * The Lists screen's rows as drawn while a transition runs (M2-94.3, bug #956): only the order is held, by
 * [OrderHold]. A row's name or count shows at once, an added row shows last, a removed row leaves at once. Rows of an
 * earlier read (M3-24.6) set no order to hold: on the way back the fresh read's order is the one kept.
 */
class HeldListRows {
    private var hold = OrderHold<String>()

    /** What to draw for [latest] while the transition [running] or not. */
    fun view(
        latest: ListsUiState,
        running: Boolean,
    ): ListsUiState {
        if (latest !is ListsUiState.Loaded || latest.stale) {
            hold = OrderHold()
            return latest
        }
        if (running && !hold.moving) hold = hold.next(OrderHoldEvent.MotionStarted)
        hold = hold.next(OrderHoldEvent.Arrived(latest.rows.map { it.id }))
        if (!running && hold.moving) hold = hold.next(OrderHoldEvent.MotionSettled)
        val byId = latest.rows.associateBy { it.id }
        return latest.copy(rows = hold.shown.mapNotNull { byId[it] })
    }
}

/** [latest] with its rows in the order [HeldListRows] holds while the screen's transition runs. */
@Composable
fun heldListRows(latest: ListsUiState): ListsUiState = remember { HeldListRows() }.view(latest, isTransitioning())
