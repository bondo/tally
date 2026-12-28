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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import dk.bjarkebjarke.tally.home.PartialNotice
import dk.bjarkebjarke.tally.home.PartialReadCard
import java.time.LocalDate
import java.time.ZoneId

const val CHANGE_LOG_TAG = "change_log"

/**
 * The log of changes of one list with its states (flow.md 5.2, wireframes 58 to 71): under the title and Back, the
 * offline bar and either the lines ([ChangeLogLines]) or what stands instead of them. A lost list shows nothing: the
 * caller leaves. [onProblemOver] is called once the message of a "Show older" that gave nothing is gone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChangeLogScreen(
    state: ChangeLogUiState,
    listName: String,
    names: Map<String, String>,
    zone: ZoneId,
    today: LocalDate,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onShowOlder: () -> Unit,
    onProblemOver: () -> Unit,
    modifier: Modifier = Modifier,
    addedNothing: Boolean = false,
) {
    val snackbar = remember { SnackbarHostState() }
    ProblemMessage(snackbar, (state as? ChangeLogUiState.Shown)?.problem, onProblemOver)
    Scaffold(
        modifier.testTag(CHANGE_LOG_TAG),
        snackbarHost = { SnackbarHost(snackbar) },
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
            val text = stateText(state)
            when {
                text != null -> {
                    StateScreen(listName, state, text, onRetry)
                }

                state is ChangeLogUiState.Shown -> {
                    Lines(
                        state,
                        listName,
                        names,
                        zone,
                        today,
                        onRetry,
                        onShowOlder,
                        addedNothing,
                    )
                }
            }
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

@Composable
private fun Lines(
    state: ChangeLogUiState.Shown,
    listName: String,
    names: Map<String, String>,
    zone: ZoneId,
    today: LocalDate,
    onRetry: () -> Unit,
    onShowOlder: () -> Unit,
    addedNothing: Boolean,
) {
    // Numbered so that TalkBack reads the notice when it comes and again when a retry fails (LIST-01.14).
    val settled = state.unread && !state.retrying
    var told by rememberSaveable { mutableIntStateOf(1) }
    var was by rememberSaveable { mutableStateOf(settled) }
    LaunchedEffect(settled) {
        if (settled && !was) told++
        was = settled
    }
    val heard = remember { Heard() }
    val notice = noticeText(state)
    ChangeLogLines(
        state.text,
        listName,
        names,
        zone,
        today,
        onShowOlder,
        older =
            when {
                state.unread -> OlderButton.Gone
                state.loadingOlder -> OlderButton.Off
                else -> OlderButton.On
            },
        addedNothing = addedNothing,
        notice =
            notice?.let {
                {
                    PartialReadCard(
                        PartialNotice(told, state.retrying),
                        heard,
                        onRetry,
                        Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                        text = it,
                    )
                }
            },
    )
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
        Modifier.padding(horizontal = Spacing.l),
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

/** The message after a "Show older" that gave nothing. */
@Composable
private fun ProblemMessage(
    snackbar: SnackbarHostState,
    problem: OlderProblem?,
    onOver: () -> Unit,
) {
    val message = problem?.let { problemText(it) }
    val over by rememberUpdatedState(onOver)
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            over()
        }
    }
}

@Preview(locale = "da")
@PreviewLightDark
@PreviewFontScale
@Composable
private fun ChangeLogScreenPreview() {
    val today = LocalDate.of(2026, 12, 10)
    TallyTheme {
        ChangeLogScreen(
            ChangeLogUiState.Failed(offline = false, retrying = false),
            "Indk\u00F8b",
            emptyMap(),
            ZoneId.of("Europe/Copenhagen"),
            today,
            {},
            {},
            {},
            {},
        )
    }
}
