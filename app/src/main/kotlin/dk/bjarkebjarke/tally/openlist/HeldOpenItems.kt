package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dk.bjarkebjarke.tally.domain.motion.OrderHold
import dk.bjarkebjarke.tally.domain.motion.OrderHoldEvent
import dk.bjarkebjarke.tally.transition.isTransitioning

/**
 * The open list's items as drawn while a transition runs (M2-94.6, bug #956): only the order is held, by [OrderHold].
 * An item's have or name shows at once, an added item shows last, a removed item leaves at once.
 */
class HeldOpenItems {
    private var hold = OrderHold<String>()

    /** What to draw for [latest] while the transition [running] or not. */
    fun view(
        latest: OpenListUiState,
        running: Boolean,
    ): OpenListUiState {
        if (latest !is OpenListUiState.Loaded) {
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

/** [latest] with its rows in the order [HeldOpenItems] holds while [running], the open transition. */
@Composable
fun heldOpenItems(
    latest: OpenListUiState,
    running: Boolean,
): OpenListUiState = remember { HeldOpenItems() }.view(latest, running)
