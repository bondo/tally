package dk.bjarkebjarke.tally.account

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.StateFlow

/** Closes the app when it is left while the deletion of [state] [takesDays]. */
@Composable
internal fun <T> CloseWhenLeft(
    state: StateFlow<T>,
    takesDays: (T) -> Boolean,
) = Unit
