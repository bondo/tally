package dk.bjarkebjarke.tally.totp

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme

/**
 * The question before two-step verification goes off (AUTH-09.4), a dialog over Account. "Turn off" waits while
 * Firebase works; one error line says what went wrong, and a missing recent sign-in is answered with [onSignInAgain].
 */
@Composable
fun TotpTurnOffDialog(
    state: TotpTurnOffUiState,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    onSignInAgain: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!state.busy) onCancel() },
        modifier = Modifier.testTag(TOTP_TURN_OFF_TAG),
        title = { Text(stringResource(R.string.totp_off_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.totp_off_text))
                state.error?.let {
                    Text(
                        stringResource(it.text()),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (it == TotpTurnOffError.RecentLoginRequired) SignInAgainButton(onSignInAgain)
                }
            }
        },
        dismissButton = { TextButton(onCancel, enabled = !state.busy) { Text(stringResource(R.string.totp_cancel)) } },
        confirmButton = {
            TextButton(onConfirm, enabled = !state.busy) {
                Text(stringResource(R.string.totp_off_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

/** The answer to a missing recent sign-in: sign out, and sign in again (AUTH-09.1, AUTH-09.4). */
@Composable
internal fun SignInAgainButton(onClick: () -> Unit) {
    TextButton(onClick, Modifier.testTag(TOTP_SIGN_IN_AGAIN_TAG)) { Text(stringResource(R.string.totp_sign_in_again)) }
}

@StringRes
private fun TotpTurnOffError.text(): Int =
    when (this) {
        TotpTurnOffError.TooManyAttempts -> R.string.email_signin_too_many
        TotpTurnOffError.NeedsConnection -> R.string.needs_connection
        TotpTurnOffError.RecentLoginRequired -> R.string.totp_recent_login_required
        TotpTurnOffError.Failed -> R.string.totp_off_failed
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun TotpTurnOffDialogPreview() {
    TallyTheme {
        TotpTurnOffDialog(
            TotpTurnOffUiState(offered = true, on = true, error = TotpTurnOffError.RecentLoginRequired),
            {},
            {},
            {},
        )
    }
}
