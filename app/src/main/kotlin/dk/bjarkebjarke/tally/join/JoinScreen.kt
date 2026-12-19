package dk.bjarkebjarke.tally.join

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Sizes
import dk.bjarkebjarke.tally.Spacing

/** Root test tag of the join screen (M2-59). */
const val JOIN_TAG = "join"

/** [viewModel]'s state for the invite [code] of an opened link; a finished join closes the screen. */
@Composable
fun JoinRoute(
    viewModel: JoinViewModel,
    code: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SideEffect(code) { viewModel.open(code) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val close by rememberUpdatedState(onClose)
    if (state is JoinUiState.Joined) SideEffect(Unit) { close() }
    JoinScreen(state, JoinActions(viewModel::confirm, viewModel::retry, onClose), modifier)
}

/** HH-03: the household's name from the invite and the choice to join, or the message that stops it. */
@Composable
fun JoinScreen(
    state: JoinUiState,
    actions: JoinActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .testTag(JOIN_TAG)
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(Sizes.screenGutter),
        verticalArrangement = Arrangement.spacedBy(Spacing.m, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (state) {
            JoinUiState.Loading, JoinUiState.Joined -> {}

            is JoinUiState.Open -> {
                Text(stringResource(R.string.join_title), Modifier.semantics { heading() }, style = title)
                Text(stringResource(R.string.join_body, state.householdName), textAlign = TextAlign.Center)
                state.message?.let {
                    Message(
                        if (it ==
                            JoinMessage.Failed
                        ) {
                            R.string.join_failed
                        } else {
                            R.string.join_needs_connection
                        },
                    )
                }
                Button(actions.onConfirm, Modifier.fillMaxWidth(), enabled = !state.joining) {
                    Text(stringResource(R.string.join_confirm))
                }
                OutlinedButton(actions.onClose, Modifier.fillMaxWidth()) { Text(stringResource(R.string.join_not_now)) }
            }

            JoinUiState.Unusable -> {
                Stop(R.string.join_unusable, R.string.join_close, actions.onClose)
            }

            JoinUiState.AlreadyInHousehold -> {
                Stop(R.string.join_already, R.string.join_close, actions.onClose)
            }

            JoinUiState.NeedsConnection -> {
                Stop(R.string.join_needs_connection, R.string.household_retry, actions.onRetry, actions.onClose)
            }

            JoinUiState.Failed -> {
                Stop(R.string.join_read_failed, R.string.household_retry, actions.onRetry, actions.onClose)
            }
        }
    }
}

private val title
    @Composable @ReadOnlyComposable
    get() = MaterialTheme.typography.headlineSmall

@Composable
private fun Stop(
    @StringRes message: Int,
    @StringRes action: Int,
    onAction: () -> Unit,
    onClose: (() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.join_title), Modifier.semantics { heading() }, style = title)
        Message(message)
        Button(onAction, Modifier.fillMaxWidth()) { Text(stringResource(action)) }
        onClose?.let { OutlinedButton(it, Modifier.fillMaxWidth()) { Text(stringResource(R.string.join_close)) } }
    }
}

@Composable
private fun Message(
    @StringRes text: Int,
) {
    Text(
        stringResource(text),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        textAlign = TextAlign.Center,
    )
}
