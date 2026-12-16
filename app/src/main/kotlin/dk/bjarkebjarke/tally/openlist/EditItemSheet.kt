package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing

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
    val onRemove: () -> Unit = {},
)

/**
 * Wireframe 08 (ITEM-02, ITEM-03, ITEM-04.4): stateless, over plain parameters. The name has focus on open,
 * the last field's keyboard action is Save, and a swipe down is Cancel.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditItemSheet(
    state: EditItemSheetState,
    actions: EditItemSheetActions,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos {} // the sheet's window attaches its content first
        focus.requestFocus()
    }
    ModalBottomSheet(actions.onCancel, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = Spacing.l)
                .padding(bottom = Spacing.l),
            Arrangement.spacedBy(Spacing.s),
        ) {
            Text(
                stringResource(R.string.item_sheet_edit_title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            ItemFields(
                state.fields,
                ItemFieldsActions(actions.onName, actions.onReleaseYear, actions.onReReleaseYear, actions.onSave),
                focus,
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = Sizes.listRowMin)
                    .toggleable(state.have, role = Role.Checkbox, onValueChange = actions.onHave),
                Arrangement.spacedBy(Spacing.s),
                Alignment.CenterVertically,
            ) {
                Checkbox(state.have, null)
                Text(stringResource(R.string.item_sheet_have_it), style = MaterialTheme.typography.bodyLarge)
            }
            Row(
                Modifier.fillMaxWidth(),
                Arrangement.spacedBy(Spacing.s, Alignment.End),
                Alignment.CenterVertically,
            ) {
                TextButton(actions.onRemove) {
                    Text(stringResource(R.string.item_sheet_remove), color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.weight(1f))
                TextButton(actions.onCancel) { Text(stringResource(R.string.item_sheet_cancel)) }
                Button(actions.onSave) { Text(stringResource(R.string.item_sheet_save)) }
            }
        }
    }
}
