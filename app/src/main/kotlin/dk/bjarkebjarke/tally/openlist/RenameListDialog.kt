package dk.bjarkebjarke.tally.openlist

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.rememberConfigurationChange

const val RENAME_LIST_DIALOG_TAG = "rename_list_dialog"

/** The dialog while [model] holds a draft for the list [id] (LIST-03); a draft for another list shows nothing. */
@Composable
fun RenameListRoute(
    model: RenameListViewModel,
    id: String,
    changingConfigurations: () -> Boolean = rememberConfigurationChange(),
) {
    ClosedWithList(id, changingConfigurations, model::closed)
    val draft = model.uiState.collectAsStateWithLifecycle().value ?: return
    if (!model.isFor(id)) return
    RenameListDialog(draft, RenameListActions(model::nameChanged, model::rename, model::cancel))
}

/** LIST-03 (wireframe 04, name only): the name with its field error, filled with the current name. */
@Composable
internal fun RenameListDialog(
    draft: RenameDraft,
    actions: RenameListActions,
) {
    val focus = remember { FocusRequester() }
    DisposableEffect(Unit) {
        focus.requestFocus()
        onDispose {}
    }
    AlertDialog(
        onDismissRequest = actions.onCancel,
        modifier = Modifier.testTag(RENAME_LIST_DIALOG_TAG),
        title = { Text(stringResource(R.string.open_list_rename), Modifier.semantics { heading() }) },
        text = {
            OutlinedTextField(
                draft.name,
                actions.onName,
                Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text(stringResource(R.string.new_list_name)) },
                isError = draft.error != null,
                supportingText =
                    draft.error?.let {
                        {
                            Text(
                                stringResource(
                                    when (it) {
                                        NameError.Empty -> R.string.new_list_name_empty
                                        NameError.TooLong -> R.string.new_list_name_long
                                    },
                                ),
                            )
                        }
                    },
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { actions.onRename() }),
            )
        },
        dismissButton = { TextButton(actions.onCancel) { Text(stringResource(R.string.new_list_cancel)) } },
        confirmButton = { TextButton(actions.onRename) { Text(stringResource(R.string.rename_list_confirm)) } },
    )
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun RenameListDialogPreview() {
    TallyTheme {
        RenameListDialog(RenameDraft("", NameError.Empty), RenameListActions({}, {}, {}))
    }
}
