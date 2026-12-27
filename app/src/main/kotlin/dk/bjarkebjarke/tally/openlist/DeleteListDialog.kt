package dk.bjarkebjarke.tally.openlist

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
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
 * Confirm deletes a private list (the flag is queued at once, also offline, M2.md L4) and leaves it through [onLeave].
 * A shared one is left as it goes from the phone's copy, or once it is deleted (LIST-04.3); when that needs a
 * connection, [snackbar] says so and it stays.
 * [isShared] is asked at the confirm, as the list can be shared while its dialog is open. [onSending]: true as the
 * delete of a shared list starts, false when it ended with the list still there.
 */
@Composable
fun DeleteListRoute(
    model: DeleteListViewModel,
    id: String,
    snackbar: SnackbarHostState,
    isShared: () -> Boolean,
    onSending: (Boolean) -> Unit,
    changingConfigurations: () -> Boolean = rememberConfigurationChange(),
    onLeave: () -> Unit,
) {
    ClosedWithList(id, changingConfigurations, model::closed)
    val ended = model.ended.collectAsStateWithLifecycle().value
    DeleteEndEffect(
        ended?.takeIf { it.listId == id },
        snackbar,
        onShow = model::endShown,
        onKeep = { onSending(false) },
        onLeave,
    )
    val ask = model.uiState.collectAsStateWithLifecycle().value ?: return
    if (!model.isFor(id)) return
    DeleteListDialog(
        ask,
        onConfirm = {
            val shared = isShared()
            if (shared) onSending(true)
            model.confirm(shared)
            if (!shared) onLeave()
        },
        onCancel = model::cancel,
    )
}

/** Acts once on [ended], what came of the delete of the shared list on screen; [onShow] once that is over. */
@Composable
private fun DeleteEndEffect(
    ended: DeleteEnded?,
    snackbar: SnackbarHostState,
    onShow: (DeleteEnded) -> Unit,
    onKeep: () -> Unit,
    onLeave: () -> Unit,
) {
    val needsConnection = stringResource(R.string.needs_connection)
    val shown by rememberUpdatedState(onShow)
    val keep by rememberUpdatedState(onKeep)
    val leave by rememberUpdatedState(onLeave)
    LaunchedEffect(ended) {
        if (ended == null) return@LaunchedEffect
        // Shown or cut short by leaving the list, the message is spent, as that of sharing is
        try {
            if (ended.end == DeleteEnd.Deleted) leave() else keep()
            if (ended.end == DeleteEnd.NeedsConnection) snackbar.showSnackbar(needsConnection)
        } finally {
            shown(ended)
        }
    }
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
