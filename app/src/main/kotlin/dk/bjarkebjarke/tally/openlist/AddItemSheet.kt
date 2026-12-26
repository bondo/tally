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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.list.ListKind

const val ADD_ITEM_SHEET_TAG = "add_item_sheet"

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
    val addedName: String? = null,
    val addedCount: Int = 0,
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
 * keyboard action is Add, and a drag down on the handle is Done. The duplicate hint is quiet and Add stays enabled
 * (ITEM-01.9). After an add the name has focus again, unless the next item is already being typed, and a line says
 * what was added, read out by TalkBack.
 */
@Composable
internal fun AddItemSheet(
    state: AddItemSheetState,
    actions: AddItemSheetActions,
) {
    val focus = rememberItemFocus()
    // Only an add made while the sheet is shown moves the cursor, not one already there when the screen is recreated
    var seenAdds by rememberSaveable { mutableIntStateOf(state.addedCount) }
    val scroll = rememberScrollState()
    LaunchedEffect(state.addedCount) {
        // Not when the next item is being typed by now: the cursor and the view stay with it (M2-338)
        val typedSince = with(state.fields.text) { listOf(name, releaseYear, reReleaseYear).any { it.isNotEmpty() } }
        if (state.addedCount > seenAdds && !typedSince) {
            focus.moveToName()
            scroll.scrollTo(0) // the line saying what was added is above the name
        }
        seenAdds = state.addedCount
    }
    ItemSheet(stringResource(R.string.item_sheet_add_title), actions.onDone) {
        Column(
            Modifier
                .testTag(ADD_ITEM_SHEET_TAG)
                .verticalScroll(scroll)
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
            state.addedName?.let {
                Text(
                    stringResource(R.string.item_sheet_added, it),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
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

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun AddItemSheetPreview() {
    TallyTheme {
        AddItemSheet(
            AddItemSheetState(
                ItemFieldsState(
                    ListKind.COLLECTION,
                    ItemSheetText("Bell", "1984", ""),
                    errors = null,
                    duplicateHint = false,
                    maxYear = 2076,
                ),
                listFull = true,
            ),
            AddItemSheetActions({}, {}, {}, {}, {}, {}),
        )
    }
}
