package dk.bjarkebjarke.tally.signin

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.EmptyStateBubble
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import kotlinx.coroutines.launch

const val VERIFY_EMAIL_TAG = "verify_email"

/**
 * The check your email screen: [viewModel]'s state on the stateless [VerifyEmailScreen]. [email] overrides the
 * signed-in address, for the sign-up of an email that has an account with another password, where nobody is signed in
 * (R3-01);
 * [onSignedOut] runs when "Sign out" is tapped, before the sign-out itself.
 */
@Composable
fun VerifyEmailRoute(
    viewModel: VerifyEmailViewModel,
    modifier: Modifier = Modifier,
    email: String? = null,
    onSignedOut: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SideEffect(Unit) { viewModel.opened() }
    VerifyEmailScreen(
        if (email.isNullOrEmpty()) state else state.copy(email = email),
        VerifyEmailActions(
            viewModel::checkVerified,
            viewModel::sendAgain,
            {
                onSignedOut()
                viewModel.signOut()
            },
            viewModel::messageShown,
        ),
        modifier,
    )
}

/**
 * AUTH-06, AUTH-10, wireframe 27: the same text for every email, whether or not it has an account, but that an
 * email that could not be sent is said so (AUTH-06.9); the answers to "Continue" and "Send again" come as snackbars.
 */
@Composable
fun VerifyEmailScreen(
    state: VerifyEmailUiState,
    actions: VerifyEmailActions,
    modifier: Modifier = Modifier,
) {
    val snackbars = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    state.message?.let { message ->
        val text = stringResource(message.text())
        SideEffect(message) {
            // Spent at once, so the next answer (even the same one) shows too; the snackbar outlives this effect.
            snackbars.currentSnackbarData?.dismiss()
            scope.launch { snackbars.showSnackbar(text) }
            actions.onMessageShown()
        }
    }
    Scaffold(modifier.testTag(VERIFY_EMAIL_TAG), snackbarHost = { SnackbarHost(snackbars) }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                Modifier.padding(horizontal = Sizes.screenGutter).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                MailBadge()
                Text(
                    stringResource(R.string.verify_title),
                    Modifier.semantics { heading() },
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.headlineSmall,
                )
                SentLine(state)
                Text(
                    stringResource(R.string.verify_note),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(actions.onContinue, Modifier.fillMaxWidth().padding(top = Spacing.l), enabled = !state.busy) {
                    Text(stringResource(R.string.verify_continue))
                }
                OutlinedButton(actions.onSendAgain, Modifier.fillMaxWidth(), enabled = !state.busy) {
                    Text(stringResource(R.string.verify_send_again))
                }
                TextButton(actions.onSignOut, enabled = !state.busy) { Text(stringResource(R.string.account_sign_out)) }
            }
        }
    }
}

/** That a link was sent, or that the email could not be sent, read out when it appears (AUTH-06.9). */
@Composable
private fun SentLine(state: VerifyEmailUiState) {
    val text =
        when {
            state.emailUnsent -> stringResource(R.string.verify_body_unsent)
            state.email != null -> stringResource(R.string.verify_body, state.email)
            else -> stringResource(R.string.verify_body_no_email)
        }
    Text(
        text,
        if (state.emailUnsent) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyLarge,
    )
}

@Composable
private fun MailBadge() {
    Box(
        Modifier.size(EmptyStateBubble).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_mail),
            null,
            Modifier.size(Sizes.icon),
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@StringRes
private fun VerifyEmailMessage.text(): Int =
    when (this) {
        VerifyEmailMessage.NotVerifiedYet -> R.string.verify_not_verified
        VerifyEmailMessage.TryAgainLater -> R.string.verify_try_later
        VerifyEmailMessage.SentAgain -> R.string.verify_sent_again
        VerifyEmailMessage.NeedsConnection -> R.string.needs_connection
        VerifyEmailMessage.Failed -> R.string.reset_failed
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun VerifyEmailScreenPreview() {
    TallyTheme {
        VerifyEmailScreen(VerifyEmailUiState(email = "kim@example.com"), NoVerifyEmailActions)
    }
}
