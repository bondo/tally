package dk.bjarkebjarke.tally

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map

private const val STOP_TIMEOUT_MS = 5_000L

/**
 * Runs [listen] while a screen collects this state, and for a short while after, as the lists are listened to
 * (M2-343). The view model's own collectors are not counted as long as they collect another flow than this one.
 */
internal suspend fun MutableStateFlow<*>.whileShown(listen: suspend () -> Unit) {
    val commands: Flow<SharingCommand> = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS).command(subscriptionCount)
    commands.map { it == SharingCommand.START }.collectLatest { if (it) listen() }
}
