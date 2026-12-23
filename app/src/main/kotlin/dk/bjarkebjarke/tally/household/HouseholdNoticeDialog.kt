package dk.bjarkebjarke.tally.household

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.start.HouseholdNotice

const val HOUSEHOLD_NOTICE_TAG = "household_notice"

/**
 * The HH-06 notice (wireframes 20 and 40): a dialog only its button closes. The body names the household when the app's
 * own copy had the name (P8), otherwise it is the text without it.
 */
@Composable
fun HouseholdNoticeDialog(
    notice: HouseholdNotice,
    onAcknowledge: () -> Unit,
) {
    val name = notice.householdName
    val title: Int
    val body: String
    when (notice) {
        is HouseholdNotice.Removed -> {
            title = R.string.gate_notice_removed
            body =
                if (name == null) {
                    stringResource(R.string.notice_removed_body)
                } else {
                    stringResource(R.string.notice_removed_body_named, name)
                }
        }

        is HouseholdNotice.HouseholdDeleted -> {
            title = R.string.gate_notice_deleted
            body =
                if (name == null) {
                    stringResource(R.string.notice_deleted_body)
                } else {
                    stringResource(R.string.notice_deleted_body_named, name)
                }
        }
    }
    AlertDialog(
        onDismissRequest = {},
        modifier = Modifier.testTag(HOUSEHOLD_NOTICE_TAG),
        confirmButton = { TextButton(onAcknowledge) { Text(stringResource(R.string.gate_notice_ok)) } },
        title = { Text(stringResource(title)) },
        text = { Text(body) },
    )
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun HouseholdNoticeDialogPreview() {
    TallyTheme {
        HouseholdNoticeDialog(HouseholdNotice.Removed("Nordvej 12"), onAcknowledge = {})
    }
}
