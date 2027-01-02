package dk.bjarkebjarke.tally.start

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.account.SnackbarMessage
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.rememberOneLineField

const val NAME_STEP_CONTINUE_TAG = "name_step_continue"

/** What typing and Continue (or the keyboard's Done) do, and what runs once the message of a full phone was shown. */
data class NameStepActions(
    val onName: (String) -> Unit,
    val onContinue: () -> Unit,
    val onMessageShown: () -> Unit,
)

/** The start gate's name step: [viewModel]'s state on the stateless [NameStepScreen]. */
@Composable
fun NameStepRoute(
    viewModel: NameStepViewModel,
    modifier: Modifier = Modifier,
) = NameStepRoute(viewModel, modifier) { state, actions, screenModifier ->
    NameStepScreen(state, actions, screenModifier)
}

/** [NameStepRoute] with its [screen] given, so a test sees the state the route hands it. */
@Composable
internal fun NameStepRoute(
    viewModel: NameStepViewModel,
    modifier: Modifier = Modifier,
    screen: @Composable (NameStepUiState, NameStepActions, Modifier) -> Unit,
) {
    // Before the first frame (not in an effect after it): another account never sees the last one's name.
    val uiState = remember(viewModel) { viewModel.apply { opened() }.uiState }
    val state by uiState.collectAsStateWithLifecycle()
    screen(state, NameStepActions(viewModel::nameChanged, viewModel::save, viewModel::messageShown), modifier)
}

/**
 * AUTH-12, wireframe 42: "What should we call you?", a note (that the name came from Google, when it did, and that the
 * household sees the name and never the email), "Your name" with its field error, and Continue. No back arrow: the
 * step is required; system Back is left to the root, so it leaves the app and saves nothing. That a full phone could
 * not save the name is a snackbar (SYNC-01.7), above the keyboard, which closes: before Android 11 the window does not
 * hear of it, and it would cover the message.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NameStepScreen(
    state: NameStepUiState,
    actions: NameStepActions,
    modifier: Modifier = Modifier,
) {
    val snackbars = remember { SnackbarHostState() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Each refusal says it anew and takes the last one's message away, also one within the same frame (R1-02 of #1990).
    key(state.refusals) {
        SnackbarMessage(snackbars, state.outOfStorage, R.string.open_list_out_of_storage) {
            keyboard?.hide()
            actions.onMessageShown()
        }
    }
    Scaffold(
        modifier,
        snackbarHost = { SnackbarHost(snackbars) },
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.union(WindowInsets.ime),
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.gate_name_title), Modifier.semantics { heading() }) })
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .padding(horizontal = Sizes.screenGutter)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Text(
                stringResource(
                    if (state.fromGoogle) R.string.gate_name_body_google else R.string.create_account_name_note,
                ),
                Modifier.padding(bottom = Spacing.s),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            val error = state.nameError?.let { stringResource(it.text()) }
            val field = rememberOneLineField(state.name, actions.onName)
            OutlinedTextField(
                field.value,
                field.onValueChange,
                Modifier.fillMaxWidth().semantics { error?.let { error(it) } },
                label = { Text(stringResource(R.string.create_account_name)) },
                supportingText = error?.let { { Text(it) } },
                isError = state.nameError != null,
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { actions.onContinue() }),
            )
            Button(
                actions.onContinue,
                Modifier.fillMaxWidth().padding(top = Spacing.s).testTag(NAME_STEP_CONTINUE_TAG),
                enabled = !state.busy,
            ) { Text(stringResource(R.string.gate_name_continue)) }
        }
    }
}

private fun NameError.text(): Int =
    when (this) {
        NameError.Empty -> R.string.create_account_name_empty
        NameError.TooLong -> R.string.create_account_name_long
    }

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun NameStepScreenPreview() {
    TallyTheme {
        NameStepScreen(NameStepUiState(name = "Sam Jensen", fromGoogle = true), NameStepActions({}, {}, {}))
    }
}
