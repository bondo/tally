package dk.bjarkebjarke.tally.account

import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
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
    LaunchedEffect(message) {
        if (message != null) {
            scope.launch { snackbar.showSnackbar(message) }
            reportShown()
        }
    }
}
