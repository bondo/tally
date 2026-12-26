package dk.bjarkebjarke.tally.signin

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
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.PasswordTextField
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.TooManyAttemptsCard
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.passwordSubmitOnDone
import dk.bjarkebjarke.tally.rememberOneLineField

const val CREATE_ACCOUNT_BUTTON_TAG = "create_account_button"

// M2-64: the fields' tags, which the device test module (process death, rotation) finds them by as resource ids.
const val CREATE_ACCOUNT_NAME_TAG = "create_account_name_field"
const val CREATE_ACCOUNT_EMAIL_TAG = "create_account_email_field"
const val CREATE_ACCOUNT_PASSWORD_TAG = "create_account_password_field"

/** What typing, the show button and "Create account" do. */
data class CreateAccountEdits(
    val onName: (String) -> Unit,
    val onEmail: (String) -> Unit,
    val onPassword: (String) -> Unit,
    val onTogglePassword: () -> Unit,
    val onCreate: () -> Unit,
)

/** The create-account screen: [viewModel]'s state on the stateless [CreateAccountScreen]. */
@Composable
fun CreateAccountRoute(
    viewModel: CreateAccountViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    OnOpened(viewModel::opened)
    CreateAccountScreen(
        state,
        onBack,
        CreateAccountEdits(
            viewModel::nameChanged,
            viewModel::emailChanged,
            viewModel::passwordChanged,
            viewModel::togglePasswordVisible,
            viewModel::createAccount,
        ),
        modifier,
    )
}

/**
 * AUTH-05, wireframe 26: "Your name" with the note that the household sees it and never the email, email, password
 * with a show/hide button, a field error under the field that has one, and "Create account". The email field's error
 * never says whether the email has an account (AUTH-10). "Too many attempts" is a card that replaces the form error
 * and disables "Create account" (wireframe 25).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateAccountScreen(
    state: CreateAccountUiState,
    onBack: () -> Unit,
    edits: CreateAccountEdits,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.create_account_title), Modifier.semantics { heading() }) },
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
                edits.onCreate,
                Modifier.fillMaxWidth().padding(top = Spacing.l).testTag(CREATE_ACCOUNT_BUTTON_TAG),
                enabled = state.canCreate(),
            ) { Text(stringResource(R.string.create_account_button)) }
        }
    }
}

/** The three fields, each with the error line under it that applies (the name note stands in for none). */
@Composable
private fun Fields(
    state: CreateAccountUiState,
    edits: CreateAccountEdits,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Field(
            state.name,
            edits.onName,
            R.string.create_account_name,
            state.nameError?.text(),
            R.string.create_account_name_note,
            KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            KeyboardActions.Default,
            Modifier.testTag(CREATE_ACCOUNT_NAME_TAG),
            isName = true,
        )
        Field(
            state.email,
            edits.onEmail,
            R.string.auth_email,
            if (state.emailInvalid) R.string.create_account_email_invalid else null,
            null,
            KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            KeyboardActions.Default,
            Modifier.testTag(CREATE_ACCOUNT_EMAIL_TAG),
        )
        PasswordRow(state, edits)
        ErrorLine(state.error)
    }
}

/** The password field with its show/hide button and, when too short, the error line under it. */
@Composable
private fun PasswordRow(
    state: CreateAccountUiState,
    edits: CreateAccountEdits,
) {
    val error = if (state.passwordTooShort) stringResource(R.string.create_account_password_short) else null
    PasswordTextField(
        state.password,
        edits.onPassword,
        state.passwordVisible,
        ImeAction.Done,
        Modifier.testTag(CREATE_ACCOUNT_PASSWORD_TAG).semantics { error?.let { error(it) } },
        label = { Text(stringResource(R.string.auth_password)) },
        trailingIcon = visibilityToggle(state.passwordVisible, edits.onTogglePassword),
        supportingText = error?.let { { Text(it) } },
        isError = error != null,
        onKeyboardAction = passwordSubmitOnDone(state.canCreate(), edits.onCreate),
    )
}

private fun CreateAccountUiState.canCreate() = !busy && error != CreateAccountError.TooManyAttempts

/** The one error under the form, or the too-many-attempts card; nothing when there is none. */
@Composable
private fun ErrorLine(error: CreateAccountError?) {
    if (error == null) return
    if (error == CreateAccountError.TooManyAttempts) {
        TooManyAttemptsCard()
        return
    }
    Text(
        stringResource(error.text()),
        Modifier.padding(start = Spacing.l).semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
}

/** The show/hide button of the password field (P12, #198 item 6). */
private fun visibilityToggle(
    visible: Boolean,
    onToggle: () -> Unit,
): @Composable () -> Unit =
    {
        IconButton(onToggle) {
            Icon(
                painterResource(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                stringResource(if (visible) R.string.auth_hide_password else R.string.auth_show_password),
            )
        }
    }

/** A field with its label; the [error] line replaces the [note] under it. */
@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    @StringRes label: Int,
    @StringRes error: Int?,
    @StringRes note: Int?,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    modifier: Modifier = Modifier,
    isName: Boolean = false,
) {
    val field = rememberOneLineField(value, onChange, isName = isName)
    val supporting = error ?: note
    val errorText = error?.let { stringResource(it) }
    // The field's error semantics is the visible line, so TalkBack says it rather than Material's "Invalid input".
    OutlinedTextField(
        field.value,
        field.onValueChange,
        modifier.fillMaxWidth().semantics { errorText?.let { error(it) } },
        label = { Text(stringResource(label)) },
        supportingText = supporting?.let { { Text(stringResource(it)) } },
        isError = error != null,
        singleLine = true,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
    )
}

@StringRes
private fun NameError.text(): Int =
    when (this) {
        NameError.Empty -> R.string.create_account_name_empty
        NameError.TooLong -> R.string.create_account_name_long
    }

@StringRes
private fun CreateAccountError.text(): Int =
    when (this) {
        CreateAccountError.TooManyAttempts -> R.string.email_signin_too_many
        CreateAccountError.NeedsConnection -> R.string.needs_connection
        CreateAccountError.Failed -> R.string.create_account_failed
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun CreateAccountScreenPreview() {
    TallyTheme {
        CreateAccountScreen(
            CreateAccountUiState(
                name = "Kim Larsen",
                email = "kim@example.com",
                password = "short pass",
                passwordTooShort = true,
            ),
            {},
            CreateAccountEdits({}, {}, {}, {}, {}),
        )
    }
}
