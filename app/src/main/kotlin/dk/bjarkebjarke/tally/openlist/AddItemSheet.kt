package dk.bjarkebjarke.tally.openlist

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import dk.bjarkebjarke.tally.domain.list.ItemDraftErrors
import dk.bjarkebjarke.tally.domain.list.ListKind

/** The item sheets' typed text: the name and the two year fields as typed (M2-32.3). */
internal data class ItemSheetText(
    val name: String,
    val releaseYear: String,
    val reReleaseYear: String,
)

/** What the add sheet shows (wireframes 07 and 23); [maxYear] is the year error's largest year (L15). */
internal data class AddItemSheetState(
    val kind: ListKind,
    val text: ItemSheetText,
    val errors: ItemDraftErrors?,
    val duplicateHint: Boolean,
    val listFull: Boolean,
    val maxYear: Int,
)

internal data class AddItemSheetActions(
    val onName: (String) -> Unit,
    val onReleaseYear: (String) -> Unit,
    val onReReleaseYear: (String) -> Unit,
    val onAdd: () -> Unit,
    val onDone: () -> Unit,
)

@Composable
internal fun AddItemSheet(
    state: AddItemSheetState,
    actions: AddItemSheetActions,
) {
    Text(state.text.name.take(0) + actions.toString().take(0))
}
