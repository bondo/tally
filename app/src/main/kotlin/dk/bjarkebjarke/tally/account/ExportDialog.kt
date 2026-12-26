package dk.bjarkebjarke.tally.account

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.window.DialogProperties
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.export.ExportFormat
import kotlinx.coroutines.launch

const val EXPORT_DIALOG_TAG = "export_dialog"

/**
 * The JSON or CSV choice, in the style of wireframe 18's dialogs; Cancel and a tap outside close it. Then the reading
 * dialog, which Cancel and Back close and a tap outside does not.
 */
@Composable
internal fun ExportDialog(
    state: ExportUiState,
    actions: ExportActions,
) {
    if (state.choosing) {
        AlertDialog(
            onDismissRequest = actions.onCancel,
            modifier = Modifier.testTag(EXPORT_DIALOG_TAG),
            title = { Text(stringResource(R.string.export_title)) },
            text = {
                Column {
                    TextButton({ actions.onChoose(ExportFormat.Json) }) { Text(stringResource(R.string.export_json)) }
                    TextButton({ actions.onChoose(ExportFormat.Csv) }) { Text(stringResource(R.string.export_csv)) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(actions.onCancel) { Text(stringResource(R.string.export_cancel)) } },
        )
    }
    if (state.working) {
        AlertDialog(
            onDismissRequest = actions.onCancel,
            // Cancel and Back stop the read; a stray tap beside the dialog does not.
            properties = DialogProperties(dismissOnClickOutside = false),
            text = { Text(stringResource(R.string.export_working)) },
            confirmButton = {},
            dismissButton = { TextButton(actions.onCancel) { Text(stringResource(R.string.export_cancel)) } },
        )
    }
}

@StringRes
private fun text(message: ExportMessage): Int =
    when (message) {
        ExportMessage.NeedsConnection -> R.string.needs_connection
        ExportMessage.Failed -> R.string.export_failed
        ExportMessage.Saved -> R.string.export_saved
        ExportMessage.SaveFailed -> R.string.export_save_failed
    }

/** Says [message] once as a snackbar, reported shown at once. */
@Composable
internal fun ExportSnackbar(
    snackbar: SnackbarHostState,
    message: ExportMessage?,
    markShown: () -> Unit,
) {
    val shown = message?.let { stringResource(text(it)) }
    val scope = rememberCoroutineScope()
    val report by rememberUpdatedState(markShown)
    SideEffect(shown) {
        if (shown != null) {
            scope.launch { snackbar.showSnackbar(shown) }
            report()
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ExportDialogPreview() {
    TallyTheme {
        ExportDialog(ExportUiState(choosing = true), ExportActions({}, {}, {}, {}))
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ExportWorkingDialogPreview() {
    TallyTheme {
        ExportDialog(ExportUiState(working = true), ExportActions({}, {}, {}, {}))
    }
}
