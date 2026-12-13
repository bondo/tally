package dk.bjarkebjarke.tally.openlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The open list of [id] (M2-31.4): a stub showing the model's state without opening [id], until the implementation. */
@Composable
fun OpenListRoute(
    model: OpenListViewModel,
    id: String,
    onBack: () -> Unit,
    onAddItem: () -> Unit = {},
    onEditItem: (String) -> Unit = {},
) {
    remember(id) { id }
    OpenListScreen(
        model.uiState.collectAsStateWithLifecycle().value,
        onBack = onBack,
        onAddItem = onAddItem,
        onEditItem = onEditItem,
    )
}
