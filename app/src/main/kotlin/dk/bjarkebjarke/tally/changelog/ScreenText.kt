package dk.bjarkebjarke.tally.changelog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogRow
import java.time.LocalDate
import java.time.ZoneId

internal data class LogLabels(
    val title: String,
    val showOlder: String,
    val retry: String,
)

internal data class StateText(
    val title: String? = null,
    val body: String? = null,
    val retry: Boolean = false,
)

@Composable
@ReadOnlyComposable
internal fun logLabels() = LogLabels("", "", "")

@Composable
@ReadOnlyComposable
internal fun stateText(state: ChangeLogUiState): StateText? = StateText(body = state.toString())

@Composable
@ReadOnlyComposable
internal fun endTexts(end: LogEnd): List<String> = listOf(end.toString())

@Composable
@ReadOnlyComposable
internal fun lookedBackText(
    more: LogEnd.More,
    today: LocalDate,
    zone: ZoneId,
): String? = "$more $today $zone"

@Composable
@ReadOnlyComposable
internal fun onlyYouText(row: LogRow.OnlyYou): String = row.toString()

@Composable
@ReadOnlyComposable
internal fun offlineBarText(shown: ChangeLogUiState.Shown): String? = shown.toString()

@Composable
@ReadOnlyComposable
internal fun noticeText(shown: ChangeLogUiState.Shown): String? = shown.toString()

@Composable
@ReadOnlyComposable
internal fun problemText(problem: OlderProblem): String = problem.name
