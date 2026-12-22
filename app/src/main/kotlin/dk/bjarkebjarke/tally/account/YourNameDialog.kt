package dk.bjarkebjarke.tally.account

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.NameError

const val YOUR_NAME_DIALOG_TAG = "your_name_dialog"

/**
 * Account's "Your name" row (wireframe 18): the saved name under the title; touching it opens wireframe 43. Until the
 * name is read there is nothing to edit, so the row waits.
 */
@Composable
internal fun YourNameRow(
    saved: String?,
    onEdit: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = saved != null, role = Role.Button, onClick = onEdit)
            .heightIn(min = Sizes.listRowMin)
            .padding(horizontal = Sizes.screenGutter, vertical = Spacing.s),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            stringResource(R.string.account_your_name),
            color = colors.onSurface,
            style = MaterialTheme.typography.bodyLarge,
        )
        saved?.let { Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
    }
}

/**
 * Wireframe 43 (AUTH-12): the name field with create account's errors (wireframe 26), and why the last "Save" did not
 * close the dialog. While a rename runs the field is read-only and "Save" and the keyboard's Done wait.
 */
@Composable
internal fun YourNameDialog(
    edit: NameEdit,
    actions: YourNameActions,
) {
    val save = { if (!edit.saving) actions.onSave() }
    AlertDialog(
        onDismissRequest = actions.onCancel,
        modifier = Modifier.testTag(YOUR_NAME_DIALOG_TAG),
        title = { Text(stringResource(R.string.edit_name_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlinedTextField(
                    edit.name,
                    actions.onName,
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.create_account_name)) },
                    isError = edit.error != null,
                    supportingText = edit.error?.let { { Text(stringResource(it.text())) } },
                    readOnly = edit.saving,
                    singleLine = true,
                    keyboardOptions =
                        KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                )
                edit.message?.let {
                    Text(
                        stringResource(it.text()),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        dismissButton = { TextButton(actions.onCancel) { Text(stringResource(R.string.edit_name_cancel)) } },
        confirmButton = {
            TextButton(save, enabled = !edit.saving) { Text(stringResource(R.string.edit_name_save)) }
        },
    )
}

@StringRes
private fun NameError.text(): Int =
    when (this) {
        NameError.Empty -> R.string.create_account_name_empty
        NameError.TooLong -> R.string.create_account_name_long
    }

@StringRes
private fun NameEditMessage.text(): Int =
    when (this) {
        NameEditMessage.NeedsConnection -> R.string.needs_connection
        NameEditMessage.Failed -> R.string.edit_name_failed
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun YourNameRowPreview() {
    TallyTheme {
        Surface {
            YourNameRow("Anna", onEdit = {})
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun YourNameDialogPreview() {
    TallyTheme {
        YourNameDialog(NameEdit("Anna"), YourNameActions({}, {}, {}, {}))
    }
}
