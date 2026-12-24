package dk.bjarkebjarke.tally.signin

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.TooManyAttemptsCard
import dk.bjarkebjarke.tally.submitOnDone

const val SEND_LINK_BUTTON_TAG = "reset_password_send_button"

/** What typing and "Send link" do. */
data class ResetPasswordEdits(
    val onEmail: (String) -> Unit,
    val onSend: () -> Unit,
)

/** The reset password screen: [viewModel]'s state on the stateless [ResetPasswordScreen]. */
@Composable
fun ResetPasswordRoute(
    viewModel: ResetPasswordViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    OnOpened(viewModel::opened)
    ResetPasswordScreen(state, onBack, ResetPasswordEdits(viewModel::emailChanged, viewModel::sendLink), modifier)
}

/**
 * AUTH-08, wireframe 28: an email field, "Send link", and then the same message whether or not an account exists
 * (AUTH-10). Errors replace the message and show under the button; "Too many attempts" is a card there and disables
 * "Send link" (wireframe 25).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResetPasswordScreen(
    state: ResetPasswordUiState,
    onBack: () -> Unit,
    edits: ResetPasswordEdits,
    modifier: Modifier = Modifier,
) {
    val canSend = !state.busy && state.error != ResetPasswordError.TooManyAttempts
    Scaffold(
        modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.reset_title), Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.account_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .padding(horizontal = Sizes.screenGutter)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Text(stringResource(R.string.reset_intro), style = MaterialTheme.typography.bodyLarge)
            val invalidEmail = state.error == ResetPasswordError.InvalidEmail
            val emailError = stringResource(R.string.reset_invalid_email)
            OutlinedTextField(
                state.email,
                edits.onEmail,
                Modifier.fillMaxWidth().semantics { if (invalidEmail) error(emailError) },
                label = { Text(stringResource(R.string.auth_email)) },
                isError = state.error == ResetPasswordError.InvalidEmail,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                keyboardActions =
                    submitOnDone(canSend, edits.onSend),
            )
            Button(
                edits.onSend,
                Modifier.fillMaxWidth().padding(vertical = Spacing.s).testTag(SEND_LINK_BUTTON_TAG),
                enabled = canSend,
            ) { Text(stringResource(R.string.reset_send)) }
            ErrorLine(state.error)
            if (state.sent) SentCard()
        }
    }
}

/** The one error, or the too-many-attempts card; nothing when there is none. */
@Composable
private fun ErrorLine(error: ResetPasswordError?) {
    if (error == null) return
    if (error == ResetPasswordError.TooManyAttempts) {
        TooManyAttemptsCard()
        return
    }
    Text(
        stringResource(error.text()),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun SentCard() {
    Surface(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            Modifier.padding(Spacing.l),
            horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_mail), null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(
                stringResource(R.string.reset_sent),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@StringRes
private fun ResetPasswordError.text(): Int =
    when (this) {
        ResetPasswordError.InvalidEmail -> R.string.reset_invalid_email
        ResetPasswordError.TooManyAttempts -> R.string.email_signin_too_many
        ResetPasswordError.NeedsConnection -> R.string.needs_connection
        ResetPasswordError.Failed -> R.string.reset_failed
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ResetPasswordScreenPreview() {
    TallyTheme {
        ResetPasswordScreen(
            ResetPasswordUiState(email = "sam@example.com", sent = true),
            {},
            ResetPasswordEdits({}, {}),
        )
    }
}
