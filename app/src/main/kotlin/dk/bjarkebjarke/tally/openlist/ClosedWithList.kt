package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState

/**
 * Calls [close] when the route that holds it leaves, so what a view model kept for the list [id] ends with the list
 * (ADR 0005). A configuration change (rotation, theme, language) is not a close, as in [OpenListRoute].
 */
@Composable
internal fun ClosedWithList(
    id: String,
    changingConfigurations: () -> Boolean,
    close: (String) -> Unit,
) {
    val changing by rememberUpdatedState(changingConfigurations)
    val closing by rememberUpdatedState(close)
    DisposableEffect(id) {
        onDispose { if (!changing()) closing(id) }
    }
}
