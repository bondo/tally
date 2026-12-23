package dk.bjarkebjarke.tally.signin

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.BuildConfig
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.submitOnDone

const val SIGN_IN_BUTTON_TAG = "email_signin_button"

/** M2-42: the startup measurement (M2-43) types into these with uiautomator (ScriptTagsTest fixes them). */
const val EMAIL_FIELD_TAG = "email_signin_email"
const val PASSWORD_FIELD_TAG = "email_signin_password"

/** What the email screen's links and back arrow do; a null link is not shown (create, reset: M1-136, M1-135). */
data class EmailSignInActions(
    val onBack: () -> Unit,
    val onForgotPassword: (() -> Unit)? = null,
    val onCreateAccount: (() -> Unit)? = null,
)

/**
 * The email sign-in screen: [viewModel]'s state on the stateless [EmailSignInScreen]. [googleEnabled]: the
 * failed-sign-in text adds "If you signed up with Google, use Continue with Google." only while Google sign-in is on
 * (M1-86).
 */
@Composable
fun EmailSignInRoute(
    viewModel: EmailSignInViewModel,
    actions: EmailSignInActions,
    modifier: Modifier = Modifier,
    googleEnabled: Boolean = BuildConfig.GOOGLE_SIGN_IN_ENABLED,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    OnOpened(viewModel::opened)
    EmailSignInScreen(
        state,
        actions,
        EmailSignInEdits(
            viewModel::emailChanged,
            viewModel::passwordChanged,
            viewModel::togglePasswordVisible,
            viewModel::signIn,
        ),
        modifier,
        googleEnabled,
    )
}

/** What typing, the show button and "Sign in" do. */
data class EmailSignInEdits(
    val onEmail: (String) -> Unit,
    val onPassword: (String) -> Unit,
    val onTogglePassword: () -> Unit,
    val onSignIn: () -> Unit,
)

/**
 * AUTH-07, wireframes 24 and 25: email, password with a show/hide button, one error under the form, "Sign in", and
 * the links to reset and create. "Too many attempts" is a card that replaces the error and disables "Sign in".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmailSignInScreen(
    state: EmailSignInUiState,
    actions: EmailSignInActions,
    edits: EmailSignInEdits,
    modifier: Modifier = Modifier,
    googleEnabled: Boolean = BuildConfig.GOOGLE_SIGN_IN_ENABLED,
) {
    val canSignIn = !state.busy && state.error != EmailSignInError.TooManyAttempts
    Scaffold(
        modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.email_signin_title), Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(actions.onBack) {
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
            OutlinedTextField(
                state.email,
                edits.onEmail,
                Modifier.fillMaxWidth().testTag(EMAIL_FIELD_TAG),
                label = { Text(stringResource(R.string.auth_email)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            )
            PasswordField(
                state.password,
                edits.onPassword,
                state.passwordVisible,
                edits.onTogglePassword,
                state.error == EmailSignInError.WrongEmailOrPassword,
                state.error?.let { stringResource(it.text(googleEnabled)) },
                submitOnDone(canSignIn, edits.onSignIn),
                modifier = Modifier.testTag(PASSWORD_FIELD_TAG),
            )
            ErrorLine(state.error, googleEnabled)
            Button(
                edits.onSignIn,
                Modifier.fillMaxWidth().padding(top = Spacing.l).testTag(SIGN_IN_BUTTON_TAG),
                enabled = canSignIn,
            ) { Text(stringResource(R.string.email_signin_button)) }
            Links(actions)
        }
    }
}

/**
 * A password field with the show/hide button (P12, #198 item 6); [isError] marks it and [errorText] is its error
 * semantics (what TalkBack says, not Material's "Invalid input"), the line below shows the same text.
 */
@Composable
internal fun PasswordField(
    value: String,
    onChange: (String) -> Unit,
    visible: Boolean,
    onToggle: () -> Unit,
    isError: Boolean,
    errorText: String?,
    keyboardActions: KeyboardActions,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value,
        onChange,
        modifier.fillMaxWidth().semantics { if (isError && errorText != null) error(errorText) },
        label = { Text(stringResource(R.string.auth_password)) },
        trailingIcon = {
            IconButton(onToggle) {
                Icon(
                    painterResource(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                    stringResource(if (visible) R.string.auth_hide_password else R.string.auth_show_password),
                )
            }
        },
        isError = isError,
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = keyboardActions,
    )
}

/** The one error (wireframe 24) or the too-many-attempts card (25); nothing when there is none. */
@Composable
private fun ErrorLine(
    error: EmailSignInError?,
    googleEnabled: Boolean,
) {
    if (error == null) return
    when (error) {
        EmailSignInError.TooManyAttempts -> {
            Surface(
                Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.medium,
            ) {
                Row(
                    Modifier.padding(Spacing.l),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_timer), null, tint = MaterialTheme.colorScheme.onErrorContainer)
                    Text(
                        stringResource(R.string.email_signin_too_many),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        else -> {
            Text(
                stringResource(error.text(googleEnabled)),
                Modifier.padding(start = Spacing.l).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Links(actions: EmailSignInActions) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        actions.onForgotPassword?.let { TextButton(it) { Text(stringResource(R.string.email_signin_forgot)) } }
        actions.onCreateAccount?.let {
            // A FlowRow: at a large font the button moves under the label instead of breaking mid-word (M1-141).
            FlowRow(
                horizontalArrangement = Arrangement.Center,
                verticalArrangement = Arrangement.Center,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.email_signin_no_account),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(it) { Text(stringResource(R.string.email_signin_create)) }
            }
        }
    }
}

@StringRes
private fun EmailSignInError.text(googleEnabled: Boolean): Int =
    when (this) {
        EmailSignInError.WrongEmailOrPassword -> {
            if (googleEnabled) R.string.email_signin_wrong_google else R.string.email_signin_wrong
        }

        EmailSignInError.NeedsConnection -> {
            R.string.needs_connection
        }

        EmailSignInError.TooManyAttempts -> {
            R.string.email_signin_too_many
        }

        EmailSignInError.Failed -> {
            R.string.signin_failed
        }
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun EmailSignInScreenPreview() {
    TallyTheme {
        EmailSignInScreen(
            EmailSignInUiState(
                email = "sam@example.com",
                password = "secret",
                error = EmailSignInError.WrongEmailOrPassword,
            ),
            EmailSignInActions({}, {}, {}),
            EmailSignInEdits({}, {}, {}, {}),
            googleEnabled = true,
        )
    }
}
