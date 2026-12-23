package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListKind

const val EDIT_ITEM_SHEET_TAG = "edit_item_sheet"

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
    val onRemove: () -> Unit,
)

/**
 * Wireframe 08 (ITEM-02, ITEM-03, ITEM-04.4): stateless, over plain parameters. The name has focus on open,
 * the last field's keyboard action is Save, and a drag down on the handle is Cancel.
 */
@OptIn(ExperimentalLayoutApi::class)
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
    ItemSheet(stringResource(R.string.item_sheet_edit_title), actions.onCancel) {
        Column(
            Modifier
                .testTag(EDIT_ITEM_SHEET_TAG)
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
            HaveBox(state.have, actions.onHave)
            // FlowRow: at 200 % the actions wrap to a second line instead of squeezing Save (M2-75, R2-02)
            FlowRow(
                Modifier.fillMaxWidth(),
                Arrangement.spacedBy(Spacing.s, Alignment.End),
                Arrangement.spacedBy(Spacing.xs),
                itemVerticalAlignment = Alignment.CenterVertically,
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

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun EditItemSheetPreview() {
    TallyTheme {
        EditItemSheet(
            EditItemSheetState(
                ItemFieldsState(
                    ListKind.COLLECTION,
                    ItemSheetText("Bell", "1984", ""),
                    errors = null,
                    duplicateHint = false,
                    maxYear = 2076,
                ),
                have = true,
            ),
            EditItemSheetActions({}, {}, {}, {}, {}, {}, {}),
        )
    }
}
