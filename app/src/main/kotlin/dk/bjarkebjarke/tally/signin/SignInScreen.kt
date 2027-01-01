package dk.bjarkebjarke.tally.signin

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.BuildConfig
import dk.bjarkebjarke.tally.OverhangMark
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.SignInButtonIconSize
import dk.bjarkebjarke.tally.SignInMarkSize
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.domain.session.SessionNote
import kotlinx.coroutines.launch

/** The sign-in step of the start gates: [viewModel]'s state on the stateless [SignInScreen]. */
@Composable
fun SignInRoute(
    viewModel: SignInViewModel,
    onEmail: () -> Unit,
    modifier: Modifier = Modifier,
    googleEnabled: Boolean = BuildConfig.GOOGLE_SIGN_IN_ENABLED,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sessionEnd by viewModel.sessionEnd.collectAsStateWithLifecycle()
    OnOpened(viewModel::opened)
    val email = {
        viewModel.emailChosen()
        onEmail()
    }
    val google = viewModel::continueWithGoogle
    SignInScreen(state, google, email, viewModel::messageShown, modifier, googleEnabled, sessionEnd)
}

/**
 * AUTH-01, wireframe 01: the app name, "Continue with Google" as the main button and "Use email and password" as the
 * second. No connection and a code step that ended are a line above the buttons; the other messages (no Google account,
 * failure) are a snackbar; a closed picker shows nothing. With [googleEnabled] off (M1-86, v1) there is no Google
 * button and "Use email and password" is the only one. [sessionEnd] is a line above the buttons too (AUTH-02.2).
 */
@Composable
fun SignInScreen(
    state: SignInUiState,
    onGoogle: () -> Unit,
    onEmail: () -> Unit,
    onMessageShow: () -> Unit,
    modifier: Modifier = Modifier,
    googleEnabled: Boolean = BuildConfig.GOOGLE_SIGN_IN_ENABLED,
    sessionEnd: SessionNote? = null,
) {
    val snackbar = remember { SnackbarHostState() }
    val message =
        state.message?.takeIf { !it.isLine }?.let { stringResource(it.text()) }
    val scope = rememberCoroutineScope()
    val currentOnMessageShow by rememberUpdatedState(onMessageShow)
    SideEffect(message) {
        if (message != null) {
            // Reported at once, so the same message shows again after the next try; the snackbar outlives the state.
            scope.launch { snackbar.showSnackbar(message) }
            currentOnMessageShow()
        }
    }
    Scaffold(modifier.fillMaxSize(), snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        // The Scaffold's padding is the one source of the system bars' insets (R1-01).
        SignInContent(state, sessionEnd, googleEnabled, onGoogle, onEmail, Modifier.padding(padding))
    }
}

/** The mark, the name, the two buttons and the note, centred. */
@Composable
private fun SignInContent(
    state: SignInUiState,
    sessionEnd: SessionNote?,
    googleEnabled: Boolean,
    onGoogle: () -> Unit,
    onEmail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        // Scrolls, so the note stays reachable at large text (M2-130).
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Sizes.screenGutter),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OverhangMark(Modifier.size(SignInMarkSize).testTag(SIGN_IN_MARK_TAG))
        Text(
            stringResource(R.string.app_name),
            Modifier.padding(top = Spacing.l).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            stringResource(R.string.app_tag),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        sessionEnd?.text()?.let { Line(it) }
        if (state.message?.isLine == true) Line(state.message.text())
        // One group, as wireframe 01's `.stack`: 4 dp between the buttons' bounds, so about 12 dp between the pills.
        Column(Modifier.padding(top = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            if (googleEnabled) {
                Button(onGoogle, Modifier.fillMaxWidth(), enabled = !state.busy) {
                    ButtonLabel(R.drawable.ic_login, R.string.signin_google, SIGN_IN_GOOGLE_ICON_TAG)
                }
                if (state.signingIn) SigningInLine()
            }
            OutlinedButton(onEmail, Modifier.fillMaxWidth().testTag(SIGN_IN_EMAIL_BUTTON_TAG)) {
                ButtonLabel(
                    R.drawable.ic_mail,
                    R.string.signin_email,
                    SIGN_IN_EMAIL_ICON_TAG,
                    MaterialTheme.colorScheme.primary,
                )
            }
        }
        Text(
            stringResource(R.string.signin_note),
            Modifier.padding(top = Spacing.s),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
    }
}

/** A line above the buttons, read out when it appears. */
@Composable
private fun Line(
    @StringRes text: Int,
) = Text(
    stringResource(text),
    Modifier.padding(top = Spacing.l).semantics { liveRegion = LiveRegionMode.Polite },
    color = MaterialTheme.colorScheme.error,
    style = MaterialTheme.typography.bodyMedium,
    textAlign = TextAlign.Center,
)

/**
 * A button's leading icon and its label, centred also when the label wraps (200 % font scale). The icon is inline
 * content of the label, so it stays at the start of the first line (R2-02) and the lines centre as one block.
 */
@Composable
private fun ButtonLabel(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    iconTag: String,
    color: Color = Color.Unspecified,
) {
    val text = stringResource(label)
    // Dp to sp through the density, so the placeholder stays the same dp size at any font scale.
    val (width, height) =
        with(LocalDensity.current) {
            (SignInButtonIconSize + Spacing.s).toSp() to
                SignInButtonIconSize.toSp()
        }
    val content =
        mapOf(
            ICON_ID to
                InlineTextContent(Placeholder(width, height, PlaceholderVerticalAlign.TextCenter)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painterResource(icon),
                            null,
                            Modifier.size(SignInButtonIconSize).testTag(iconTag),
                            color.takeOrElse { LocalContentColor.current },
                        )
                        Spacer(Modifier.width(Spacing.s))
                    }
                },
        )
    Text(
        buildAnnotatedString {
            appendInlineContent(ICON_ID)
            append(text)
        },
        // The label alone is the accessible text: the inline icon's placeholder character is not.
        Modifier.semantics { this.text = AnnotatedString(text) },
        color = color,
        textAlign = TextAlign.Center,
        inlineContent = content,
    )
}

private const val ICON_ID = "icon"

const val SIGN_IN_MARK_TAG = "signin_mark"
const val SIGN_IN_GOOGLE_ICON_TAG = "signin_google_icon"
const val SIGN_IN_EMAIL_ICON_TAG = "signin_email_icon"

/** M2-42: the startup measurement (M2-43) taps it with uiautomator (ScriptTagsTest fixes it). */
const val SIGN_IN_EMAIL_BUTTON_TAG = "signin_email_button"

@StringRes
private fun SignInMessage.text(): Int =
    when (this) {
        SignInMessage.NeedsConnection -> R.string.needs_connection
        SignInMessage.NoAccount -> R.string.signin_no_account
        SignInMessage.EmailHasPasswordAccount -> R.string.signin_email_has_password
        SignInMessage.Failed -> R.string.signin_failed
        SignInMessage.CodeStepEnded -> R.string.second_factor_expired_sign_in
    }

@StringRes
private fun SessionNote.text(): Int? =
    when (this) {
        SessionNote.Open -> null
        SessionNote.Ended -> R.string.signin_session_ended
        SessionNote.EndedUnsentLost -> R.string.signin_session_ended_unsent
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun SignInScreenPreview() {
    TallyTheme { SignInScreen(SignInUiState(), {}, {}, {}) }
}
