package dk.bjarkebjarke.tally.changelog

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import dk.bjarkebjarke.tally.R
import dk.bjarkebjarke.tally.domain.list.LogEnd
import dk.bjarkebjarke.tally.domain.list.LogRow
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The fixed labels of the screen: the title (also the menu entry), "Show older" and "Try again". */
internal data class LogLabels(
    val title: String,
    val showOlder: String,
    val retry: String,
)

@Composable
@ReadOnlyComposable
internal fun logLabels() =
    LogLabels(
        title = stringResource(R.string.log_title),
        showOlder = stringResource(R.string.log_show_older),
        retry = stringResource(R.string.household_retry),
    )

/** What a screen without lines says; [retry]: it has the "Try again" button. */
internal data class StateText(
    val title: String? = null,
    val body: String? = null,
    val retry: Boolean = false,
)

/**
 * The texts that stand instead of the lines; null when [state] has none. An empty log also has the sentences of
 * [endTexts] under them.
 */
@Composable
@ReadOnlyComposable
internal fun stateText(state: ChangeLogUiState): StateText? =
    when (state) {
        ChangeLogUiState.NotOnPhone -> {
            StateText(body = stringResource(R.string.log_not_on_phone))
        }

        is ChangeLogUiState.Failed -> {
            StateText(title = stringResource(R.string.log_failed), retry = true)
        }

        is ChangeLogUiState.Shown -> {
            // With moves only so far there may still be changes (H20).
            if (state.text.rows.isEmpty() && state.text.end !is LogEnd.More) {
                StateText(
                    title = stringResource(R.string.log_none_title),
                    body = stringResource(R.string.log_none_body),
                )
            } else {
                null
            }
        }

        ChangeLogUiState.Loading, ChangeLogUiState.ListLost -> {
            null
        }
    }

/** The sentences where the log ends (H19); none while there may be older changes. */
@Composable
@ReadOnlyComposable
internal fun endTexts(end: LogEnd): List<String> {
    val start =
        when (end) {
            is LogEnd.More -> return emptyList()
            is LogEnd.SinceShare -> stringResource(R.string.log_end_shared, fullDate(end.date))
            is LogEnd.SinceStart -> end.date?.let { stringResource(R.string.log_end_start, fullDate(it)) }
        }
    return listOfNotNull(start, stringResource(R.string.log_end_older_versions))
}

/** How far back a page that added no line has looked, in the time of [zone]; null: no time is known. */
@Composable
@ReadOnlyComposable
internal fun lookedBackText(
    more: LogEnd.More,
    today: LocalDate,
    zone: ZoneId,
): String? {
    val at = more.lookedTo ?: return null
    val date = at.atZone(zone).toLocalDate()
    val day = dateOf(date, if (date.year == today.year) "dMMMM" else "dMMMMy")
    return stringResource(R.string.log_looked_back, day, timeOf(at, zone))
}

/** The creator's divider: what stands below it only they see. */
@Composable
@ReadOnlyComposable
internal fun onlyYouText(row: LogRow.OnlyYou): String = stringResource(R.string.log_only_you, fullDate(row.sharedOn))

/** The bar at the bottom, in place of the usual offline one. */
@Composable
@ReadOnlyComposable
internal fun offlineBarText(shown: ChangeLogUiState.Shown): String? =
    if (shown.offline) stringResource(R.string.log_offline) else null

/** The notice above the lines when the read after being offline failed; it has "Try again". */
@Composable
@ReadOnlyComposable
internal fun noticeText(shown: ChangeLogUiState.Shown): String? =
    if (shown.unread) stringResource(R.string.log_notice) else null

/** The message after a "Show older" that gave nothing. */
@Composable
@ReadOnlyComposable
internal fun problemText(problem: OlderProblem): String =
    stringResource(
        when (problem) {
            OlderProblem.NeedsConnection -> R.string.needs_connection
            OlderProblem.Unread -> R.string.log_older_unread
        },
    )

@Composable
@ReadOnlyComposable
private fun fullDate(date: LocalDate) = dateOf(date, "dMMMMy")

/** [date] in the app's language, with the parts that [skeleton] names. */
@Composable
@ReadOnlyComposable
internal fun dateOf(
    date: LocalDate,
    skeleton: String,
): String {
    val locale = textLocale()
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(date)
}
