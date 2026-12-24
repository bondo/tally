package dk.bjarkebjarke.tally.secondfactor

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.SideEffect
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

const val SECOND_FACTOR_TITLE_TAG = "second_factor_title"
const val SECOND_FACTOR_CODE_TAG = "second_factor_code"
const val SECOND_FACTOR_VERIFY_TAG = "second_factor_verify"

/** The six digits of a code; the field takes no more. */
private const val CODE_LENGTH = 6

/**
 * The code step (AUTH-09.3, AUTH-04.4): [viewModel]'s state on the stateless [SecondFactorScreen]. [onDone] is called
 * once when the code was accepted, [onStartAgain] once when nothing waits for a code any more, [onBack] when the user
 * leaves the step (the code typed so far is emptied).
 */
@Composable
fun SecondFactorRoute(
    viewModel: SecondFactorViewModel,
    onBack: () -> Unit,
    onDone: () -> Unit,
    onStartAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SideEffect {
        if (state.done) {
            viewModel.doneShown()
            onDone()
        }
        if (state.expired) {
            viewModel.expiredShown()
            onStartAgain()
        }
    }
    // One way out for the top bar's arrow and for system Back: the code and its errors do not outlive the step (R1-01).
    val leave = {
        viewModel.codeChanged("")
        onBack()
    }
    BackHandler(onBack = leave)
    SecondFactorScreen(
        state,
        onBack = leave,
        onCode = { viewModel.codeChanged(it.filter(Char::isDigit).take(CODE_LENGTH)) },
        onVerify = viewModel::verify,
        modifier,
    )
}

/**
 * Wireframe 31: the note, the code field (a field error for a wrong or short code), one error line, "Verify". "Too many
 * attempts" is a card that replaces the line and disables "Verify" (wireframe 25).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecondFactorScreen(
    state: SecondFactorUiState,
    onBack: () -> Unit,
    onCode: (String) -> Unit,
    onVerify: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val wrong = if (state.codeWrong) stringResource(R.string.second_factor_code_wrong) else null
    val canVerify = !state.busy && state.error != SecondFactorError.TooManyAttempts
    Scaffold(
        modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.second_factor_title),
                        Modifier.testTag(SECOND_FACTOR_TITLE_TAG).semantics { heading() },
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
            Modifier.padding(padding).padding(horizontal = Sizes.screenGutter).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Text(
                stringResource(R.string.second_factor_note),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                state.code,
                onCode,
                Modifier.fillMaxWidth().testTag(SECOND_FACTOR_CODE_TAG).semantics { wrong?.let { error(it) } },
                label = { Text(stringResource(R.string.second_factor_code_label)) },
                placeholder = { Text(stringResource(R.string.second_factor_code_placeholder)) },
                supportingText = wrong?.let { { Text(it) } },
                isError = wrong != null,
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                keyboardActions =
                    submitOnDone(canVerify, onVerify),
            )
            ErrorLine(state.error)
            Button(
                onVerify,
                Modifier.fillMaxWidth().padding(top = Spacing.s).testTag(SECOND_FACTOR_VERIFY_TAG),
                enabled = canVerify,
            ) { Text(stringResource(R.string.second_factor_verify)) }
        }
    }
}

/** The one error under the field, or the too-many-attempts card; nothing when there is none. */
@Composable
private fun ErrorLine(error: SecondFactorError?) {
    if (error == null) return
    if (error == SecondFactorError.TooManyAttempts) {
        TooManyAttemptsCard()
        return
    }
    Text(
        stringResource(error.text()),
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
}

@StringRes
private fun SecondFactorError.text(): Int =
    when (this) {
        SecondFactorError.TooManyAttempts -> R.string.email_signin_too_many
        SecondFactorError.NeedsConnection -> R.string.needs_connection
        SecondFactorError.Failed -> R.string.second_factor_failed
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun SecondFactorScreenPreview() {
    val state = SecondFactorUiState(code = "123", codeWrong = true)
    TallyTheme {
        SecondFactorScreen(state, onBack = {}, onCode = {}, onVerify = {})
    }
}
