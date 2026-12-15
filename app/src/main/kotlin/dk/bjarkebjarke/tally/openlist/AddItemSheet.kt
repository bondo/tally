package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing

/** The item sheets' typed text: the name and the two year fields as typed (M2-32.3). */
internal data class ItemSheetText(
    val name: String,
    val releaseYear: String,
    val reReleaseYear: String,
)

/** What the add sheet shows (wireframes 07 and 23): the shared fields and the list-full flag (L8). */
internal data class AddItemSheetState(
    val fields: ItemFieldsState,
    val listFull: Boolean,
    val have: Boolean = false,
)

internal data class AddItemSheetActions(
    val onName: (String) -> Unit,
    val onReleaseYear: (String) -> Unit,
    val onReReleaseYear: (String) -> Unit,
    val onHave: (Boolean) -> Unit,
    val onAdd: () -> Unit,
    val onDone: () -> Unit,
)

/**
 * Wireframes 07 and 23 (ITEM-01): stateless, over plain parameters. The name has focus on open, the last field's
 * keyboard action is Add, and a swipe down is Done. The duplicate hint is quiet and Add stays enabled (ITEM-01.9).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddItemSheet(
    state: AddItemSheetState,
    actions: AddItemSheetActions,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos {} // the sheet's window attaches its content first
        focus.requestFocus()
    }
    ModalBottomSheet(actions.onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = Spacing.l)
                .padding(bottom = Spacing.l),
            Arrangement.spacedBy(Spacing.s),
        ) {
            Text(
                stringResource(R.string.item_sheet_add_title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            ItemFields(
                state.fields,
                ItemFieldsActions(actions.onName, actions.onReleaseYear, actions.onReReleaseYear, actions.onAdd),
                focus,
            )
            HaveBox(state.have, actions.onHave)
            if (state.listFull) {
                Text(
                    stringResource(R.string.item_sheet_full),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                Arrangement.spacedBy(Spacing.s, Alignment.End),
                Alignment.CenterVertically,
            ) {
                TextButton(actions.onDone) { Text(stringResource(R.string.item_sheet_done)) }
                Button(actions.onAdd) { Text(stringResource(R.string.item_sheet_add)) }
            }
        }
    }
}
