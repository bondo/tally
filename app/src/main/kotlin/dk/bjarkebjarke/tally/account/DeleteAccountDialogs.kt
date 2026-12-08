package dk.bjarkebjarke.tally.account

import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable

/** Stub until M1-32.6's implementation commit: the dialogs of [state]. */
@Composable
fun DeleteAccountDialogs(
    state: DeleteAccountUiState,
    actions: DeleteAccountActions,
) {
    if (state.step != DeleteAccountStep.None) AlertDialog(onDismissRequest = actions.onCancel, confirmButton = {})
}
