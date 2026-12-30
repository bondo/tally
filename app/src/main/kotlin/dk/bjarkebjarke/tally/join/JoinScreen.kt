package dk.bjarkebjarke.tally.join

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.bjarkebjarke.tally.EmptyStateBubble
import dk.bjarkebjarke.tally.EmptyStateIcon
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme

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

/**
 * HH-03, wireframes 16 and 17: the household's name from the invite and the choice to join, or the message that stops
 * it. The close button stays above the part that scrolls.
 */
@Composable
fun JoinScreen(
    state: JoinUiState,
    actions: JoinActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier.testTag(JOIN_TAG).fillMaxSize().safeDrawingPadding()) {
        IconButton(actions.onClose, Modifier.padding(Spacing.xs)) {
            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.join_close))
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.xxl, vertical = Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.l, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (state) {
                JoinUiState.Loading, JoinUiState.Joined -> {}

                is JoinUiState.Open -> {
                    Invitation(state, actions)
                }

                JoinUiState.Unusable -> {
                    Stop(R.drawable.ic_link_off, R.string.join_unusable_title, R.string.join_unusable)
                    ToLists(actions.onClose)
                }

                JoinUiState.AlreadyInHousehold -> {
                    Stop(R.drawable.ic_home, R.string.join_already_title, R.string.join_already)
                    ToLists(actions.onClose)
                }

                JoinUiState.OwnHousehold -> {
                    Stop(R.drawable.ic_home, R.string.join_member_title)
                    ToLists(actions.onClose)
                }

                JoinUiState.NeedsConnection -> {
                    Stop(R.drawable.ic_cloud_off, R.string.join_needs_connection)
                    Retry(actions)
                }

                JoinUiState.Failed -> {
                    Stop(R.drawable.ic_error, R.string.join_read_failed)
                    Retry(actions)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Invitation(
    state: JoinUiState.Open,
    actions: JoinActions,
) {
    Bubble(R.drawable.ic_home)
    Text(
        stringResource(R.string.join_invited),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
    Headline(state.householdName, style = MaterialTheme.typography.headlineSmall)
    Body(R.string.join_body)
    state.message?.let {
        Text(
            stringResource(
                when (it) {
                    JoinMessage.NeedsConnection -> R.string.join_needs_connection
                    JoinMessage.OutOfStorage -> R.string.open_list_out_of_storage
                    JoinMessage.Failed -> R.string.join_failed
                },
            ),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
    Button(actions.onConfirm, Modifier.fillMaxWidth().padding(top = Spacing.s), enabled = !state.joining) {
        Text(stringResource(R.string.join_confirm))
    }
    TextButton(actions.onClose, Modifier.fillMaxWidth()) { Text(stringResource(R.string.join_not_now)) }
}

/** Read out by a screen reader when the text appears. */
private val announced = Modifier.semantics { liveRegion = LiveRegionMode.Polite }

/** The icon and headline of a state that offers no invitation, announced when it appears. */
@Composable
private fun ColumnScope.Stop(
    @DrawableRes icon: Int,
    @StringRes headline: Int,
    @StringRes body: Int? = null,
) {
    Bubble(icon)
    Headline(stringResource(headline), MaterialTheme.typography.titleLarge, announced)
    body?.let { Body(it, announced) }
}

@Composable
private fun Bubble(
    @DrawableRes icon: Int,
) {
    Surface(Modifier.size(EmptyStateBubble), CircleShape, MaterialTheme.colorScheme.secondaryContainer) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(EmptyStateIcon))
        }
    }
}

@Composable
private fun Headline(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier.semantics { heading() },
        style = style,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Body(
    @StringRes text: Int,
    modifier: Modifier = Modifier,
) {
    Text(
        stringResource(text),
        modifier,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun ToLists(onClose: () -> Unit) {
    FilledTonalButton(onClose, Modifier.fillMaxWidth().padding(top = Spacing.s)) {
        Text(stringResource(R.string.join_to_lists))
    }
}

@Composable
private fun ColumnScope.Retry(actions: JoinActions) {
    FilledTonalButton(actions.onRetry, Modifier.fillMaxWidth().padding(top = Spacing.s)) {
        Text(stringResource(R.string.household_retry))
    }
    TextButton(actions.onClose, Modifier.fillMaxWidth()) { Text(stringResource(R.string.join_to_lists)) }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun JoinScreenPreview() {
    TallyTheme {
        Surface(Modifier.fillMaxSize()) {
            JoinScreen(JoinUiState.Open("Nordvej 12"), JoinActions({}, {}, {}))
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun JoinScreenNeedsConnectionPreview() {
    TallyTheme {
        Surface(Modifier.fillMaxSize()) {
            JoinScreen(JoinUiState.NeedsConnection, JoinActions({}, {}, {}))
        }
    }
}
