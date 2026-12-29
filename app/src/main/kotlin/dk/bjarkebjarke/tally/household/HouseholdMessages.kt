package dk.bjarkebjarke.tally.household

import android.text.format.DateFormat
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.TallyTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

/**
 * While [text] is set, it is a snackbar. It is reported shown only when the snackbar is gone, so a turn of the phone
 * shows it again.
 */
@Composable
internal fun MessageSnackbar(
    snackbar: SnackbarHostState,
    text: String?,
    markShown: () -> Unit,
    attempt: Int,
) {
    val reportShown by rememberUpdatedState(markShown)
    LaunchedEffect(text, attempt) {
        if (text != null) {
            snackbar.showSnackbar(text, duration = SnackbarDuration.Long)
            reportShown()
        }
    }
}

/** The create form's message, under its button. */
@Composable
internal fun Message(
    message: HouseholdMessage,
    limitResetsAt: Long?,
) {
    Text(
        messageText(message, limitResetsAt),
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
    )
}

@Composable
internal fun messageText(
    message: HouseholdMessage,
    limitResetsAt: Long?,
): String =
    if (message == HouseholdMessage.InviteLimitReached && limitResetsAt != null) {
        val time = DateFormat.getTimeFormat(LocalContext.current).format(Date(limitResetsAt))
        // The window runs 24 hours from its first invite, so its end is often tomorrow.
        val tomorrow = dateOf(limitResetsAt) == LocalDate.now().plusDays(1)
        val text = if (tomorrow) R.string.household_invite_limit_tomorrow else R.string.household_invite_limit
        stringResource(text, time)
    } else {
        stringResource(message.text())
    }

private fun HouseholdMessage.text(): Int =
    when (this) {
        HouseholdMessage.NeedsConnection -> R.string.needs_connection
        HouseholdMessage.CreateFailed -> R.string.household_create_failed
        HouseholdMessage.AlreadyInHousehold -> R.string.household_already
        HouseholdMessage.InviteFailed -> R.string.household_invite_failed
        HouseholdMessage.InviteRefused -> R.string.household_invite_refused
        HouseholdMessage.InviteLimitReached -> R.string.household_invite_limit_unknown
        HouseholdMessage.RevokeFailed -> R.string.household_revoke_failed
        HouseholdMessage.TransferFirst -> R.string.household_transfer_first
        HouseholdMessage.ManageFailed -> R.string.household_manage_failed
        HouseholdMessage.OutOfStorage -> R.string.open_list_out_of_storage
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun MessagePreview() {
    TallyTheme {
        Surface { Message(HouseholdMessage.CreateFailed, null) }
    }
}

private fun dateOf(epochMs: Long): LocalDate =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()
