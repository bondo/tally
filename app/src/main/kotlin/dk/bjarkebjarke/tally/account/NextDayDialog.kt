package dk.bjarkebjarke.tally.account

import androidx.activity.compose.LocalActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.rememberConfigurationChange

/**
 * Wireframe 52 (AUTH-04.5): the history of the own lists takes more than a day to delete. The one way on is out of the
 * app, so nobody makes a list that is then deleted. Each start goes on with the deletion, so the app is closed also
 * when it is left otherwise: opened the next day, it would else still show this.
 */
@Composable
internal fun NextDayDialog() {
    val activity = LocalActivity.current
    val rotating = rememberConfigurationChange()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (!rotating()) activity?.finish() }
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(painterResource(R.drawable.ic_delete_forever), null) },
        title = { Text(stringResource(R.string.delete_account_next_day_title)) },
        text = { DialogText { Text(stringResource(R.string.delete_account_next_day_body)) } },
        confirmButton = {
            TextButton({ activity?.finish() }) { Text(stringResource(R.string.delete_account_close_app)) }
        },
    )
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun NextDayDialogPreview() {
    TallyTheme { NextDayDialog() }
}
