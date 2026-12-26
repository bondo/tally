package dk.bjarkebjarke.tally.home

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.list.ListKind
import dk.bjarkebjarke.tally.rememberOneLineField

const val CREATE_LIST_DIALOG_TAG = "create_list_dialog"

/** The dialog while [model] holds a draft; [openCreated] gets the list it created (LIST-02). */
@Composable
fun CreateListRoute(
    model: CreateListViewModel,
    openCreated: (CreatedList) -> Unit,
) {
    val created = model.created.collectAsStateWithLifecycle().value
    SideEffect {
        if (created != null) {
            openCreated(created)
            model.createdShown()
        }
    }
    val draft = model.uiState.collectAsStateWithLifecycle().value ?: return
    CreateListDialog(
        draft,
        CreateListActions(
            onName = model::nameChanged,
            onKind = model::kindChosen,
            onCreate = model::create,
            onCancel = model::cancel,
        ),
    )
}

/** Wireframe 04 (LIST-02): the name with its field error, and the type chosen once (it cannot change later). */
@Composable
internal fun CreateListDialog(
    draft: CreateListDraft,
    actions: CreateListActions,
) {
    val focus = remember { FocusRequester() }
    DisposableEffect(Unit) {
        focus.requestFocus()
        onDispose {}
    }
    val error = draft.error?.let { stringResource(it.text()) }
    AlertDialog(
        onDismissRequest = actions.onCancel,
        modifier = Modifier.testTag(CREATE_LIST_DIALOG_TAG),
        title = { Text(stringResource(R.string.new_list_title), Modifier.semantics { heading() }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(Spacing.s)) {
                val field = rememberOneLineField(draft.name, actions.onName)
                OutlinedTextField(
                    field.value,
                    field.onValueChange,
                    Modifier.fillMaxWidth().focusRequester(focus).semantics { error?.let { error(it) } },
                    label = { Text(stringResource(R.string.new_list_name)) },
                    isError = draft.error != null,
                    supportingText = error?.let { { Text(it) } },
                    singleLine = true,
                    keyboardOptions =
                        KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { actions.onCreate() }),
                )
                Text(stringResource(R.string.new_list_type), style = MaterialTheme.typography.labelLarge)
                Column(Modifier.selectableGroup()) {
                    TypeChoice(
                        draft.kind == ListKind.PLAIN,
                        R.string.new_list_plain,
                        R.string.new_list_plain_note,
                    ) { actions.onKind(ListKind.PLAIN) }
                    TypeChoice(
                        draft.kind == ListKind.COLLECTION,
                        R.string.new_list_collection,
                        R.string.new_list_collection_note,
                    ) { actions.onKind(ListKind.COLLECTION) }
                }
                Text(
                    stringResource(R.string.new_list_type_fixed),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        dismissButton = { TextButton(actions.onCancel) { Text(stringResource(R.string.new_list_cancel)) } },
        confirmButton = { TextButton(actions.onCreate) { Text(stringResource(R.string.new_list_create)) } },
    )
}

@Composable
private fun TypeChoice(
    selected: Boolean,
    @StringRes title: Int,
    @StringRes note: Int,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.listRowMin)
            .selectable(selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Column {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(note),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@StringRes
private fun NameError.text(): Int =
    when (this) {
        NameError.Empty -> R.string.new_list_name_empty
        NameError.TooLong -> R.string.new_list_name_long
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun CreateListDialogPreview() {
    val draft = CreateListDraft("Christmas mobiles", ListKind.COLLECTION, error = null)
    TallyTheme {
        CreateListDialog(draft, CreateListActions({}, {}, {}, {}))
    }
}
