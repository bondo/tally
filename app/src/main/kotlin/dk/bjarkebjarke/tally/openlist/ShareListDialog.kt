package dk.bjarkebjarke.tally.openlist

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.R

/**
 * The share or stop-sharing confirmation while [model] holds an ask for the list [id] (VIS-02, VIS-04), and the
 * message of a confirm that changed nothing, shown once in [snackbar] (wireframe 33).
 */
@Composable
fun ShareListRoute(
    model: ShareListViewModel,
    id: String,
    snackbar: SnackbarHostState,
) {
    val state = model.uiState.collectAsStateWithLifecycle().value
    val text =
        when (state.message) {
            ShareMessage.NeedsConnection -> stringResource(R.string.needs_connection)
            ShareMessage.Failed -> stringResource(R.string.share_list_failed)
            null -> null
        }
    LaunchedEffect(text) {
        if (text != null) {
            snackbar.showSnackbar(text)
            model.messageShown()
        }
    }
    val ask = state.ask ?: return
    if (model.isFor(id)) ShareListDialog(ask, model::confirm, model::cancel)
}

/** Wireframe 12: names the household for a share; a stop says the list is private again. Cancel and confirm. */
@Composable
internal fun ShareListDialog(
    ask: ShareAsk,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val share = ask.kind == ShareKind.Share
    AlertDialog(
        onDismissRequest = onCancel,
        icon = { Icon(painterResource(if (share) R.drawable.ic_group else R.drawable.ic_lock), null) },
        title = {
            val title =
                if (share) {
                    stringResource(R.string.share_list_title, ask.household)
                } else {
                    stringResource(R.string.stop_sharing_title)
                }
            Text(title, Modifier.semantics { heading() })
        },
        text = { Text(stringResource(if (share) R.string.share_list_body else R.string.stop_sharing_body)) },
        dismissButton = { TextButton(onCancel) { Text(stringResource(R.string.share_list_cancel)) } },
        confirmButton = {
            TextButton(onConfirm) {
                Text(stringResource(if (share) R.string.share_list_confirm else R.string.stop_sharing_confirm))
            }
        },
    )
}
