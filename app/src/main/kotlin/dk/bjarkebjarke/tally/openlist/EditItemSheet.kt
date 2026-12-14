package dk.bjarkebjarke.tally.openlist

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

/** What the edit sheet shows (wireframe 08): the shared fields and the have box. */
internal data class EditItemSheetState(
    val fields: ItemFieldsState,
    val have: Boolean,
)

internal data class EditItemSheetActions(
    val onName: (String) -> Unit,
    val onReleaseYear: (String) -> Unit,
    val onReReleaseYear: (String) -> Unit,
    val onHave: (Boolean) -> Unit,
    val onSave: () -> Unit,
    val onCancel: () -> Unit,
)

/** Wireframe 08 (ITEM-02): stateless edit sheet. Not drawn yet (test-first stub). */
@Composable
internal fun EditItemSheet(
    state: EditItemSheetState,
    actions: EditItemSheetActions,
) {
    Text("${state.have}${actions.onSave}")
}
