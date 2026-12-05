package dk.bjarkebjarke.tally.account

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme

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
    LaunchedEffect(state.changed) {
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
 * show/hide button, the 12-character hint under the new one (OQ-26), and "Change password". The field errors and the
 * one error under the form ("This needs a connection", SYNC-03) are M1-22.5.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangePasswordScreen(
    state: ChangePasswordUiState,
    onBack: () -> Unit,
    edits: ChangePasswordEdits,
    modifier: Modifier = Modifier,
) {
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
            Fields(state, edits)
            Button(
                edits.onChange,
                Modifier.fillMaxWidth().padding(top = Spacing.l).testTag(CHANGE_PASSWORD_BUTTON_TAG),
                enabled = !state.busy,
            ) { Text(stringResource(R.string.change_password_button)) }
        }
    }
}

/** The note and the two password fields with the hint. */
@Composable
private fun Fields(
    state: ChangePasswordUiState,
    edits: ChangePasswordEdits,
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
            Shown(state.currentVisible, edits.onToggleCurrent),
            null,
            ImeAction.Next,
        )
        PasswordField(
            state.newPassword,
            edits.onNew,
            R.string.change_password_new,
            Shown(state.newVisible, edits.onToggleNew),
            R.string.change_password_rule,
            ImeAction.Done,
        )
    }
}

/** Whether a password field shows its text, and what its show/hide button does (P12, #198 item 6). */
private data class Shown(
    val visible: Boolean,
    val onToggle: () -> Unit,
)

/** A password field with its label, show/hide button and the [hint] under it. */
@Composable
private fun PasswordField(
    value: String,
    onChange: (String) -> Unit,
    @StringRes label: Int,
    shown: Shown,
    @StringRes hint: Int?,
    imeAction: ImeAction,
) {
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) },
        trailingIcon = {
            IconButton(shown.onToggle) {
                Icon(
                    painterResource(if (shown.visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                    stringResource(if (shown.visible) R.string.auth_hide_password else R.string.auth_show_password),
                )
            }
        },
        supportingText = hint?.let { { Text(stringResource(it)) } },
        singleLine = true,
        visualTransformation = if (shown.visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
    )
}

@Preview(locale = "da")
@PreviewLightDark
@Composable
private fun ChangePasswordScreenPreview() {
    TallyTheme {
        ChangePasswordScreen(
            ChangePasswordUiState(currentPassword = "old password", newPassword = "new password"),
            {},
            ChangePasswordEdits({}, {}, {}, {}, {}),
        )
    }
}
