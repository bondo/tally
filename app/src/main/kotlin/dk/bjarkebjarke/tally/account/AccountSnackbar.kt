package dk.bjarkebjarke.tally.account

import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import dk.bjarkebjarke.tally.R
import kotlinx.coroutines.launch

/** While [shown] is set, [text] is a snackbar, reported shown at once so it is said once (M1-22.3). */
@Composable
internal fun SnackbarMessage(
    snackbar: SnackbarHostState,
    shown: Boolean,
    @StringRes text: Int,
    markShown: () -> Unit,
) {
    val message = if (shown) stringResource(text) else null
    val scope = rememberCoroutineScope()
    val reportShown by rememberUpdatedState(markShown)
    SideEffect(message) {
        if (message != null) {
            scope.launch { snackbar.showSnackbar(message) }
            reportShown()
        }
    }
}

/** The messages of Account: each is said once, then reported shown. */
@Composable
internal fun AccountSnackbars(
    snackbar: SnackbarHostState,
    state: AccountUiState,
    actions: AccountActions,
    exporting: ExportUiState,
    exportActions: ExportActions,
) {
    SnackbarMessage(snackbar, state.failed, R.string.account_sign_out_failed, actions.onFailureShown)
    SnackbarMessage(snackbar, state.passwordChanged, R.string.account_password_changed, actions.onPasswordChangedShown)
    val message = state.twoStepMessage
    SnackbarMessage(
        snackbar,
        message == TwoStepMessage.On,
        R.string.account_two_step_is_on,
        actions.onTwoStepMessageShown,
    )
    SnackbarMessage(
        snackbar,
        message == TwoStepMessage.Off,
        R.string.account_two_step_is_off,
        actions.onTwoStepMessageShown,
    )
    ExportSnackbar(snackbar, exporting.message, exportActions.onMessageShown)
}
