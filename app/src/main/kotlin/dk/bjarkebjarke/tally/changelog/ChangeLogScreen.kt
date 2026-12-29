package dk.bjarkebjarke.tally.changelog

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewFontScale
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dk.bjarkebjarke.tally.EmptyStateBubble
import dk.bjarkebjarke.tally.EmptyStateIcon
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.Spacing
import dk.bjarkebjarke.tally.TallyTheme
import dk.bjarkebjarke.tally.connectivity.OfflineBar
import dk.bjarkebjarke.tally.home.CentredMessage
import dk.bjarkebjarke.tally.home.Heard
import java.time.LocalDate
import java.time.ZoneId

const val CHANGE_LOG_TAG = "change_log"

/**
 * The log of changes of one list in its states without lines (flow.md 5.2, wireframes 67, 68 and 71): under the title
 * and Back, the offline bar and what stands instead of the lines. A lost list shows nothing: the caller leaves.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChangeLogScreen(
    state: ChangeLogUiState,
    listName: String,
    names: Map<String, String>,
    zone: ZoneId,
    today: LocalDate,
    heard: Heard,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onShowOlder: () -> Unit,
    onProblemOver: () -> Unit,
    modifier: Modifier = Modifier,
    addedNothing: Boolean = false,
) {
    // Not used yet: the lines and the messages come with M3-24.5.10.
    remember(names, zone, today, heard, onShowOlder, onProblemOver, addedNothing) {}
    Scaffold(
        modifier.testTag(CHANGE_LOG_TAG),
        topBar = {
            TopAppBar(
                title = { Text(logLabels().title, Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.open_list_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            barText(state)?.let { OfflineBar(it) }
            stateText(state)?.let { StateScreen(listName, state, it, onRetry) }
        }
    }
}

@Composable
@ReadOnlyComposable
private fun barText(state: ChangeLogUiState): String? =
    when (state) {
        is ChangeLogUiState.Shown -> offlineBarText(state)
        is ChangeLogUiState.Failed -> if (state.offline) stringResource(R.string.log_offline) else null
        else -> null
    }

/** What stands instead of the lines: the list's name, then the state's icon and texts in the middle. */
@Composable
private fun StateScreen(
    listName: String,
    state: ChangeLogUiState,
    text: StateText,
    onRetry: () -> Unit,
) {
    Text(
        listName,
        Modifier.padding(start = Spacing.l, top = Spacing.s, end = Spacing.l),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    val icon =
        when (state) {
            ChangeLogUiState.NotOnPhone -> R.drawable.ic_cloud_off
            is ChangeLogUiState.Failed -> R.drawable.ic_error
            else -> R.drawable.ic_history
        }
    CentredMessage(followed = true) {
        Surface(
            Modifier.padding(bottom = Spacing.s).size(EmptyStateBubble),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, Modifier.size(EmptyStateIcon))
            }
        }
        text.title?.let {
            val live =
                if (state is ChangeLogUiState.Failed) {
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                } else {
                    Modifier
                }
            Text(
                it,
                live.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
        }
        val end = (state as? ChangeLogUiState.Shown)?.let { endTexts(it.text.end) }.orEmpty()
        (listOfNotNull(text.body) + end).forEach {
            Text(
                it,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        if (text.retry) {
            val retrying = (state as? ChangeLogUiState.Failed)?.retrying == true
            FilledTonalButton(onRetry, enabled = !retrying) { Text(logLabels().retry) }
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ChangeLogScreenPreview() {
    val state = ChangeLogUiState.Failed(offline = false, retrying = false)
    val zone = ZoneId.of("Europe/Copenhagen")
    val day = LocalDate.of(2026, 12, 10)
    TallyTheme { ChangeLogScreen(state, "Indk\u00F8b", emptyMap(), zone, day, Heard(), {}, {}, {}, {}) }
}
