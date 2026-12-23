package dk.bjarkebjarke.tally

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dk.bjarkebjarke.tally.domain.start.StartStep
import dk.bjarkebjarke.tally.home.ListsUiState
import dk.bjarkebjarke.tally.start.StartUiState
import kotlinx.coroutines.delay

/** How long the home waits for the lists' first value: a list read that never answers must not hide Account. */
internal const val HOME_WAIT_MS = 1_000L

/** Whether the home has been shown, or waited long enough: once per start, kept across a recreated activity. */
class HomeWait {
    var over by mutableStateOf(false)
}

/**
 * Whether the home may be drawn (M2-46). The gates may pass before the lists are read, and drawing the empty home first
 * made the offline start slower, so the first home waits for them, at most [HOME_WAIT_MS]. A home drawn once, also
 * behind a notice, is never held back again.
 */
@Composable
internal fun drawsHome(
    state: StartUiState,
    lists: ListsUiState,
    wait: HomeWait,
): Boolean {
    val route = (state as? StartUiState.Ready)?.route
    val drawn = route is StartStep.Notice || (route is StartStep.Home && lists !is ListsUiState.Loading)
    if (drawn) SideEffect { wait.over = true }
    val waiting = route is StartStep.Home && !wait.over
    LaunchedEffect(waiting) {
        if (waiting) {
            delay(HOME_WAIT_MS)
            wait.over = true
        }
    }
    return wait.over || drawn
}

internal fun StartUiState.isHome() = this is StartUiState.Ready && route is StartStep.Home
