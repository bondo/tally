package dk.bjarkebjarke.tally.totp

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.TooManyAttemptsCard
import dk.bjarkebjarke.tally.rememberConfigurationChange
import dk.bjarkebjarke.tally.submitOnDone

const val TOTP_WARNING_TAG = "totp_warning"
const val TOTP_SETUP_TITLE_TAG = "totp_setup_title"
const val TOTP_CODE_TAG = "totp_code"
const val TOTP_OPEN_APP_TAG = "totp_open_app"
const val TOTP_COPY_KEY_TAG = "totp_copy_key"
const val TOTP_TURN_ON_TAG = "totp_turn_on"
const val TOTP_TURN_OFF_TAG = "totp_turn_off"
const val TOTP_SIGN_IN_AGAIN_TAG = "totp_sign_in_again"

/** The six digits of a code; the field takes no more. */
private const val CODE_LENGTH = 6

/** What the warning's two buttons, "Open authenticator app", "Copy key", typing the code and "Turn on" do. */
data class TotpEnrolEdits(
    val onCancel: () -> Unit,
    val onContinue: () -> Unit,
    val onCode: (String) -> Unit,
    val onTurnOn: () -> Unit,
    /** A missing recent sign-in is answered by signing out, to sign in again (M2-49.5.3). */
    val onSignInAgain: () -> Unit = {},
    val onOpenApp: () -> Unit = {},
    val onCopyKey: () -> Unit = {},
)

/**
 * Turning two-step verification on (AUTH-09.1, AUTH-09.2): [viewModel]'s state on the stateless [TotpEnrolScreen].
 * [onDone] is called once when the factor is on, [onBack] when the warning is cancelled or the account is not offered
 * the step (AUTH-09.5: a Google account sees nothing), [onStartAgain] when nobody is signed in any more.
 */
