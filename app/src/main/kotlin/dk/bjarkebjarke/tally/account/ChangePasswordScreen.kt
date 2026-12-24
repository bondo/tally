package dk.bjarkebjarke.tally.account

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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

const val CHANGE_PASSWORD_TITLE_TAG = "change_password_title"
const val CHANGE_PASSWORD_BUTTON_TAG = "change_password_button"

/** What typing, the two show buttons and "Change password" do. */
data class ChangePasswordEdits(
    val onCurrent: (String) -> Unit,
    val onNew: (String) -> Unit,
    val onToggleCurrent: () -> Unit,
    val onToggleNew: () -> Unit,
    val onChange: () -> Unit,
)

/**
 * The change password screen: [viewModel]'s state on the stateless [ChangePasswordScreen]. A changed password calls
 * [onDone] once (Account then says so, M1-22.3).
 */
@Composable
fun ChangePasswordRoute(
    viewModel: ChangePasswordViewModel,
    onBack: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val done by rememberUpdatedState(onDone)
    SideEffect(state.changed) {
        if (state.changed) {
            viewModel.changedShown()
            done()
        }
    }
    ChangePasswordScreen(
        state,
        onBack,
        ChangePasswordEdits(
            viewModel::currentPasswordChanged,
            viewModel::newPasswordChanged,
            viewModel::toggleCurrentVisible,
            viewModel::toggleNewVisible,
            viewModel::changePassword,
        ),
        modifier,
    )
}

/**
 * AUTH-11, wireframe 32: the note that the user signs in again first, the current and the new password, each with a
 * show/hide button, the 12-character hint under the new one (OQ-26), a field error under the field that has one, one
 * error under the form for the rest ("This needs a connection", SYNC-03), and "Change password". "Too many attempts" is
 * sign-in's card (wireframe 25) and disables "Change password" until a field is edited.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangePasswordScreen(
    state: ChangePasswordUiState,
    onBack: () -> Unit,
    edits: ChangePasswordEdits,
    modifier: Modifier = Modifier,
) {
    val canChange = !state.busy && state.error != ChangePasswordError.TooManyAttempts
    Scaffold(
        modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.change_password_title),
                        Modifier.semantics { heading() }.testTag(CHANGE_PASSWORD_TITLE_TAG),
                    )
                },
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
            Fields(state, edits, canChange)
            Button(
                edits.onChange,
                Modifier.fillMaxWidth().padding(top = Spacing.l).testTag(CHANGE_PASSWORD_BUTTON_TAG),
                enabled = canChange,
            ) { Text(stringResource(R.string.change_password_button)) }
        }
    }
}

/** The note, the two password fields with their hint and errors, and the error under the form. */
@Composable
private fun Fields(
    state: ChangePasswordUiState,
    edits: ChangePasswordEdits,
    canChange: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(
            stringResource(R.string.change_password_note),
            Modifier.padding(bottom = Spacing.s),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        PasswordField(
            state.currentPassword,
            edits.onCurrent,
            R.string.change_password_current,
            Shown(
                state.currentVisible,
                edits.onToggleCurrent,
                R.string.change_password_show_current,
                R.string.change_password_hide_current,
            ),
            if (state.currentWrong) R.string.change_password_wrong else null,
            null,
            ImeAction.Next,
            KeyboardActions.Default,
        )
        PasswordField(
            state.newPassword,
            edits.onNew,
            R.string.change_password_new,
            Shown(
                state.newVisible,
                edits.onToggleNew,
                R.string.change_password_show_new,
                R.string.change_password_hide_new,
            ),
            if (state.newTooShort) R.string.create_account_password_short else null,
            R.string.change_password_rule,
            ImeAction.Done,
            submitOnDone(canChange, edits.onChange),
        )
        ErrorLine(state.error)
    }
}

/** The error under the form: sign-in's card for too many attempts (wireframe 25), else a line. */
@Composable
private fun ErrorLine(error: ChangePasswordError?) {
    if (error == null) return
    if (error == ChangePasswordError.TooManyAttempts) {
        TooManyAttemptsCard()
    } else {
        Text(
            stringResource(error.text()),
            Modifier.padding(start = Spacing.l).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/**
 * Whether a password field shows its text, what its show/hide button does (P12, #198 item 6) and what TalkBack calls
 * the button: [show] and [hide] name the field, as two buttons both called "Show password" are not told apart.
 */
private data class Shown(
    val visible: Boolean,
    val onToggle: () -> Unit,
    @StringRes val show: Int,
    @StringRes val hide: Int,
)

/**
 * A password field with its label and show/hide button; the [error] line replaces the [hint] under it. The field's
 * error semantics is that line, so TalkBack says it rather than Material's "Invalid input". No live region: Material
 * merges the line into the field's node, where Compose never reads one.
 */
@Composable
private fun PasswordField(
    value: String,
    onChange: (String) -> Unit,
    @StringRes label: Int,
    shown: Shown,
    @StringRes error: Int?,
    @StringRes hint: Int?,
    imeAction: ImeAction,
    keyboardActions: KeyboardActions,
) {
    val supporting = error ?: hint
    val errorText = error?.let { stringResource(it) }
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth().semantics { errorText?.let { error(it) } },
        label = { Text(stringResource(label)) },
        trailingIcon = {
            IconButton(shown.onToggle) {
                Icon(
                    painterResource(if (shown.visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                    stringResource(if (shown.visible) shown.hide else shown.show),
                )
            }
        },
        supportingText = supporting?.let { { Text(stringResource(it)) } },
        isError = error != null,
        singleLine = true,
        visualTransformation = if (shown.visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        keyboardActions = keyboardActions,
    )
}

@StringRes
private fun ChangePasswordError.text(): Int =
    when (this) {
        ChangePasswordError.TooManyAttempts -> R.string.email_signin_too_many
        ChangePasswordError.NeedsConnection -> R.string.needs_connection
        ChangePasswordError.Failed -> R.string.change_password_failed
        ChangePasswordError.SecondFactorExpired -> R.string.second_factor_expired_change_password
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ChangePasswordScreenPreview() {
    TallyTheme {
        ChangePasswordScreen(
            ChangePasswordUiState(currentPassword = "old password", newPassword = "too short", newTooShort = true),
            {},
            ChangePasswordEdits({}, {}, {}, {}, {}),
        )
    }
}
