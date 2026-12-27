package dk.bjarkebjarke.tally.openlist

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val WAIT_MILLIS = 2_000L

/**
 * The rows the "Missing" or "Have" filter is not yet to hide (ITEM-05.8): those whose box I tapped, until 2 seconds
 * after my last tap (owner decision 8087044782). Every tap starts the 2 seconds again; then all rows go together.
 */
internal class StayingRows(
    private val scope: CoroutineScope,
) {
    private val tapped = MutableStateFlow(emptySet<String>())
    private var wait: Job? = null

    val ids = tapped.asStateFlow()

    fun tap(itemId: String) {
        tapped.update { it + itemId }
        wait?.cancel()
        wait =
            scope.launch {
                delay(WAIT_MILLIS)
                end()
            }
    }

    /** Ends the wait: another filter is chosen, or the list is left. */
    fun end() {
        wait?.cancel()
        tapped.value = emptySet()
    }
}
