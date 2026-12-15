package dk.bjarkebjarke.tally.openlist

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The open list of [id] (ITEM-04, ITEM-05; M2-31): [model] opens it (filter off, last-opened stamped once, M2-26), and
 * a list that is gone or no longer readable is left through [onBack] (SYNC-02), as the arrow is. [onAddItem] and
 * [onEditItem] (the id of the tapped row) are the item sheets' entries (M2-32); [onRename] gets the
 * list's name when the menu's "Rename list" is chosen (LIST-03, M2-30.2); [onDelete] gets its name and item count
 * when "Delete list" is (LIST-04, M2-30.3).
 */
@Composable
fun OpenListRoute(
    model: OpenListViewModel,
    id: String,
    onBack: () -> Unit,
    onAddItem: () -> Unit = {},
    onEditItem: (String) -> Unit = {},
    onRename: (String) -> Unit = {},
    onDelete: (String, Int) -> Unit = { _, _ -> },
    changingConfigurations: () -> Boolean = rememberConfigurationChange(),
) {
    val state by model.uiState.collectAsStateWithLifecycle()
    // Open with the route, close when it leaves: the next open does not start from this one's state. A configuration
    // change (rotation, theme, language) recreates the route over the same model: it keeps the list, the filter and the
    // listener, and does not stamp the time again.
    val changing by rememberUpdatedState(changingConfigurations)
    DisposableEffect(model, id) {
        if (!model.shows(id)) model.open(id)
        onDispose { if (!changing()) model.close() }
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
        onRename = onRename,
        onDelete = onDelete,
    )
}

/** Whether the activity is being recreated for a configuration change, read when the route leaves the composition. */
@Composable
@ReadOnlyComposable
private fun rememberConfigurationChange(): () -> Boolean {
    val activity = LocalActivity.current
    return { activity?.isChangingConfigurations == true }
}
