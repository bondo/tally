package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** The open list screen's items are found by it in tests (M2-31.2). */
const val OPEN_LIST_ITEMS_TAG = "open_list_items"

/** Stub for the failing-test commit: the screen itself follows (M2-31.2). */
@Composable
@Suppress("UNUSED_PARAMETER", "LongParameterList") // justified: stub until the screen commit
fun OpenListScreen(
    state: OpenListUiState,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onShowOnlyMissing: (Boolean) -> Unit = {},
    onSetHave: (String, Boolean) -> Unit = { _, _ -> },
    onEditItem: (String) -> Unit = {},
    onAddItem: () -> Unit = {},
) {
    Box(modifier)
}