@Composable
fun TotpEnrolRoute(
    viewModel: TotpEnrolViewModel,
    onBack: () -> Unit,
    onDone: () -> Unit,
    onStartAgain: () -> Unit,
    onSignInAgain: () -> Unit,
    modifier: Modifier = Modifier,
    changingConfigurations: () -> Boolean = rememberConfigurationChange(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // A configuration change recreates the route over the same model: the key already scanned stays (R1-02).
    val changing by rememberUpdatedState(changingConfigurations)
    DisposableEffect(viewModel) { onDispose { if (!changing()) viewModel.closed() } }
    SideEffect {
        if (state.done) {
            viewModel.doneShown()
            onDone()
        }
        if (state.closed || !state.offered) {
            viewModel.closedShown()
            onBack()
        }
        if (state.expired) {
            viewModel.expiredShown()
            onStartAgain()
        }
    }
    if (!state.offered) return
    val context = LocalContext.current
    TotpEnrolScreen(
        state,
        onBack,
        TotpEnrolEdits(
            viewModel::cancelled,
            viewModel::continueFromWarning,
            viewModel::codeChanged,
            viewModel::turnOn,
            onSignInAgain,
            onOpenApp = {
                viewModel.appOpened(openAuthenticatorApp(context, state.uri))
            },
            onCopyKey = { copyTotpKey(context, state.key) },
        ),
        modifier,
    )
}

/**
 * Wireframes 29 and 30. The warning is a dialog over Account's title; it asks nothing until "Continue". The setup step
 * is made for an authenticator app on the same phone (M2-168): the note, "Open authenticator app", "Copy key", then
 * the QR code and the key in groups of four for an app on another phone, what losing the phone costs, the code field
 * (a field error for a wrong or short code), one error line for the rest and "Turn on". On the setup step "Too many
 * attempts" is a card that replaces the line and disables "Turn on" (wireframe 25); the dialog keeps the line.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TotpEnrolScreen(
    state: TotpEnrolUiState,
    onBack: () -> Unit,
    edits: TotpEnrolEdits,
    modifier: Modifier = Modifier,
) {
    val setup = state.step == TotpEnrolStep.Setup
    Scaffold(
        modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(if (setup) R.string.totp_title else R.string.account_title),
                        Modifier.semantics { heading() }.then(
                            if (setup) Modifier.testTag(TOTP_SETUP_TITLE_TAG) else Modifier,
                        ),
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
        if (setup) SetupStep(state, edits, Modifier.padding(padding)) else WarningDialog(state, edits)
    }
}

@Composable
private fun WarningDialog(
    state: TotpEnrolUiState,
    edits: TotpEnrolEdits,
) {
    AlertDialog(
        onDismissRequest = { if (!state.busy) edits.onCancel() },
        modifier = Modifier.testTag(TOTP_WARNING_TAG),
        icon = { Icon(painterResource(R.drawable.ic_lock), null) },
        title = { Text(stringResource(R.string.totp_warning_title), textAlign = TextAlign.Center) },
        text = {
            // Scrolls: at a large font the consequence the warning states must still be reachable (R2-02).
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.totp_warning_text))
                ErrorLine(state.error)
                if (state.error == TotpEnrolError.RecentLoginRequired) SignInAgainButton(edits.onSignInAgain)
            }
        },
        dismissButton = {
            TextButton(edits.onCancel, enabled = !state.busy) { Text(stringResource(R.string.totp_cancel)) }
        },
        confirmButton = {
            TextButton(edits.onContinue, enabled = !state.busy) { Text(stringResource(R.string.totp_continue)) }
        },
    )
}

@Composable
private fun SetupStep(
    state: TotpEnrolUiState,
    edits: TotpEnrolEdits,
    modifier: Modifier = Modifier,
) {
    // This step draws the key and its QR code, and sends the user to another app to use them (M2-201).
    KeepOutOfRecents()
    val wrong = if (state.codeWrong) stringResource(R.string.totp_code_wrong) else null
    val canTurnOn = !state.busy && state.error != TotpEnrolError.TooManyAttempts
    Column(
        modifier.padding(horizontal = Sizes.screenGutter).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        if (state.startedOver) {
            Text(
                stringResource(R.string.totp_started_over),
                Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Note(R.string.totp_setup_note)
        SamePhoneButtons(state.noApp, edits)
        Note(R.string.totp_other_phone)
        QrCodeImage(state.uri, stringResource(R.string.totp_qr_description))
        Text(
            stringResource(R.string.totp_key_label),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        Text(state.key, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
        // Above the field, whose Done submits: it is read before finishing (M2-168).
        Note(R.string.totp_lose_phone)
        OutlinedTextField(
            state.code,
            { edits.onCode(it.filter(Char::isDigit).take(CODE_LENGTH)) },
            Modifier.fillMaxWidth().testTag(TOTP_CODE_TAG).semantics { wrong?.let { error(it) } },
            label = { Text(stringResource(R.string.totp_code_label)) },
            supportingText = wrong?.let { { Text(it) } },
            isError = wrong != null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            keyboardActions =
                submitOnDone(canTurnOn, edits.onTurnOn),
        )
        if (state.error == TotpEnrolError.TooManyAttempts) {
            TooManyAttemptsCard()
        } else {
            ErrorLine(state.error, Modifier.fillMaxWidth())
        }
        if (state.error == TotpEnrolError.RecentLoginRequired) SignInAgainButton(edits.onSignInAgain)
        Button(
            edits.onTurnOn,
            Modifier.fillMaxWidth().padding(top = Spacing.s).testTag(TOTP_TURN_ON_TAG),
            enabled = canTurnOn,
        ) { Text(stringResource(R.string.totp_turn_on)) }
    }
}

@Composable
private fun ColumnScope.SamePhoneButtons(
    noApp: Boolean,
    edits: TotpEnrolEdits,
) {
    Button(edits.onOpenApp, Modifier.fillMaxWidth().testTag(TOTP_OPEN_APP_TAG)) {
        Text(stringResource(R.string.totp_open_app))
    }
    if (noApp) {
        Text(
            stringResource(R.string.totp_no_app),
            Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    OutlinedButton(edits.onCopyKey, Modifier.fillMaxWidth().testTag(TOTP_COPY_KEY_TAG)) {
        Text(stringResource(R.string.totp_copy_key))
    }
}

@Composable
private fun Note(
    @StringRes text: Int,
) {
    Text(
        stringResource(text),
        Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** The one error that no field owns; a live region so TalkBack says it. */
@Composable
private fun ErrorLine(
    error: TotpEnrolError?,
    modifier: Modifier = Modifier,
) {
    error?.let {
        Text(
            stringResource(it.text()),
            modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@StringRes
private fun TotpEnrolError.text(): Int =
    when (this) {
        TotpEnrolError.TooManyAttempts -> R.string.email_signin_too_many
        TotpEnrolError.NeedsConnection -> R.string.needs_connection
        TotpEnrolError.RecentLoginRequired -> R.string.totp_recent_login_required
        TotpEnrolError.EnrollmentRefused -> R.string.totp_enrollment_refused
        TotpEnrolError.Failed -> R.string.totp_failed
    }

private val PREVIEW_SETUP =
    TotpEnrolUiState(
        step = TotpEnrolStep.Setup,
        uri = "otpauth://totp/Tally:sam@example.com?secret=JBSWY3DPEHPK3PXP&issuer=Tally",
        key = "JBSW Y3DP EHPK 3PXP",
        code = "4821",
        codeWrong = true,
    )

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun TotpEnrolWarningPreview() {
    TallyTheme { TotpEnrolScreen(TotpEnrolUiState(), {}, TotpEnrolEdits({}, {}, {}, {})) }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun TotpEnrolSetupPreview() {
    TallyTheme { TotpEnrolScreen(PREVIEW_SETUP, {}, TotpEnrolEdits({}, {}, {}, {})) }
}
