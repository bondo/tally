package dk.bjarkebjarke.tally.openlist

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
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

const val SHARE_LIST_DIALOG_TAG = "share_list_dialog"

/**
 * The share or stop-sharing confirmation while [model] holds an ask for the list [id] (VIS-02, VIS-04), and the
 * message of a confirm that changed nothing, shown once in [snackbar] (wireframe 33).
 */
@Composable
fun ShareListRoute(
    model: ShareListViewModel,
    id: String,
    snackbar: SnackbarHostState,
    changingConfigurations: () -> Boolean = rememberConfigurationChange(),
) {
    ClosedWithList(id, changingConfigurations, model::closed)
    val state = model.uiState.collectAsStateWithLifecycle().value
    val needsConnection = stringResource(R.string.needs_connection)
    val offline = state.needsConnection && model.messageIsFor(id)
    LaunchedEffect(offline) {
        if (offline) {
            // Shown or cut short by leaving the list, the message is spent: it must not come back on the next list.
            try {
                snackbar.showSnackbar(needsConnection)
            } finally {
                model.messageShown()
            }
        }
    }
    SideEffect(id) { model.opened(id) }
    val away = model.failedAway.collectAsStateWithLifecycle().value
    val failure =
        model.changing
            .collectAsStateWithLifecycle()
            .value.failed
            .firstOrNull { it.listId == id && it !in away }
    val couldNotChange = stringResource(R.string.share_list_failed)
    LaunchedEffect(failure) {
        if (failure == null) return@LaunchedEffect
        snackbar.showSnackbar(couldNotChange)
        model.told(failure) // cut short by leaving the list, the home says it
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
        modifier = Modifier.testTag(SHARE_LIST_DIALOG_TAG),
        icon = { Icon(painterResource(if (share) R.drawable.ic_group else R.drawable.ic_lock), null) },
        title = {
            val title =
                when {
                    !share -> stringResource(R.string.stop_sharing_title)
                    ask.household.isBlank() -> stringResource(R.string.share_list_title_unnamed)
                    else -> stringResource(R.string.share_list_title, ask.household)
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

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ShareListDialogPreview() {
    TallyTheme {
        ShareListDialog(ShareAsk(ShareKind.Share, "Nordvej 12"), onConfirm = {}, onCancel = {})
    }
}
