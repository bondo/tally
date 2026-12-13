package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The open list of [id] (ITEM-04, ITEM-05; M2-31): [model] opens it (filter off, last-opened stamped once, M2-26), and
 * a list that is gone or no longer readable is left through [onBack] (SYNC-02), as the arrow is. [onAddItem] and
 * [onEditItem] (the id of the tapped row) are the item sheets' entries (M2-32).
 */
@Composable
fun OpenListRoute(
    model: OpenListViewModel,
    id: String,
    onBack: () -> Unit,
    onAddItem: () -> Unit = {},
    onEditItem: (String) -> Unit = {},
    changingConfigurations: () -> Boolean = { false },
) {
    val state by model.uiState.collectAsStateWithLifecycle()
    // Open with the route, close when it leaves: the next open does not start from this one's state.
    DisposableEffect(model, id, changingConfigurations) {
        model.open(id)
        onDispose(model::close)
    }
    // Leaving twice is harmless (the root's Back only clears what is open); a stable state does not recompose.
    if (state == OpenListUiState.Gone) SideEffect(onBack)
    OpenListScreen(
        state,
        onBack = onBack,
        onSetHave = model::setHave,
        onEditItem = onEditItem,
        onAddItem = onAddItem,
        onShowOnlyMissing = model::showOnlyMissing,
    )
}
