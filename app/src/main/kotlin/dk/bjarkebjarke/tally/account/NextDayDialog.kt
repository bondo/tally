package dk.bjarkebjarke.tally.account

import androidx.activity.compose.LocalActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.rememberConfigurationChange
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

const val DELETE_ACCOUNT_NEXT_DAY_TAG = "delete_account_next_day_dialog"

/**
 * Wireframe 52 (AUTH-04.5): the history of the own lists takes more than a day to delete. The one way on is out of the
 * app, so nobody makes a list that is then deleted. Its hosts also [CloseWhenLeft].
 */
@Composable
internal fun NextDayDialog() {
    val activity = LocalActivity.current
    AlertDialog(
        onDismissRequest = {},
        modifier = Modifier.testTag(DELETE_ACCOUNT_NEXT_DAY_TAG),
        icon = { Icon(painterResource(R.drawable.ic_delete_forever), null) },
        title = { Text(stringResource(R.string.delete_account_next_day_title), textAlign = TextAlign.Center) },
        text = { DialogText { Text(stringResource(R.string.delete_account_next_day_body)) } },
        confirmButton = {
            TextButton({ activity?.finish() }) { Text(stringResource(R.string.delete_account_close_app)) }
        },
    )
}

/**
 * Closes the app once it is left (not for a configuration change) with a deletion in [state] that [takesDays], also
 * when the deletion ends so only in the background. Each start goes on with the deletion; the app opened again on the
 * next day would else show [NextDayDialog] with no start. For a host that stays composed while the app is stopped.
 */
@Composable
internal fun <T> CloseWhenLeft(
    state: StateFlow<T>,
    takesDays: (T) -> Boolean,
) {
    val activity = LocalActivity.current
    val app = activity as? LifecycleOwner ?: LocalLifecycleOwner.current // not the navigation entry's, on Account
    val rotating = rememberConfigurationChange()
    val currentTakesDays by rememberUpdatedState(takesDays)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP, app) {
        if (currentTakesDays(state.value) && !rotating()) activity?.finish()
    }
    LaunchedEffect(state) {
        state.first { currentTakesDays(it) && !app.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        activity?.finish()
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun NextDayDialogPreview() {
    TallyTheme { NextDayDialog() }
}
