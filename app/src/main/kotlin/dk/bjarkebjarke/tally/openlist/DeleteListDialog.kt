package dk.bjarkebjarke.tally.openlist

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.rememberConfigurationChange

const val DELETE_LIST_DIALOG_TAG = "delete_list_dialog"

/**
 * The confirmation while [model] holds an ask for the list [id] (LIST-04); one for another list shows nothing.
 * Confirm deletes (the flag is queued at once, also offline, M2.md L4) and leaves the list through [onLeave].
 */
@Composable
fun DeleteListRoute(
    model: DeleteListViewModel,
    id: String,
    changingConfigurations: () -> Boolean = rememberConfigurationChange(),
    onLeave: () -> Unit,
) {
    ClosedWithList(id, changingConfigurations, model::closed)
    val ask = model.uiState.collectAsStateWithLifecycle().value ?: return
    if (!model.isFor(id)) return
    DeleteListDialog(
        ask,
        onConfirm = {
            model.confirm()
            onLeave()
        },
        onCancel = model::cancel,
    )
}

/** LIST-04 (wireframe 11): names the list and its number of items, Cancel and Delete. */
@Composable
internal fun DeleteListDialog(
    ask: DeleteAsk,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag(DELETE_LIST_DIALOG_TAG),
        icon = { Icon(painterResource(R.drawable.ic_delete), null) },
        title = { Text(stringResource(R.string.delete_list_title), Modifier.semantics { heading() }) },
        text = { Text(pluralStringResource(R.plurals.delete_list_body, ask.itemCount, ask.name, ask.itemCount)) },
        dismissButton = { TextButton(onCancel) { Text(stringResource(R.string.delete_list_cancel)) } },
        confirmButton = {
            TextButton(onConfirm) {
                Text(stringResource(R.string.delete_list_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

private const val PREVIEW_ITEM_COUNT = 12

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun DeleteListDialogPreview() {
    TallyTheme {
        DeleteListDialog(DeleteAsk("Christmas mobiles", PREVIEW_ITEM_COUNT), onConfirm = {}, onCancel = {})
    }
}
